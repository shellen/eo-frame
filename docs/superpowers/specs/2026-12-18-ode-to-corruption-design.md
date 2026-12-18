# Ode to Corruption — NYT front-page style

## Why

The phone page can put today's New York Times front page on the frame as Clean, Glitch or Animated.
Electric Objects once carried *Corruption of the Day* by Colin Strohm (https://arttarrat.com/cotd).
From January 2017 to January 2021 he distorted each day's Times front page "either by moving it in a
scanner, or through scripted distortions in Processing or Photoshop." The look is misregistered
print plates: cyan, magenta and yellow copies of the masthead and headlines, columns that wobble as if
the page moved under the scanner head, smeared photos and yellowed paper. Our Glitch is a different,
digital look: a 2–6 px RGB split, sideways-torn bands, datamosh blocks and dark scanlines.

"Ode to Corruption" adds a homage to his piece, credited and linked to his site. It is a new look made
by our own code, not a copy of his images. He published no algorithm, so the look is matched by eye
against one of his 2017 pages.

## What changes

### 1. A fourth style, "Ode to Corruption" (still JPEG)

- `app/src/main/resources/web/mobile.html`, the NYT card: the style buttons become
  **Clean / Glitch / Ode to Corruption / Animated**. The style key is `corrupt`, and the file is
  `nyt-frontpage-<day>-corrupt.jpg`. Clean and Glitch are unchanged. The name-to-label code already
  reads only the date out of `nyt-frontpage-*` names, so it needs no change.
- The style is remembered in `localStorage` like the others.

### 2. `corrupt(base, r, strength, y0, y1)`

The same call shape as the existing `glitch()`: it takes the page's RGBA bytes, a seeded RNG, a
strength, and a zone of rows, and returns new bytes. Pixels outside `[y0, y1)` are byte-identical to
the input. Alpha stays as it was everywhere. Width and height come from the page passed in (`W`/`H` in
the page, the array's shape in Python). Within the zone:

1. **Ink plates.** Treat C = 1−R, M = 1−G and Y = 1−B as three ink plates. A density curve
   `clip(ink × 1.15)^1.6` keeps text at full ink and lightens photo midtones.
2. **Misregistration.** A random order of the three plates is shifted vertically by −spread, 0 and
   +spread, where spread is 45–95 px × strength, plus up to ±12 px jitter and up to ±18 px
   sideways. **No wrap-around:** content shifted out of the zone is dropped, and what shifts in is
   bare paper (no ink). Plates read their content only from inside the zone, so a strip never pulls
   rows from outside it.
3. **Scanner drag.** Each plate's rows shift sideways by a smooth random curve: knots every
   40–120 rows with cosine easing, amplitude 6–26 px × strength. The shift is weighted by
   `(x/W)^1.5`, mirrored at random per plate, so the wobble grows toward one edge of the page.
4. **Smears.** 2–4 bands, each 12–90 rows tall, in one plate: a horizontal running mean 30–160 px
   wide over an x-span that starts in the left half of the page and covers 20–60% of its width
   (clipped at the edge), like a dragged scan.
5. **Yellowed paper.** The Y plate is floored at 0.18 ink, then the plates are recombined to RGB.

Determinism: seeded from the date (`YYYYMMDD`), as today, so a given day always renders the same.
The full-page still uses strength 1.

### 3. Animated: corruption bursts

`makeGif` keeps its timing plan unchanged: the clean page holds, then 3 bursts of 3–7 short frames
in a 260–560 px strip, with clean holds between. Each burst frame is now
`corrupt(base, r, strength, zone)` instead of `glitch(...)`. The shared GIF palette is sampled from
the clean page plus the first burst frame, as now, so it carries the saturated C/M/Y. Unchanged
pixels stay transparent, so a frame still costs only its strip. The paper yellowing and the
density curve apply only inside the strip, so each burst flashes a yellower, lighter strip against
the white page. That is intended: it is the moment of corruption.

### 4. Credit (phone page only)

Under the style buttons, shown while Ode to Corruption or Animated is selected (Animated flashes the
same look):

> After Colin Strohm's *Corruption of the Day* (2017–2021) — arttarrat.com

linking to `https://arttarrat.com/cotd` (his project page on his site), opening in a new tab. The
rendered image carries no credit.

### 5. The kit twin — `kit/nyt/nyt-frontpage.py`

`mobile.html` calls its glitch a "Mirror of nyt-frontpage.py", so the kit gets the same change:

- `corrupt(img, rng, strength=1.0, zone=None)`: the same algorithm in numpy. It is not the same
  output, because the JS uses mulberry32 and Python uses numpy's `default_rng`, so no test compares
  the two pixel for pixel.
- `--style corrupt` writes the still.
- `make_gif` bursts use `corrupt`.
- The module docstring credits Colin Strohm and the URL.

The kit's own file naming (`nyt-frontpage-<day>.<ext>`, no style in the name) is unchanged.

### 6. README

The front-page line in `README.md` names the new style and the credit.

## Not changing

- The frame-side Java and web server, and how the page is fetched and rendered from the PDF.
- The upload flow and the "replace yesterday's page" logic.
- Clean, Glitch and their output.

## Testing (written before the code)

Nothing tests either file today.

- **Python:** `kit/nyt/test_nyt_frontpage.py`, stdlib `unittest`, run with a Python that has the
  kit's documented packages (`pip3 install pymupdf pillow numpy`). The kit file has a hyphen in its
  name, so the test loads it with `importlib.util.spec_from_file_location`. It uses a synthetic
  full-size page (white, with black bars) and no network. It checks:
  - `corrupt` returns 1080×1920 RGB.
  - The same seed gives identical output, and different seeds give different output.
  - With a zone, every pixel outside it is unchanged.
  - No wrap-around: a page whose only ink is a bar at the very top gets no ink in the bottom rows.
  - The output actually has misregistered colour (pixels that are neither grey nor paper).
  - `--style corrupt` is an accepted choice: the script's `--help` output, run as a subprocess,
    lists it.
- **JS:** `kit/nyt/test-mobile-corrupt.mjs`, run with `node --test`, no dependencies. It reads
  `mobile.html`, takes the code between `// corrupt:begin` and `// corrupt:end`, and evaluates it
  with `W`/`H` passed in. The markers enclose the shipped `rng32`/`rint`/`rnorm` helpers as well as
  `corrupt`, so the test exercises the real RNG. The synthetic page is 400×640: tall enough that the
  45–95 px spread and the drag knots can't make the zone and no-wrap checks pass trivially. It runs
  the same checks: shape, determinism, zone confinement, no wrap, and colour present. This tests the shipped code without adding a file the
  frame's web server would have to serve.
- **By eye:** render today's front page through both, compare with the reference, and check the
  phone page's 4-button bar and credit line in a screenshot.
