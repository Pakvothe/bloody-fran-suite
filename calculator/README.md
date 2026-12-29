# Bloody Calculator

Classic and scientific calculator. 332 KB on 64-bit phones, 512 KB on 32-bit ones. It asks for no permissions.

- The answer appears while you type; the cursor moves anywhere in the expression.
- Sums, products and whole powers are exact decimals of 28 digits: `0.1 + 0.2` is `0.3`, and `1 ÷ 3 =`, then `× 3 =`, is `1`.
- Percentages work like on a pocket calculator: `200 + 10%` is `220`.
- Scientific keys: trigonometry in degrees or radians, inverse and hyperbolic functions, logarithms, roots, powers, factorial, memory. In landscape they are always visible.
- History of the last 300 calculations. Tap one to use its result; hold it to edit it.
- Hold the answer to copy it, and hold backspace to clear.
- English, Spanish and Portuguese. Light and dark.
- "ⓘ" says who made it and links to the code.

`2π` and `2(3+4)` multiply. `-2^2` is `-4`. Results show up to 15 significant digits.

## Measured

Version 0.2.0 on a Galaxy S24 Ultra (Android 17, 1440×3120), with `tools/measure.sh calculator`:

| | |
|---|---|
| Cold start, median of 5 | 116 ms |
| Memory of its own (PSS) | 14 MB |
| Graphics memory, mostly screen buffers | 39 MB open, 76 MB while typing |
| Screen redraws while idle | 0 |
| Services and wake locks after leaving | 0 |
| APK, 64 / 32-bit | 321 / 557 KB |

**About the graphics memory:** it is not the app's own weight. Android keeps a few full-screen images for whatever is on screen, and this phone has a very large screen (18 MB per image) and plenty of memory. On a 480×854 phone each image takes 1.6 MB. The app itself uses 14 MB and does nothing while idle, so it should run well on any phone with Android 10 or newer, including modest ones.

On a Nokia 1 (Android 10, 32 bits, 1 GB of memory, 480 x 854): cold start in 644 ms (median of 5), 21 MB of its own plus 3 MB of graphics, no frames while idle and no services after leaving.

## Code

- `core/calculator.blood`: reads and evaluates the expression. `bloody_call` op 0 works in radians, op 1 in degrees; it answers `shown\nprecise`, or a negative error code.
- `java/`: the screen and the history file.
