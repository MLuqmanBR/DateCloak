# DateCloak Brand & Icon Brief

## Name
- **DateCloak** (capital D, capital C) — one word.
- Tagline: **“Rewrite the when.”**
- Meaning: a cloak placed over dates and timestamps — privacy-first, precise, quiet.
- Package: `com.datecloak.app`
- Project: `github.com/MLuqmanBR/DateCloak`

## Palette
| Token | Hex | Use |
|---|---|---|
| Midnight | `#0B1026` | Icon background, dark surfaces |
| Deep Indigo | `#16245C` | Background gradient end |
| Ivory | `#F7F2E8` | Clock rim, ticks, hands |
| Cloak Violet | `#6D5DF6` | Orbit arrow gradient start |
| Soft Violet | `#8B7CF6` | Orbit arrow / rim mid-tone |
| Aqua | `#5EEAD4` | Orbit arrow tip / highlight |
| White | `#FFFFFF` | Highlight detail |

## Icon concept — “3D Rewind Orbit”
- One object + one motion: the **whole clock is a thick, tilted 3D disc** (elliptical face, visible extruded violet rim, soft shadow) caught mid-spin, inside an elliptical orbit ring whose arrow sweeps **left → bottom → right → up** — a counter-clockwise / rewind direction from left to right.
- Motion echo arcs trail the spinning disc on the left; the clock face is rotated with the disc so the entire clock reads as spinning, not merely the hands.
- No cloth/veil metaphor; no text, no stock clip-art, no traced emoji, no AI-generated raster imagery. Every path is authored by hand in SVG.
- Canvas: 108 × 108 viewBox (matches Android adaptive layers). Center (54, 54). Clock face ellipse rx 20.5, ry 14; extruded rim offset down 6.5; orbit ellipse rx 27.5, ry 24; arrowhead on the right pointing upward (counter-clockwise tangent). All essential geometry stays inside the 66 dp safe circle (radius 33 from center).
- Must survive at 24 px and 48 px, under circle, squircle and rounded-square masks, and as an Android 13+ monochrome themed icon.

## Approval rule (mandatory)
1. The first rendered iteration is shown to the user.
2. If the user gives feedback, revise the SVG geometry/weights and re-render.
3. Repeat until the user explicitly approves the icon.
4. Only the explicitly approved iteration is wired into the app as the final launcher icon and recorded in `docs/ICON.md`.

## Don't
- Don't use image-generation models or stock icon packs.
- Don't add a wordmark to the launcher icon; the app name belongs in the splash/About/README.
- Don't place important geometry outside the central safe circle.
- Don't make the clock look flat/2D or let the arrow direction become ambiguous; the whole disc must read as spinning back in 3D.
- Don't let the 3D rim, orbit arrow, or hands disappear at small sizes.

## Source files
- `tools/icon/datecloak-icon.svg` — master rounded-square icon.
- `tools/icon/datecloak-icon-round.svg` — circular variant.
- `tools/icon/datecloak-icon-monochrome.svg` — monochrome themed-icon source.
- `tools/icon/preview-sheet.svg` → `preview-sheet.png` — review sheet for user approval.
