# Bloody Fran Suite

**The apps every phone needs, without the weight.** Fifteen small Android apps for the phone, and a launcher for the television, that open fast even on a very old phone, look like one family, and stop when you close them.

![Launcher, calendar, gallery, notes and messages](docs/hero.webp)

- **Tiny.** Every app is under 1 MB to download.
- **Fast on modest phones.** On a Nokia 1, with 1 GB of memory, they open in 0.5 to 0.75 seconds. On a Galaxy S24 Ultra, in under 0.2.
- **Quiet.** Close an app and it stops: no services left waiting (unless you ask Mail to tell you at once), no redrawing a screen where nothing changes.
- **Private.** No ads, no sign-up, no tracking. Only two apps ask for internet access: Mail, to reach your mail servers, and Weather, for the forecast.
- **One look.** Dark, light or automatic. English, Spanish and Portuguese.

Free, open source, for Android 10 or newer.

## The apps

| | App | What it does | Download |
|---|---|---|---|
| <img src="docs/icons/launcher.svg" width="40" alt=""> | **[Launcher](launcher/)** | A big clock, the apps you use most next to your thumb, and search that forgives typos | [2.0.7](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/launcher-v2.0.7) |
| <img src="docs/icons/phone.svg" width="40" alt=""> | **[Phone](phone/)** | Calls, recents, contacts and a keypad that finds people as you type | [0.1.4](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/phone-v0.1.4) |
| <img src="docs/icons/messages.svg" width="40" alt=""> | **[Messages](messages/)** | SMS and MMS, with one tap to copy a code | [0.1.3](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/messages-v0.1.3) |
| <img src="docs/icons/mail.svg" width="40" alt=""> | **[Mail](mail/)** | Several accounts in one inbox, Gmail or any IMAP server | [0.1.7](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/mail-v0.1.7) |
| <img src="docs/icons/calendar.svg" width="40" alt=""> | **[Calendar](calendar/)** | Agenda, day, week and month over the calendars already on your phone, Google included | [0.1.3](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/calendar-v0.1.3) |
| <img src="docs/icons/gallery.svg" width="40" alt=""> | **[Gallery](gallery/)** | Photos and videos by date and album, with crop and rotate | [0.1.3](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/gallery-v0.1.3) |
| <img src="docs/icons/notes.svg" width="40" alt=""> | **[Notes](notes/)** | Notes, checklists and reminders | [0.1.4](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/notes-v0.1.4) |
| <img src="docs/icons/alarm.svg" width="40" alt=""> | **[Alarm](alarm/)** | Alarms you cannot turn off asleep, timers, stopwatch and world clock | [0.1.5](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/alarm-v0.1.5) |
| <img src="docs/icons/weather.svg" width="40" alt=""> | **[Weather](weather/)** | How it is now, whether it will rain and the wind, for the places you choose | [0.2.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/weather-v0.2.0) |
| <img src="docs/icons/files.svg" width="40" alt=""> | **[Files](files/)** | File manager with ZIP, trash, duplicates and what takes space | [0.1.3](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/files-v0.1.3) |
| <img src="docs/icons/music.svg" width="40" alt=""> | **[Music](music/)** | The music and audiobooks already on your phone | [0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/music-v0.1.0) |
| <img src="docs/icons/recorder.svg" width="40" alt=""> | **[Recorder](recorder/)** | A voice recorder that keeps what it had if the phone turns off | [0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/recorder-v0.1.0) |
| <img src="docs/icons/scanner.svg" width="40" alt=""> | **[Scanner](scanner/)** | Paper to PDF, and QR codes shown before they are opened | [0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/scanner-v0.1.0) |
| <img src="docs/icons/reader.svg" width="40" alt=""> | **[Reader](reader/)** | EPUB and PDF books | [0.3.2](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/reader-v0.3.2) |
| <img src="docs/icons/calculator.svg" width="40" alt=""> | **[Calculator](calculator/)** | Classic and scientific, exact decimals, with history | [0.2.3](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/calculator-v0.2.3) |

### For the television

| | App | What it does | Download |
|---|---|---|---|
| <img src="docs/icons/tvlauncher.svg" width="40" alt=""> | **[Launcher for TV](tvlauncher/)** | A clock and your apps, without rows of recommendations. 132 KB, and a quarter of the memory of the stock one it was compared with | [0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/tvlauncher-v0.1.0) |

**Which file?** `arm64` is for most phones; `armv7` is for old or very basic ones, and for many televisions. Open it on the phone and allow the install.

### Same family, separate projects

