#!/usr/bin/env python3
"""Starts the server on free ports with throwaway certificates and exercises it. Exit 0 = all passed."""
import base64
import imaplib
import json
import os
import re
import socket
import smtplib
import ssl
import subprocess
import sys
import tempfile
import time
import traceback
import zlib

sys.dont_write_bytecode = True
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import imap  # noqa: E402  (only its tokenizer, to read BODYSTRUCTURE)

ANA, WORK, STUDIO, PLAIN = (
    "lucia.ferro@example.com", "lferro@acme-labs.example", "lucia@estudio-norte.example.org", "l.ferro@example.net")
PASSWORDS = {}
checks = 0


def check(condition, what):
    global checks
    checks += 1
    if not condition:
        raise AssertionError(what)


class Server:
    def __init__(self, certs, *extra):
        self.process = subprocess.Popen(
            [sys.executable, "-B", os.path.join(HERE, "server.py"), "serve", "--certs", certs,
             "--imap-port", "0", "--smtp-port", "0", "--control-port", "0", *extra],
            stdout=subprocess.PIPE, text=True)
        line = self.process.stdout.readline()
        if not line:
            raise RuntimeError("the server did not start")
        info = json.loads(line)
        self.imap_port, self.smtp_port = info["imap"], info["smtp"]
        self.tls = ssl.create_default_context(cafile=info["ca"])
        self.socket = socket.create_connection(("127.0.0.1", info["control"]), 10)
        self.replies = self.socket.makefile("r", encoding="utf-8")

    def control(self, line, ok=True):
        self.socket.sendall((line + "\n").encode())
        reply = self.replies.readline().rstrip("\n")
        if ok:
            check(reply.startswith("OK"), f"control {line!r}: {reply}")
        data = reply[3:]
        return json.loads(data) if data[:1] in ("{", "[") else reply

    def stop(self):
        self.replies.close()
        self.socket.close()
        self.process.terminate()
        self.process.wait(10)
        self.process.stdout.close()

    # --- clients ---

    def imap(self, address=None, select=None):
        client = imaplib.IMAP4_SSL("localhost", self.imap_port, ssl_context=self.tls, timeout=10)
        if address:
            client.login(address, PASSWORDS[address])
        if select:
            ok(client.select(quoted(select)))
        return client

    def raw(self, address=None, select=None):
        client = Raw(self)
        if address:
            client.ok(f'LOGIN {address} "{PASSWORDS[address]}"')
        if select:
            client.ok(f"SELECT {quoted(select)}")
        return client

    def smtp(self, address=None):
        client = smtplib.SMTP_SSL("localhost", self.smtp_port, context=self.tls, timeout=10)
        if address:
            client.login(address, PASSWORDS[address])
        return client


class Raw:
    """For what imaplib does not do: IDLE, COMPRESS, and seeing untagged lines as they are."""

    def __init__(self, server):
        sock = socket.create_connection(("127.0.0.1", server.imap_port), 10)
        self.sock = server.tls.wrap_socket(sock, server_hostname="127.0.0.1")
        self.buffer = b""
        self.inflate = self.deflate = None
        self.number = 0
        self.until(b"\r\n")

    def send(self, data):
        if self.deflate:
            data = self.deflate.compress(data) + self.deflate.flush(zlib.Z_SYNC_FLUSH)
        self.sock.sendall(data)

    def until(self, mark):
        while mark not in self.buffer:
            data = self.sock.recv(65536)
            if not data:
                raise EOFError(self.buffer)
            self.buffer += self.inflate.decompress(data) if self.inflate else data
        i = self.buffer.index(mark) + len(mark)
        out, self.buffer = self.buffer[:i], self.buffer[i:]
        return out

    def command(self, line):
        self.number += 1
        tag = b"a%d" % self.number
        self.send(tag + b" " + line.encode() + b"\r\n")
        out = b""
        while True:
            piece = self.until(b"\r\n")
            literal = re.search(rb"\{(\d+)\}\r\n$", piece)
            if literal:
                while len(self.buffer) < int(literal.group(1)):
                    self.buffer += self.sock.recv(65536)
                piece += self.buffer[: int(literal.group(1))]
                self.buffer = self.buffer[int(literal.group(1)) :]
            out += piece
            if piece.startswith(tag + b" "):
                return piece[len(tag) + 1 :].decode(), out

    def ok(self, line):
        status, out = self.command(line)
        check(status.startswith("OK"), f"{line}: {status}")
        return out

    def idle(self):
        self.send(b"i1 IDLE\r\n")
        while not self.until(b"\r\n").startswith(b"+"):
            pass

    def done(self):
        self.send(b"DONE\r\n")
        while not self.until(b"\r\n").startswith(b"i1 OK"):
            pass

    def close(self):
        self.sock.close()


