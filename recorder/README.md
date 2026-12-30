# Bloody Recorder

A voice recorder: open it, touch the red button, talk. No internet, no ads, no account.

[Download 0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/recorder-v0.1.0) · Android 10 or newer · 370 / 494 KB (64 / 32-bit) · [the whole suite](../README.md)

![The list, a recording playing and the light theme](../docs/recorder.webp)

## What it does

- Records AAC with one big button, showing the time and the sound level. Pause, resume, mark a moment, stop and save, or discard (it asks first).
- Keeps recording with the screen off or in another app, with a notification that pauses and stops it.
- A phone call that starts while recording pauses it and says so. While another app holds the microphone, Android records silence; the app says that too.
- **Nothing is lost.** The sound goes to a private file that can be read however it was cut, synced to storage every few seconds. After a killed process or a dead battery, opening the app saves what there was and tells you. Recording stops and saves before the phone is full.
- Saves `.m4a` files in `Recordings/` (`Music/Recordings/` on Android 10 and 11), without encoding again. Other apps see them and they stay after uninstalling. After a reinstall, "Show older recordings" asks for permission to list them.
- Voice quality (mono, 64 kbps) or High (up to stereo 128 kbps: Android lowers it to what the phone's encoder takes).
- List grouped by date, with search. Play with a seek bar, back and forward 10 s, 0.75× to 2×, and jump to marks. Playback stops when you leave.
- Rename, share, delete (to the phone's trash on Android 11 and later).
- Answers other apps that ask for a recording (`RECORD_SOUND`).

## Permissions

| Permission | Why |
|---|---|
| Microphone | Asked the first time you record |
| Notifications (Android 13+) | The notification with pause and stop; recording works without it |
| Foreground service, microphone | To keep recording off screen. The service lives only while recording and saving |
| Music and audio / storage read | Optional, only to list recordings made by an earlier install |

## Code

| Where | What |
|---|---|
| `core/recorder.blood` | Names, times, date groups, search, level bars, checking AAC frames, free space |
| `java/.../RecordService.java` | The recording: system recorder, calls, space, notification |
| `java/.../Drafts.java` | Unfinished recordings: repair, turn into `.m4a`, store |
| `java/.../Library.java` | The finished ones, through MediaStore |
| `java/.../MainActivity.java`, `RecordScreen.java`, `Player.java` | Screens |
| `java/.../RowView.java`, `LevelView.java` | A list row and the level drawing, each one view |

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 644 ms | 112 ms |
| Memory: its own + the screen's images | 18 + 3 MB | 12 + 58 MB |
| Services and wake locks after leaving | 0 | 0 |
| Late frames while scrolling 300 recordings | 0.6% | not measured |
| Processor while recording, screen on / off | 7% / 0.07% of one core | not measured |

Opening and memory were measured on the Nokia with an empty list. Battery over a whole day has not been measured yet.
