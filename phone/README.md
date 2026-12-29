# Bloody Phone

**Calls, the way a phone should do them.** Recents, contacts and a keypad that finds people as you type, with big clear buttons during a call.

[Download 0.1.3](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/phone-v0.1.3) · Android 10 or newer · 408 / 564 KB (64 / 32-bit) · [the whole suite](../README.md)

![Recents, contacts and the keypad. Sample contacts](../docs/phone.webp)

## What it does

- Becomes the default phone app and shows the calls: incoming full screen or as a notification with Answer and Decline, and the call screen with mute, keypad tones, speaker and Bluetooth, hold, add call, swap, merge and conference.
- The phone itself keeps ringing: the ringtone, do not disturb and vibration stay as you set them.
- Recents grouped by number and day, only missed ones if you like, with call, message, copy, block and delete. Missed calls are notified.
- Contacts with favorites and search. Adding and editing is done by the contacts app of the phone, so no field of a contact can be lost here.
- Keypad that finds contacts as you type, by name (T9) or number. Long press 1 for voicemail, 0 for +.
- Blocked numbers, two SIMs, proximity sensor during calls.
- Light, dark or automatic. English, Spanish and Portuguese.

Emergency numbers are placed by the system's own path, and the phone app that came with the phone is its backup: keep it enabled. If it is off, a small line says so, and you can hide it. Answering, hanging up and emergency calls are plain Java and do not depend on the Blood core.

Not there yet: the IMEI code (`*#06#`) may show nothing, and calls received before the first unlock after a restart are handled by the phone's own app.

## Permissions

- **Phone**: place calls, and know which SIMs there are.
- **Contacts** (read only): names and pictures, and the search.
- **Call log**: show the history and delete from it.
- **Notifications, full screen, turning the screen on**: to show a call when the phone is locked or in use.
- **Foreground service (phone call)**: keeps the call on screen while it lasts. Nothing runs when there is no call.
- **Wake lock**: turns the screen off next to your ear, only during a call.

Refuse one and the rest keeps working: without contacts, calls show the number. No internet permission.

## Code

- `core/phone.blood`: cleaning pasted numbers, telling whether two numbers are the same, the keypad search and the grouping of recents. The operations of `bloody_call` are listed at the top.
- `java/`: `PhoneService` (the calls), `CallActivity` (the call screen), `CallModel` (which buttons make sense, tested on its own), `Dial` (placing calls), `Notices`, and `MainActivity` with its three pages.
- There is no database: contacts, history and blocked numbers are Android's.

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | Galaxy S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 741 ms | 147 ms |
| Memory: its own + the screen's images | 13 + 3 MB | 15 + 22 MB |
| Frames drawn while idle | 0 | not measured |
| Services left after leaving | 0 | 0 |

Without permissions, so with an empty list. Real calls have been tried by hand on the S24 Ultra: incoming and outgoing, speaker, mute, keypad and Bluetooth. Emergency calls, two SIMs and conferences have not. The picture on the screen adds memory that depends on the phone more than on the app.
