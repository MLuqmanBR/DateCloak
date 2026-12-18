# DateCloak Icon Log

## Source provenance
- All icon geometry is hand-authored SVG in `tools/icon/`; no image-generation models, no stock icons, no traced bitmaps.
- Master: `tools/icon/datecloak-icon.svg` (108 × 108 viewBox, rounded-square background).
- Round: `tools/icon/datecloak-icon-round.svg`.
- Monochrome: `tools/icon/datecloak-icon-monochrome.svg`.
- Preview sheet: `tools/icon/preview-sheet.svg` → `tools/icon/preview-sheet.png` (1200 × 800).

## Iteration 1 — rejected by user
- Concept: “The Veiled Clock” — ivory 2D clock ring with a cloak ribbon crossing the dial.
- User feedback: rejected; asked for a 3D clock that looks mid-spin/about to spin, with a ring around it showing left-to-right rewind direction, and the **entire clock** spinning backwards instead of a cloth/veil.

## Iteration 2 — “3D Rewind Orbit” — APPROVED
- Concept: a thick 3D clock disc, foreshortened into an ellipse and tilted mid-spin, with a visible extruded rim and soft shadow. A counter-clockwise orbit arrow wraps around it: starts left, sweeps through the bottom from left to right, rises to an upward cyan arrowhead on the right. Motion-echo arcs trail the disc on the left.
- User approval: **“Perfect”** (2026-12-18). Icon approved for final launcher assets.
- Final assets generated in Task 1.5:
  - Legacy mipmaps: `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png` (48, 72, 96, 144, 192 px) and `ic_launcher_round.png` (same sizes), rendered from SVG via `scripts/render_android_icons.sh`.
  - Release icon: `assets/store/icon-512.png` (512 px).
  - Adaptive background: `res/drawable/ic_launcher_background.xml` (Midnight→Deep Indigo vector gradient).
  - Adaptive foreground: `res/drawable/ic_launcher_foreground.xml` (extruded clock, orbit arrow, shadow, echoes; aapt gradients).
  - Monochrome themed icon: `res/drawable/ic_launcher_monochrome.xml`.
  - Adaptive XML: `mipmap-anydpi-v26/ic_launcher.xml` + `ic_launcher_round.xml`; `mipmap-anydpi-v33/ic_launcher.xml` + `ic_launcher_round.xml` (with `<monochrome>`).
  - Splash theme: `Theme.DateCloak.Splash` with `windowSplashScreenBackground=@color/ic_launcher_background`, `windowSplashScreenAnimatedIcon=@mipmap/ic_launcher`; `MainActivity` calls `installSplashScreen()`.
- Validation:
  - `magick identify` confirms exact PNG dimensions; all mipmaps and the 512 px icon exist.
  - `aapt2 dump resources` confirms mipmap densities plus anydpi-v26 and anydpi-v33 entries; build succeeds.
  - `./scripts/check.sh` (`testDebugUnitTest`, `assembleDebug`, `lintDebug`) → BUILD SUCCESSFUL.
  - Contrast ratios: Ivory `#F7F2E8` on Midnight `#0B1026` = **16.86:1**; Aqua `#5EEAD4` on Midnight = **12.72:1**; Cloak Violet `#6D5DF6` on Midnight = **4.07:1**; Soft Violet `#8B7CF6` on Midnight = **5.65:1**; Ivory on face `#1B2455` = **13.16:1**.
  - Preview sheet and 512 px icon reviewed with vision: no clipping or layout bugs; large/medium sizes read as a 3D spinning-clock rewind; tiny sizes lose fine detail (documented limitation).

## Palette
Midnight `#0B1026`, Deep Indigo `#16245C`, Ivory `#F7F2E8`, Cloak Violet `#6D5DF6`, Soft Violet `#8B7CF6`, Aqua `#5EEAD4`, White `#FFFFFF`.

## Approval rule
The approved icon is the only source for launcher assets. Any future icon change must go back through the same user-approval loop.
