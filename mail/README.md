# Bloody Mail

**All your mail in one place, and nothing running that you did not ask for.** Several accounts, one inbox, Gmail or any
IMAP server.

[Download 0.1.7](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/mail-v0.1.7) · Android 10 or newer · 563 / 735 KB (64 / 32-bit) · [the whole suite](../README.md)

![The inbox of two accounts, a conversation and the light theme](../docs/mail.webp)

## What it does

- Several accounts together or one at a time, with a color for each. Gmail, Google Workspace and ordinary IMAP servers,
  signed in with an app password that is stored encrypted on the phone.
- Gmail's categories and labels, stars, archive, spam and trash. Swipe to archive, long press to select several,
  undo what was just done.
- Search in all mail, first on the phone and then on the server.
- Reply, reply all, forward, attachments in and out, drafts. A message that did not leave stays on top of the list with
  Try again, Edit and Discard; one that may have left says so before it can be sent twice.
- New mail per account: at once, every 15 or 30 minutes, or only when the app is open.
- Unread mail stands out, and in a conversation your own messages are on the right, in another color, also those sent
  from another address of a Gmail account.
- HTML mail with no scripts. Pictures from the web are shown, except in spam, and can be turned off in Settings; the
  one-pixel ones used to know whether you opened a message are dropped. Links show their real address when held.
- Opens `mailto:` links and takes what other apps share. It never sends by itself.
- Light, dark or the phone's theme. English, Spanish and Portuguese.

Not there: sender pictures (Gmail does not give them to other apps), snooze, scheduled sending, invitations, contact suggestions while writing, signatures, seeing which labels
a conversation already has.

## Setting up an account

Gmail and Google Workspace need [2-step verification](https://myaccount.google.com/security) and an
[app password](https://myaccount.google.com/apppasswords); the app takes you there. A Workspace administrator may have
turned app passwords off. Other providers: address and password, and the servers if they are not found.

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17,
1440 × 3120). Gmail was measured on the S24 Ultra the same day, right after, with the same steps.

| | Bloody Mail, Nokia 1 | Bloody Mail, S24 Ultra | Gmail, S24 Ultra |
|---|---|---|---|
| Opens in (cold start, median of 5) | 566 ms | 62 ms | 203 ms |
| Memory in use, after scrolling the inbox: its own + the screen's images | 25 + 5 MB | 28 + 94 MB | 279 + 102 MB |
| Memory 6 to 8 seconds after leaving | 28 MB | 30 MB | 266 MB |
| Late frames while scrolling | 5.8% | 0.08% | 0.26% |
| Installed app file | 0.7 MB | 0.6 MB | 130 MB |

The Nokia had two invented accounts with about 200 messages on a test server over USB; the S24 Ultra, its owner's real
accounts. Opening is the time to the first screen, with the mail already saved; asking Gmail for what is new then takes
about 1.5 seconds. Gmail does much more than this app, and keeps memory that Android can take back.

Battery has not been measured yet. With checks every 15 or 30 minutes nothing of the app stays running in between; "at
once" keeps one connection open per account.

Sending, replying and adding accounts were tried against the test server, and reading with real Gmail accounts. This is
an early version: keep your current mail app until you have tried it.

## Permissions

| Permission | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | talking to your mail servers, always encrypted |
| `POST_NOTIFICATIONS`, `VIBRATE` | telling of new mail |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `WAKE_LOCK` | only for accounts that ask for mail at once |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | asked once, for the same accounts, after saying why |
| `RECEIVE_BOOT_COMPLETED` | putting the checks back after a restart |

It talks only to the servers of your accounts and to where the pictures of a message are. No tracking, no server of ours.

## Code

- `core/` (Blood): reading IMAP answers, headers and message structure, decoding, writing messages, and cleaning the
  HTML of strangers. `core/samples.txt` has a line per operation.
- `java/` (plain Java): the connections and the saved mail (`Mail` is what the screens call), and the screens.

```
tools/test.sh mail
tools/build.sh mail
```
