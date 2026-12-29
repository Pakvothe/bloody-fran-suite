"""IMAP4rev1, the part a mail app uses, behaving like Gmail or like an ordinary server."""
import base64
import calendar
import re
import select
import socket
import time
import unicodedata
import zlib

import mime
import store

MAX_LITERAL = 40 * 1024 * 1024
MONTHS = "Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec".split()


class Drop(Exception):
    """The connection ends here."""


class Bad(Exception):
    pass


class No(Exception):
    pass


class Wire:
    """A TLS socket with a line buffer, optional DEFLATE and byte counters."""

    def __init__(self, sock):
        self.sock = sock
        self.buffer = bytearray()
        self.inflate = self.deflate = None
        self.stats = None
        self.pending_in = self.pending_out = 0  # bytes before the account is known

    def count(self, key, n):
        if self.stats is not None:
            self.stats[key] += n
        elif key == "bytes_in":
            self.pending_in += n
        else:
            self.pending_out += n

    def attribute(self, stats):
        self.stats = stats
        stats["bytes_in"] += self.pending_in
        stats["bytes_out"] += self.pending_out

    def fill(self):
        data = self.sock.recv(65536)
        if not data:
            raise Drop
        self.count("bytes_in", len(data))
        if self.inflate:
            data = self.inflate.decompress(data, MAX_LITERAL)
        self.buffer += data

    def readline(self, limit=1 << 20):
        start = 0
        while (i := self.buffer.find(b"\n", start)) < 0:
            start = len(self.buffer)
            if start > limit:
                raise Drop
            self.fill()
        line = bytes(self.buffer[:i])
        del self.buffer[: i + 1]
        return line[:-1] if line.endswith(b"\r") else line

    def read(self, n):
        while len(self.buffer) < n:
            self.fill()
        data = bytes(self.buffer[:n])
        del self.buffer[:n]
        return data

    def send(self, data):
        if self.deflate:
            data = self.deflate.compress(data) + self.deflate.flush(zlib.Z_SYNC_FLUSH)
        self.count("bytes_out", len(data))
        self.sock.sendall(data)

    def compress(self):
        self.inflate = zlib.decompressobj(-15)
        self.deflate = zlib.compressobj(6, zlib.DEFLATED, -15)

    def hang_up(self):
        try:
            self.sock.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass


# --- modified UTF-7 and tokens ---

def utf7_encode(name):
    out, run = [], []

    def flush():
        if run:
            b = base64.b64encode("".join(run).encode("utf-16-be")).decode().rstrip("=")
            out.append("&" + b.replace("/", ",") + "-")
            run.clear()

    for ch in name:
        if " " <= ch <= "~":
            flush()
            out.append("&-" if ch == "&" else ch)
        else:
            run.append(ch)
    flush()
    return "".join(out)


def utf7_decode(name):
    def one(m):
        if not m.group(1):
            return "&"
        b = m.group(1).replace(",", "/")
        try:
            return base64.b64decode(b + "=" * (-len(b) % 4)).decode("utf-16-be")
        except ValueError:
            return m.group(0)

    return re.sub(r"&([^-]*)-", one, name)


class Lit(bytes):
    """A string that came quoted or as a literal (as opposed to an atom)."""


def tokenize(chunks):
    """chunks: line, literal, line, literal, ..., line -> nested lists of str atoms and Lit."""
    stack = [[]]
    for index, chunk in enumerate(chunks):
        if index % 2:
            stack[-1].append(Lit(chunk))
            continue
        if index + 1 < len(chunks):
            chunk = re.sub(rb"\{\d+\+?\}$", b"", chunk)
        i, n = 0, len(chunk)
        while i < n:
            c = chunk[i : i + 1]
            if c == b" ":
                i += 1
            elif c == b"(":
                if len(stack) > 30:
                    raise Bad("too deep")
                stack.append([])
                i += 1
            elif c == b")":
                if len(stack) == 1:
                    raise Bad("unbalanced )")
                top = stack.pop()
                stack[-1].append(top)
                i += 1
            elif c == b'"':
                m = re.compile(rb'"((?:\\.|[^"\\])*)"').match(chunk, i)
                if not m:
                    raise Bad("unterminated string")
                stack[-1].append(Lit(re.sub(rb"\\(.)", rb"\1", m.group(1))))
                i = m.end()
            else:
                j, depth = i, 0
                while j < n:
                    d = chunk[j : j + 1]
                    if d == b"[":
                        depth += 1
                    elif d == b"]":
                        depth -= 1
                    elif depth <= 0 and d in (b" ", b"(", b")"):
                        break
                    j += 1
                stack[-1].append(chunk[i:j].decode("latin-1"))
                i = j
    if len(stack) != 1:
        raise Bad("unbalanced (")
    return stack[0]


def text(token):
    if isinstance(token, Lit):
        try:
            return token.decode("utf-8")
        except UnicodeError:
            return token.decode("latin-1")
    if isinstance(token, str):
        return token
    raise Bad("string expected")


