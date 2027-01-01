# Bloody Fran Launcher for TV

**A home screen for televisions that is a clock and your apps.** No rows of recommendations, no ads, no accounts, no internet permission.

[Download 0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/tvlauncher-v0.1.0) · Android TV 10 or newer · 216 / 132 KB (64 / 32-bit) · [the whole suite](../README.md)

![Home, the settings and the light theme, on the television](../docs/tvlauncher.webp)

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

## Install

Many televisions run a 32-bit Android even on a 64-bit processor: if `arm64` does not install, use `armv7`. With debugging on in the television:

```sh
adb connect TELEVISION:5555
adb install bloody-tvlauncher-0.1.0-armv7.apk
```

On the television it was tried on, Home kept opening the stock launcher until that one was switched off. Do it only after Bloody is your default home:

```sh
adb shell pm disable-user --user 0 com.google.android.tvlauncher
adb shell pm enable com.google.android.tvlauncher     # to go back
```

It has been tried on that one television only.

## Measured

On an Admiral SW4H (Android TV 10, 32-bit, 1.7 GB of memory), with the same five favorites. Fran Launcher 0.1 is the one this comes from.

| | Stock launcher | Fran Launcher 0.1 | Bloody |
|---|---|---|---|
| App size | 12.7 MB | 144 KB | **132 KB** |
| Cold start | 625 to 712 ms | 298 ms | **285 ms** |
| of which its own code, to the first frame | | 115 ms | **101 ms** |
| Slow frames moving around | 5.9% | 0% | 0% |
| A frame, median | 6 ms | 6.2 ms | **4.9 ms** |
| A frame, 99% are under | 28 to 30 ms | 10.2 ms | **8.1 ms** |
| Memory on screen (PSS) | 114 to 123 MB | 32.3 MB | **28.8 MB** |
| Memory behind a video app, just opened | | 29.5 MB | **25.0 MB** |
| Memory behind a video app, after using every panel | | 42.7 MB | **32.3 MB** |

How to read it:

- The stock launcher was measured on 18 October 2026 and is switched off on that television since then, so its column comes from another day and another script: read it as an order of size. The other two are from 1 January 2027, one after the other, with the same steps.
- Cold start: median of 10 each, alternated, each one opened over the other. Android's own total, which includes creating the process.
- Frames: about 740 and 930 of them, moving the focus along the row. The stock launcher's come from Android's summary, in whole milliseconds.
- Memory changes with use; one reading of each after the same keys. "Now playing" was allowed in both.

## How it is made

The logic is in Blood (`core/`): where the focus goes with each key, the A to Z order, the color behind apps without a banner, and the lossless packing of the icons. Java draws and talks to Android. The focus was checked against the Java of Fran Launcher with 60,000 random steps: every answer and every state were the same. If the core cannot load, a small Java fallback still opens apps and settings.

The font is [Outfit](https://github.com/Outfitio/Outfit-Fonts), under the SIL Open Font License.
