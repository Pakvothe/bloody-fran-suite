# Bloody Messages

**Your SMS, clean and quick.** Copy a code with one tap, answer from the notification, and see at once when something was not sent.

[Download 0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/messages-v0.1.0) · Android 10 or newer · 466 / 734 KB (64 / 32-bit) · [the whole suite](../README.md)

![Conversations, a chat and the light theme. Sample messages](../docs/messages.webp)

## What it does

- Conversations with unread marks, contact names and photos; long press to add the contact, block or delete.
- Receives SMS and MMS. A message is written to the phone's own message store before anything else happens.
- Sends SMS (with a counter that says how many messages a long text takes) and MMS (pictures, group messages, contact
  cards shared from another app). Photos are shrunk to the carrier's size limit.
- A message that fails says why and waits for you: nothing is ever sent again on its own.
- Drafts that survive leaving the app and the process being killed.
- Notifications per conversation with Reply, Mark as read and Copy code. The lock screen follows the phone's setting.
- Search by name, number or message text, delivery reports (off by default), choice of SIM, blocked numbers.
- Light, dark or the phone's theme. English, Spanish and Portuguese.

Not there: scheduled send, export and import, archive, audio or other files as attachments, mute, undo send, RCS, spam
filtering.

Links and numbers in a message open only when tapped, and nothing is previewed.

While it is not the default messaging app it shows the history read only, with one button to make it the default.

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | Galaxy S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 618 ms | 127 ms |
| Memory: its own + the screen's images | 14 + 3 MB | 14 + 22 MB |
| Frames drawn while idle | 0 | not measured |
| Services left after leaving | 0 | 0 |

Without permissions, so with no conversations on screen. SMS and receiving MMS were tried on an Android 10 emulator; sending an MMS has not been proven with a real carrier. The picture on the screen adds memory that depends on the phone more than on the app.

## Permissions

| Permission | Why |
|---|---|
| `READ_SMS`, `WRITE_SMS` | the conversations live in the phone's message store; there is no other copy |
| `RECEIVE_SMS`, `RECEIVE_MMS`, `RECEIVE_WAP_PUSH` | receiving, as the default messaging app |
| `SEND_SMS` | sending |
| `READ_CONTACTS` | names and photos instead of numbers |
| `READ_PHONE_STATE`, `READ_PHONE_NUMBERS` | which SIMs there are, and your own number in group messages |
| `POST_NOTIFICATIONS` | announcing messages (Android 13 and later) |

MMS goes through the platform (`SmsManager`), so the app needs no network permission.

Nothing runs while the app is closed: there is no service, alarm or wake lock. The system starts it when a message
arrives, when a send finishes or when a notification button is pressed. An MMS whose download fails stays in the
conversation and downloads when tapped; it is not retried on its own.

## Code

- `core/` (Blood): verification code detection, list snippets, day headers, the state of a message sent in parts,
  matching and ordering the people of a conversation, and reading and writing MMS packets. `core/samples.txt` has one
  line per operation. If the core cannot load, receiving, storing and notifying still work.
- `java/` (plain Java): screens, the telephony providers, sending and receiving, notifications.
  `Deliver` and `Incoming` receive; `Sender` and `Mms` send; `Store` reads and deletes.

```
tools/test.sh messages
tools/build.sh messages
```
