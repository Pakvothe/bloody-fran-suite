# Bloody Calculator

**Type, and the answer is already there.** Classic and scientific, with exact decimals: here `0.1 + 0.2` really is `0.3`. It asks for no permissions.

[Download 0.2.2](https://github.com/Pakvothe/bloody-fran-suite/releases/tag/calculator-v0.2.2) · Android 10 or newer · 339 / 575 KB (64 / 32-bit) · [the whole suite](../README.md)

![Classic with the scientific keys, and the light theme](../docs/calculator.webp)

## What it does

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

Two real phones: a Nokia 1 (Android 10, 32-bit, 1 GB of memory, 480 × 854) and a Galaxy S24 Ultra (Android 17, 1440 × 3120).

| | Nokia 1 | Galaxy S24 Ultra |
|---|---|---|
| Opens in (cold start, median of 5) | 644 ms | 116 ms |
| Memory: its own + the screen's images | 21 + 3 MB | 14 + 39 MB |
| Frames drawn while idle | 0 | 0 |
| Services left after leaving | 0 | 0 |

0.2.0 on the S24 Ultra and 0.2.1 on the Nokia. The S24 Ultra keeps 76 MB of screen images while you type. The picture on the screen adds memory that depends on the phone more than on the app.

## Code

- `core/calculator.blood`: reads and evaluates the expression. `bloody_call` op 0 works in radians, op 1 in degrees; it answers `shown\nprecise`, or a negative error code.
- `java/`: the screen and the history file.
