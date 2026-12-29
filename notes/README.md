# Bloody Notes

**Write it down before you forget it.** Notes, checklists and reminders that save themselves, stay on your phone and leave as plain Markdown whenever you want.

[Download 0.1.4](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/notes-v0.1.4) · Android 10 or newer · 375 / 539 KB (64 / 32-bit) · [the whole suite](../README.md)

![The list, a checklist and the light theme](../docs/notes.webp)

## What it does

- Text notes and checklists, and turning one into the other. In a list: tick, add with Enter, delete, drag to reorder; ticked items sink to the bottom.
- Saves by itself while you write and whenever you leave. Undo and redo. Empty notes are not kept, and one you empty goes to the trash with the text it had.
- Search in titles and texts, ignoring accents and case, with the match marked.
- Six colors to label and filter. Pin, archive, and a trash that keeps notes for 30 days.
- A reminder per note, once or every day or week, with a notification that opens the note. It arrives on time, and vibrates when the phone is on vibrate.
- Share a note as text, or share text from another app into a new note.
- Export everything to a ZIP of Markdown files and import it back.
- Links, addresses and phone numbers can be tapped while reading.
- Light, dark or automatic. English, Spanish and Portuguese.

A note holds up to 400,000 characters. Checklists of more than 500 items are edited as text.

## Permissions

- **Notifications** (Android 13 or newer): asked for when you set the first reminder. Say no and everything else works.
- **Exact alarms**: so a reminder arrives at its minute. Granted on install.
- **Run at startup**: only to set reminders again after a restart.

No internet, no storage permission: files are chosen with the phone's file picker.

## Code

- `core/notes.blood`: titles and previews, search, the checklist format, reminder dates, file names, export and import. The operations of `bloody_call` are listed at the top.
- `java/`: the two screens (`MainActivity`, `EditorActivity`), the database (`Store`), alarms (`Reminders`, `Receiver`) and ZIP files (`Transfer`).
- The database only ever gains columns and tables; a damaged file is set aside, not deleted.

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | Galaxy S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 691 ms | 141 ms |
| Memory: its own + the screen's images | 16 + 3 MB | 14 + 24 MB |
| Frames drawn while idle | 0 | 0 |
| Services left after leaving | 0 | 0 |

The picture on the screen adds memory that depends on the phone more than on the app.