def quote(value):
    """An IMAP nstring as bytes: NIL, quoted, or a literal when it cannot be quoted."""
    if value is None:
        return b"NIL"
    if isinstance(value, str):
        value = value.encode("latin-1", "replace")
    if len(value) > 1000 or any(c in (0, 10, 13) or c > 126 for c in value):
        return b"{%d}\r\n%s" % (len(value), value)
    return b'"' + value.replace(b"\\", b"\\\\").replace(b'"', b'\\"') + b'"'


def sequence_set(spec, largest):
    """[(low, high)] for "1,3:5,7:*"."""
    out = []
    for piece in spec.split(","):
        ends = piece.split(":")
        if len(ends) > 2 or not all(e == "*" or e.isdigit() for e in ends):
            raise Bad("bad set")
        values = [largest if e == "*" else int(e) for e in ends]
        out.append((min(values), max(values)))
    return out


def in_set(n, ranges):
    return any(a <= n <= b for a, b in ranges)


# --- BODYSTRUCTURE ---

def param_list(params):
    if not params:
        return b"NIL"
    return b"(" + b" ".join(quote(k) + b" " + quote(v) for k, v in params) + b")"


def disposition(part):
    value, params = mime.value_and_params(mime.header(part.head, "content-disposition"))
    if not value:
        return b"NIL"
    return b"(" + quote(value.upper()) + b" " + param_list(params) + b")"


def bodystructure(part):
    if part.parts:
        return b"(%s %s %s %s NIL NIL)" % (
            b"".join(bodystructure(p) for p in part.parts),
            quote(part.subtype.upper()), param_list(part.params), disposition(part))
    out = [
        quote(part.type.upper()), quote(part.subtype.upper()), param_list(part.params),
        quote(mime.header(part.head, "content-id")),
        quote(mime.header(part.head, "content-description")),
        quote(part.encoding().upper()), b"%d" % len(part.body),
    ]
    if part.message is not None:
        head = part.message.head
        envelope = [quote(mime.header(head, "date")), quote(mime.header(head, "subject"))]
        envelope += [b"NIL"] * 6
        envelope += [quote(mime.header(head, "in-reply-to")), quote(mime.header(head, "message-id"))]
        out += [b"(" + b" ".join(envelope) + b")", bodystructure(part.message)]
    if part.message is not None or part.type == "text":
        out.append(b"%d" % part.body.count(b"\n"))
    out += [b"NIL", disposition(part), b"NIL", b"NIL"]
    return b"(" + b" ".join(out) + b")"


# --- search ---

def fold(value):
    return "".join(c for c in unicodedata.normalize("NFD", value.casefold())
                   if not unicodedata.combining(c))


def parse_date(value):
    m = re.fullmatch(r"(\d{1,2})-([A-Za-z]{3})-(\d{4})", value)
    if not m or m.group(2).title() not in MONTHS:
        raise Bad("bad date")
    return calendar.timegm((int(m.group(3)), MONTHS.index(m.group(2).title()) + 1, int(m.group(1)), 0, 0, 0))


def gm_raw(account, query):
    """A predicate for the useful part of Gmail's search syntax."""
    tests = []
    for negate, op, quoted, word in re.findall(r'(-?)(?:(\w+):)?(?:"([^"]*)"|([^\s"]+))', query):
        op, value = op.lower(), fold(quoted or word)
        if op == "category":
            test = lambda m, v=value: m.category == v
        elif op in ("from", "to", "cc", "subject"):
            test = lambda m, o=op, v=value: any(
                line.startswith(o + ":") and v in line for line in fold(m.search_text[0]).split("\n"))
        elif op == "is":
            test = lambda m, v=value: {
                "unread": "\\Seen" not in m.flags, "read": "\\Seen" in m.flags,
                "starred": "\\Flagged" in m.flags, "important": "\\Important" in m.labels}.get(v, False)
        elif op == "in":
            test = lambda m, v=value: v == "anywhere" or "\\" + v.title() in m.labels
        elif op == "label":
            test = lambda m, v=value: any(fold(l).lstrip("\\") == v for l in m.labels)
        elif op == "has":
            test = lambda m: mime.has_attachment(m.tree)
        else:
            value = (op + ":" + value) if op else value
            test = lambda m, v=value: v in fold(m.search_text[0]) or v in fold(m.search_text[1])
        tests.append((lambda m, t=test: not t(m)) if negate else test)
    return lambda m: all(t(m) for t in tests)


