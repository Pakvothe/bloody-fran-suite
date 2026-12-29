# Working on the suite

`calculator/` is the model: copy its shape for a new app.

## Rules

- **Code in English**: names, comments, files. Screen texts in English (`values`), Spanish from Argentina (`values-es`, "vos") and Portuguese (`values-pt`), always the three.
- **No libraries.** Only the Android framework and Blood's own packages. No AndroidX, no Kotlin, no Gradle.
- **Android 10 (API 29) is the floor.** Check `Build.VERSION.SDK_INT` before anything newer. Target is 36: edge to edge, predictive back.
- **Logic goes in Blood, Android goes in Java.** Parsing, sorting, searching, formatting, date arithmetic and file formats are logic. The core is pure: no files, network, clock or randomness; Java passes the data in. It has to build for `wasm32-unknown` too.
- **One door**: `bloody_call(op, input, output) -> i32`. Document each op at the top of the core. Negative numbers are errors; -5 means the output buffer is too small.
- **Never trust the input.** A damaged file must give an error, not a trap. Bound recursion and sizes.
- **Efficiency comes first**: processor, memory and battery, in every decision. A closed app costs nothing: no process kept alive, no polling, no timers off screen, no boot work beyond putting alarms back.
  - No service, wake lock or background work unless the feature is impossible without it; then the shortest one, with inexact system scheduling whenever exact time does not matter.
  - Targets: APK under 1 MB; first frame under 300 ms on a current phone and 1 s on a 1 GB one; no more than 40 MB of memory of its own with everyday data. `tools/measure.sh` gives the numbers; put them in the pull request and in the "Measured" table of the app README, from a real phone. Name the phone, and explain there that graphics memory grows with the screen (width × height × 4 bytes per image) and is not the weight of the app. Say which phones it has not been measured on.
  - Load late: nothing at startup that the first screen does not show. No work while drawing or binding rows; invalidate only what changed; stop listeners, players and sensors in `onStop`. 
  - Lists recycle their rows; pictures are decoded at the size they are shown; disk and long work go off the main thread, and results are dropped if the screen is gone.
- **Ask for the smallest permission**, when it is needed, and keep working if the answer is no.
- **Never lose data**: write to a new file and rename. Ask before deleting; use the trash where Android has one.
- **Follow [DESIGN.md](DESIGN.md).** Use `BloodyActivity`, `Ui`, `Sheet` and the colors in `common/res`. Touch targets of 48dp, and a content description on every key without text.
- **Every app offers theme, language and "About"**: a settings button (`R.drawable.b_settings`) that calls `Ui.about(this)`, with Automatic, Light or Dark, the language, who made it and the GitHub link. An app with its own settings screen puts `Look.options(this)` and `Lang.options(this)` there. The manifest names `ar.fran.bloody.BloodyApp` and `@xml/b_locales`. A phone in a language the app does not have gets English.
- **Every screen fits every screen**: 320dp wide phones, tablets, foldables, landscape, split screen and 200% fonts. No fixed heights around text, `Ui.fit` for keys, lists and texts no wider than 640dp, and grids that add columns as the width grows. Turning the phone keeps what was on screen.
- Comments say why, not what. READMEs say what is there today, not plans.

## Before a change is done

```sh
tools/test.sh APP     # Blood tests, and the same answers in 64 and 32 bits
tools/build.sh APP
tools/shot.sh APP out/a.png "tap 500 900; sleep 1"   # on a phone, in a virtual display
tools/shot.sh APP out/small.png "" 480x854/240       # a small phone; also 2340x1080/420 and a tablet, 2000x1200/240
```

Blood tests cover normal use, edges and bad input, plus one test with random input. `core/samples.txt` has at least one line per op.

`package.blood` pins the compiler; commit `package.lock`.
