# Ode to Corruption Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add an "Ode to Corruption" NYT front-page style, after Colin Strohm's *Corruption of the Day*. It is a still on the phone page, and its look replaces the digital glitch in the Animated bursts. The phone page credits and links the artist, and the kit's Python twin is mirrored.

**Architecture:** One function, `corrupt(base, r, strength, y0, y1)`, is added beside the existing `glitch()` in `mobile.html` and as `corrupt(img, rng, strength, zone)` in `kit/nyt/nyt-frontpage.py`. It splits the page into C/M/Y ink plates, misregisters them, drags them sideways and smears them, then recombines them on yellowed paper. Both implement the same algorithm but don't produce the same pixels, because their RNGs differ. Tests are written first: Python `unittest` for the kit, and a `node --test` file that evaluates the shipped JS between marker comments.

**Tech Stack:** Vanilla ES5 in `mobile.html` (runs on phones; no build step). Python 3 + numpy + Pillow (+ pymupdf, imported by the kit). Node 22 `node:test`.

Spec: `docs/superpowers/specs/2026-12-18-ode-to-corruption-design.md`

**Commands used throughout**

- `PY` is a Python with the kit's packages: `pip3 install pymupdf pillow numpy`. On this laptop the scratch venv works: `PY=/private/tmp/claude-501/s/066336147877/scratchpad/cotd/venv/bin/python`.
- Python tests: `$PY -m unittest discover -s kit/nyt -p 'test_*.py' -v`
- JS tests: `node --test kit/nyt/test-mobile-corrupt.mjs`

---

### Task 1: Python `corrupt()` (kit twin), test first

**Files:**
- Create: `kit/nyt/test_nyt_frontpage.py`
- Modify: `kit/nyt/nyt-frontpage.py` (add helpers + `corrupt` after `glitch`)

- [ ] **Step 1: Write the failing tests**

```python
# ABOUTME: Tests for the kit's NYT front-page styles, chiefly the Ode to Corruption treatment.
# ABOUTME: Offline, on synthetic pages; needs the kit's packages (pymupdf, pillow, numpy).
import importlib.util
import os
import re
import subprocess
import sys
import unittest

import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "nyt-frontpage.py")
_spec = importlib.util.spec_from_file_location("nyt_frontpage", SCRIPT)
nyt = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(nyt)

PAPER = [255, 255, 209]          # bare paper after yellowing: the Y plate floored at 0.18 ink


def page(bars):
    """A white page with black bars across it, one per (y0, y1)."""
    a = np.full((nyt.H, nyt.W, 3), 255, np.uint8)
    for y0, y1 in bars:
        a[y0:y1, 100:nyt.W - 100] = 0
    return Image.fromarray(a)


def newspaper():
    return page([(y, y + 20) for y in range(40, nyt.H - 40, 60)])


def rng(seed):
    return np.random.default_rng(seed)


class CorruptTest(unittest.TestCase):
    def test_keeps_the_panel_size_and_mode(self):
        out = nyt.corrupt(newspaper(), rng(1))
        self.assertEqual(out.size, (nyt.W, nyt.H))
        self.assertEqual(out.mode, "RGB")

    def test_same_seed_renders_the_same_page(self):
        a = np.asarray(nyt.corrupt(newspaper(), rng(7)))
        b = np.asarray(nyt.corrupt(newspaper(), rng(7)))
        np.testing.assert_array_equal(a, b)

    def test_different_seeds_render_different_pages(self):
        a = np.asarray(nyt.corrupt(newspaper(), rng(7)))
        b = np.asarray(nyt.corrupt(newspaper(), rng(8)))
        self.assertFalse(np.array_equal(a, b))

    def test_zone_leaves_every_other_row_untouched(self):
        src = newspaper()
        out = nyt.corrupt(src, rng(3), strength=1.2, zone=(600, 1000))
        a, b = np.asarray(src), np.asarray(out)
        np.testing.assert_array_equal(a[:600], b[:600])
        np.testing.assert_array_equal(a[1000:], b[1000:])
        self.assertFalse(np.array_equal(a[600:1000], b[600:1000]))

    def test_plates_do_not_wrap_around(self):
        src = page([(0, 50)])     # the only ink is at the very top
        for seed in range(5):
            b = np.asarray(nyt.corrupt(src, rng(seed)))
            self.assertTrue((b[400:] == PAPER).all(), "ink reached the bottom with seed %d" % seed)

    def test_misregistration_leaves_colour(self):
        b = np.asarray(nyt.corrupt(newspaper(), rng(2))).astype(int)
        strong = (b.max(axis=2) - b.min(axis=2)) > 150
        self.assertGreater(strong.mean(), 0.02)


class StyleChoiceTest(unittest.TestCase):
    def test_corrupt_is_a_style_choice(self):
        r = subprocess.run([sys.executable, SCRIPT, "--help"], capture_output=True, text=True, check=True)
        self.assertRegex(r.stdout, re.compile(r"--style \{[^}]*\bcorrupt\b"))


if __name__ == "__main__":
    unittest.main()
```

