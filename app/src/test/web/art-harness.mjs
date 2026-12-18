// ABOUTME: Runs art.html's shipped script in a vm with a recording canvas and a hand-driven clock.
// ABOUTME: Lets node tests draw any generative style frame by frame and inspect every canvas call.
import vm from "node:vm";
import { readFileSync } from "node:fs";
import { createHash } from "node:crypto";

const html = readFileSync(new URL("../../main/resources/web/art.html", import.meta.url), "utf8");
const script = /<script>([\s\S]*)<\/script>/.exec(html)[1];
const FRAME_MS = 1000 / 30;

// A canvas context that records every method call and property write, and rejects any argument
// that is NaN or infinite: on a real canvas those draw nothing and fail silently.
function recordingContext(log) {
  const gradient = { addColorStop(offset, color) { check("addColorStop", [offset, color]); log.push(["addColorStop", offset, color]); } };
  function check(name, args) {
    for (const a of args) {
      if (typeof a === "number" && !Number.isFinite(a)) throw new Error(`${name} received ${a}`);
    }
  }
  return new Proxy({}, {
    get(_, name) {
      return (...args) => {
        check(String(name), args);
        log.push([name, ...args.map((a) => (typeof a === "number" ? Math.round(a * 1000) / 1000 : a === gradient ? "gradient" : a))]);
        if (name === "createImageData") return { width: args[0], height: args[1], data: new Uint8ClampedArray(args[0] * args[1] * 4) };
        return /^create(Linear|Radial)Gradient$|^createPattern$/.test(name) ? gradient : undefined;
      };
    },
    set(_, name, value) {
      if (typeof value === "number" && !Number.isFinite(value)) throw new Error(`${String(name)} set to ${value}`);
      log.push(["=" + String(name), value === gradient ? "gradient" : value]);
      return true;
    },
  });
}

// Loads art.html for ?style=<style>&seed=<seed> and returns a driver: frame() draws the next frame
// one 30 fps tick later (or gapMs later), jump(ms) moves the clock without drawing, frames lists each
// frame's call count.
export function loadArt(style, seed) {
  const log = [];
  let clock = 1000, pending = null, frameStart = 0;
  const ctx = recordingContext(log);
  const canvas = { width: 0, height: 0, style: {}, getContext: () => ctx };
  // Off-screen canvases (watercolor's paper grain) record into the same log.
  const offscreen = () => ({ width: 0, height: 0, style: {}, getContext: () => ctx });
  const window = {
    location: { search: `?style=${style}&seed=${seed}` },
    innerWidth: 540, innerHeight: 960,
    performance: { now: () => clock },
    requestAnimationFrame: (cb) => { pending = cb; return 1; },
    addEventListener() {},
  };
  const document = {
    getElementById: () => canvas,
    createElement: () => offscreen(),
    documentElement: { clientWidth: 540, clientHeight: 960 },
  };
  vm.runInNewContext(script, { window, document });
  // Loading draws the first frame; everything logged so far belongs to it.
  const frames = [log.length];
  return {
    window,
    log,
    frame(gapMs = FRAME_MS) {
      clock += gapMs;
      frameStart = log.length;
      pending();
      frames.push(log.length - frameStart);
    },
    jump(ms) { clock += ms; },
    frames,
    digest() { return createHash("sha256").update(JSON.stringify(log)).digest("hex"); },
  };
}

// Draws n frames of a style and returns the per-frame call counts.
export function callCounts(style, seed, n) {
  const art = loadArt(style, seed);
  for (let i = 0; i < n; i++) art.frame();
  return art.frames;
}
