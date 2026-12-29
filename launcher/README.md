# Bloody Fran Launcher

**A home screen that gets out of your way.** A big clock, the apps you use most right next to your thumb, and everything else one swipe up. No ads, no accounts, no internet permission.

[Download 2.0.6](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/launcher-v2.0.6) · Android 10 or newer, phones and tablets · 435 / 351 KB (64 / 32-bit) · [the whole suite](../README.md)

![Home, the app drawer and the light theme](../docs/launcher.webp)

## What it does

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

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854, 28 apps) and a Galaxy S24 Ultra (Android 17, 1440 × 3120, about 80 icons).

| | Nokia 1 | Galaxy S24 Ultra |
|---|---|---|
| Opens in (cold start, median) | 559 ms | 149 ms |
| Memory: its own + the screen's images | 23 + 5 MB | about 26 + 66 MB at rest |
| Screen redraws while idle | the clock, once a minute | the clock, once a minute |
| Services, alarms and wake locks of its own | none | none |

The large number on the S24 Ultra is its screen: Android keeps several full-size images of whatever is on it. Right after using the drawer the total there was 129 to 138 MB. The notification listener runs only if you grant it. Battery use over a day has not been measured. The Nokia numbers are from 2.0.4 and those of the S24 Ultra from 2.0.

<details>
<summary>Against Fran Launcher 1.1, search speed and what each version improved</summary>

On the S24 Ultra: each restarted, then the same tour (open the drawer, scroll it, go back, twice), one run each:

| | 2.0.2 | 2.0.1 | 1.1 |
|---|---|---|---|
| Start after a forced stop | 74 ms | 83 ms | 113 ms |
| Processor time of the tour | 2.33 s | 2.38 s | 2.41 s |
| Frames drawn | 478 | 476 | 465 |
| Slow frames | 2 | 2 | 2 |
| 90% / 99% of frames under | 7 / 9 ms | 7 / 12 ms | 8 / 12 ms |
| Total memory on screen (PSS) | 129 MB | 128 MB | 123 MB |
| of which graphics | 105 MB | 105 MB | 90 MB |
| Native heap | 18 MB | 18 MB | 28 MB |

So all three work about the same: differences this small in single runs may be chance. 2.0 keeps 10 MB less in its native heap and about 15 MB more in graphics. Battery use over a day has not been measured.

2.0.3 fixes where part of those graphics came from: icon images already replaced stayed in memory until some later garbage collection. As the home screen of the same phone, after three app updates, 2.0.2 held four copies of the drawer's icons (7.6 MB each) and 2.0.3 one; graphics went from 131 to 104 MB.

Search on the same phone, per key press, the Blood core against the Java search of 1.1:

| Apps | 2.0 (Blood) | 1.1 (Java) |
|---|---|---|
| 70 | 3-5 µs | 28-53 µs |
| 500 | 20-36 µs | 226-628 µs |

The core also allows one typo and finds initials, which 1.1 did not. Reading the names and sorting them A to Z takes 0.23 ms for 500 apps (0.95 ms before). Icons are kept packed without loss: 286 KB instead of 9 MB for 70 of them, unpacked in 3 ms, off the screen's thread.

On a Nokia 1 (28 apps, Android 10, 32 bits, 1 GB of memory, 480 x 854): version 2.0.4 against 1.1.

| | 2.0.4 | 1.1 |
|---|---|---|
| Total memory (PSS), plus swapped out | 21 MB | 19 MB, plus 2 |
| Same tour of the drawer: processor time | 1.68 s | 1.81 s |
| Slow frames | 3 of 264 | 1 of 280 |
| 90% / 99% of frames under | 9 / 18 ms | 10 / 14 ms |

Cold start of 2.0.4: 559 ms (median of 5; 826 in 2.0.3). The first tour right after a cold start had 10 slow frames of 263. Up to 2.0.3 every start opened the files of all the installed apps just to read their names: 64 MB in total here, now 21.

</details>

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

It is the successor of [Fran Launcher](https://github.com/Pakvothe/fran-launcher) and installs next to it, as a different app: try it, then remove the old one. Settings do not carry over.

MIT, see [LICENSE](../LICENSE). The [Outfit](https://github.com/Outfitio/Outfit-Fonts) font is under the SIL Open Font License, included in [res/raw/ofl.txt](res/raw/ofl.txt). Menus use the suite's Inter ([common/FONTS-LICENSE.txt](../common/FONTS-LICENSE.txt)).
