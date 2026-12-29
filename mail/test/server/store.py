"""Accounts, messages and folders.

A Gmail account keeps each message once, with labels; folders are views of the labels. An ordinary
account keeps each message in exactly one folder. Everything here runs under `Server.lock`.
"""
import re
import time

import mime

CAPABILITIES = ["IDLE", "CONDSTORE", "UIDPLUS", "MOVE", "SPECIAL-USE", "COMPRESS=DEFLATE", "X-GM-EXT-1"]
CATEGORIES = ("primary", "promotions", "social", "updates", "forums")

ALL, SENT, DRAFTS, TRASH, SPAM, STARRED, IMPORTANT = (
    "[Gmail]/All Mail", "[Gmail]/Sent Mail", "[Gmail]/Drafts", "[Gmail]/Trash", "[Gmail]/Spam",
    "[Gmail]/Starred", "[Gmail]/Important",
)
GMAIL_FOLDERS = {
    "INBOX": "", ALL: "\\All", DRAFTS: "\\Drafts", IMPORTANT: "\\Important", SENT: "\\Sent",
    SPAM: "\\Junk", STARRED: "\\Flagged", TRASH: "\\Trash",
}
PLAIN_FOLDERS = {
    "INBOX": "", "Archive": "\\Archive", "Drafts": "\\Drafts", "Junk": "\\Junk", "Sent": "\\Sent",
    "Trash": "\\Trash",
}
# The system label a Gmail folder stands for (the starred one is the \Flagged flag).
FOLDER_LABEL = {"INBOX": "\\Inbox", SENT: "\\Sent", DRAFTS: "\\Draft", IMPORTANT: "\\Important",
                TRASH: "\\Trash", SPAM: "\\Spam", STARRED: "\\Starred", ALL: None}


class Msg:
    def __init__(self, gmid, raw, date, flags=(), labels=(), category="primary"):
        self.gmid, self.raw, self.date = gmid, raw, date
        self.flags, self.labels = set(flags), set(labels)
        self.category = category
        self.thrid = gmid
        self.modseq = 1
        self._tree = self._search = None

    @property
    def tree(self):
        if self._tree is None:
            self._tree = mime.Part(self.raw)
        return self._tree

    @property
    def search_text(self):
        """(headers, body), case folded."""
        if self._search is None:
            tree = self.tree
            heads = "\n".join(
                f"{n}: {mime.decoded_header(tree.head, n)}"
                for n in ("from", "to", "cc", "bcc", "subject"))
            self._search = (heads.casefold(), mime.text_of(tree).casefold())
        return self._search


class Folder:
    def __init__(self, name, attr, uidvalidity):
        self.name, self.attr, self.uidvalidity = name, attr, uidvalidity
        self.uidnext = 1
        self.uids = {}  # gmid -> uid, in uid order
        self.deleted = set()  # gmids with \Deleted here
        self.modseq = 1

    def add(self, gmid):
        self.uids[gmid] = self.uidnext
        self.uidnext += 1


