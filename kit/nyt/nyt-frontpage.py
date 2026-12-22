#!/usr/bin/env python3
"""Daily New York Times print front page for an Electric Objects frame, optionally glitched or corrupted.

Downloads today's front-page scan (falls back up to 3 days if it isn't published yet), renders
it at the frame's 1080x1920, and writes one of:

  clean    a sharp still JPEG
  glitch   a single glitched JPEG
  corrupt  "Ode to Corruption": a still after Colin Strohm's Corruption of the Day
           (2017-2021), https://arttarrat.com/cotd
  gif      an animated GIF: the clean page holds, then short bursts of corruption (default)

--style takes one style or several, comma-separated, and writes one file per style. With
--frame IP it uploads them to the frame's web page and removes earlier days' front pages, so only
today's are ever in rotation.

  pip3 install pymupdf pillow numpy
  python3 nyt-frontpage.py --style gif --frame 192.168.1.50
  python3 nyt-frontpage.py --style clean,corrupt,glitch --frame 192.168.1.50

For personal, at-home display. The scan is the Times' copyrighted work; don't republish it.
"""
import argparse
import datetime as dt
import io
import json
import os
import random
import sys
import urllib.parse
import urllib.request
import uuid

import numpy as np
import pymupdf
from PIL import Image, ImageFilter

W, H = 1080, 1920
URL = "https://static01.nyt.com/images/{d:%Y/%m/%d}/nytfrontpage/scan.pdf"
PREFIX = "nyt-frontpage-"
UA = {"User-Agent": "Mozilla/5.0 (frame front page fetcher)"}


# ---------------------------------------------------------------- fetch + render
def fetch_pdf(day=None, back=3):
    start = day or dt.date.today()
    for i in range(back + 1):
        d = start - dt.timedelta(days=i)
        try:
            with urllib.request.urlopen(urllib.request.Request(URL.format(d=d), headers=UA), timeout=30) as r:
                data = r.read()
            if data[:4] == b"%PDF":
                return d, data
        except Exception:
            pass  # not published yet (S3 answers 403) or a network blip: try the day before
    sys.exit("No front page found for %s or the %d days before." % (start, back))


def render(pdf_bytes):
    page = pymupdf.open(stream=pdf_bytes, filetype="pdf")[0]
    zoom = max(W / page.rect.width, H / page.rect.height)      # cover the panel
    pix = page.get_pixmap(matrix=pymupdf.Matrix(zoom, zoom), alpha=False)
    img = Image.frombytes("RGB", (pix.width, pix.height), pix.samples)
    left, top = (img.width - W) // 2, (img.height - H) // 2
    return img.crop((left, top, left + W, top + H))


