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

Version 2.0 has not been measured on a real phone yet.

For reference, its predecessor **Fran Launcher 1.1** on a Galaxy S24 Ultra (Android 17, 1440×3120): 92 ms cold start, 28.1 MB of private memory, 142.8 MB total (PSS, mostly the screen's graphic buffers, which grow with the resolution), about 0% CPU idle. On an Honor Pad (Android 16, 1200×1920): 425 ms, 12.2 MB, 56.6 MB.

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
