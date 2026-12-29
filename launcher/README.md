# Bloody Fran Launcher

A home screen for phones and tablets: a big clock, your favorite apps, and a drawer with search. No ads, no accounts, no internet permission. It is the successor of [Fran Launcher](https://github.com/Pakvothe/fran-launcher) and installs next to it, as a different app: try it, then remove the old one. Settings do not carry over.

- **Big clock** with the date and the time of day. Tap the time for alarms, the date for the calendar.
- **Favorites by usage**: the app you use most sits next to your thumb, with a bigger name. It shows today's screen time and a notification count, and does not reshuffle for small differences. Or keep your own order: long-press a favorite to move it.
- **First start**: phone, messages, browser and camera, replaced by your most used apps if you grant usage access.
- **App drawer**: swipe up. A to Z with a letter index, and search that finds starts of words ("goo map"), initials ("gm"), the middle of a name and one typo ("chrme"), ignoring accents, most used first.
- **Long press an app**: its shortcuts (when this is your home app), add to home, rename, hide, info, uninstall.
- **Work and other profiles**, marked with the system's badge.
- **Backgrounds**: Bloody (the suite's near black with a red glow, the default), soft orbs that follow the time of day, your wallpaper, or plain.
- **Theme**: automatic, light or dark, for the backgrounds, menus and settings. A wallpaper keeps light text over a dim veil.
- **Now playing**: title, artist and artwork, with play and pause.
- **Export and import** the settings as a file.
- **Rest mode**: after a few idle seconds the clock grows and centers.
- English, Spanish and Portuguese. Portrait on phones; portrait or landscape on tablets.

Android 10 or newer. It takes its starting favorites and its work apps from what the phone reports, so some phones will differ.

## Permissions, all optional

| Permission | For |
|---|---|
| Usage access | Favorites by use, today's screen time, search order |
| Notification access | What is playing, and a count per app. Notification contents are not read |
| Uninstall requests | The "Uninstall" row; Android still asks you |

## Measured

Version 2.0 on a Galaxy S24 Ultra (Android 17, 1440×3120, 80 icons or so), installed next to the home screen in use:

| | |
|---|---|
| Cold start, median of 7 | 149 ms (first frame 27 ms after the activity starts). 185 ms right after installing, with the welcome open |
| Total memory (PSS) | 92-102 MB once settled at rest, 129-138 MB right after using the drawer |
| of which graphics | 66-103 MB: full-screen buffers and textures of a very large screen |
| Native and Java heap | 15 and 3 MB at rest |
| Screen redraws while idle | 0 (the clock once a minute, one short animation when rest mode starts) |
| Services, alarms and wake locks of its own | none; the notification listener runs only if you grant it |
| APK, 64 / 32-bit | 434 / 350 KB |

**The high numbers come from the S24 Ultra**: its screen is huge and it has memory to spare, so Android keeps big buffers for whatever is on screen. The same launcher on a small phone should need a fraction of that; it is built to run well on any phone with Android 10 or newer, including modest ones. Measurements on a 1 GB phone are still to come.

Against Fran Launcher 1.1, same phone, both restarted, the same swipes, memory read on screen ten seconds later (one run each):

| | 2.0.1 | 1.1 |
|---|---|---|
| Total memory (PSS) | 136 MB | 124 MB |
| of which graphics | 105 MB | 91 MB |
| Without graphics | 31 MB | 33 MB |
| Slow frames | 5 of 646 | 1 of 290 |
| 90% / 99% of frames under | 8 / 11 ms | 7 / 13 ms |
| Warm start, median | 83 ms | 99 ms |

So 2.0 is not lighter while on screen: about the same outside graphics, and somewhat more in graphics.

Search on the same phone, per key press, the Blood core against the Java search of 1.1:

| Apps | 2.0 (Blood) | 1.1 (Java) |
|---|---|---|
| 70 | 3-5 µs | 28-53 µs |
| 500 | 20-36 µs | 226-628 µs |

The core also allows one typo and finds initials, which 1.1 did not. Reading the names and sorting them A to Z takes 0.23 ms for 500 apps (0.95 ms before). Icons are kept packed without loss: 286 KB instead of 9 MB for 70 of them, unpacked in 3 ms, off the screen's thread.

## Code

- `core/launcher.blood`: name folding and A-Z order, search, the order of favorites by use, and the lossless packing of icons (a QOI stream). `bloody_call` ops are documented at the top of the file.
- `java/.../Stage.java`: the single view; each part of the screen is a tree of `RenderNode`s in `scene/`, recorded only when it changes.
- `java/.../Menus.java`: the app menu, settings, welcome and questions, with the suite's sheets (see [DESIGN.md](../DESIGN.md)).
- `java/.../data/`: the app list and icons (`apps.bin`), and the settings (`config.bin`: tagged records, so an update never loses them). The settings are read by plain Java, before the first frame.
- If the core fails, the launcher still lists and opens apps: plain alphabetical order, plain search, no icons.

Nothing runs on a timer while you are not looking, except what Android itself delivers: app installs and, with notification access, notifications, which are only counted.

```sh
tools/test.sh launcher
tools/build.sh launcher
launcher/test/fakeapps.sh 200   # an APK with 200 entries, to try long lists on an emulator
```

## Credits and license

MIT, see [LICENSE](../LICENSE). The [Outfit](https://github.com/Outfitio/Outfit-Fonts) font is under the SIL Open Font License, included in [res/raw/ofl.txt](res/raw/ofl.txt). Menus use the suite's Inter ([common/FONTS-LICENSE.txt](../common/FONTS-LICENSE.txt)).
