# Bloody Scanner

**Paper to PDF, and codes read before anything happens.** Photograph a sheet, get it straight and clean, save it as a PDF. Point at a QR code or a barcode and see what it says before you decide what to do with it. No internet, no accounts, no ads.

[Download 0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/scanner-v0.1.0) · Android 10 or newer · 575 / 971 KB (64 / 32-bit) · [the whole suite](../README.md)

![The corners of a sheet, its page and what a code says](../docs/scanner.webp)

## What it does

- **Documents.** Take a photo (or choose one you already have): the four corners of the sheet are found, and you drag them with a magnifier if they are not right. The page is straightened, and shown in color, gray, black and white (shadows go away) or as photographed. Turn, retake, reorder, delete and add pages.
- Sheets close to A4 or Letter are saved with exactly that shape. A document you leave unfinished is still there next time, also if Android closed the app.
- Save as PDF in `Documents/Scans`, where other apps see it, or share it as PDF or pictures. Saved documents can be viewed, renamed and deleted in the app.
- **Codes.** QR codes of every size, also white on black, and EAN-13, EAN-8, UPC-A, Code 128 and Code 39, from the camera or from a picture.
- What a code says is shown first, with the full address of a link. Then you choose: open, copy, share, add a contact, write a message, see a place. Nothing is opened, joined, called or sent by itself, and no history is kept.
- Light, dark or automatic. English, Spanish and Portuguese.

## Limits

- A barcode printed light on dark is not read (a QR code is). UPC-E is not read.
- A sheet on a surface of its own color may not be found: the whole photo is proposed and you move the corners.
- There is no text recognition: the PDF holds pictures.
- After reinstalling, the app may no longer list the PDFs it saved before. The files stay in `Documents/Scans`.

## Permissions

- **Camera**: asked for when you first open it. Without it you can still use pictures you already have.
- **Storage**, on Android 10 only: asked for the first time you delete or rename a saved PDF, because Android 10 otherwise leaves the file behind. Not asked on newer versions, and not needed to scan or save.

No internet.

## Code

- `core/`: finding the sheet (`corners.blood`), cleaning it (`page.blood`), reading QR codes (`qr.blood`) and barcodes (`linear.blood`), what a text means (`payload.blood`) and writing PDF (`pdf.blood`). The operations of `bloody_call` are listed at the top of `scanner.blood`.
- `java/`: the screens, the camera (`Camera`), the unfinished document (`Draft`), pictures (`Images`) and saved files (`Library`).
- `test/`: `DraftTest.java`; `sweep.py` and `corners.py` measure the core on a PC with generated pictures.

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 601 ms | 110 ms |
| Memory: its own + the screen's images | 15 + 3 MB | 10 + 58 MB |
| Services and wake locks after leaving | 0 | 0 |
| Finding the corners of a 12-megapixel picture | about 5 s | not measured |
| Memory while making a page | 42 MB | not measured |

Opening and memory were measured on the Nokia with no saved documents, and its pages were made from pictures, not with its camera. Battery over a whole day has not been measured yet.
