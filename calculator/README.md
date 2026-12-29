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

## Code

- `core/calculator.blood`: reads and evaluates the expression. `bloody_call` op 0 works in radians, op 1 in degrees; it answers `shown\nprecise`, or a negative error code.
- `java/`: the screen and the history file.
