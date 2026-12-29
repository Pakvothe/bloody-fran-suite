# Fake mail server

A pretend Gmail for testing Bloody Mail: IMAP4rev1 and SMTP over implicit TLS, four accounts, 300 invented messages in
Spanish, English and Portuguese. Python 3 standard library and the `openssl` command; nothing leaves the machine.

```sh
python3 server.py cert localhost 127.0.0.1 10.0.2.2   # test CA and certificate, in ~/.cache/bloody-fake-mail
python3 server.py                                     # IMAP 9993, SMTP 9465, control 9911, on 127.0.0.1
python3 server.py control stats                       # from another terminal
python3 selftest.py                                   # its own server on free ports; exit 0 = all passed
```

Options of `server.py`: `--address`, `--imap-port`, `--smtp-port`, `--control-port`, `--certs DIR`, `--data FILE`,
`--without CAPABILITY` (repeatable). Without certificates, `serve` makes them for localhost, 127.0.0.1, 10.0.2.2 and
the address given. Run `cert` again for other names; the CA is kept. Keys never go in the repository.

For the emulator, the host is `10.0.2.2` and `ca.pem` has to be in its system store (the file name there is
`openssl x509 -subject_hash_old -noout -in ca.pem`, plus `.0`).

## Accounts

In `accounts.json`, with their made-up passwords (spaces are optional). The first has the hard cases (damaged,
hostile, odd charsets, 3 MB; their Message-ID is `<special-NAME@example.com>`, see `maildata.py`). The fourth,
`l.ferro@example.net`, is an ordinary IMAP server: no `X-GM-EXT-1`, one folder per message, no copy in Sent on SMTP.
`"off": [...]` in an account switches capabilities off: IDLE, CONDSTORE, UIDPLUS, MOVE, SPECIAL-USE,
COMPRESS=DEFLATE, X-GM-EXT-1.

SMTP delivers between these accounts and silently drops mail for anyone else. A recipient that starts with `reject`
gets 550, one that starts with `tempfail` gets 451.

## Control commands

One line each on 127.0.0.1:9911 (or `server.py control ...`); the answer is `OK [JSON]` or `ERR reason`. Faults
happen once per command sent. ACCOUNT is the address, `*` is any.

| Command | What it does |
|---|---|
| `deliver ACCOUNT [subject=] [sender=] [body=] [category=] [html=1] [attach=1] [inreplyto=<id>] [size=BYTES] [file=EML]` | a new mail arrives now |
| `cut-literal ACCOUNT` | the next FETCH with a body stops halfway through the literal and the connection drops |
| `cut-data before\|after ACCOUNT` | drop after DATA's final dot, without or after accepting the message |
| `password ACCOUNT refuse\|accept` | new logins fail; open sessions stay |
| `uidvalidity ACCOUNT [FOLDER]` | new UIDVALIDITY and UIDs; sessions with it selected are closed |
| `delay MS [ACCOUNT]` | wait before answering every command; `delay 0` stops |
| `close-idle [ACCOUNT]` | close the connections that are in IDLE |
| `stats [ACCOUNT]` / `stats-reset` | connections, open and idle ones, bytes in and out, commands by name |
| `find ACCOUNT TEXT-or-<message-id>` | the matching messages with flags, labels and folders |
| `caps ACCOUNT on\|off CAPABILITY` | switch at run time; its connections are closed; X-GM-EXT-1 reloads the mailbox |
| `accounts`, `reset`, `ping` | list them; start over from the data; alive |

Bytes are counted as they cross the connection (after DEFLATE, without TLS overhead), and only for connections that
logged in.

## Differences from Gmail

- App passwords are fixed strings; no OAuth, no rate or connection limits, no daily sending quota.
- No ENVELOPE, SORT, THREAD, QUOTA, LIST-EXTENDED, LIST-STATUS, XLIST, DELETE or RENAME; `LITERAL+` is offered.
- `\Deleted` waits for EXPUNGE (Gmail expunges at once by default). Expunge in All Mail does nothing.
- Search is a plain substring match, not word based. X-GM-RAW knows words, "phrases", `-`, `category:`, `from:`, `to:`,
  `cc:`, `subject:`, `is:`, `in:`, `label:` and `has:attachment`; no `OR`, dates or sizes.
- Threads come only from References/In-Reply-To with the same subject.
- Sent mail is stored exactly as submitted: From is not rewritten, no Received or Bcc is added.
- CONDSTORE has no VANISHED (Gmail has no QRESYNC either).
- Nothing is saved: a restart brings the original mailbox back.
