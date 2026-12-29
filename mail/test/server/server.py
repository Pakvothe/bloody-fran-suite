#!/usr/bin/env python3
"""A fake Gmail for testing a mail app: IMAP and SMTP over TLS, plus a control channel.

    server.py cert HOST_OR_IP...     make a throwaway CA and a certificate
    server.py [serve] [options]      run
    server.py control COMMAND...     send one command to a running server
"""
import argparse
import collections
import ipaddress
import json
import os
import shlex
import signal
import socket
import socketserver
import ssl
import subprocess
import sys
import tempfile
import threading
import time

sys.dont_write_bytecode = True  # no __pycache__ in the repository

import imap
import maildata
import smtp
import store

HERE = os.path.dirname(os.path.abspath(__file__))
CERTS = os.path.join(os.environ.get("XDG_CACHE_HOME") or os.path.expanduser("~/.cache"), "bloody-fake-mail")


def make_certificates(directory, names):
    """A test CA (kept if present) and a server certificate for the names."""
    os.makedirs(directory, mode=0o700, exist_ok=True)

    def path(name):
        return os.path.join(directory, name)

    def openssl(*args):
        subprocess.run(["openssl", *args], check=True, capture_output=True)

    key = ["-newkey", "rsa:2048", "-nodes"]
    # The configuration is ours alone, so the system's openssl.cnf cannot add or repeat extensions.
    with tempfile.TemporaryDirectory() as tmp:
        config = os.path.join(tmp, "req.cnf")
        with open(config, "w") as f:
            f.write("[req]\ndistinguished_name=dn\n[dn]\n")
        if not (os.path.exists(path("ca.pem")) and os.path.exists(path("ca.key"))):
            openssl("req", "-x509", *key, "-config", config, "-keyout", path("ca.key"), "-out", path("ca.pem"),
                    "-days", "825", "-subj", "/CN=Bloody fake mail test CA",
                    "-addext", "basicConstraints=critical,CA:TRUE",
                    "-addext", "keyUsage=critical,keyCertSign,cRLSign",
                    "-addext", "subjectKeyIdentifier=hash")
        san = []
        for name in names:
            try:
                ipaddress.ip_address(name)
                san.append("IP:" + name)
            except ValueError:
                san.append("DNS:" + name)
        extensions = os.path.join(tmp, "ext.cnf")
        with open(extensions, "w") as f:
            f.write("basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature,keyEncipherment\n"
                    "extendedKeyUsage=serverAuth\nsubjectKeyIdentifier=hash\nauthorityKeyIdentifier=keyid\n"
                    f"subjectAltName={','.join(san)}\n")
        csr = os.path.join(tmp, "server.csr")
        openssl("req", *key, "-config", config, "-keyout", path("server.key"), "-out", csr, "-subj", "/CN=fake mail")
        openssl("x509", "-req", "-in", csr, "-CA", path("ca.pem"), "-CAkey", path("ca.key"),
                "-set_serial", str(int(time.time() * 1000)), "-days", "397", "-extfile", extensions,
                "-out", path("server.pem"))
    for name in ("ca.key", "server.key"):
        os.chmod(path(name), 0o600)


class Server:
    """Everything the sessions share. Guarded by `lock`."""

    def __init__(self, data_file, off=()):
        self.lock = threading.RLock()
        self.data_file = data_file
        self.off = {c.upper() for c in off}
        self.gmail_greeting = "X-GM-EXT-1" not in self.off
        self.sessions = set()
        self.started = time.time()
        self.reset()

    def reset(self):
        for session in list(self.sessions):
            session.kill()
        with open(self.data_file, encoding="utf-8") as f:
            self.entries = json.load(f)["accounts"]
        self.counter = 0
        self.uidvalidity = 1000
        self.accounts = {}
        self.faults = collections.Counter()
        self.delays = {}
        self.sent_log = []
        self.all_stats = {}
        for index, entry in enumerate(self.entries):
            self.load_account(index, entry)

    def load_account(self, index, entry, off=None):
        account = store.Account(self, entry, self.off if off is None else off)
        if off is not None:
            account.off = set(off)
        self.accounts[account.address] = account
        for mail in maildata.generate(index, self.entries, self.started):
            labels = mail["labels"]
            if not account.gmail:
                plain = {"\\Inbox": "INBOX", "\\Sent": "Sent", "\\Draft": "Drafts",
                         "\\Trash": "Trash", "\\Spam": "Junk"}
                chosen = next((plain[l] for l in plain if l in labels), None)
                labels = {chosen or next((l for l in sorted(labels) if not l.startswith("\\")), "Archive")}
            account.add(mail["raw"], mail["date"], mail["flags"], labels, mail["category"])
        for label in entry.get("labels", []):
            account.folder(label)

    def next_gmid(self):
        self.counter += 1
        return 1780000000000000000 + self.counter * 7919

    def next_uidvalidity(self):
        self.uidvalidity += 1
        return self.uidvalidity

    def stats(self, address):
        if address not in self.all_stats:
            self.all_stats[address] = {
                "imap_connections": 0, "imap_open": 0, "idle_open": 0, "smtp_connections": 0,
                "smtp_open": 0, "bytes_in": 0, "bytes_out": 0, "commands": collections.Counter()}
        return self.all_stats[address]

    def login(self, user, password):
        with self.lock:
            account = self.accounts.get(user)
            if account and not account.refuse and password.replace(" ", "") == account.password:
                return account
            return None

    def delay_of(self, account):
        return self.delays.get(account.address if account else None, self.delays.get("*", 0))

    def take_fault(self, name, account):
        with self.lock:
            for key in ((name, account.address if account else None), (name, "*")):
                if self.faults[key] > 0:
                    self.faults[key] -= 1
                    return True
            return False

    def changed(self):
        for session in list(self.sessions):
            session.wake()

    def deliver(self, account, raw, category="primary", date=None, flags=()):
        msg = account.same_bytes(raw) if account.gmail else None
        if msg:  # mail to oneself: one message, in Sent and in the inbox
            msg.flags.discard("\\Seen")
            msg.labels.add("\\Inbox")
            account.update(msg)
        else:
            labels = {"\\Inbox"} if account.gmail else {"INBOX"}
            msg = account.add(raw, date, flags, labels, category)
        return msg

    def send(self, sender, recipients, raw):
        """What submission does: Gmail files a copy in Sent; local recipients receive it."""
        if sender.gmail:
            msg = sender.add(raw, flags={"\\Seen"}, labels={"\\Sent"})
        for address in dict.fromkeys(recipients):
            account = self.accounts.get(address)
            if account:
                self.deliver(account, raw)
        self.changed()


