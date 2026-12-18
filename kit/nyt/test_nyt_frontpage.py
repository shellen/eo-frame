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