class Session:
    def __init__(self, server, sock):
        self.server = server
        self.wire = Wire(sock)
        self.account = None
        self.folder = None
        self.read_only = False
        self.condstore = False
        self.view = []  # [uid, gmid] in sequence number order, as the client knows it
        self.known_modseq = 0
        self.told = {}  # gmid -> MODSEQ already reported by this session's own STORE
        self.idling = False
        self.wake_read, self.wake_write = socket.socketpair()
        self.wake_read.setblocking(False)
        self.wake_write.setblocking(False)

    def wake(self):
        try:
            self.wake_write.send(b"x")
        except OSError:
            pass

    def kill(self):
        self.wire.hang_up()
        self.wake()

    # --- connection ---

    def run(self):
        server = self.server
        with server.lock:
            server.sessions.add(self)
        try:
            self.wire.send(b"* OK Gimap ready for requests (fake)\r\n" if server.gmail_greeting
                           else b"* OK IMAP4rev1 ready (fake)\r\n")
            while True:
                self.one_command()
        except (Drop, OSError, zlib.error):
            pass
        finally:
            with server.lock:
                server.sessions.discard(self)
                if self.account:
                    stats = self.wire.stats  # not looked up: a reset may have replaced it
                    stats["imap_open"] -= 1
                    stats["idle_open"] -= self.idling
            self.wake_read.close()
            self.wake_write.close()

    def read_command(self):
        chunks, total = [], 0
        while True:
            line = self.wire.readline()
            chunks.append(line)
            m = re.search(rb"\{(\d+)(\+?)\}$", line)
            if not m:
                return chunks
            size = int(m.group(1))
            total += size
            if total > MAX_LITERAL:
                raise Drop
            if not m.group(2):
                self.wire.send(b"+ OK\r\n")
            chunks.append(self.wire.read(size))

    def one_command(self):
        chunks = self.read_command()
        first = chunks[0].split(b" ", 2)
        tag = first[0].decode("latin-1")
        out = []
        try:
            tokens = tokenize(chunks)
            if len(tokens) < 2:
                raise Bad("no command")
            name = text(tokens[1]).upper()
            args = tokens[2:]
            uid = name == "UID"
            if uid:
                if not args:
                    raise Bad("no command")
                name, args = text(args[0]).upper(), args[1:]
            label = ("UID " if uid else "") + name
            server = self.server
            with server.lock:
                server.stats(self.account.address if self.account else "-")["commands"][label] += 1
                delay = server.delay_of(self.account)
            if delay:
                time.sleep(delay)
            if name == "IDLE":
                return self.idle(tag)
            if name == "LOGOUT":
                self.wire.send(b"* BYE logout\r\n%s OK LOGOUT completed\r\n" % tag.encode())
                raise Drop
            if name == "COMPRESS":
                return self.compress(tag, args)
            if name == "AUTHENTICATE":
                args = self.sasl(args)
            method = getattr(self, "do_" + name.replace("-", "_"), None)
            if not method:
                raise Bad("unknown command " + name)
            if self.account is None and name not in ("CAPABILITY", "NOOP", "LOGIN", "AUTHENTICATE", "ID"):
                raise Bad("not logged in")
            with server.lock:
                code = method(out, args, uid) or ""
                # Sequence numbers must not move under plain FETCH, STORE and SEARCH.
                if self.folder and (uid or name not in ("FETCH", "STORE", "SEARCH")):
                    self.updates(out)
            reply = f"{tag} OK {code}{label} completed\r\n"
        except Bad as e:
            reply = f"{tag} BAD {e}\r\n"
        except No as e:
            reply = f"{tag} NO {e}\r\n"
        except (ValueError, IndexError, KeyError, TypeError, StopIteration) as e:
            reply = f"{tag} BAD cannot parse ({type(e).__name__})\r\n"
        self.reply(out, reply.encode("utf-8", "replace"))

    def reply(self, untagged, tagged):
        data = b"".join(untagged) + tagged
        literal = re.search(rb"(BODY\[[^\r\n]*|RFC822[.\w]*) \{(\d+)\}\r\n", data)
        if literal and self.server.take_fault("cut_literal", self.account):
            self.wire.send(data[: literal.end() + int(literal.group(2)) // 2])
            self.wire.hang_up()
            raise Drop
        self.wire.send(data)

    def sasl(self, args):
        if not args or text(args[0]).upper() != "PLAIN":
            raise No("[CANNOT] only PLAIN")
        if len(args) > 1:
            data = text(args[1])
        else:
            self.wire.send(b"+ \r\n")
            data = self.wire.readline().decode("latin-1")
        if data == "*":
            raise Bad("cancelled")
        try:
            _, user, password = base64.b64decode(data).split(b"\0")
        except ValueError:
            raise Bad("bad PLAIN data") from None
        return [Lit(user), Lit(password)]

    def capabilities(self):
        account = self.account
        off = account.off if account else self.server.off
        caps = ["IMAP4rev1"]
        if not account:
            caps += ["SASL-IR", "AUTH=PLAIN"]
        caps += [c for c in store.CAPABILITIES if c not in off]
        return " ".join(caps + ["UNSELECT", "ENABLE", "ID", "NAMESPACE", "LITERAL+"])

    def require(self, capability):
        if not self.account.has(capability):
            raise Bad(capability + " is not available")

    def compress(self, tag, args):
        if not self.account:
            raise Bad("not logged in")
        self.require("COMPRESS=DEFLATE")
        if [text(a).upper() for a in args] != ["DEFLATE"] or self.wire.inflate:
            raise Bad("cannot compress")
        self.wire.send(f"{tag} OK Success\r\n".encode())
        self.wire.compress()

    # --- any state ---

    def do_CAPABILITY(self, out, args, uid):
        out.append(f"* CAPABILITY {self.capabilities()}\r\n".encode())

    def do_NOOP(self, out, args, uid):
        pass

    do_CHECK = do_NOOP

    def do_ID(self, out, args, uid):
        out.append(b'* ID ("name" "fake-mail")\r\n')

    def do_LOGIN(self, out, args, uid):
        if self.account:
            raise Bad("already logged in")
        user, password = text(args[0]).lower(), text(args[1])
        account = self.server.login(user, password)
        if not account:
            raise No("[AUTHENTICATIONFAILED] Invalid credentials (Failure)")
        self.account = account
        stats = self.server.stats(account.address)
        stats["imap_connections"] += 1
        stats["imap_open"] += 1
        self.wire.attribute(stats)
        return f"[CAPABILITY {self.capabilities()}] "

    do_AUTHENTICATE = do_LOGIN

    def do_NAMESPACE(self, out, args, uid):
        out.append(b'* NAMESPACE (("" "/")) NIL NIL\r\n')

    def do_ENABLE(self, out, args, uid):
        if any(text(a).upper() == "CONDSTORE" for a in args) and self.account.has("CONDSTORE"):
            self.condstore = True
            out.append(b"* ENABLED CONDSTORE\r\n")

    # --- mailboxes ---

    def mailbox(self, token, code="[NONEXISTENT] "):
        folder = self.account.find(utf7_decode(text(token)))
        if not folder:
            raise No(code + "Unknown Mailbox")
        return folder

    def do_LIST(self, out, args, uid, verb="LIST"):
        if args and isinstance(args[0], list):
            args = args[1:]
        reference, pattern = utf7_decode(text(args[0])), utf7_decode(text(args[1]))
        if not pattern:
            out.append(f'* {verb} (\\Noselect) "/" ""\r\n'.encode())
            return
        rx = re.compile("".join(
            ".*" if c == "*" else "[^/]*" if c == "%" else re.escape(c) for c in reference + pattern))
        names = dict.fromkeys(self.account.folders)
        for name in list(names):
            pieces = name.split("/")
            for i in range(1, len(pieces)):
                names.setdefault("/".join(pieces[:i]))
        for name in names:
            if not rx.fullmatch(name):
                continue
            folder = self.account.folders.get(name)
            flags = ["\\HasChildren" if any(n.startswith(name + "/") for n in names) else "\\HasNoChildren"]
            if not folder:
                flags.append("\\Noselect")
            elif folder.attr and self.account.has("SPECIAL-USE"):
                flags.append(folder.attr)
            out.append(f'* {verb} ({" ".join(flags)}) "/" '.encode() + quote(utf7_encode(name)) + b"\r\n")

    def do_LSUB(self, out, args, uid):
        self.do_LIST(out, args, uid, "LSUB")

    def do_CREATE(self, out, args, uid):
        name = utf7_decode(text(args[0])).rstrip("/")
        if not name or name.startswith("\\") or self.account.find(name):
            raise No("[ALREADYEXISTS] Cannot create")
        self.account.folder(name)

    def do_STATUS(self, out, args, uid):
        folder = self.mailbox(args[0])
        values = {
            "MESSAGES": len(folder.uids), "RECENT": 0, "UIDNEXT": folder.uidnext,
            "UIDVALIDITY": folder.uidvalidity,
            "UNSEEN": sum("\\Seen" not in self.account.msgs[g].flags for g in folder.uids),
        }
        if self.account.has("CONDSTORE"):
            values["HIGHESTMODSEQ"] = folder.modseq
        wanted = [text(a).upper() for a in args[1]]
        body = " ".join(f"{k} {values[k]}" for k in wanted)
        out.append(b"* STATUS " + quote(utf7_encode(folder.name)) + f" ({body})\r\n".encode())

    def do_SELECT(self, out, args, uid, read_only=False):
        self.folder = None
        folder = self.mailbox(args[0])
        if len(args) > 1:
            self.require("CONDSTORE")
            self.condstore = True
        self.folder, self.read_only = folder, read_only
        self.view = [[u, g] for g, u in folder.uids.items()]
        self.known_modseq = self.account.modseq
        flags = "\\Answered \\Flagged \\Draft \\Deleted \\Seen $Forwarded"
        lines = [
            f"* FLAGS ({flags})",
            f"* OK [PERMANENTFLAGS ({'' if read_only else flags + ' ' + chr(92) + '*'})] Flags permitted.",
            f"* OK [UIDVALIDITY {folder.uidvalidity}] UIDs valid.",
            f"* {len(self.view)} EXISTS",
            "* 0 RECENT",
            f"* OK [UIDNEXT {folder.uidnext}] Predicted next UID.",
        ]
        if self.account.has("CONDSTORE"):
            lines.append(f"* OK [HIGHESTMODSEQ {folder.modseq}]")
        out.extend((line + "\r\n").encode() for line in lines)
        return "[READ-ONLY] " if read_only else "[READ-WRITE] "

    def do_EXAMINE(self, out, args, uid):
        return self.do_SELECT(out, args, uid, True)

    def selected(self, write=False):
        if not self.folder:
            raise Bad("no mailbox selected")
        if write and self.read_only:
            raise No("mailbox is read only")
        return self.folder

    def do_UNSELECT(self, out, args, uid):
        self.selected()
        self.folder = None

    def do_CLOSE(self, out, args, uid):
        folder = self.selected()
        if not self.read_only:
            for gmid in list(folder.deleted):
                self.account.expunge(self.account.msgs[gmid], folder.name)
        self.folder = None
        self.server.changed()

    def updates(self, out):
        """Untagged news about the selected mailbox since the client last heard of it."""
        folder, account = self.folder, self.account
        for i in range(len(self.view) - 1, -1, -1):
            u, gmid = self.view[i]
            if folder.uids.get(gmid) != u:
                out.append(b"* %d EXPUNGE\r\n" % (i + 1))
                del self.view[i]
        known = len(self.view)
        for i, (u, gmid) in enumerate(self.view):
            msg = account.msgs[gmid]
            if msg.modseq > self.known_modseq and self.told.get(gmid) != msg.modseq:
                items = [b"UID %d" % u, b"FLAGS " + self.flags(msg)]
                if self.condstore:
                    items.append(b"MODSEQ (%d)" % msg.modseq)
                out.append(b"* %d FETCH (%s)\r\n" % (i + 1, b" ".join(items)))
        have = {u for u, _ in self.view}
        self.view += [[u, g] for g, u in folder.uids.items() if u not in have]
        if len(self.view) > known:
            out.append(b"* %d EXISTS\r\n" % len(self.view))
        self.known_modseq = account.modseq
        self.told.clear()

    def idle(self, tag):
        if not self.account:
            raise Bad("not logged in")
        self.require("IDLE")
        out = [b"+ idling\r\n"]
        with self.server.lock:
            if self.folder:
                self.updates(out)
            self.idling = True
            self.wire.stats["idle_open"] += 1
        self.wire.send(b"".join(out))
        while True:
            if not self.wire.buffer and not self.wire.sock.pending():
                ready = select.select([self.wire.sock, self.wake_read], [], [], 29 * 60)[0]
                if not ready:
                    raise Drop
                if self.wake_read in ready:
                    self.wake_read.recv(4096)
                    out = []
                    with self.server.lock:
                        if self.folder:
                            self.updates(out)
                    if out:
                        self.wire.send(b"".join(out))
                if self.wire.sock not in ready:
                    continue
            line = self.wire.readline()
            break
        with self.server.lock:
            self.idling = False
            self.wire.stats["idle_open"] -= 1
        status = "OK IDLE terminated" if line.upper() == b"DONE" else "BAD expected DONE"
        self.wire.send(f"{tag} {status}\r\n".encode())

    # --- messages ---

    def pick(self, spec, uid):
        """[(sequence number, uid, message)] of the set."""
        largest = (self.view[-1][0] if self.view else 0) if uid else len(self.view)
        ranges = sequence_set(text(spec), largest)
        out = []
        for i, (u, gmid) in enumerate(self.view):
            msg = self.account.msgs.get(gmid)
            if msg and self.folder.uids.get(gmid) == u and in_set(u if uid else i + 1, ranges):
                out.append((i + 1, u, msg))
        return out

    def flags(self, msg):
        flags = sorted(msg.flags)
        if msg.gmid in self.folder.deleted:
            flags.append("\\Deleted")
        return ("(" + " ".join(flags) + ")").encode()

    def labels(self, msg):
        own = store.FOLDER_LABEL.get(self.folder.name, self.folder.name)
        labels = set(msg.labels)
        if "\\Flagged" in msg.flags:
            labels.add("\\Starred")
        labels.discard(own)  # Gmail does not name the label of the selected mailbox
        out = []
        for label in sorted(labels):
            if label.startswith("\\"):
                out.append(quote(label))
            else:
                encoded = utf7_encode(label)
                atom = re.fullmatch(r"[^\s(){%*\"\\\]]+", encoded)
                out.append(encoded.encode() if atom else quote(encoded))
        return b"(" + b" ".join(out) + b")"

    def do_FETCH(self, out, args, uid):
        self.selected()
        items = args[1] if isinstance(args[1], list) else [args[1]]
        items = [text(i) for i in items]
        macros = {"FAST": ["FLAGS", "INTERNALDATE", "RFC822.SIZE"]}
        if len(items) == 1:
            items = macros.get(items[0].upper(), items)
        since = None
        if len(args) > 2:
            modifier = [text(a).upper() for a in args[2]]
            if modifier[0] != "CHANGEDSINCE":
                raise Bad("unknown modifier")
            self.require("CONDSTORE")
            since = int(modifier[1])
            self.condstore = True
            items.append("MODSEQ")
        if uid and "UID" not in (i.upper() for i in items):
            items.insert(0, "UID")
        for seq, u, msg in self.pick(args[0], uid):
            if since is not None and msg.modseq <= since:
                continue
            # A non-peek body read sets \Seen before FLAGS are written.
            if not self.read_only and "\\Seen" not in msg.flags and any(
                    i.upper().startswith("BODY[") or i.upper() in ("RFC822", "RFC822.TEXT") for i in items):
                msg.flags.add("\\Seen")
                self.account.update(msg)
                self.server.changed()
                if "FLAGS" not in (i.upper() for i in items):
                    items = items + ["FLAGS"]
            values = [self.item(i, u, msg) for i in items]
            out.append(b"* %d FETCH (%s)\r\n" % (seq, b" ".join(values)))

    def item(self, item, u, msg):
        upper = item.upper()
        if upper == "UID":
            return b"UID %d" % u
        if upper == "FLAGS":
            return b"FLAGS " + self.flags(msg)
        if upper == "INTERNALDATE":
            t = time.gmtime(msg.date)
            return ('INTERNALDATE "%2d-%s-%d %02d:%02d:%02d +0000"' % (
                t.tm_mday, MONTHS[t.tm_mon - 1], t.tm_year, t.tm_hour, t.tm_min, t.tm_sec)).encode()
        if upper == "RFC822.SIZE":
            return b"RFC822.SIZE %d" % len(msg.raw)
        if upper == "BODYSTRUCTURE":
            return b"BODYSTRUCTURE " + bodystructure(msg.tree)
        if upper == "MODSEQ":
            self.require("CONDSTORE")
            return b"MODSEQ (%d)" % msg.modseq
        if upper.startswith("X-GM-"):
            self.require("X-GM-EXT-1")
            if upper == "X-GM-THRID":
                return b"X-GM-THRID %d" % msg.thrid
            if upper == "X-GM-MSGID":
                return b"X-GM-MSGID %d" % msg.gmid
            if upper == "X-GM-LABELS":
                return b"X-GM-LABELS " + self.labels(msg)
        whole = {"RFC822": "", "RFC822.HEADER": "HEADER", "RFC822.TEXT": "TEXT"}
        if upper in whole:
            data = msg.tree.section(whole[upper])
            return b"%s {%d}\r\n%s" % (upper.encode(), len(data), data)
        m = re.fullmatch(r"BODY(?:\.PEEK)?\[(.*)\](?:<(\d+)\.(\d+)>)?", item, re.I | re.S)
        if not m:
            raise Bad("unsupported fetch item " + item)
        section, start, length = m.groups()
        if not re.fullmatch(r"(\d+(\.\d+)*)?(\.?(HEADER(\.FIELDS(\.NOT)? \(.*\))?|TEXT|MIME))?", section, re.I | re.S):
            raise Bad("bad section " + section)
        data = msg.tree.section(section)
        name = ("BODY[" + section.upper() + "]").encode("latin-1")
        if start is not None:
            name += b"<%d>" % int(start)
            data = None if data is None else data[int(start) : int(start) + int(length)]
        if data is None:
            return name + b" NIL"
        return b"%s {%d}\r\n%s" % (name, len(data), data)

    def do_SEARCH(self, out, args, uid):
        self.selected()
        args = list(args)
        if args and isinstance(args[0], str) and args[0].upper() == "CHARSET":
            if text(args[1]).upper() not in ("UTF-8", "US-ASCII"):
                raise No("[BADCHARSET (UTF-8)] unsupported")
            args = args[2:]
        self.uses_modseq = False
        tests = []
        while args:
            tests.append(self.criterion(args))
        found = []
        highest = 0
        for seq, (u, gmid) in enumerate(self.view, 1):
            msg = self.account.msgs.get(gmid)
            if msg and all(t(seq, u, msg) for t in tests):
                found.append(u if uid else seq)
                highest = max(highest, msg.modseq)
        line = "* SEARCH" + "".join(f" {n}" for n in found)
        if self.uses_modseq and found:
            line += f" (MODSEQ {highest})"
        out.append((line + "\r\n").encode())

    def criterion(self, args, depth=0):
        """Consumes one search key and returns its test(seq, uid, msg)."""
        if depth > 30:
            raise Bad("too deep")
        token = args.pop(0)
        if isinstance(token, list):
            inner, tests = list(token), []
            while inner:
                tests.append(self.criterion(inner, depth + 1))
            return lambda s, u, m: all(t(s, u, m) for t in tests)
        key = text(token).upper()

        def value():
            return text(args.pop(0))

        flags = {"SEEN": "\\Seen", "ANSWERED": "\\Answered", "FLAGGED": "\\Flagged", "DRAFT": "\\Draft"}
        if key == "ALL":
            return lambda s, u, m: True
        if key in flags:
            return lambda s, u, m: flags[key] in m.flags
        if key.startswith("UN") and key[2:] in flags:
            return lambda s, u, m: flags[key[2:]] not in m.flags
        if key in ("DELETED", "UNDELETED"):
            return lambda s, u, m: (m.gmid in self.folder.deleted) == (key == "DELETED")
        if key == "UID":
            ranges = sequence_set(value(), self.view[-1][0] if self.view else 0)
            return lambda s, u, m: in_set(u, ranges)
        if key[0].isdigit() or key[0] == "*":
            ranges = sequence_set(key, len(self.view))
            return lambda s, u, m: in_set(s, ranges)
        if key in ("SINCE", "BEFORE", "ON", "SENTSINCE", "SENTBEFORE", "SENTON"):
            day = parse_date(value())
            if key.endswith("SINCE"):
                return lambda s, u, m: m.date >= day
            if key.endswith("BEFORE"):
                return lambda s, u, m: m.date < day
            return lambda s, u, m: day <= m.date < day + 86400
        if key in ("LARGER", "SMALLER"):
            size = int(value())
            return lambda s, u, m: len(m.raw) > size if key == "LARGER" else len(m.raw) < size
        if key == "TEXT":
            v = value().casefold()
            return lambda s, u, m: v in m.search_text[0] or v in m.search_text[1]
        if key == "BODY":
            v = value().casefold()
            return lambda s, u, m: v in m.search_text[1]
        if key in ("FROM", "TO", "CC", "BCC", "SUBJECT"):
            name, v = key.lower(), value().casefold()
            return lambda s, u, m: v in mime.decoded_header(m.tree.head, name).casefold()
        if key == "HEADER":
            name, v = value().lower(), value().casefold()
            return lambda s, u, m: mime.header(m.tree.head, name) is not None and \
                v in mime.decoded_header(m.tree.head, name).casefold()
        if key == "NOT":
            test = self.criterion(args, depth + 1)
            return lambda s, u, m: not test(s, u, m)
        if key == "OR":
            a, b = self.criterion(args, depth + 1), self.criterion(args, depth + 1)
            return lambda s, u, m: a(s, u, m) or b(s, u, m)
        if key == "MODSEQ":
            self.require("CONDSTORE")
            self.uses_modseq = True
            since = int(value())
            return lambda s, u, m: m.modseq >= since
        if key.startswith("X-GM-"):
            self.require("X-GM-EXT-1")
            if key == "X-GM-RAW":
                test = gm_raw(self.account, value())
                return lambda s, u, m: test(m)
            if key == "X-GM-THRID":
                n = int(value())
                return lambda s, u, m: m.thrid == n
            if key == "X-GM-MSGID":
                n = int(value())
                return lambda s, u, m: m.gmid == n
            if key == "X-GM-LABELS":
                v = utf7_decode(value())
                return lambda s, u, m: v in m.labels
        raise Bad("unknown search key " + key)

    def do_STORE(self, out, args, uid):
        folder = self.selected(write=True)
        args = list(args)
        unchanged = None
        if isinstance(args[1], list):
            if text(args[1][0]).upper() != "UNCHANGEDSINCE":
                raise Bad("unknown modifier")
            self.require("CONDSTORE")
            unchanged = int(text(args[1][1]))
            self.condstore = True
            del args[1]
        m = re.fullmatch(r"([+-]?)(FLAGS|X-GM-LABELS)(\.SILENT)?", text(args[1]).upper())
        if not m:
            raise Bad("cannot store that")
        sign, what, silent = m.groups()
        values = args[2] if len(args) == 3 and isinstance(args[2], list) else args[2:]
        values = [text(v) for v in values]
        account = self.account
        modified = []
        for seq, u, msg in self.pick(args[0], uid):
            if unchanged is not None and msg.modseq > unchanged:
                modified.append(u if uid else seq)
                continue
            before = (set(msg.flags), set(msg.labels), msg.gmid in folder.deleted)
            if what == "FLAGS":
                canon = {f.lower(): f for f in
                         ("\\Seen", "\\Answered", "\\Flagged", "\\Draft", "\\Deleted")}
                new = {canon.get(v.lower(), v) for v in values}
                current = msg.flags | ({"\\Deleted"} if msg.gmid in folder.deleted else set())
                new = current | new if sign == "+" else current - new if sign == "-" else new
                (folder.deleted.add if "\\Deleted" in new else folder.deleted.discard)(msg.gmid)
                msg.flags = new - {"\\Deleted"}
            else:
                self.require("X-GM-EXT-1")
                self.store_labels(msg, sign, [utf7_decode(v) for v in values])
            if before != (msg.flags, msg.labels, msg.gmid in folder.deleted):
                account.update(msg)
                self.server.changed()
            self.told[msg.gmid] = msg.modseq
            # With CONDSTORE even a silent STORE reports the new MODSEQ (RFC 7162).
            if (not silent or self.condstore) and folder.uids.get(msg.gmid) == u:
                items = [b"UID %d" % u] if uid else []
                items.append(b"FLAGS " + self.flags(msg) if what == "FLAGS"
                             else b"X-GM-LABELS " + self.labels(msg))
                if self.condstore:
                    items.append(b"MODSEQ (%d)" % msg.modseq)
                out.append(b"* %d FETCH (%s)\r\n" % (seq, b" ".join(items)))
        if modified:
            return "[MODIFIED %s] " % ",".join(map(str, modified))

    def store_labels(self, msg, sign, values):
        canon = {l.lower(): l for l in
                 ("\\Inbox", "\\Sent", "\\Draft", "\\Important", "\\Trash", "\\Spam", "\\Starred")}
        values = [canon.get(v.lower(), v) for v in values]
        if not sign:
            own = store.FOLDER_LABEL.get(self.folder.name, self.folder.name)
            keep = {own} & msg.labels
            msg.labels = keep
            msg.flags.discard("\\Flagged")
            sign = "+"
        for value in values:
            if value == "\\Starred":
                (msg.flags.add if sign == "+" else msg.flags.discard)("\\Flagged")
            elif sign == "-":
                msg.labels.discard(value)
            elif value in ("\\Trash", "\\Spam"):
                msg.labels = {value}
            else:
                msg.labels -= {"\\Trash", "\\Spam"}
                msg.labels.add(value)
                if not value.startswith("\\"):
                    self.account.folder(value)

    def copy_or_move(self, out, args, uid, move):
        folder = self.selected(write=move)
        dest = self.mailbox(args[1], "[TRYCREATE] ")
        source, target = [], []
        for _, u, msg in self.pick(args[0], uid):
            if move:
                self.account.move(msg, folder.name, dest.name)
                new = msg
            else:
                new = self.account.copy(msg, dest.name)
            if new.gmid in dest.uids:
                source.append(str(u))
                target.append(str(dest.uids[new.gmid]))
        self.server.changed()
        if source and self.account.has("UIDPLUS"):
            code = f"[COPYUID {dest.uidvalidity} {','.join(source)} {','.join(target)}] "
            if not move:
                return code
            out.append(f"* OK {code}\r\n".encode())

    def do_COPY(self, out, args, uid):
        return self.copy_or_move(out, args, uid, False)

    def do_MOVE(self, out, args, uid):
        self.require("MOVE")
        return self.copy_or_move(out, args, uid, True)

    def do_EXPUNGE(self, out, args, uid):
        folder = self.selected(write=True)
        ranges = None
        if uid:
            self.require("UIDPLUS")
            ranges = sequence_set(text(args[0]), self.view[-1][0] if self.view else 0)
        for gmid in list(folder.deleted):
            if ranges is None or in_set(folder.uids[gmid], ranges):
                self.account.expunge(self.account.msgs[gmid], folder.name)
        self.server.changed()
        if not uid:
            self.updates(out)

    def do_APPEND(self, out, args, uid):
        dest = self.mailbox(args[0], "[TRYCREATE] ")
        flags, date = [], None
        for token in args[1:-1]:
            if isinstance(token, list):
                flags = [text(f) for f in token]
            else:
                m = re.fullmatch(r"\s?(\d+)-(\w+)-(\d+) (\d+):(\d+):(\d+) ([+-])(\d\d)(\d\d)", text(token))
                if not m or m[2].title() not in MONTHS:
                    raise Bad("bad date-time")
                offset = (int(m[8]) * 3600 + int(m[9]) * 60) * (1 if m[7] == "+" else -1)
                date = calendar.timegm((int(m[3]), MONTHS.index(m[2].title()) + 1, int(m[1]),
                                        int(m[4]), int(m[5]), int(m[6]))) - offset
        if not isinstance(args[-1], Lit):
            raise Bad("literal expected")
        raw = bytes(args[-1])
        account = self.account
        flags = set(flags) - {"\\Recent", "\\Deleted"}
        if account.gmail:
            msg = account.same_bytes(raw)  # Gmail does not keep two copies of the same mail
            if msg:
                msg.flags |= flags
                account.add_label(msg, dest.name)
                account.update(msg)
            else:
                msg = account.add(raw, date, flags)
                account.add_label(msg, dest.name)
                account.update(msg)
        else:
            msg = account.add(raw, date, flags, {dest.name})
        self.server.changed()
        if account.has("UIDPLUS"):
            return f"[APPENDUID {dest.uidvalidity} {dest.uids[msg.gmid]}] "
