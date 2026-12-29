"""SMTP submission over implicit TLS."""
import base64
import re
import time
import zlib

from imap import Drop, Wire

SIZE = 35882577  # what smtp.gmail.com announces


class Session:
    def __init__(self, server, sock):
        self.server = server
        self.wire = Wire(sock)
        self.account = None
        self.sender = None
        self.recipients = []

    def say(self, text):
        self.wire.send((text + "\r\n").encode("utf-8", "replace"))

    def run(self):
        try:
            self.say("220 fake.example ESMTP ready")
            while True:
                self.one_command()
        except (Drop, OSError, zlib.error):
            pass
        finally:
            if self.account:
                with self.server.lock:
                    self.wire.stats["smtp_open"] -= 1

    def decode(self, data):
        try:
            return base64.b64decode(data, validate=True).decode("utf-8")
        except ValueError:
            return ""

    def login(self, user, password):
        account = self.server.login(user.lower(), password)
        if not account:
            return self.say("535-5.7.8 Username and Password not accepted.\r\n535 5.7.8 BadCredentials")
        self.account = account
        with self.server.lock:
            stats = self.server.stats(account.address)
            stats["smtp_connections"] += 1
            stats["smtp_open"] += 1
            self.wire.attribute(stats)
        self.say("235 2.7.0 Accepted")

    def one_command(self):
        line = self.wire.readline(4096).decode("utf-8", "replace")
        verb, _, rest = line.partition(" ")
        verb = verb.upper()
        with self.server.lock:
            self.server.stats(self.account.address if self.account else "-")["commands"]["SMTP " + verb[:12]] += 1
            delay = self.server.delay_of(self.account)
        if delay:
            time.sleep(delay)
        if verb in ("EHLO", "HELO"):
            self.sender, self.recipients = None, []
            if verb == "HELO":
                return self.say("250 fake.example")
            return self.say(f"250-fake.example at your service\r\n250-SIZE {SIZE}\r\n250-8BITMIME\r\n"
                            "250-AUTH LOGIN PLAIN\r\n250-ENHANCEDSTATUSCODES\r\n250 SMTPUTF8")
        if verb == "NOOP":
            return self.say("250 2.0.0 OK")
        if verb == "RSET":
            self.sender, self.recipients = None, []
            return self.say("250 2.1.5 Flushed")
        if verb == "QUIT":
            self.say("221 2.0.0 closing connection")
            raise Drop
        if verb == "AUTH":
            return self.auth(rest)
        if not self.account:
            return self.say("530 5.7.0 Authentication Required")
        if verb == "MAIL":
            m = re.match(r"FROM:\s*<([^<>]*)>(.*)", rest, re.I)
            if not m:
                return self.say("501 5.5.4 Syntax")
            size = re.search(r"\bSIZE=(\d+)", m.group(2), re.I)
            if size and int(size.group(1)) > SIZE:
                return self.say("552 5.3.4 Message size exceeds fixed limit")
            self.sender, self.recipients = m.group(1), []
            return self.say("250 2.1.0 OK")
        if verb == "RCPT":
            m = re.match(r"TO:\s*<([^<>\s]+@[^<>\s]+)>", rest, re.I)
            if self.sender is None:
                return self.say("503 5.5.1 MAIL first")
            if not m:
                return self.say("553 5.1.3 The recipient address is not a valid address")
            address = m.group(1).lower()
            if address.startswith("reject"):
                return self.say("550 5.1.1 The email account that you tried to reach does not exist")
            if address.startswith("tempfail"):
                return self.say("451 4.3.0 Try again later")
            self.recipients.append(address)
            return self.say("250 2.1.5 OK")
        if verb == "DATA":
            return self.data()
        self.say("502 5.5.1 Unrecognized command")

    def auth(self, rest):
        if self.account:
            return self.say("503 5.5.1 Already authenticated")
        words = rest.split()
        mechanism = words[0].upper() if words else ""

        def ask(prompt):
            self.say("334 " + prompt)
            return self.wire.readline(4096).decode("latin-1")

        if mechanism == "PLAIN":
            pieces = self.decode(words[1] if len(words) > 1 else ask("")).split("\0")
            if len(pieces) != 3:
                return self.say("501 5.5.2 Cannot decode")
            return self.login(pieces[1], pieces[2])
        if mechanism == "LOGIN":
            user = self.decode(words[1] if len(words) > 1 else ask("VXNlcm5hbWU6"))
            return self.login(user, self.decode(ask("UGFzc3dvcmQ6")))
        self.say("504 5.5.4 Unrecognized authentication type")

    def data(self):
        if not self.recipients:
            return self.say("503 5.5.1 RCPT first")
        self.say("354 Go ahead")
        lines, size = [], 0
        while (line := self.wire.readline()) != b".":
            if line.startswith(b"."):
                line = line[1:]
            size += len(line) + 2
            if size <= SIZE:
                lines.append(line)
        server, account = self.server, self.account
        sender, recipients = self.sender, self.recipients
        self.sender, self.recipients = None, []
        if size > SIZE:
            return self.say("552 5.3.4 Message size exceeds fixed limit")
        with server.lock:
            if server.take_fault("cut_data_before", account):
                self.wire.hang_up()
                raise Drop
            server.send(account, recipients, b"".join(x + b"\r\n" for x in lines))
            server.sent_log.append({"from": sender, "to": recipients, "size": size})
            cut = server.take_fault("cut_data_after", account)
        if cut:
            self.wire.hang_up()
            raise Drop
        # Some servers accept with another 2xx: "odd" stands for them.
        code = 251 if any(r.startswith("odd") for r in recipients) else 250
        self.say(f"{code} 2.0.0 OK {int(time.time())} fake - gsmtp")
