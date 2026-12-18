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
