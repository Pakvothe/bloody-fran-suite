# Bloody Reader

**Open the book and read.** EPUB and PDF, in pages or in one long strip, your place always kept, dark pages for the night, and no store trying to sell you the next one.

[Download 0.3.2](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/reader-v0.3.2) · Android 10 or newer · 503 / 958 KB (64 / 32-bit) · [the whole suite](../README.md)

![The library, a vertical comic and a page by day. Sample books](../docs/reader.webp)

## What it does

- The book you are reading comes first, large, and opens by itself when you come back. Then your collections, then the other books.
- Collections: the volumes of a series in one pile of covers, in order (2 before 10), with the next one to read in front. Pick several files at once, or books already in the library.
- Horizontal by pages, or vertical in one continuous strip, for webtoons, manhwa and whoever prefers it. Chosen per book, and shared by its whole collection. Pictures run edge to edge and very tall ones stay sharp.
- EPUB: serif or sans, text size, margins, line spacing, justification with hyphenation. Contents, footnotes and links with a way back, search, pictures.
- PDF: one page at a time, pinch or double tap to zoom, inverted page for the night. Search and password-protected files need Android 15.
- Light, sepia and dark pages. Bookmarks. A slider over the whole book.
- Turn pages by tapping, swiping or with the volume keys, which move a vertical book almost a screen; slide a finger along the left edge for brightness (by pages only). Both can be turned off.
- The place is saved on every page and stays put through rotation, a new text size, or the phone closing the app.
- Open from the file picker or with "Open with" from another app.
- English, Spanish and Portuguese.

Books are only ever read. Taking one off the shelf does not delete its file; its place and bookmarks are kept in case it comes back. A book that cannot be kept open where it is (handed over by another app) is copied inside the app, and only that copy is deleted.

Protected (DRM) books are not opened. Not there yet: page turning animations, highlights and notes, fixed-layout EPUB, right-to-left page order for PDF, embedded fonts and most of a book's own styling.

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | Galaxy S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 513 ms | 129 ms |
| Memory: its own + the screen's images | 13 + 3 MB | 13 + 22 MB |
| Frames drawn while idle | 0 | not measured |
| Services left after leaving | 0 | 0 |

Measured with 0.1.2 and an empty shelf; an open book, above all a scanned PDF, takes more. The picture on the screen adds memory that depends on the phone more than on the app.

## Permissions

None. No internet, no storage permission.

## Code

- `core/`: the EPUB side in Blood. `markup` and `entities` (a tolerant XML/XHTML reader), `css` (the few properties that matter), `chapter` (XHTML into blocks and runs, in windows when a chapter is huge), `book` (package, table of contents, paths, search, finding a place again), `order` (the order of a shelf). The operations of `bloody_call` are listed at the top of `reader.blood`.
- `java/`: `LibraryActivity`, `OpenActivity`, `Reading` (what both readers share), `BookActivity` with `Pages` and `PageView`, `PdfActivity`, `Zip` (read in place, with limits), `Epub`, `Importer`, `Store`, `Prefs`.
- `test/`: hostile ZIP files.

Limits against damaged or hostile files: 20,000 entries an archive, no entry that grows more than 200 times past 1 MB, size limits on chapters, styles and pictures, no paths outside the book. Scripts are never run and nothing is fetched.