# ---------------------------------------------------------------- glitch
def glitch(img, rng, strength=1.0, zone=None):
    """Channel split, displaced horizontal bands, a few datamosh blocks, scanlines.
    zone=(y0, y1) confines it to one strip, which also lets the GIF store only that strip."""
    full = np.asarray(img).copy()
    y0, y1 = zone or (0, full.shape[0])
    a = full[y0:y1]
    h, w, _ = a.shape

    # RGB split across the whole frame, small
    s = int(rng.integers(2, 6) * strength)
    a[:, :, 0] = np.roll(a[:, :, 0], -s, axis=1)
    a[:, :, 2] = np.roll(a[:, :, 2], s, axis=1)

    # displaced bands
    for _ in range(int(rng.integers(4, 14) * strength)):
        bh = int(rng.integers(4, min(90, h // 3)))
        y = int(rng.integers(0, h - bh))
        dx = int(rng.normal(0, 60 * strength))
        band = a[y:y + bh]
        band[:] = np.roll(band, dx, axis=1)
        if rng.random() < 0.35:                               # extra channel tear inside the band
            c = int(rng.integers(0, 3))
            band[:, :, c] = np.roll(band[:, :, c], int(rng.integers(-30, 30)), axis=1)
        if rng.random() < 0.08:                               # rare inverted strip
            band[:] = 255 - band

    # datamosh blocks: copy a nearby block onto itself, offset
    for _ in range(int(rng.integers(0, 5) * strength)):
        bw, bh = int(rng.integers(60, 400)), int(rng.integers(20, 160))
        x, y = int(rng.integers(0, w - bw)), int(rng.integers(0, h - bh))
        sx = min(max(0, x + int(rng.integers(-120, 120))), w - bw)
        sy = min(max(0, y + int(rng.integers(-40, 40))), h - bh)
        a[y:y + bh, x:x + bw] = a[sy:sy + bh, sx:sx + bw]

    # scanlines
    a[::3] = (a[::3].astype(np.int16) * 0.86).astype(np.uint8)
    return Image.fromarray(full)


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


def make_gif(img, seed):
    """Clean page holds for a while, then a burst; GIF per-frame durations keep frames few, so the
    file stays small and the 2016-era board decodes it smoothly."""
    rng = np.random.default_rng(seed)
    frames, durations = [img], [6000]
    for burst in range(3):
        zh = int(rng.integers(260, 560))
        zy = int(rng.integers(0, H - zh))
        for k in range(int(rng.integers(3, 7))):
            j = int(rng.integers(-40, 40))                    # the strip jitters a little per frame
            zone = (max(0, zy + j), min(H, zy + zh + j))
            frames.append(corrupt(img, rng, strength=float(rng.uniform(0.5, 1.6)), zone=zone))
            durations.append(int(rng.integers(50, 110)))
        frames.append(img)
        durations.append(int(rng.integers(2500, 7000)))
    # one shared palette from the clean page plus a corruption frame keeps colors stable between frames
    sample = Image.new("RGB", (W, H * 2)); sample.paste(img, (0, 0)); sample.paste(frames[1], (0, H))
    pal = sample.quantize(colors=256, method=Image.Quantize.MEDIANCUT)
    q = [f.quantize(palette=pal, dither=Image.Dither.NONE) for f in frames]
    buf = io.BytesIO()
    q[0].save(buf, "GIF", save_all=True, append_images=q[1:], duration=durations, loop=0,
              optimize=False, disposal=1)
    return buf.getvalue()


# ---------------------------------------------------------------- frame upload
def frame_request(base, path, data=None, ctype=None, method=None):
    req = urllib.request.Request(base + path, data=data, method=method)
    if ctype:
        req.add_header("Content-Type", ctype)
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.loads(r.read() or b"null")


STYLES = ["clean", "glitch", "corrupt", "gif"]


def styles(text):
    """--style value: one style or several, comma-separated."""
    chosen = [s.strip() for s in text.split(",") if s.strip()]
    bad = [s for s in chosen if s not in STYLES]
    if bad or not chosen:
        raise argparse.ArgumentTypeError("unknown style %s (choose from %s)" % (", ".join(bad) or "''", ", ".join(STYLES)))
    return chosen


def file_name(day, style):
    """Named like the phone page's, so the two never upload the same page twice."""
    return "%s%s-%s.%s" % (PREFIX, day.isoformat(), style, "gif" if style == "gif" else "jpg")


def stale(names, day):
    """Front pages on the frame from any day other than this one."""
    today = PREFIX + day.isoformat()
    return [n for n in names if n.startswith(PREFIX) and not n.startswith(today)]


def upload(ip, day, pages):
    """Uploads whichever of pages ({name: bytes}) the frame lacks, then removes other days' pages."""
    base = ("http://%s:8080" % ip if ":" not in ip else "http://%s" % ip)
    on_frame = [f["name"] for f in frame_request(base, "/files")]
    for name, blob in pages.items():
        if name in on_frame:
            print("%s is already on the frame" % name)
            continue
        b = uuid.uuid4().hex
        body = (("--%s\r\nContent-Disposition: form-data; name=\"file\"; filename=\"%s\"\r\n"
                 "Content-Type: application/octet-stream\r\n\r\n" % (b, name)).encode()
                + blob + ("\r\n--%s--\r\n" % b).encode())
        frame_request(base, "/upload", body, "multipart/form-data; boundary=" + b, "POST")
        print("uploaded %s to %s" % (name, ip))
    old = stale(on_frame, day)
    for n in old:
        frame_request(base, "/files/%s/delete" % urllib.parse.quote(n), b"", None, "POST")
    if old:
        print("removed %d older front page(s)" % len(old))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--style", type=styles, default=["gif"], metavar="{%s}" % ",".join(STYLES),
                    help="one style, or several comma-separated (e.g. clean,corrupt,glitch); default gif")
    ap.add_argument("--date", help="YYYY-MM-DD (default: today, falling back to earlier days)")
    ap.add_argument("--frame", metavar="IP", help="upload to this frame and replace yesterday's pages")
    ap.add_argument("--out", default=".", help="folder to also save the files in (default: here)")
    args = ap.parse_args()

    day, pdf = fetch_pdf(dt.date.fromisoformat(args.date) if args.date else None)
    page = render(pdf)
    seed = int(day.strftime("%Y%m%d"))                         # same day -> same glitches
    pages = {}
    for style in args.style:
        if style == "clean":
            blob = _jpeg(page)
        elif style == "glitch":
            blob = _jpeg(glitch(page, np.random.default_rng(seed), 1.3))
        elif style == "corrupt":
            blob = _jpeg(corrupt(page, np.random.default_rng(seed)))
        else:
            blob = make_gif(page, seed)
        name = file_name(day, style)
        path = os.path.join(args.out, name)
        with open(path, "wb") as f:
            f.write(blob)
        print("front page for %s -> %s (%d KB)" % (day, path, len(blob) // 1024))
        pages[name] = blob
    if args.frame:
        upload(args.frame, day, pages)


def _jpeg(img):
    buf = io.BytesIO()
    img.save(buf, "JPEG", quality=90, optimize=True)
    return buf.getvalue()


if __name__ == "__main__":
    main()