def ok(result):
    check(result[0] == "OK", result)
    return result[1]


def quoted(name):
    return '"' + imap.utf7_encode(name) + '"'


def search(client, *criteria):
    return [int(n) for n in ok(client.uid("SEARCH", *criteria))[0].split()]


def fetch(client, uids, items):
    """[(prefix, literal or None)] joined per message: {uid: (text, [literals])}."""
    data = ok(client.uid("FETCH", str(uids), items))
    out, text, literals = {}, b"", []
    for piece in data:
        if piece is None:
            continue
        if isinstance(piece, tuple):
            text += piece[0]
            literals.append(piece[1])
            continue
        text += piece
        m = re.search(rb"UID (\d+)", text)
        out[int(m.group(1))] = (text, literals)
        text, literals = b"", []
    return out


def one(client, uid, items):
    return fetch(client, uid, items)[uid]


def by_subject(client, word):
    found = search(client, "HEADER", "Message-ID", f"<special-{word}@example.com>")
    check(len(found) == 1, f"special {word}: {found}")
    return found[0]


def leaves(tree, prefix=""):
    """(section, mime, size) of a parsed BODYSTRUCTURE."""
    if isinstance(tree[0], list):
        n = 0
        for child in tree:
            if not isinstance(child, list):
                break
            n += 1
            yield from leaves(child, f"{prefix}{n}.")
    else:
        yield prefix.rstrip(".") or "1", f"{imap.text(tree[0])}/{imap.text(tree[1])}".lower(), int(tree[6])


def structure(text, literals):
    chunks = []
    for literal in literals:
        head, text = text.split(b"{%d}" % len(literal), 1)
        chunks += [head + b"{%d}" % len(literal), literal]
    tokens = imap.tokenize(chunks + [text])
    items = tokens[-1]
    return items[items.index("BODYSTRUCTURE") + 1]


# --- tests ---

def test_login(s):
    c = s.imap()
    check("AUTH=PLAIN" in c.capabilities and "X-GM-EXT-1" in c.capabilities, c.capabilities)
    try:
        c.login(ANA, "wrong")
        check(False, "wrong password accepted")
    except imaplib.IMAP4.error as e:
        check("AUTHENTICATIONFAILED" in str(e), e)
    c.login(ANA, PASSWORDS[ANA].replace(" ", ""))
    c.logout()
    c = s.imap()
    ok(c.authenticate("PLAIN", lambda _: f"\0{WORK}\0{PASSWORDS[WORK]}".encode()))
    for cap in ("IDLE", "CONDSTORE", "UIDPLUS", "MOVE", "SPECIAL-USE", "COMPRESS=DEFLATE"):
        check(cap in ok(c.capability())[0].decode().split(), cap)
    ok(c.noop())
    c.logout()
    raw = s.raw()
    token = base64.b64encode(f"\0{ANA}\0{PASSWORDS[ANA]}".encode()).decode()
    raw.ok("AUTHENTICATE PLAIN " + token)
    raw.ok("LOGOUT")
    raw.close()
    for mechanism in ("PLAIN", "LOGIN"):
        m = s.smtp()
        m.ehlo()
        check("8bitmime" in m.esmtp_features and int(m.esmtp_features["size"]) > 3e7, m.esmtp_features)
        m.user, m.password = ANA, PASSWORDS[ANA]
        m.auth(mechanism, m.auth_plain if mechanism == "PLAIN" else m.auth_login)
        check(m.noop()[0] == 250, "noop")
        m.quit()
    m = s.smtp()
    check(m.docmd("MAIL", "FROM:<a@example.com>")[0] in (503, 530), "mail without auth")
    try:
        m.login(ANA, "nope")
        check(False, "smtp wrong password accepted")
    except smtplib.SMTPAuthenticationError as e:
        check(e.smtp_code == 535, e)
    m.close()


