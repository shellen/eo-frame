// ABOUTME: Tests art.html's generative styles in node: registry rules for every style, and for the
// ABOUTME: winter edition that each one draws cleanly, deterministically and within the existing cost.
import { test } from "node:test";
import assert from "node:assert/strict";
import { loadArt, callCounts } from "./art-harness.mjs";

const WINTER = ["snowfall", "crystal", "hearth", "woodland", "treelights"];
const registry = loadArt("squares", 1).window.ART_STYLES;
const ids = registry.map((s) => s.id);
const existing = ids.filter((id) => !WINTER.includes(id));

// The heaviest frame any shipped non-winter style draws: the cost the frame already handles.
const ceiling = Math.max(...existing.flatMap((id) => [1, 2, 3].flatMap((seed) => callCounts(id, seed, 60))));

test("every style id is one the frame's config accepts", () => {
  for (const id of ids) assert.match(id, /^[a-z0-9]{1,20}$/);
  assert.ok(ids.join(",").length <= 200, `all ids together are ${ids.join(",").length} characters`);
});

for (const id of WINTER) {
  test(`${id}: registered, and ?style=${id} selects it`, () => {
    assert.ok(ids.includes(id), `${id} is not in ART_STYLES`);
    assert.equal(loadArt(id, 7).window.ART_CURRENT.id, id);
  });

  test(`${id}: draws 90 frames and resumes after an hour without bad numbers`, () => {
    for (const seed of [1, 2, 3, 99, 123456789]) {
      const art = loadArt(id, seed);
      for (let i = 0; i < 90; i++) art.frame();
      art.jump(3600 * 1000);
      for (let i = 0; i < 30; i++) art.frame();
    }
  });

  test(`${id}: the same seed draws the same; another seed does not`, () => {
    const run = (seed) => { const a = loadArt(id, seed); for (let i = 0; i < 30; i++) a.frame(); return a.digest(); };
    assert.equal(run(42), run(42));
    assert.notEqual(run(42), run(43));
  });

  test(`${id}: no frame costs more canvas calls than the heaviest existing style (${ceiling})`, () => {
    for (const seed of [1, 2, 3, 4, 5]) {
      const worst = Math.max(...callCounts(id, seed, 120));
      assert.ok(worst <= ceiling, `seed ${seed}: ${worst} calls in one frame`);
    }
  });
}

test("the page script stays ES5, which is all the frame's 2013 browser runs", async () => {
  const { readFileSync } = await import("node:fs");
  const html = readFileSync(new URL("../../main/resources/web/art.html", import.meta.url), "utf8");
  const script = /<script>([\s\S]*)<\/script>/.exec(html)[1].replace(/\/\*[\s\S]*?\*\/|\/\/[^\n]*/g, "").replace(/'(?:[^'\\\n]|\\.)*'/g, "''");
  for (const [what, re] of [["arrow function", /=>/], ["let", /\blet\s/], ["const", /\bconst\s/], ["template string", /`/],
    ["class", /\bclass\s+[A-Z]/], ["spread or rest", /\.\.\.[A-Za-z_]/], ["for...of", /\bfor\s*\([^;)]*\bof\b/]]) {
    assert.doesNotMatch(script, re, `art.html uses ${what}`);
  }
});