- [ ] **Step 2: Run them and see them fail**

Run: `$PY -m unittest discover -s kit/nyt -p 'test_*.py' -v`
Expected: six `CorruptTest` errors with `AttributeError: module 'nyt_frontpage' has no attribute 'corrupt'`, and `StyleChoiceTest` failing because the regex doesn't match.

- [ ] **Step 3: Implement `corrupt` in the kit** (insert after `glitch`, before `make_gif`)

```python
# ---------------------------------------------------------------- ode to corruption
def _smooth_walk(rng, n, step, scale):
    """A slow random curve n long, eased between knots: the page drifting under a scanner head."""
    knots = rng.normal(0, scale, n // step + 2)
    t = np.arange(n) / step
    i = np.floor(t).astype(int)
    f = (1 - np.cos(np.pi * (t - i))) / 2
    return knots[i] * (1 - f) + knots[i + 1] * f


def _shift(plate, dy, dx):
    """Move a plate without wrapping: what slides off is gone, what slides in is bare paper."""
    h, w = plate.shape
    out = np.zeros_like(plate)
    if abs(dy) >= h or abs(dx) >= w:
        return out
    ys, yd = (slice(0, h - dy), slice(dy, h)) if dy >= 0 else (slice(-dy, h), slice(0, h + dy))
    xs, xd = (slice(0, w - dx), slice(dx, w)) if dx >= 0 else (slice(-dx, w), slice(0, w + dx))
    out[yd, xd] = plate[ys, xs]
    return out


def corrupt(img, rng, strength=1.0, zone=None):
    """Ode to Corruption, after Colin Strohm's Corruption of the Day (2017-2021, arttarrat.com/cotd):
    the page's C, M and Y ink plates printed out of register, dragged under a scanner and smeared,
    on yellowed paper. zone=(y0, y1) confines it to one strip; every other row is left as it was."""
    full = np.asarray(img).copy()
    y0, y1 = zone or (0, full.shape[0])
    ink = 1 - full[y0:y1].astype(np.float32) / 255
    ink = np.clip(ink * 1.15, 0, 1) ** 1.6                    # text keeps full ink, photo midtones lighten
    h, w, _ = ink.shape
    out = np.empty_like(ink)

    # misregistration plus scanner drag, one plate at a time
    spread = int(rng.integers(45, 96)) * strength
    xw = np.linspace(0, 1, w) ** 1.5                          # the drag grows toward one edge
    for k, c in enumerate(rng.permutation(3)):
        dy = int(round((k - 1) * spread)) + int(rng.integers(-12, 13))
        dx = int(rng.integers(-18, 19))
        plate = _shift(ink[:, :, c], dy, dx)
        weight = xw[::-1] if rng.random() < 0.5 else xw
        drift = _smooth_walk(rng, h, int(rng.integers(40, 121)), rng.uniform(6, 26) * strength)
        cols = np.clip(np.round(np.arange(w)[None, :] - drift[:, None] * weight[None, :]).astype(int), 0, w - 1)
        out[:, :, c] = np.take_along_axis(plate, cols, axis=1)

    # smears: a band of one plate dragged sideways (running mean over the last kw columns)
    for _ in range(int(rng.integers(2, 5))):
        bh = min(int(rng.integers(12, 91)), h)
        y = int(rng.integers(0, h - bh + 1))
        x0 = int(rng.integers(0, w // 2))
        x1 = min(w, x0 + int(w * rng.uniform(0.2, 0.6)))
        c = int(rng.integers(0, 3))
        kw = int(rng.integers(30, 161))
        band = out[y:y + bh, x0:x1, c]
        cs = np.cumsum(np.pad(band, ((0, 0), (kw, 0)), mode="edge"), axis=1)
        out[y:y + bh, x0:x1, c] = (cs[:, kw:] - cs[:, :-kw]) / kw

    out[:, :, 2] = np.maximum(out[:, :, 2], 0.18)              # yellowed paper
    full[y0:y1] = np.round((1 - np.clip(out, 0, 1)) * 255).astype(np.uint8)
    return Image.fromarray(full)
```