def test_list_status_select(s):
    c = s.imap(ANA)
    listing = b"\n".join(ok(c.list())).decode()
    for attr, name in (("All", "All Mail"), ("Sent", "Sent Mail"), ("Drafts", "Drafts"), ("Trash", "Trash"),
                       ("Junk", "Spam"), ("Flagged", "Starred"), ("Important", "Important")):
        check(re.search(rf'\\{attr}\) "/" "\[Gmail\]/{name}"', listing), (attr, listing))
    check('\\Noselect) "/" "[Gmail]"' in listing and imap.utf7_encode("Año 2026/Médico") in listing, listing)
    status = ok(c.status("INBOX", "(MESSAGES UNSEEN UIDNEXT UIDVALIDITY HIGHESTMODSEQ RECENT)"))[0].decode()
    check(re.search(r"MESSAGES \d+ UNSEEN \d+ UIDNEXT \d+ UIDVALIDITY \d+ HIGHESTMODSEQ \d+", status), status)
    total = 0
    for address in (ANA, WORK, STUDIO, PLAIN):
        d = s.imap(address)
        names = [imap.utf7_decode(re.search(r'"/" "?(.*?)"?$', line.decode())[1])
                 for line in ok(d.list()) if b"\\Noselect" not in line]
        everything = names if address == PLAIN else ["[Gmail]/All Mail", "[Gmail]/Trash", "[Gmail]/Spam"]
        total += sum(int(ok(d.select(quoted(n), readonly=True))[0]) for n in everything)
        d.logout()
    check(total == 300, f"{total} messages")
    ok(c.select("INBOX", readonly=True))
    check(c.response("UIDVALIDITY")[1] and c.response("HIGHESTMODSEQ")[1], "select codes")
    uid = search(c, "UNSEEN")[0]
    typ, _ = c.uid("STORE", str(uid), "+FLAGS", r"(\Seen)")
    check(typ == "NO", "store on EXAMINE")
    one(c, uid, "(BODY[TEXT])")
    check(uid in search(c, "UNSEEN"), "EXAMINE must not set \\Seen")
    c.logout()


