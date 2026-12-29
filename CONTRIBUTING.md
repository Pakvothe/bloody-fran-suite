# Working on the suite

`calculator/` is the model: copy its shape for a new app.

## Rules

- **Code in English**: names, comments, files. Screen texts in English (`values`), Spanish from Argentina (`values-es`, "vos") and Portuguese (`values-pt`), always the three.
- **No libraries.** Only the Android framework and Blood's own packages. No AndroidX, no Kotlin, no Gradle.
- **Android 10 (API 29) is the floor.** Check `Build.VERSION.SDK_INT` before anything newer. Target is 36: edge to edge, predictive back.
- **Logic goes in Blood, Android goes in Java.** Parsing, sorting, searching, formatting, date arithmetic and file formats are logic. The core is pure: no files, network, clock or randomness; Java passes the data in. It has to build for `wasm32-unknown` too.
- **One door**: `bloody_call(op, input, output) -> i32`. Document each op at the top of the core. Negative numbers are errors; -5 means the output buffer is too small.
- **Never trust the input.** A damaged file must give an error, not a trap. Bound recursion and sizes.
- **Light**: no service, wake lock or background work unless the feature is impossible without it. Lists recycle their rows; pictures are decoded at the size they are shown; disk and long work go off the main thread, and results are dropped if the screen is gone.
- **Ask for the smallest permission**, when it is needed, and keep working if the answer is no.
- **Never lose data**: write to a new file and rename. Ask before deleting; use the trash where Android has one.
- Use `BloodyActivity`, `Ui`, and the colors in `common/res`. Touch targets of 48dp, and a content description on every key without text.
- Comments say why, not what. READMEs say what is there today, not plans.

## Before a change is done

```sh
tools/test.sh APP     # Blood tests, and the same answers in 64 and 32 bits
tools/build.sh APP
tools/shot.sh APP out/a.png "tap 500 900; sleep 1"   # on a phone, in a virtual display
```

Blood tests cover normal use, edges and bad input, plus one test with random input. `core/samples.txt` has at least one line per op.

`package.blood` pins the compiler; commit `package.lock`.