- [ ] **Step 4: Run the tests.** All six `CorruptTest` tests should pass, and `StyleChoiceTest` still fails (Task 2 fixes it).

Run: `$PY -m unittest discover -s kit/nyt -p 'test_*.py' -v`

- [ ] **Step 5: Commit**

```bash
git add kit/nyt/test_nyt_frontpage.py kit/nyt/nyt-frontpage.py
git commit -m "Kit: Ode to Corruption treatment for the NYT front page"
```

### Task 2: Kit `--style corrupt`, GIF bursts, credit

**Files:**
- Modify: `kit/nyt/nyt-frontpage.py` (docstring; `make_gif`; `main` choices and dispatch)

- [ ] **Step 1: Make the change**

- Docstring style list becomes:
  ```
    clean    a sharp still JPEG
    glitch   a single glitched JPEG
    corrupt  "Ode to Corruption": a still after Colin Strohm's Corruption of the Day
             (2017-2021), https://arttarrat.com/cotd
    gif      an animated GIF: the clean page holds, then short bursts of corruption (default)
  ```
- `make_gif`: `frames.append(glitch(img, rng, ...))` becomes `frames.append(corrupt(img, rng, ...))`, with the same arguments.
- `main`: `choices=["clean", "glitch", "corrupt", "gif"]`, plus a branch:
  ```python
      elif args.style == "corrupt":
          ext, blob = "jpg", _jpeg(corrupt(page, np.random.default_rng(seed)))
  ```

- [ ] **Step 2: Run the tests.** All seven should pass.

- [ ] **Step 3: Commit:** `git commit -am "Kit: --style corrupt, and the GIF bursts corrupt"`

### Task 3: JS `corrupt()` in mobile.html, test first

**Files:**
- Create: `kit/nyt/test-mobile-corrupt.mjs`
- Modify: `app/src/main/resources/web/mobile.html`: wrap `rng32`/`rint`/`rnorm` in markers and add `smoothWalk` + `corrupt` before `// corrupt:end`, ahead of `glitch`.

- [ ] **Step 1: Write the failing test**

```js
// ABOUTME: Tests the phone page's Ode to Corruption front-page treatment; run with `node --test`.
// ABOUTME: Evaluates the shipped code between the corrupt:begin/end markers in mobile.html on a synthetic page.
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const html = readFileSync(new URL("../../app/src/main/resources/web/mobile.html", import.meta.url), "utf8");
const block = /\/\/ corrupt:begin\n([\s\S]*?)\/\/ corrupt:end/.exec(html);
const W = 400, H = 640;
const PAPER = [255, 255, 209];
const lib = block && new Function("W", "H", block[1] + "\nreturn {corrupt: corrupt, rng32: rng32};")(W, H);

function page(bars) {
  const a = new Uint8ClampedArray(W * H * 4).fill(255);
  for (const [y0, y1] of bars) for (let y = y0; y < y1; y++) for (let x = 40; x < W - 40; x++) {
    const p = (y * W + x) * 4; a[p] = a[p + 1] = a[p + 2] = 0;
  }
  return a;
}
const newspaper = () => page(Array.from({ length: 14 }, (_, i) => [40 + i * 40, 52 + i * 40]));
const run = (src, seed, strength = 1, y0 = 0, y1 = H) => lib.corrupt(src, lib.rng32(seed), strength, y0, y1);
const rows = (a, y0, y1) => a.subarray(y0 * W * 4, y1 * W * 4);

test("mobile.html carries the corrupt block", () => assert.ok(block, "no // corrupt:begin … // corrupt:end"));

test("keeps the page size and every alpha byte", () => {
  const out = run(newspaper(), 1);
  assert.equal(out.length, W * H * 4);
  for (let p = 3; p < out.length; p += 4) assert.equal(out[p], 255);
});

test("same seed renders the same page; another seed does not", () => {
  assert.deepEqual(run(newspaper(), 7), run(newspaper(), 7));
  assert.notDeepEqual(run(newspaper(), 7), run(newspaper(), 8));
});

test("a zone leaves every other row untouched", () => {
  const src = newspaper(), out = run(src, 3, 1.2, 200, 440);
  assert.deepEqual(rows(out, 0, 200), rows(src, 0, 200));
  assert.deepEqual(rows(out, 440, H), rows(src, 440, H));
  assert.notDeepEqual(rows(out, 200, 440), rows(src, 200, 440));
});

test("plates do not wrap around", () => {
  const src = page([[0, 30]]);
  for (let seed = 0; seed < 5; seed++) {
    const out = run(src, seed);
    for (let p = 250 * W * 4; p < out.length; p += 4)
      assert.deepEqual([out[p], out[p + 1], out[p + 2]], PAPER, `ink at byte ${p} with seed ${seed}`);
  }
});

test("misregistration leaves colour", () => {
  const out = run(newspaper(), 2);
  let strong = 0;
  for (let p = 0; p < out.length; p += 4)
    if (Math.max(out[p], out[p + 1], out[p + 2]) - Math.min(out[p], out[p + 1], out[p + 2]) > 150) strong++;
  assert.ok(strong / (W * H) > 0.02, `only ${strong} strongly coloured pixels`);
});
```

