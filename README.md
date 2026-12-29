# Bloody Fran Suite

Small, fast Android apps to replace the ones that came with the phone. No ads, no accounts, no tracking, no libraries: the logic is written in [Blood](https://github.com/anomalyco/blood) and the screens in plain Java.

They run on Android 10 or newer, including 32-bit phones with 1 GB of memory.

| App | What it does | Status |
|---|---|---|
| [Bloody Calculator](calculator/) | Classic and scientific, with history | [0.2.1](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/calculator-v0.2.1) |
| [Bloody Fran Launcher](launcher/) | Home screen with big clock, favorites by usage and fast search | [2.0.1](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/launcher-v2.0.1) |
| [Bloody Files](files/) | File manager, ZIP, trash, duplicates | [0.1.1](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/files-v0.1.1) |
| [Bloody Notes](notes/) | Notes, checklists and reminders | [0.1.1](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/notes-v0.1.1) |
| [Bloody Alarm](alarm/) | Alarms, timers, stopwatch, world clock | [0.1.1](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/alarm-v0.1.1) |
| [Bloody Calendar](calendar/) | Agenda, day, week and month over the phone's calendars | [0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/calendar-v0.1.0) |
| [Bloody Phone](phone/) | Calls, recents, contacts and keypad | [0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/phone-v0.1.0) |
| [Bloody Messages](messages/) | SMS and MMS | [0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/messages-v0.1.0) |
| [Bloody Reader](reader/) | EPUB and PDF books | [0.1.0](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/reader-v0.1.0) |
| [Bloody Gallery](gallery/) | Photos and videos on the phone | [0.1.1](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/gallery-v0.1.1) |
| Bloody Music | Local music and audiobooks | Planned |
| Bloody Recorder | Voice notes | Planned |
| Bloody Scanner | QR codes, and documents to PDF | Planned |
| Bloody Weather | A simple forecast | Planned |

Bloody Fran Launcher is the successor of [Fran Launcher](https://github.com/Pakvothe/fran-launcher), which stays in its own repository.

Light by design: nothing runs when an app is closed, and nothing is redrawn while it is idle. Each app's README has its measurements. They come from a Galaxy S24 Ultra, whose very large screen raises the graphics memory; smaller phones need much less.

They share one look, with automatic, light and dark themes: see [DESIGN.md](DESIGN.md).

## How it is built

```
common/    look, base screen and the bridge between Java and Blood
tools/     build, test and try on a phone
<app>/     core/ (Blood), java/, res/, AndroidManifest.xml, app.conf, README.md
```

Every app has one door between the two languages: `bloody_call(op, input) -> output`, bytes in and bytes out.

Blood builds for 64-bit Android only. For 32-bit phones the same core is compiled to WebAssembly, turned into C with `wasm2c`, and compiled with the NDK. `tools/test.sh` checks that both builds give the same answers.

## Build

You need Linux x86-64, Blood 0.0.26 (`blood toolchain install 0.0.26`), and an Android SDK in `~/Android/Sdk` or `ANDROID_HOME` with platform 36, build-tools 36.0.0, NDK 30.0.16248370 and a JDK in `jdk/` or `JAVA_HOME`.

```sh
tools/test.sh calculator
tools/build.sh calculator     # signed APKs in out/
```

`arm64` is for most phones; `armv7` is for 32-bit ones. Without a release key, APKs are signed with a debug key.

## License

[MIT](LICENSE).