def test_fetch(s):
    for address in (ANA, WORK, STUDIO, PLAIN):
        c = s.imap(address, "INBOX")
        uids = search(c, "ALL")
        everything = fetch(c, "1:*", "(FLAGS INTERNALDATE RFC822.SIZE BODYSTRUCTURE)")
        check(len(everything) == len(uids), "fetch count")
        for uid, (text, literals) in everything.items():
            check(b"INTERNALDATE" in text and b"RFC822.SIZE" in text, text[:100])
            parts = list(leaves(structure(text, literals)))
            check(parts, uid)
            section, _, size = parts[0]
            data = one(c, uid, f"(BODY.PEEK[{section}])")[1]
            check((data[0] if data else b"").__len__() == size, (address, uid, section, size))
        c.logout()

    c = s.imap(ANA, "INBOX")
    big = by_subject(c, "big")
    text, _ = one(c, big, "(RFC822.SIZE)")
    size = int(re.search(rb"RFC822.SIZE (\d+)", text)[1])
    check(size > 3_000_000, size)
    whole = one(c, big, "(BODY.PEEK[])")[1][0]
    check(len(whole) == size, "whole size")
    text, data = one(c, big, "(BODY.PEEK[]<100.50>)")
    check(b"BODY[]<100>" in text and data[0] == whole[100:150], text)
    text, data = one(c, big, "(BODY.PEEK[HEADER.FIELDS (FROM SUBJECT)])")
    check(b"HEADER.FIELDS (FROM SUBJECT)" in text and data[0].startswith(b"From: ")
          and b"Subject:" in data[0] and b"Date:" not in data[0], data)
    head = one(c, big, "(BODY.PEEK[HEADER])")[1][0]
    check(head + one(c, big, "(BODY.PEEK[TEXT])")[1][0] == whole, "header + text")
    check(b"Content-Type" in one(c, big, "(BODY.PEEK[1.MIME])")[1][0], "MIME section")
    inner = by_subject(c, "rfc822")
    check(b"Original adentro" in one(c, inner, "(BODY.PEEK[2.HEADER])")[1][0], "nested header")
    png = one(c, by_subject(c, "cid"), "(BODY.PEEK[2])")[1][0]
    check(base64.b64decode(png).startswith(b"\x89PNG"), "png")
    pdf = one(c, by_subject(c, "name2231"), "(BODY.PEEK[2])")[1][0]
    check(base64.b64decode(pdf).startswith(b"%PDF"), "pdf")
    text, literals = one(c, by_subject(c, "cid"), "(BODYSTRUCTURE)")
    check(b"dibujo@example.com" in text and b'"RELATED"' in text, text)
    for word in ("noclose", "noboundary", "badb64", "badqp", "badwords", "headonly", "deep", "hostile", "empty"):
        one(c, by_subject(c, word), "(BODYSTRUCTURE BODY.PEEK[HEADER] BODY.PEEK[TEXT])")

    text, literals = one(c, big, "(X-GM-THRID X-GM-MSGID X-GM-LABELS MODSEQ)")
    check(re.search(rb"X-GM-THRID \d+", text) and re.search(rb"X-GM-MSGID \d+", text)
          and b"X-GM-LABELS (" in text and re.search(rb"MODSEQ \(\d+\)", text), text)
    threads = [re.search(rb"X-GM-THRID (\d+)", t)[1] for t, _ in fetch(c, "1:*", "(X-GM-THRID)").values()]
    check(len(set(threads)) < len(threads), "no conversations")
    sent = s.imap(ANA, "[Gmail]/All Mail")
    check(any(b"\\\\Inbox" in t for t, _ in fetch(sent, "1:*", "(X-GM-LABELS)").values()), "labels in All Mail")
    sent.logout()

    unseen = search(c, "UNSEEN")[0]
    text, _ = one(c, unseen, "(BODY[1])")
    check(b"\\Seen" in text and unseen not in search(c, "UNSEEN"), "BODY[] sets \\Seen")
    c.logout()


def test_search(s):
    c = s.imap(ANA, "INBOX")
    uids = search(c, "ALL")
    check(search(c, "UID", f"{uids[-5]}:*") == uids[-5:], "uid range")
    check(search(c, "UID", "999999:*") == uids[-1:], "n:* returns the last")
    today = time.strftime("%d-%b-%Y", time.gmtime(time.time() - 7 * 86400))
    recent = search(c, "SINCE", today)
    check(0 < len(recent) < len(uids), "since")
    check(set(search(c, "UNSEEN")) < set(uids), "unseen")
    check(by_subject(c, "hostile") in search(c, "TEXT", '"Ganaste un premio"'), "text")
    check(search(c, "HEADER", "Subject", "Treinta") == [by_subject(c, "deep")], "header")
    emoji = by_subject(c, "emoji")
    c.literal = "¡Feliz cumple!".encode()
    check(emoji in search(c, "CHARSET", "UTF-8", "SUBJECT"), "utf-8 search")
    check(by_subject(c, "latin1") in search(c, "X-GM-RAW", '"senal camion"'), "raw words, no accents")
    found = {k: set(search(c, "X-GM-RAW", f'"category:{k}"'))
             for k in ("primary", "promotions", "social", "updates", "forums")}
    check(all(found.values()), {k: len(v) for k, v in found.items()})
    check(sum(map(len, found.values())) == len(uids) and set().union(*found.values()) == set(uids), "categories")
    check(search(c, "X-GM-RAW", '"category:promotions ofertas -zzz"') is not None, "negation")
    check(search(c, "OR", "SUBJECT", "Treinta", "SUBJECT", '"Texto enorme"') ==
          sorted([by_subject(c, "deep"), by_subject(c, "bigtext")]), "or")
    check(search(c, "NOT", "ALL") == [], "not")
    c.logout()


