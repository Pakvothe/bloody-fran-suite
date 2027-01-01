# Bloody Fran Launcher for TV

**A home screen for televisions that is a clock and your apps.** No rows of recommendations, no ads, no accounts, no internet permission.

Android TV 10 or newer · 410 / 310 KB (64 / 32-bit) · not published yet · [the whole suite](../README.md)

## What it does

- **Big clock** with the date, and your favorite apps in one row. The first start picks up to six.
- **Hold OK on an app** to move it, take it off home, see its info or uninstall it.
- **All apps**, A to Z, with a letter index at the right.
- **Inputs**: HDMI and the others the television reports.
- **Now playing** under the clock, with play and pause, if you give it access.
- **Backgrounds**: Bloody (the suite's near black with a red glow, the default), or orbs with the colors of the hour, moving or still.
- **Ambient mode** after a few idle seconds: only the clock, dimmed at night, and moved a little every minute to care for OLED screens.
- Automatic, light or dark. English, Spanish and Portuguese.

It does not take the Home key until you choose "Default home" in its settings. Some televisions have no way to choose; there the same screen shows the adb commands.

## Measured

On an Admiral SW4H (Android TV 10, 32-bit, 1.7 GB of memory), with five favorites. Fran Launcher 0.1 is the one this comes from.

| | Stock launcher | Fran Launcher 0.1 | Bloody |
|---|---|---|---|
| App size | 12.7 MB | 144 KB | 310 KB |
| Cold start | 625 to 712 ms | 238 ms | 297 ms |
| of which its own code, to the first frame | | 127 ms | 118 ms |
| Slow frames moving around | 5.9% | 0% | 0% |
| 99% of frames under | 28 to 30 ms | 9 ms | 9 ms |
| Memory on screen (PSS) | 114 to 123 MB | 36.5 MB | 32.0 MB |
| of which its own (Java, native, code) | 54 to 62 MB | 11.4 MB | 8.9 MB |
| Memory behind another app (PSS) | | 40.6 MB | 28.2 MB |

How to read it:

- The stock launcher was measured on 18 October 2026, with 10 starts and a minute idle, twice. The other two on 1 January 2027, with 5 starts and 30 seconds idle, once. Same script and same keys.
- Cold start is what Android reports. The 59 ms between Bloody and Fran Launcher are not a clear difference: Fran Launcher was the home app, whose process Android starts again by itself (two of its five starts were discarded for that). Started alternately and both from nothing, their first frames came at 116 to 121 and 115 to 125 ms.
- The memory behind another app was measured with a video app in front and "now playing" allowed in both. Fran Launcher stays connected to the system for it, so Android never asks it for memory; Bloody disconnects. Bloody still had the moving orbs then.

## How it is made

The logic is in Blood (`core/`): where the focus goes with each key, the A to Z order, the color behind apps without a banner, and the lossless packing of the pictures. Java draws and talks to Android. The focus was checked against the Java of Fran Launcher with 60,000 random steps: every answer and every state were the same. If the core cannot load, a small Java fallback still opens apps and settings.

The font is [Outfit](https://github.com/Outfitio/Outfit-Fonts), under the SIL Open Font License.
