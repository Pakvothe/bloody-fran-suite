# Bloody Notes

Notes and checklists. 374 KB on 64-bit phones, 538 KB on 32-bit ones. Android 10 or newer.

- Text notes and checklists, and turning one into the other. In a list: tick, add with Enter, delete, drag to reorder; ticked items sink to the bottom.
- Saves by itself while you write and whenever you leave. Undo and redo. Empty notes are not kept, and one you empty goes to the trash with the text it had.
- Search in titles and texts, ignoring accents and case, with the match marked.
- Six colors to label and filter. Pin, archive, and a trash that keeps notes for 30 days.
- A reminder per note, once or every day or week, with a notification that opens the note. It is inexact on purpose: the phone may delay it a few minutes to save battery.
- Share a note as text, or share text from another app into a new note.
- Export everything to a ZIP of Markdown files and import it back.
- Links, addresses and phone numbers can be tapped while reading.
- Light, dark or automatic. English, Spanish and Portuguese.

A note holds up to 400,000 characters. Checklists of more than 500 items are edited as text.

## Permissions

- **Notifications** (Android 13 or newer): asked for when you set the first reminder. Say no and everything else works.
- **Run at startup**: only to set reminders again after a restart.

No internet, no storage permission: files are chosen with the phone's file picker.

## Code

- `core/notes.blood`: titles and previews, search, the checklist format, reminder dates, file names, export and import. The operations of `bloody_call` are listed at the top.
- `java/`: the two screens (`MainActivity`, `EditorActivity`), the database (`Store`), alarms (`Reminders`, `Receiver`) and ZIP files (`Transfer`).
- The database only ever gains columns and tables; a damaged file is set aside, not deleted.

## Measured

Version 0.1.0 on a Galaxy S24 Ultra (Android 17):

| | |
|---|---|
| Cold start, median of 5 | 141 ms |
| Memory of its own | 14 MB |
| Screen buffers | 24 MB |
| Frames drawn while idle | 0 |
| Services at rest | 0 |
| Download, 64 / 32 bits | 374 / 538 KB |

The screen buffers depend on the phone, not on the app: this one has a 1440 x 3120 screen, and a small phone needs a fraction of that.

On a Nokia 1 (Android 10, 32 bits, 1 GB of memory, 480 x 854): cold start in 691 ms (median of 5), 16 MB of its own plus 3 MB of graphics, no frames while idle and no services after leaving.