def test_store_and_folders(s):
    c = s.imap(ANA, "INBOX")
    uid = by_subject(c, "emoji")
    gmid = re.search(rb"X-GM-MSGID (\d+)", one(c, uid, "(X-GM-MSGID)")[0])[1].decode()
    before = int(c.response("HIGHESTMODSEQ")[1][-1])
    ok(c.uid("STORE", str(uid), "+FLAGS", r"(\Flagged \Answered)"))
    check(uid in search(c, "FLAGGED"), "flagged")
    ok(c.uid("STORE", str(uid), "-FLAGS.SILENT", r"(\Answered)"))
    changed = ok(c.uid("FETCH", "1:*", f"(FLAGS) (CHANGEDSINCE {before})"))
    check(len(changed) == 1 and b"MODSEQ" in changed[0] and b"UID %d " % uid in changed[0] + b" ", changed)
    starred = s.imap(ANA, "[Gmail]/Starred")
    check(search(starred, "X-GM-MSGID", gmid), "starred folder")
    starred.logout()

    ok(c.create(quoted("Recetas ñoquis")))
    check(c.create(quoted("Recetas ñoquis"))[0] == "NO", "create twice")
    ok(c.uid("STORE", str(uid), "+X-GM-LABELS", f"({quoted('Recetas ñoquis')})"))
    label = s.imap(ANA, "Recetas ñoquis")
    check(len(search(label, "ALL")) == 1, "label folder")
    check(b'"\\\\Inbox"' in one(label, search(label, "ALL")[0], "(X-GM-LABELS)")[0], "inbox label")
    label.logout()

    # Archiving is removing \Inbox; the message stays in All Mail.
    ok(c.uid("STORE", str(uid), "-X-GM-LABELS", r'("\\Inbox")'))
    check(uid not in search(c, "ALL"), "archived")
    a = s.imap(ANA, "[Gmail]/All Mail")
    check(len(search(a, "X-GM-MSGID", gmid)) == 1, "kept in All Mail")
    ok(a.uid("STORE", str(search(a, "X-GM-MSGID", gmid)[0]), "+X-GM-LABELS", r"(\Inbox)"))
    a.logout()
    ok(c.noop())
    back = search(c, "X-GM-MSGID", gmid)
    check(back and back[0] > uid, "back in the inbox with a new UID")

    typ, _ = c.uid("MOVE", str(back[0]), quoted("[Gmail]/Trash"))
    check(typ == "OK" and c.response("COPYUID")[1], "move with COPYUID")
    a = s.imap(ANA, "[Gmail]/All Mail")
    check(not search(a, "X-GM-MSGID", gmid), "trash leaves All Mail")
    ok(a.select(quoted("[Gmail]/Trash")))
    trashed = search(a, "X-GM-MSGID", gmid)[0]
    ok(a.uid("STORE", str(trashed), "+FLAGS", r"(\Deleted)"))
    check(search(a, "DELETED") == [trashed], "deleted")
    ok(a.uid("EXPUNGE", str(trashed)))
    check(not search(a, "X-GM-MSGID", gmid), "expunged from trash")
    a.logout()

    other = by_subject(c, "latin1")
    typ, data = c.uid("COPY", str(other), "Facturas")
    check(typ == "OK" and c.response("COPYUID")[1], data)
    check(other in search(c, "ALL"), "copy keeps the source")
    ok(c.uid("STORE", str(other), "+FLAGS", r"(\Deleted)"))
    ok(c.expunge())
    check(other not in search(c, "ALL"), "expunge in inbox archives")
    check(c.uid("COPY", "1", "Nada")[0] == "NO", "copy to unknown")

    raw = b"From: x@example.com\r\nSubject: Borrador de prueba\r\nMessage-ID: <draft1@example.com>\r\n\r\nHola\r\n"
    data = ok(c.append(quoted("[Gmail]/Drafts"), r"(\Draft \Seen)", imaplib.Time2Internaldate(time.time()), raw))
    check(b"APPENDUID" in data[0], data)
    ok(c.select(quoted("[Gmail]/Drafts")))
    new = search(c, "HEADER", "Message-ID", "<draft1@example.com>")
    check(one(c, new[0], "(BODY.PEEK[])")[1][0] == raw, "appended bytes")
    check(c.close()[0] == "OK", "close")
    c.logout()


