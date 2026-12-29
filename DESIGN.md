# Design

How every Bloody app looks. It follows the design manual of Twistmaps, by the same author, with red in place of amber. The pieces are in `common/`: `Ui.java`, `Sheet.java`, `Look.java` and `common/res`. Use them instead of making new ones.

## Ideas

1. **One thing leads each screen:** a time, a result, a name. The rest is gray.
2. **One highlighted action** per screen or sheet, in solid red. If two seem equally important, the screen does two jobs.
3. **Layers, not lines:** background, sheet, control. Each one is a little lighter.
4. **Close with the cross, Back or by dragging.** No Cancel button just to leave.
5. **No instructions.** If a gesture has to be explained, the control is wrong.

## Color

Red means what is active, chosen, or the next step. It is not decoration.

| Color | Dark | Light | For |
|---|---|---|---|
| `bg` | `#09090B` | `#E7E6E3` | Behind everything |
| `surface` | `#111113` | `#F1F0EE` | Sheets, bottom tabs, quiet keys |
| `card` | `#141417` | `#FCFCFB` | Cards that hold controls |
| `card_line` | none | `#CBC8C3` | The thin edge of cards and tiles. `stroke`, darker, is only for what is pressed |
| `surface_high` | `#1C1C1F` | `#FCFCFB` | What is touched |
| `hairline` | `#2A2A2F` | `#D3D1CD` | Lines between rows |
| `stroke` | none | `#8A8680` | Border of what is touched, only when light |
| `text` | `#FAFAFA` | `#1A1918` | What leads |
| `text_dim` | `#A1A1AA` | `#3F3D3A` | Second line, icons |
| `dim` | `#85858F` | `#54514D` | Section labels, hints |
| `accent` | `#F2505C` | `#A3121D` | Red as text, line or icon |
| `action` | `#C8202C` | `#C8202C` | The main button, with white text |
| `tint` | `#2B1215` | `#F3E1E0` | Behind what is chosen, with an `accent` outline |
| `ok` | `#34D399` | `#04603F` | Done, up to date |
| `danger` | `#FB923C` | `#8A3A05` | Deleting, overdue. Orange, since red is the brand; always with an icon and a word |

Color never says it alone. The user chooses Automatic, Light or Dark: `BloodyActivity` applies it and `Ui.about` offers it. An activity that does not extend `BloodyActivity` calls `Look.apply` in `attachBaseContext`. Test both.

## Type

| Piece | Font | Size | For |
|---|---|---|---|
| `Ui.figure` | Geist Mono | 14 to 120 | Times, results, sizes. Never words |
| `Ui.title` | Inter 600 | 22 | Screen or sheet name |
| `Ui.body` | Inter 400 | 17 | Everything else |
| `Ui.detail` | Inter 400 | 14 | Second line, in gray |
| `Ui.label` | Inter 600 | 12, capitals | Section heading |

Text never loses its end where it matters: it wraps or shrinks (`Ui.fit`).

## Space and shape

- Space: 4 · 8 · 12 · 16 · 24 · 32. Screen margin 16, between cards 12, between sections 24.
- Radius: sheets 24, cards and controls 14, icon buttons and pills round.
- Touch: 48 dp at least, 56 for rows and main actions.
- Movement: 200 ms, slowing down. Nothing moves at rest.

## Pieces

| Piece | Instead of |
|---|---|
| `Ui.bar` | Title bars made by hand. Up to three icons; the rest goes in a "more" sheet |
| `Sheet` with `row`, `option`, `danger` | `PopupMenu`, lists in an `AlertDialog` |
| `Sheet` with `text`, `view`, `primary` | `AlertDialog` for questions and short forms |
| `Ui.segments` | Spinners and radio buttons, for two to four options |
| `Ui.tabs` | Tabs made by hand. Always an icon and a word |
| `Ui.card`, `Ui.row` | Loose rows and boxes |
| `Ui.tile` | A list item or folder drawn as a button |
| `Ui.primary`, `Ui.secondary` | Plain buttons |
| `Ui.field` | Underlined text fields |
| `Ui.empty` | A gray sentence alone |

System pickers for date and time stay; the theme already colors them.

App icons are the opposite: a filled red figure with one white detail, on near black with a red glow. They all come from `tools/icons.py`; add the shape there and run it.

Inside the apps, icons are line drawings of 24 dp, 1.8 thick, round ends, one color. Never emoji or text symbols. Shared ones are `R.drawable.b_*`; do not repeat the same icon on every row of a list when it says nothing.

## Before calling a screen done

- [ ] What leads it is clear at a glance, with one highlighted action.
- [ ] Dark, light, 200% text, 320 dp wide, landscape and tablet.
- [ ] Empty, loading and failed.
- [ ] TalkBack says what each button does.
- [ ] English, Spanish and Portuguese.

## Fonts

Inter (The Inter Project Authors) and Geist Mono (Vercel, with Basement.studio), both under the SIL Open Font License 1.1 (`common/FONTS-LICENSE.txt`), cut to the characters the apps use; other scripts fall back to the phone's font.