- [ ] **Step 2: Run it and see it fail**

Run: `node --test kit/nyt/test-mobile-corrupt.mjs`
Expected: the first test fails with "no // corrupt:begin …", and the rest fail on `lib` being null.

- [ ] **Step 3: Implement.** In `mobile.html`, put `// corrupt:begin` on the line before `function rng32`, then insert after `function rnorm…`:

```js
  // Ode to Corruption, after Colin Strohm's Corruption of the Day (2017–2021, arttarrat.com/cotd):
  // the page's C, M and Y ink plates printed out of register, dragged under a scanner and smeared, on
  // yellowed paper. Rows outside [y0, y1) and every alpha byte are left as they were. Twin of corrupt()
  // in nyt-frontpage.py: the same algorithm, not the same pixels (different RNGs).
  function smoothWalk(r, n, step, scale){ // a slow random curve n long, eased between knots
    var knots = [], i, out = new Float32Array(n);
    for (i = 0; i < Math.floor(n / step) + 2; i++) knots.push(rnorm(r) * scale);
    for (i = 0; i < n; i++) { var t = i / step, k = Math.floor(t), f = (1 - Math.cos(Math.PI * (t - k))) / 2; out[i] = knots[k] * (1 - f) + knots[k + 1] * f; }
    return out;
  }
  function corrupt(base, r, strength, y0, y1){
    var d = new Uint8ClampedArray(base), h = y1 - y0, n = W * h, c, i, k, x, y, p, q;
    var ink = [new Float32Array(n), new Float32Array(n), new Float32Array(n)];
    for (y = 0; y < h; y++) for (x = 0; x < W; x++) { // text keeps full ink, photo midtones lighten
      p = ((y0 + y) * W + x) * 4; q = y * W + x;
      for (c = 0; c < 3; c++) ink[c][q] = Math.pow(Math.min(1, (1 - base[p + c] / 255) * 1.15), 1.6);
    }
    var order = [0, 1, 2], out = [];
    for (i = 2; i > 0; i--) { k = rint(r, 0, i + 1); c = order[i]; order[i] = order[k]; order[k] = c; }
    var spread = rint(r, 45, 96) * strength, xw = new Float32Array(W);
    for (x = 0; x < W; x++) xw[x] = Math.pow(x / (W - 1), 1.5); // the drag grows toward one edge
    for (k = 0; k < 3; k++) { // misregistration plus scanner drag, one plate at a time
      c = order[k];
      var dy = Math.round((k - 1) * spread) + rint(r, -12, 13), dx = rint(r, -18, 19), flip = r() < 0.5;
      var drift = smoothWalk(r, h, rint(r, 40, 121), (6 + r() * 20) * strength), src = ink[c], plate = new Float32Array(n);
      for (y = 0; y < h; y++) {
        var sy = y - dy; if (sy < 0 || sy >= h) continue; // slid in from outside the zone: bare paper
        for (x = 0; x < W; x++) {
          var sx = Math.min(W - 1, Math.max(0, Math.round(x - drift[y] * xw[flip ? W - 1 - x : x]))) - dx;
          if (sx >= 0 && sx < W) plate[y * W + x] = src[sy * W + sx];
        }
      }
      out[c] = plate;
    }
    var smears = rint(r, 2, 5);
    for (i = 0; i < smears; i++) { // a band of one plate dragged sideways (running mean over kw columns)
      var bh = Math.min(rint(r, 12, 91), h), by = rint(r, 0, h - bh + 1), x0 = rint(r, 0, Math.floor(W / 2));
      var x1 = Math.min(W, x0 + Math.floor(W * (0.2 + r() * 0.4))), pl = out[rint(r, 0, 3)], kw = rint(r, 30, 161);
      for (y = by; y < by + bh; y++) {
        var seg = pl.slice(y * W + x0, y * W + x1), s = seg[0] * kw;
        for (x = 0; x < seg.length; x++) { s += seg[x] - (x >= kw ? seg[x - kw] : seg[0]); pl[y * W + x0 + x] = s / kw; }
      }
    }
    for (y = 0; y < h; y++) for (x = 0; x < W; x++) { // recombine on yellowed paper
      q = y * W + x; p = ((y0 + y) * W + x) * 4;
      d[p] = 255 * (1 - Math.min(1, out[0][q])); d[p + 1] = 255 * (1 - Math.min(1, out[1][q]));
      d[p + 2] = 255 * (1 - Math.min(1, Math.max(0.18, out[2][q])));
    }
    return d;
  }
  // corrupt:end
```