def mail_bytes(sender, to, mid, body="Hola ñ\r\n.punto al principio\r\n..dos\r\n.\r\nfin\r\n"):
    return (f"From: {sender}\r\nTo: {to}\r\nSubject: Envío {mid}\r\nMessage-ID: <{mid}@example.com>\r\n"
            f"Content-Type: text/plain; charset=UTF-8\r\n\r\n{body}").encode()


def count(s, address, mid):
    return s.control(f"find {address} <{mid}@example.com>")


def test_smtp(s):
    raw = mail_bytes(ANA, WORK, "s1")
    m = s.smtp(ANA)
    check(m.sendmail(ANA, [WORK, "alguien@other.example"], raw, mail_options=["BODY=8BITMIME"]) == {}, "send")
    m.quit()
    sent, got = count(s, ANA, "s1"), count(s, WORK, "s1")
    check(len(sent) == 1 and "[Gmail]/Sent Mail" in sent[0]["folders"] and "INBOX" not in sent[0]["folders"], sent)
    check(len(got) == 1 and "INBOX" in got[0]["folders"] and "\\Seen" not in got[0]["flags"], got)
    c = s.imap(WORK, "INBOX")
    uid = search(c, "HEADER", "Message-ID", "<s1@example.com>")[0]
    check(one(c, uid, "(BODY.PEEK[])")[1][0] == raw, "dot stuffing and 8 bit survive")
    c.logout()
    c = s.imap(ANA)
    ok(c.append(quoted("[Gmail]/Sent Mail"), r"(\Seen)", None, raw))
    check(len(count(s, ANA, "s1")) == 1, "APPEND of what Gmail already saved adds no copy")
    c.logout()

    m = s.smtp(ANA)
    m.sendmail(ANA, [ANA], mail_bytes(ANA, ANA, "self"))
    self_ = count(s, ANA, "self")
    check(len(self_) == 1 and {"INBOX", "[Gmail]/Sent Mail"} <= set(self_[0]["folders"]), self_)
    try:
        m.sendmail(ANA, ["reject@example.com"], raw)
        check(False, "rejected recipient accepted")
    except smtplib.SMTPRecipientsRefused as e:
        check(e.recipients["reject@example.com"][0] == 550, e)
    check(m.mail(ANA, ["SIZE=99999999"])[0] == 552, "size limit")
    m.quit()

    m = s.smtp(PLAIN)
    m.sendmail(PLAIN, [ANA], mail_bytes(PLAIN, ANA, "p1"))
    m.quit()
    check(not count(s, PLAIN, "p1") and count(s, ANA, "p1"), "an ordinary server keeps no sent copy")


def test_idle(s):
    idler = s.raw(ANA, "INBOX")
    idler.idle()
    new = s.control(f'deliver {ANA} subject="Llega ahora ñ" category=social html=1 attach=1')
    check(b"EXISTS" in idler.until(b"EXISTS\r\n"), "pushed EXISTS")
    other = s.imap(ANA, "INBOX")
    ok(other.uid("STORE", str(new["uid"]), "+FLAGS", r"(\Seen)"))
    pushed = idler.until(b"FETCH")
    pushed += idler.until(b"\r\n")
    check(b"UID %d" % new["uid"] in pushed and b"\\Seen" in pushed, pushed)
    ok(other.uid("STORE", str(new["uid"]), "-X-GM-LABELS", r"(\Inbox)"))
    check(b"EXPUNGE" in idler.until(b"EXPUNGE\r\n"), "pushed EXPUNGE")
    idler.done()
    other.logout()
    idler.ok("NOOP")
    idler.idle()
    check(s.control(f"close-idle {ANA}") == "OK 1", "close-idle")
    try:
        idler.until(b"never")
        check(False, "idle not closed")
    except (EOFError, OSError):
        pass
    idler.close()


