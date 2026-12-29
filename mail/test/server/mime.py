"""Just enough MIME, on raw bytes, to answer BODYSTRUCTURE, sections and searches.

The standard email package re-serializes parts, and a client is tested against the exact bytes,
so parts are cut out of the message here and never rewritten.
"""
import base64
import email.header
import quopri
import re

MAX_DEPTH = 20


def split_head(raw):
    """(header block with its blank line, body)."""
    if raw.startswith(b"\r\n"):
        return raw[:2], raw[2:]
    i = raw.find(b"\r\n\r\n")
    if i < 0:
        return raw, b""
    return raw[: i + 4], raw[i + 4 :]


def fields(head):
    """[(lower case name, raw field with its CRLFs)]."""
    out = []
    for line in head.splitlines(keepends=True):
        if line in (b"\r\n", b"\n"):
            break
        if line[:1] in (b" ", b"\t") and out:
            out[-1][1] += line
        else:
            name = line.split(b":", 1)[0].strip().lower().decode("latin-1")
            out.append([name, line])
    return out


def header(head, name):
    """Unfolded value of the first field with that name, as latin-1 text (bytes survive), or None."""
    for n, line in fields(head):
        if n == name and b":" in line:
            value = line.split(b":", 1)[1]
            return value.replace(b"\r", b"").replace(b"\n", b"").strip().decode("latin-1")
    return None


_PARAM = re.compile(r';\s*([^\s=;]+)\s*=\s*("(?:\\.|[^"\\])*"?|[^;]*)')


def value_and_params(text):
    if not text:
        return "", []
    value = text.split(";", 1)[0].strip()
    params = []
    for key, v in _PARAM.findall(text):
        v = v.strip()
        if v.startswith('"'):
            v = re.sub(r"\\(.)", r"\1", v[1:-1] if v.endswith('"') and len(v) > 1 else v[1:])
        params.append((key.upper(), v))
    return value, params


class Part:
    def __init__(self, raw, default_type="text/plain", depth=0):
        self.raw = raw
        self.head, self.body = split_head(raw)
        value, self.params = value_and_params(header(self.head, "content-type"))
        value = value.lower()
        if not re.fullmatch(r"[^/\s]+/[^/\s]+", value):
            value = default_type
        self.type, self.subtype = value.split("/", 1)
        self.parts = []
        self.message = None  # the message inside a message/rfc822
        if depth >= MAX_DEPTH:
            if self.type in ("multipart", "message"):
                self.type, self.subtype = "application", "octet-stream"
            return
        if self.type == "multipart":
            self.parts = [
                Part(chunk, "message/rfc822" if self.subtype == "digest" else "text/plain", depth + 1)
                for chunk in self._chunks()
            ]
            if not self.parts:  # damaged: no boundary to be found
                self.type, self.subtype = "text", "plain"
        elif value == "message/rfc822":
            self.message = Part(self.body, depth=depth + 1)

    def _chunks(self):
        boundary = dict(self.params).get("BOUNDARY")
        if not boundary:
            return []
        mark = re.compile(
            rb"(?:\A|\r\n)--" + re.escape(boundary.encode("latin-1")) + rb"(--)?[ \t]*(?=\r\n|\Z)"
        )
        chunks, start = [], None
        for m in mark.finditer(self.body):
            if start is not None:
                chunks.append(self.body[start : m.start()])
            if m.group(1):
                return chunks
            start = m.end() + 2
        if start is not None:  # no closing boundary: the rest is the last part
            chunks.append(self.body[start:])
        return chunks

    def encoding(self):
        return (header(self.head, "content-transfer-encoding") or "7bit").strip()

    def section(self, spec):
        """Bytes of BODY[spec] without a partial, or None."""
        numbers = []
        words = spec.split(".", 1)
        while words and words[0].isdigit():
            numbers.append(int(words[0]))
            words = words[1].split(".", 1) if len(words) > 1 else []
        text = ".".join(words)
        node, message = self, self
        for i, n in enumerate(numbers):
            if node.message is not None and i > 0:
                node = node.message
            if node.parts:
                if not 1 <= n <= len(node.parts):
                    return None
                node = node.parts[n - 1]
            elif n != 1:
                return None
        upper = text.upper()
        if not numbers:
            message = self
        elif upper == "MIME":
            return node.head
        elif not upper:
            return node.body
        elif node.message is not None:
            message = node.message
        else:
            return None
        if not upper:
            return message.raw
        if upper == "HEADER":
            return message.head
        if upper == "TEXT":
            return message.body
        m = re.fullmatch(r"HEADER\.FIELDS(\.NOT)?\s*\((.*)\)", upper)
        if not m:
            return None
        wanted = {w.strip('"').lower() for w in m.group(2).split()}
        keep = [line for name, line in fields(message.head) if (name in wanted) != bool(m.group(1))]
        return b"".join(keep) + b"\r\n"


def decoded_header(head, name):
    value = header(head, name)
    if value is None:
        return ""
    try:
        value = value.encode("latin-1").decode("utf-8")
    except UnicodeError:
        pass
    try:
        out = []
        for chunk, charset in email.header.decode_header(value):
            if isinstance(chunk, bytes):
                chunk = chunk.decode(charset or "latin-1", "replace")
            out.append(chunk)
        return "".join(out)
    except Exception:  # damaged words or unknown charsets are searched as written
        return value


def decoded_body(part):
    data = part.body
    encoding = part.encoding().lower()
    try:
        if encoding == "base64":
            data = base64.b64decode(data + b"==", validate=False)
        elif encoding == "quoted-printable":
            data = quopri.decodestring(data)
    except ValueError:
        pass
    try:
        return data.decode(dict(part.params).get("CHARSET") or "utf-8", "replace")
    except LookupError:
        return data.decode("latin-1")


def text_of(part):
    """All the readable text, for searching."""
    if part.parts:
        return "\n".join(text_of(p) for p in part.parts)
    if part.message is not None:
        return text_of(part.message)
    if part.type != "text":
        return dict(part.params).get("NAME", "")
    text = decoded_body(part)
    if part.subtype == "html":
        text = re.sub(r"<[^>]*>", " ", text)
    return text


def has_attachment(part):
    if part.parts:
        return any(has_attachment(p) for p in part.parts)
    value, _ = value_and_params(header(part.head, "content-disposition"))
    return value.lower() == "attachment" or part.message is not None