Note that the Python `_shift` then `cols` order is shift first and then sample the shifted plate at the warped column. That is exactly `src[sy][clip(warped) - dx]` above, so the two match.

- [ ] **Step 4: Run it and see it pass**

Run: `node --test kit/nyt/test-mobile-corrupt.mjs`. Expected: 6 pass, 0 fail.

- [ ] **Step 5: Commit:** `git commit -m "Phone page: corrupt() for the NYT front page, with a node test"` (add both files)

### Task 4: Wire the style, the bursts and the credit into the phone page

**Files:** `app/src/main/resources/web/mobile.html`

- [ ] **Step 1: Markup** (`#nytCard`): add a button between Glitch and Animated, and a credit line after the `.seg` div:

```html
        <button data-style="corrupt">Ode to Corruption</button>
```
```html
      <p id="nytCredit" hidden>After Colin Strohm’s <i>Corruption of the Day</i> (2017–2021) — <a href="https://arttarrat.com/cotd" target="_blank" rel="noopener">arttarrat.com</a></p>
```

- [ ] **Step 2: Credit visibility.** In `renderNytStyle`, append `$("nytCredit").hidden = nytStyle !== "corrupt" && nytStyle !== "gif";`

- [ ] **Step 3: The still.** In `frontPage`, replace the `if (style === "glitch") {…}` block with:

```js
        var still = style === "glitch" ? glitch(base.data, rng32(seed), 1.3, 0, H)
                  : style === "corrupt" ? corrupt(base.data, rng32(seed), 1, 0, H) : null;
        if (still) { canvas.getContext("2d").putImageData(new ImageData(still, W, H), 0, 0); return toJpeg(canvas); }
```

- [ ] **Step 4: The bursts.** In `makeGif`, the two `glitch(base, gr, …)` calls become `corrupt(base, gr, …)` with the same arguments.

- [ ] **Step 5: Run both test suites.** Expected: all pass. Then run `./gradlew testDebugUnitTest` (the web page ships as a resource, so make sure nothing in the JVM suite reads it and now breaks). Expected: BUILD SUCCESSFUL.

- [ ] **Step 6: Commit:** `git commit -am "Phone page: Ode to Corruption style, corruption in the Animated bursts, artist credit"`

### Task 5: README and verification by eye

- [ ] **Step 1: README.md:86–87** becomes:

```
- **The New York Times front page.** Today's print front page: clean, glitched, as *Ode to
  Corruption* (after Colin Strohm's [Corruption of the Day](https://arttarrat.com/cotd), 2017–2021),
  or as an animated GIF that flashes it. Your phone fetches and renders it, and it replaces yesterday's.
```

- [ ] **Step 2: Render today's page through the kit** (`$PY kit/nyt/nyt-frontpage.py --style corrupt --out <scratch>`, then `--style gif`) and look at both. Do the same for the phone page: open `mobile.html` from the frame (`http://192.168.4.33:8080/` once 2.0.20 is installed, or a local static server for a layout-only check), and screenshot the NYT card with Ode to Corruption selected. Check that the 4 buttons fit and that the credit appears and links correctly.

- [ ] **Step 3: Commit:** `git commit -am "README: Ode to Corruption"`