def test_compress_and_stats(s):
    s.control("stats-reset")
    plain = s.raw(WORK, "INBOX")
    body = plain.ok("UID FETCH 1:* (BODY.PEEK[HEADER])")
    first = s.control(f"stats {WORK}")
    check(first["imap_connections"] == 1 and first["commands"]["UID FETCH"] == 1
          and first["commands"]["SELECT"] == 1, first)
    check(first["bytes_out"] > len(body) and first["bytes_in"] > 50, first)
    plain.ok("LOGOUT")
    plain.close()
    s.control("stats-reset")
    c = s.raw(WORK)
    c.ok("COMPRESS DEFLATE")
    c.inflate, c.deflate = zlib.decompressobj(-15), zlib.compressobj(6, zlib.DEFLATED, -15)
    c.ok("SELECT INBOX")
    check(c.ok("UID FETCH 1:* (BODY.PEEK[HEADER])").count(b"FETCH (") == body.count(b"FETCH ("), "compressed")
    check(s.control(f"stats {WORK}")["bytes_out"] < first["bytes_out"] / 2, "bytes are counted as sent")
    c.ok("LOGOUT")
    c.close()


def dies(action):
    try:
        action()
    except (imaplib.IMAP4.abort, smtplib.SMTPServerDisconnected, OSError, EOFError):
        return True
    return False


def test_faults(s):
    c = s.imap(ANA, "INBOX")
    big = by_subject(c, "big")
    s.control(f"cut-literal {ANA}")
    check(dies(lambda: c.uid("FETCH", str(big), "(BODY.PEEK[])")), "cut in the literal")
    c = s.imap(ANA, "INBOX")
    ok(c.uid("FETCH", str(big), "(BODY.PEEK[])"))
    c.logout()

    for moment, stored in (("before", 0), ("after", 1)):
        s.control(f"cut-data {moment} {ANA}")
        m = s.smtp(ANA)
        check(dies(lambda: m.sendmail(ANA, [WORK], mail_bytes(ANA, WORK, "cut" + moment))), moment)
        check(len(count(s, ANA, "cut" + moment)) == stored == len(count(s, WORK, "cut" + moment)), moment)
        m.close()

    s.control(f"password {ANA} refuse")
    check(dies_auth(lambda: s.imap(ANA)) and dies_auth(lambda: s.smtp(ANA)), "refused")
    s.imap(WORK).logout()
    s.control(f"password {ANA} accept")
    s.imap(ANA).logout()

    c = s.imap(ANA)
    old = ok(c.status("INBOX", "(UIDVALIDITY)"))[0]
    ok(c.select("INBOX"))
    uids = search(c, "ALL")
    s.control(f"uidvalidity {ANA} INBOX")
    check(dies(c.noop), "selected session is closed")
    c = s.imap(ANA)
    check(ok(c.status("INBOX", "(UIDVALIDITY)"))[0] != old, "uidvalidity")
    ok(c.select("INBOX"))
    check(search(c, "ALL")[0] > uids[-1], "new uids")
    s.control(f"delay 300 {ANA}")
    start = time.monotonic()
    ok(c.noop())
    check(time.monotonic() - start >= 0.3, "delay")
    s.control(f"delay 0 {ANA}")
    c.logout()
    check(s.control("nonsense", ok=False).startswith("ERR"), "unknown control command")


def dies_auth(action):
    try:
        action()
    except (imaplib.IMAP4.error, smtplib.SMTPAuthenticationError):
        return True
    return False


