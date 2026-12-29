# Bloody Files

**Find it, move it, zip it, or see what is eating your space.** A complete file manager that is careful with what is yours, without internet access.

[Download 0.1.2](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/files-v0.1.2) · Android 10 or newer · 396 / 460 KB (64 / 32-bit) · [the whole suite](../README.md)

![The first screen, a folder and the light theme](../docs/files.webp)

## What it does

- The first screen shows how full internal storage, SD cards and USB drives are, with shortcuts to the usual folders.
- Folders first; sorted by name, date, size or type, either way. Names sort as people read them: `file2` before `file10`, accents and case ignored.
- Hold to select, then copy, move, rename, delete, share, compress to ZIP or see details. Name conflicts ask: keep both, replace (or merge folders) or skip.
- Long operations show progress at the foot of the screen, can be cancelled, and leave you free to keep browsing.
- Search by name in a folder or everywhere, ignoring accents; results appear as they are found.
- What takes space: the biggest files and folders. Duplicates: files with the same content.
- Trash: deleting moves to a `.BloodyTrash` folder on the same volume, from where it can be restored. "Delete forever" always asks.
- Extracts ZIP archives into a new folder. Opens files with other apps.
- English, Spanish and Portuguese. Light, dark or like the phone, in settings.

## Careful with your files

- A copy is written under a temporary name and takes its real name only when it is complete.
- A move to another volume deletes each original only after its copy is complete and of the same size.
- A folder can't be copied into itself. Links are never followed when deleting.
- An archive can't write outside its folder or fill the phone.

## Permissions

- **All files access** (Android 11 and newer) or **storage** (Android 10): a file manager can't work without it. It is asked on the first screen.

Other apps get to read a file only when you open or share it, through a read-only provider, one file at a time.

## Limits

- On Android 10, SD cards and USB drives can be read but not written: Android only allows it through its own file picker, which this app does not use.
- Android 11 and newer hide other apps' folders inside `Android/data` and `Android/obb`.
- The app runs no service: if Android closes it in the middle of a long copy, the copy stops. The unfinished file is removed on the next start.
- It can't install APKs.

## Code

- `core/files.blood`: sorting, name matching, free names, sizes and dates, duplicate groups and rankings. The ops are listed at the top.
- `java/`: `MainActivity` (the screens), `Home`, `RowAdapter` and `JobPanel`. `Ops.java` and `Trash.java`: everything that changes files, plain Java with no screen. `Scan.java`: search, space and duplicates. `OpenProvider.java`: how other apps read a file.

## Measured

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | Galaxy S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 591 ms | 144 ms |
| Memory: its own + the screen's images | 12 + 3 MB | 17 + 22 MB |
| Frames drawn while idle | 0 | 0 |
| Services left after leaving | 0 | 0 |

On its first screen, before giving it access to the files. The picture on the screen adds memory that depends on the phone more than on the app.
