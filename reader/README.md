# Bloody Reader

EPUB and PDF books. 458 KB on 64-bit phones, 894 KB on 32-bit ones. Android 10 or newer.

- A shelf with covers; the last book is on top and opens by itself when you come back.
- EPUB: serif or sans, text size, margins, line spacing, justification with hyphenation. Contents, footnotes and links with a way back, search, pictures.
- PDF: one page at a time, pinch or double tap to zoom, inverted page for the night. Search and password-protected files need Android 15.
- Light, sepia and dark pages. Bookmarks. A slider over the whole book.
- Turn pages by tapping, swiping or with the volume keys; slide a finger along the left edge for brightness. Both can be turned off.
- The place is saved on every page and stays put through rotation, a new text size, or the phone closing the app.
- Open from the file picker or with "Open with" from another app.
- English, Spanish and Portuguese.

Books are only ever read. Taking one off the shelf does not delete its file; its place and bookmarks are kept in case it comes back. A book that cannot be kept open where it is (handed over by another app) is copied inside the app, and only that copy is deleted.

Protected (DRM) books are not opened. Not there yet: page turning animations, highlights and notes, fixed-layout EPUB, right-to-left page order for PDF, embedded fonts and most of a book's own styling.

## Measured

Version 0.1.0 on a Galaxy S24 Ultra (Android 17):

| | |
|---|---|
| Cold start, median of 5 | 129 ms |
| Memory of its own | 13 MB |
| Screen buffers | 22 MB |
| Services and wake locks after leaving | 0 |
| Download, 64 / 32 bits | 458 / 894 KB |

Measured on an empty shelf; an open book, above all a scanned PDF, takes more.

On a Nokia 1 (Android 10, 32 bits, 1 GB of memory, 480 x 854): cold start in 513 ms (median of 5), 13 MB of its own plus 3 MB of graphics, no frames while idle and no services after leaving. Also with an empty shelf.

## Permissions

None. No internet, no storage permission.

## Code

- `core/`: the EPUB side in Blood. `markup` and `entities` (a tolerant XML/XHTML reader), `css` (the few properties that matter), `chapter` (XHTML into blocks and runs, in windows when a chapter is huge), `book` (package, table of contents, paths, search, finding a place again). The operations of `bloody_call` are listed at the top of `reader.blood`.
- `java/`: `LibraryActivity`, `OpenActivity`, `Reading` (what both readers share), `BookActivity` with `Pages` and `PageView`, `PdfActivity`, `Zip` (read in place, with limits), `Epub`, `Importer`, `Store`, `Prefs`.
- `test/`: hostile ZIP files.

Limits against damaged or hostile files: 20,000 entries an archive, no entry that grows more than 200 times past 1 MB, size limits on chapters, styles and pictures, no paths outside the book. Scripts are never run and nothing is fetched.