def ordinary(c):
    """An account without any extension behaves like a plain server."""
    caps = ok(c.capability())[0].decode().split()
    check(not set(caps) & {"IDLE", "CONDSTORE", "UIDPLUS", "MOVE", "SPECIAL-USE", "COMPRESS=DEFLATE",
                           "X-GM-EXT-1"}, caps)
    listing = b"\n".join(ok(c.list()))
    check(b"[Gmail]" not in listing and b"\\Sent" not in listing and b'"Archive"' in listing, listing)
    ok(c.select("INBOX"))
    check(not c.response("HIGHESTMODSEQ")[1][0], "no modseq")
    uid = search(c, "ALL")[-1]
    for attempt in (("FETCH", str(uid), "(X-GM-LABELS)"), ("SEARCH", "X-GM-RAW", "x"), ("MOVE", str(uid), "Archive"),
                    ("FETCH", str(uid), "(MODSEQ)")):
        try:
            check(c.uid(*attempt)[0] == "BAD", attempt)
        except imaplib.IMAP4.error:
            check(True, attempt)
    ok(c.uid("COPY", str(uid), "Archive"))
    ok(c.uid("STORE", str(uid), "+FLAGS", r"(\Deleted)"))
    ok(c.expunge())
    check(uid not in search(c, "ALL"), "expunge")


def test_capabilities(s, certs):
    c = s.imap(PLAIN, "INBOX")
    check("X-GM-EXT-1" not in ok(c.capability())[0].decode(), "the fourth account is not Gmail")
    uid = search(c, "ALL")[-1]
    ok(c.uid("MOVE", str(uid), "Archive"))
    check(uid not in search(c, "ALL"), "move")
    c.logout()
    for cap in ("IDLE", "CONDSTORE", "UIDPLUS", "MOVE", "SPECIAL-USE", "COMPRESS=DEFLATE", "X-GM-EXT-1"):
        s.control(f"caps {STUDIO} off {cap}")
    c = s.imap(STUDIO)
    ordinary(c)
    c.logout()
    for cap in ("IDLE", "X-GM-EXT-1"):
        s.control(f"caps {STUDIO} on {cap}")
    c = s.imap(STUDIO, "[Gmail]/All Mail")
    caps = ok(c.capability())[0].decode()
    check("X-GM-EXT-1" in caps and "IDLE" in caps and "MOVE" not in caps, caps)
    c.logout()
    off = [a for cap in ("IDLE", "CONDSTORE", "UIDPLUS", "MOVE", "SPECIAL-USE", "COMPRESS=DEFLATE", "X-GM-EXT-1")
           for a in ("--without", cap)]
    second = Server(certs, *off)
    try:
        c = second.imap()
        check("X-GM-EXT-1" not in c.capabilities and "IDLE" not in c.capabilities, c.capabilities)
        c.login(ANA, PASSWORDS[ANA])
        ordinary(c)
        c.logout()
    finally:
        second.stop()


def main():
    started = time.monotonic()
    failed = 0
    with tempfile.TemporaryDirectory() as certs:
        subprocess.run([sys.executable, "-B", os.path.join(HERE, "server.py"), "cert", "--certs", certs,
                        "localhost", "127.0.0.1", "10.0.2.2"], check=True, capture_output=True)
        s = Server(certs)
        try:
            PASSWORDS.update((a["address"], a["password"]) for a in [
                {"address": e["address"], "password": e["password"]}
                for e in json.load(open(os.path.join(HERE, "accounts.json"), encoding="utf-8"))["accounts"]])
            tests = [test_login, test_list_status_select, test_fetch, test_search, test_store_and_folders,
                     test_smtp, test_idle, test_compress_and_stats, test_faults,
                     lambda server: test_capabilities(server, certs)]
            for test in tests:
                name = "test_capabilities" if test.__name__ == "<lambda>" else test.__name__
                t = time.monotonic()
                try:
                    s.control("reset")
                    test(s)
                    print(f"ok    {name} ({time.monotonic() - t:.1f} s)")
                except Exception:
                    failed += 1
                    print(f"FAIL  {name}")
                    traceback.print_exc()
        finally:
            s.stop()
    print(f"{checks} checks, {failed} failed tests, {time.monotonic() - started:.1f} s")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
