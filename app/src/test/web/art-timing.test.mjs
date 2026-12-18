// ABOUTME: Tests art.html's ART_TIMING readout: real frame rate, late frames and pauses, as the frame
// ABOUTME: app reads them from the live page to report how smoothly each style draws on the wall.
import { test } from "node:test";
import assert from "node:assert/strict";
import { loadArt } from "./art-harness.mjs";

const read = (art, reset = false) => art.window.ART_TIMING(reset);

test("a steady 30 fps run reports about 30 fps and no late frames", () => {
  const art = loadArt("snowfall", 1);
  for (let i = 0; i < 90; i++) art.frame();
  const t = read(art);
  assert.equal(t.style, "snowfall");
  assert.equal(t.seed, 1);
  assert.equal(t.late, 0);
  assert.ok(Math.abs(t.fps - 30) < 0.5, `fps ${t.fps}`);
  assert.ok(t.frames >= 90);
  assert.ok(Math.abs(t.worstGapMs - 1000 / 30) < 1, `worst gap ${t.worstGapMs}`);
});

test("frames that arrive more than 50 ms apart are counted late", () => {
  const art = loadArt("woodland", 2);
  for (let i = 0; i < 30; i++) art.frame();
  for (let i = 0; i < 10; i++) art.frame(100);
  const t = read(art);
  assert.equal(t.late, 10);
  assert.equal(Math.round(t.worstGapMs), 100);
  assert.ok(t.fps < 30 && t.fps > 10, `fps ${t.fps}`);
});

test("a pause (page hidden for over a second) is neither late nor counted as time", () => {
  const art = loadArt("hearth", 3);
  for (let i = 0; i < 30; i++) art.frame();
  art.frame(60 * 1000);
  for (let i = 0; i < 30; i++) art.frame();
  const t = read(art);
  assert.equal(t.late, 0);
  assert.ok(Math.abs(t.fps - 30) < 0.5, `fps ${t.fps}`);
});

test("reading with reset starts the next window from zero", () => {
  const art = loadArt("crystal", 4);
  for (let i = 0; i < 30; i++) art.frame(100);
  assert.equal(read(art, true).late, 30);
  for (let i = 0; i < 30; i++) art.frame();
  const t = read(art);
  assert.equal(t.late, 0);
  assert.ok(t.frames >= 29 && t.frames <= 31, `frames ${t.frames}`);
});

test("draw time is reported as an average and a worst case", () => {
  const art = loadArt("treelights", 5);
  for (let i = 0; i < 30; i++) art.frame();
  const t = read(art);
  assert.equal(typeof t.drawAvgMs, "number");
  assert.equal(typeof t.drawMaxMs, "number");
  assert.ok(t.drawMaxMs >= t.drawAvgMs);
});