# --- control channel ---

def control(server, line):
    """One command; returns the reply without the newline."""
    words = shlex.split(line)
    if not words:
        return "ERR empty"
    name, args = words[0].lower(), words[1:]

    def account(address):
        if address.lower() not in server.accounts:
            raise ValueError("unknown account " + address)
        return server.accounts[address.lower()]

    def scope(position):
        return account(args[position]).address if len(args) > position and args[position] != "*" else "*"

    def sessions(address):
        return [s for s in server.sessions if address == "*" or (s.account and s.account.address == address)]

    with server.lock:
        if name == "ping":
            return "OK"
        if name == "accounts":
            return "OK " + json.dumps([
                {"address": a.address, "password": a.password, "gmail": a.gmail} for a in server.accounts.values()])
        if name == "deliver":
            target = account(args[0])
            options = dict(a.split("=", 1) for a in args[1:])
            if "file" in options:
                with open(options["file"], "rb") as f:
                    raw = f.read().replace(b"\r\n", b"\n").replace(b"\n", b"\r\n")
            else:
                raw = maildata.fresh(target.address, **{
                    k: v for k, v in options.items()
                    if k in ("sender", "subject", "body", "html", "attach", "inreplyto", "size")},
                    number=server.counter)
            msg = server.deliver(target, raw, options.get("category", "primary"))
            server.changed()
            mid = (target.message_ids(msg, "message-id") or [""])[0]
            return "OK " + json.dumps({"msgid": msg.gmid, "thrid": msg.thrid, "message_id": mid,
                                       "uid": target.folders["INBOX"].uids[msg.gmid]})
        if name == "cut-literal":
            server.faults["cut_literal", scope(0)] += 1
            return "OK"
        if name == "cut-data":
            if args[0] not in ("before", "after"):
                return "ERR before or after"
            server.faults["cut_data_" + args[0], scope(1)] += 1
            return "OK"
        if name == "password":
            account(args[0]).refuse = {"refuse": True, "accept": False}[args[1]]
            return "OK"
        if name == "uidvalidity":
            target = account(args[0])
            folders = [target.find(args[1])] if len(args) > 1 else list(target.folders.values())
            if None in folders:
                return "ERR unknown folder"
            for folder in folders:
                target.renumber(folder)
            for session in sessions(target.address):
                if session.folder in folders:
                    session.kill()
            return "OK " + json.dumps({f.name: f.uidvalidity for f in folders})
        if name == "delay":
            seconds = int(args[0]) / 1000
            key = scope(1)
            if seconds:
                server.delays[key] = seconds
            elif key == "*":
                server.delays.clear()
            else:
                server.delays.pop(key, None)
            return "OK"
        if name == "close-idle":
            idle = [s for s in sessions(scope(0)) if getattr(s, "idling", False)]
            for session in idle:
                session.kill()
            return f"OK {len(idle)}"
        if name == "stats":
            keys = [account(args[0]).address] if args else sorted(server.all_stats)
            data = {k: dict(server.stats(k), commands=dict(server.stats(k)["commands"])) for k in keys}
            return "OK " + json.dumps(data[keys[0]] if args else data)
        if name == "stats-reset":
            for stats in server.all_stats.values():
                stats.update(imap_connections=0, smtp_connections=0, bytes_in=0, bytes_out=0)
                stats["commands"].clear()
            return "OK"
        if name == "find":
            target = account(args[0])
            found = []
            for msg in target.msgs.values():
                mids = target.message_ids(msg, "message-id")
                if args[1] in mids or args[1].casefold() in msg.search_text[0]:
                    found.append({"msgid": msg.gmid, "flags": sorted(msg.flags), "labels": sorted(msg.labels),
                                  "folders": sorted(target.membership(msg)), "size": len(msg.raw)})
            return "OK " + json.dumps(found)
        if name == "caps":
            target, switch, cap = account(args[0]), args[1], args[2].upper()
            if cap not in store.CAPABILITIES or switch not in ("on", "off"):
                return "ERR caps ACCOUNT on|off " + "|".join(store.CAPABILITIES)
            off = target.off - {cap} if switch == "on" else target.off | {cap}
            for session in sessions(target.address):
                session.kill()
            if cap == "X-GM-EXT-1" and (cap in off) != (cap in target.off):
                # Labels and folders do not convert into each other: the mailbox starts over.
                index = next(i for i, e in enumerate(server.entries) if e["address"].lower() == target.address)
                server.load_account(index, server.entries[index], off)
            else:
                target.off = off
            return "OK"
        if name == "reset":
            server.reset()
            return "OK"
    return "ERR unknown command"


