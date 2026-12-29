# Bloody Files

A file manager. 379 KB on 64-bit phones, 443 KB on 32-bit ones. No internet access.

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

Version 0.1.0 on a Galaxy S24 Ultra (Android 17), on its first screen, before files access is granted:

| | |
|---|---|
| Cold start, median of 5 | 144 ms |
| Memory of its own | 17 MB |
| Screen buffers | 22 MB |
| Frames drawn while idle | 0 |
| Services at rest | 0 |
| Download, 64 / 32 bits | 379 / 443 KB |

The screen buffers depend on the phone, not on the app: this one has a 1440 x 3120 screen, and a small phone needs a fraction of that.

On a Nokia 1 (Android 10, 32 bits, 1 GB of memory, 480 x 854): cold start in 591 ms (median of 5), 12 MB of its own plus 3 MB of graphics, no frames while idle and no services after leaving. Also before files access is granted.