**[Bloody Vacuum](https://github.com/Pakvothe/bloody-vacuum)** controls a Xiaomi H50 Pro robot vacuum, with the same look and the same idea. It is not part of the suite: it works with that one model and needs a Linux computer that is always on at home.

**[Bloody Herd](https://github.com/Pakvothe/bloody-herd)** is a client for [Herdr](https://herdr.dev): read and answer your coding agents from the phone, straight to your computer by SSH, with notices when they need you. It is not part of the suite either: it is for people who run agents on a computer of their own. Unofficial.

> These are early versions. Calls, messages and alarms have been tried by hand on one phone, a Galaxy S24 Ultra, so keep your current app until you have tested them on your phone. Something wrong? [Open an issue](https://github.com/Pakvothe/bloody-fran-suite/issues).

## Measured, not promised

Median of five cold starts on two real phones, and the memory each app uses for itself.

| App | Nokia 1 opens in | Nokia 1 memory | S24 Ultra opens in | S24 Ultra memory | Download, 64 / 32-bit |
|---|---|---|---|---|---|
| Weather | 497 ms, with a city | 17 MB | 106 ms | 15 MB | 358 / 614 KB |
| Reader | 513 ms | 13 MB | 129 ms | 13 MB | 503 / 958 KB |
| Calendar | 540 ms | 17 MB | 176 ms | 21 MB | 439 / 595 KB |
| Launcher | 559 ms | 23 MB | 149 ms | [see its page](launcher/#measured) | 435 / 351 KB |
| Gallery | 562 ms | 19 MB | 156 ms | 46 MB, scrolling photos | 408 / 404 KB |
| Mail | 566 ms | 25 MB | 62 ms | 28 MB, [with real accounts](mail/#measured) | 563 / 735 KB |
| Files | 591 ms | 12 MB | 144 ms | 17 MB | 396 / 460 KB |
| Music | 593 ms, with 1,500 songs | 24 MB | 115 ms | 12 MB | 456 / 691 KB |
| Scanner | 601 ms | 15 MB | 110 ms | 10 MB | 575 / 971 KB |
| Messages | 618 ms | 14 MB | 127 ms | 14 MB | 467 / 735 KB |
| Alarm | 640 ms | 17 MB | 120 ms | 15 MB | 378 / 510 KB |
| Calculator | 644 ms | 21 MB | 116 ms | 14 MB | 339 / 575 KB |
| Recorder | 644 ms | 18 MB | 112 ms | 12 MB | 370 / 494 KB |
| Notes | 691 ms | 16 MB | 141 ms | 14 MB | 375 / 539 KB |
| Phone | 741 ms | 13 MB | 147 ms | 15 MB | 408 / 564 KB |

The picture on the screen adds memory that depends on the phone more than on the app: 3 to 5 MB on the Nokia (480 × 854), 22 MB or more on the S24 Ultra (1440 × 3120). Several apps were measured empty or without permissions; each page says so. Battery use over a whole day has not been measured yet.

Every app is in English, Spanish and Portuguese: it follows the phone, or the language you choose next to the theme. On a phone in any other language it is in English.

## How it is built

The logic is written in [Blood](https://github.com/anomalyco/blood) and the screens in plain Java, with no libraries.

```
common/    look, base screen and the bridge between Java and Blood
tools/     build, test, measure and try on a phone
<app>/     core/ (Blood), java/, res/, AndroidManifest.xml, app.conf, README.md
```

Every app has one door between the two languages: `bloody_call(op, input) -> output`, bytes in and bytes out.

Blood builds for 64-bit Android only. For 32-bit phones the same core is compiled to WebAssembly, turned into C with `wasm2c`, and compiled with the NDK. `tools/test.sh` checks that both builds give the same answers.

The look is described in [DESIGN.md](DESIGN.md), and how to help in [CONTRIBUTING.md](CONTRIBUTING.md).

### Build it yourself

You need Linux x86-64, Blood 0.0.26 (`blood toolchain install 0.0.26`), and an Android SDK in `~/Android/Sdk` or `ANDROID_HOME` with platform 36, build-tools 36.0.0, NDK 30.0.16248370 and a JDK in `jdk/` or `JAVA_HOME`.

```sh
tools/test.sh calculator
tools/build.sh calculator     # signed APKs in out/
```

Without a release key, APKs are signed with a debug key.

## License

[MIT](LICENSE). The launcher is the successor of [Fran Launcher](https://github.com/Pakvothe/fran-launcher), which stays in its own repository; the one for televisions, of [Fran Launcher TV](https://github.com/Pakvothe/fran-launcher-tv).