# --- sockets ---

class Listener(socketserver.ThreadingTCPServer):
    daemon_threads = True
    allow_reuse_address = True
    request_queue_size = 32

    def __init__(self, address, handler):
        if ":" in address[0]:
            self.address_family = socket.AF_INET6
        super().__init__(address, handler)


def mail_handler(server, context, session_class):
    class Handler(socketserver.BaseRequestHandler):
        def handle(self):
            try:
                self.request.settimeout(30 * 60)
                self.request.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                tls = context.wrap_socket(self.request, server_side=True)
            except OSError:  # a client that does not trust the CA, or plain text
                return
            try:
                session_class(server, tls).run()
            finally:
                tls.close()

    return Handler


def control_handler(server):
    class Handler(socketserver.StreamRequestHandler):
        def handle(self):
            for line in self.rfile:
                try:
                    reply = control(server, line.decode("utf-8"))
                except (ValueError, IndexError, KeyError, OSError, TypeError) as e:
                    reply = f"ERR {e}"
                self.wfile.write(reply.encode() + b"\n")

    return Handler


def serve(options):
    certs = options.certs
    if not os.path.exists(os.path.join(certs, "server.pem")):
        names = ["localhost", "127.0.0.1", "10.0.2.2"]
        if options.address not in names + ["0.0.0.0", "::"]:
            names.append(options.address)
        make_certificates(certs, names)
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.load_cert_chain(os.path.join(certs, "server.pem"), os.path.join(certs, "server.key"))
    server = Server(options.data, options.without)
    listeners = [
        Listener((options.address, options.imap_port), mail_handler(server, context, imap.Session)),
        Listener((options.address, options.smtp_port), mail_handler(server, context, smtp.Session)),
        Listener(("127.0.0.1", options.control_port), control_handler(server)),
    ]
    stop = threading.Event()
    for sig in (signal.SIGINT, signal.SIGTERM):
        signal.signal(sig, lambda *_: stop.set())
    for listener in listeners:
        threading.Thread(target=listener.serve_forever, args=(0.1,), daemon=True).start()
    imap_port, smtp_port, control_port = (x.server_address[1] for x in listeners)
    print(json.dumps({"address": options.address, "imap": imap_port, "smtp": smtp_port,
                      "control": control_port, "ca": os.path.join(certs, "ca.pem")}), flush=True)
    stop.wait()
    for listener in listeners:
        listener.shutdown()
        listener.server_close()


def main(argv):
    command = argv[0] if argv and not argv[0].startswith("-") else "serve"
    rest = argv[1:] if argv and argv[0] == command else argv
    parser = argparse.ArgumentParser(prog="server.py " + command)
    if command == "cert":
        parser.add_argument("names", nargs="+", help="host names and IPs the certificate is for")
        parser.add_argument("--certs", default=CERTS)
        options = parser.parse_args(rest)
        make_certificates(options.certs, options.names)
        print(os.path.join(options.certs, "ca.pem"))
    elif command == "serve":
        parser.add_argument("--address", default="127.0.0.1")
        parser.add_argument("--imap-port", type=int, default=9993)
        parser.add_argument("--smtp-port", type=int, default=9465)
        parser.add_argument("--control-port", type=int, default=9911)
        parser.add_argument("--certs", default=CERTS)
        parser.add_argument("--data", default=os.path.join(HERE, "accounts.json"))
        parser.add_argument("--without", action="append", default=[], choices=store.CAPABILITIES,
                            help="switch a capability off for every account")
        serve(parser.parse_args(rest))
    elif command == "control":
        port = 9911
        if rest[:1] == ["--port"]:
            port, rest = int(rest[1]), rest[2:]
        with socket.create_connection(("127.0.0.1", port), 10) as s:
            s.sendall(shlex.join(rest).encode() + b"\n")
            print(s.makefile().readline().rstrip("\n"))
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main(sys.argv[1:])