class Account:
    def __init__(self, server, entry, off=()):
        self.server = server
        self.address = entry["address"].lower()
        self.name = entry.get("name", "")
        self.password = entry["password"].replace(" ", "")
        self.off = {c.upper() for c in entry.get("off", [])} | {c.upper() for c in off}
        self.refuse = False
        self.msgs = {}
        self.folders = {}
        self.modseq = 1
        self.by_message_id = {}
        self.make_folders()

    def has(self, capability):
        return capability not in self.off

    @property
    def gmail(self):
        return self.has("X-GM-EXT-1")

    def make_folders(self):
        for name, attr in (GMAIL_FOLDERS if self.gmail else PLAIN_FOLDERS).items():
            self.folder(name, attr)

    def folder(self, name, attr=""):
        if name.upper() == "INBOX":
            name = "INBOX"
        if name not in self.folders:
            self.folders[name] = Folder(name, attr, self.server.next_uidvalidity())
        return self.folders[name]

    def find(self, name):
        return self.folders.get("INBOX" if name.upper() == "INBOX" else name)

    def special(self, attr):
        return next(f.name for f in self.folders.values() if f.attr == attr)

    def membership(self, msg):
        if not self.gmail:
            return set(msg.labels)
        if "\\Trash" in msg.labels:
            return {TRASH}
        if "\\Spam" in msg.labels:
            return {SPAM}
        out = {ALL}
        for folder, label in FOLDER_LABEL.items():
            if label in msg.labels:
                out.add(folder)
        if "\\Flagged" in msg.flags:
            out.add(STARRED)
        out.update(label for label in msg.labels if not label.startswith("\\"))
        return out

    def update(self, msg):
        """After flags or labels of a message change: folders, UIDs and MODSEQ follow."""
        self.modseq += 1
        msg.modseq = self.modseq
        target = self.membership(msg)
        for name in sorted(target):
            self.folder(name)
        for folder in self.folders.values():
            if msg.gmid in folder.uids:
                folder.modseq = self.modseq
                if folder.name not in target:
                    del folder.uids[msg.gmid]
                    folder.deleted.discard(msg.gmid)
            elif folder.name in target:
                folder.add(msg.gmid)
                folder.modseq = self.modseq

    def delete(self, msg):
        self.modseq += 1
        for folder in self.folders.values():
            if folder.uids.pop(msg.gmid, None) is not None:
                folder.modseq = self.modseq
                folder.deleted.discard(msg.gmid)
        self.msgs.pop(msg.gmid, None)

    def message_ids(self, msg, name):
        return re.findall(r"<[^<>\s]+>", mime.header(msg.tree.head, name) or "")

    def add(self, raw, date=None, flags=(), labels=(), category="primary", gmid=None):
        """A new message. Ordinary accounts take the folder's name as the only label."""
        msg = Msg(gmid or self.server.next_gmid(), raw, date or time.time(), flags, labels, category)
        # Threads: a referenced message that is already here, with the same subject.
        for ref in self.message_ids(msg, "references") + self.message_ids(msg, "in-reply-to"):
            other = self.msgs.get(self.by_message_id.get(ref))
            if other and subject_key(other) == subject_key(msg):
                msg.thrid = other.thrid
                break
        for mid in self.message_ids(msg, "message-id"):
            self.by_message_id[mid] = msg.gmid
        self.msgs[msg.gmid] = msg
        self.update(msg)
        return msg

    def same_bytes(self, raw):
        head = mime.split_head(raw)[0]
        for mid in re.findall(r"<[^<>\s]+>", mime.header(head, "message-id") or ""):
            msg = self.msgs.get(self.by_message_id.get(mid))
            if msg and msg.raw == raw:
                return msg
        return None

    # --- what COPY, MOVE, EXPUNGE, APPEND and X-GM-LABELS do ---

    def add_label(self, msg, folder):
        """Gmail: puts the message in a folder, that is, gives it that label."""
        if folder == STARRED:
            msg.flags.add("\\Flagged")
            return
        label = FOLDER_LABEL.get(folder, folder)
        if label in ("\\Trash", "\\Spam"):
            msg.labels = {label}
            return
        msg.labels -= {"\\Trash", "\\Spam"}
        if label:
            msg.labels.add(label)

    def remove_label(self, msg, folder):
        if folder == STARRED:
            msg.flags.discard("\\Flagged")
        else:
            msg.labels.discard(FOLDER_LABEL.get(folder, folder))

    def copy(self, msg, dest):
        """Returns the message now in dest (a new one on an ordinary server)."""
        if not self.gmail:
            new = self.add(msg.raw, msg.date, msg.flags, {dest}, msg.category)
            return new
        self.add_label(msg, dest)
        self.update(msg)
        return msg

    def move(self, msg, source, dest):
        if not self.gmail:
            msg.labels = {dest}
        else:
            self.add_label(msg, dest)
            if dest not in (TRASH, SPAM) and source != dest:
                self.remove_label(msg, source)
        self.update(msg)

    def expunge(self, msg, folder):
        if not self.gmail or folder in (TRASH, SPAM):
            self.delete(msg)
        elif folder != ALL:  # like Gmail: leaving a folder drops its label, All Mail keeps it
            self.remove_label(msg, folder)
            self.update(msg)
        else:
            self.folders[folder].deleted.discard(msg.gmid)

    def renumber(self, folder):
        """A new UIDVALIDITY with new UIDs."""
        folder.uidvalidity = self.server.next_uidvalidity()
        ids = list(folder.uids)
        folder.uids = {}
        folder.uidnext += 1000
        for gmid in ids:
            folder.add(gmid)
        self.modseq += 1
        folder.modseq = self.modseq


def subject_key(msg):
    subject = mime.decoded_header(msg.tree.head, "subject")
    return re.sub(r"^(\s*(re|fwd?|rv|res|enc)\s*:)+", "", subject, flags=re.I).strip().casefold()
