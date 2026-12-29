# Bloody Gallery

The photos and videos on the phone. About 410 KB, on Android 10 or newer.

- **Photos** by date, with a header per day. Pinch to change the number of columns; a wider screen gets more. The bar on the right jumps through months.
- **Albums** (folders), with the camera first, sorted by newest, name or size.
- **Viewer:** swipe between items, pinch or double-tap to zoom (big pictures stay sharp), drag down to close. Animated GIF and WebP, HEIC, and RAW through its preview. Tap to hide the bars. Slideshow.
- **Video:** play, pause, seek, mute, full screen. The screen stays on only while it plays, and the player is freed on leaving.
- **Details:** date, size, resolution, camera data, path. The place only when asked, as coordinates that open a map.
- **Select** one or many: share, delete, move or copy to an album, rename. On Android 11 and newer also favorites and a trash with restore.
- **Edit:** rotate and crop, always saved as a copy. Turning a JPEG only changes its orientation tag, so no quality is lost. Set as wallpaper.
- **Search** by name, album or date (`beach`, `march 2026`, `2026-03-12`, in English, Spanish or Portuguese). Filter photos, videos, favorites or screenshots.
- Opens pictures and videos from other apps, and lets other apps pick from it.
- English, Spanish and Portuguese. The settings button chooses the theme (Automatic, Light, Dark), says who made it and links to the code. The viewer and the editor are always dark.

## Permissions

| Permission | Why |
|---|---|
| Photos and videos (Android 13+), storage (10 to 12) | To show them. If you share only some photos, "Choose more" adds others. |
| Storage, write (Android 10 only) | Delete, move, rename and save. Android 10 asks a dialog per file otherwise, so the app uses legacy storage there. Newer versions confirm each change with a system dialog instead. |
| Location in photos | Only when you tap "Show place". Without it Android blanks the place, so copies and edited pictures lose it too. |

No internet.

## Good to know

- On Android 10 there is no trash: deleting asks first and is for good.
- Photos can only be moved or copied into folders under `DCIM` or `Pictures`.
- Sharing, moving and picking take up to 500 items at a time.

## Code

- `core/gallery.blood`: order by date, rows of the grid, albums, search, zoom and crop limits, photo orientation. The ops are described at the top.
- `java/`: `GalleryActivity` (grid screen), `PhotoGrid` and `Thumbs` (the grid and its small pictures), `Viewer`, `PhotoView` and `VideoPane`, `Info` (details), `Icons` (the action keys), `Editor`, `Actions` (changes to files), `Library` (MediaStore into plain arrays).

## Measured

Version 0.1.0 on a Galaxy S24 Ultra (Android 17), with a real photo library:

| | |
|---|---|
| Cold start, median of 5 | 156 ms |
| Memory of its own, after scrolling the photos | 46 MB, 20 MB of them thumbnails at most |
| Memory of its own, in the background | 20 MB |
| Screen buffers while scrolling | 151 MB |
| Fast scrolling | 326 frames, 1 late; 90% ready in 6 ms |
| Services at rest | 0 |
| Download, 64 / 32 bits | 407 / 403 KB |

The screen buffers depend on the phone, not on the app: this one has a 1440 x 3120 screen, and a small phone needs a fraction of that. The thumbnail cache also shrinks on phones with little memory.

It also runs on a Nokia 1 (Android 10, 32 bits, 1 GB of memory), but only its permission request has been tried there, so it has not been measured.
