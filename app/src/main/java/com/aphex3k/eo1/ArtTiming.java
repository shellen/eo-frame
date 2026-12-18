// ABOUTME: How smoothly each generative art style really draws on this frame, from the art page's own
// ABOUTME: ART_TIMING readout, aggregated per style for /state and the log. Kept in memory only.
package com.aphex3k.eo1;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

final class ArtTiming {
    /** Fewer frames than this means the page was hidden or just starting: nothing to learn from. */
    static final int MIN_FRAMES = 30;

    private static final class Totals {
        int samples;
        long frames;
        long late;
        double fpsWeighted;
        double fpsMin = Double.MAX_VALUE;
        double fpsLast;
        double drawWeighted;
        double drawMax;
        double worstGap;
        long lastAtMs;
    }

    private static final Map<String, Totals> BY_STYLE = new LinkedHashMap<String, Totals>();

    private ArtTiming() {
    }

    /**
     * Adds one window of timing, as {@code evaluateJavascript} returned it from the art page. Returns a
     * one-line description for the log, or null when the text is not a usable sample.
     */
    static String record(String json, long nowMs) {
        JsonObject o = parse(json);
        if (o == null) {
            return null;
        }
        String style = o.get("style").getAsString();
        int frames = o.get("frames").getAsInt();
        double fps = o.get("fps").getAsDouble();
        int late = o.get("late").getAsInt();
        double worstGap = o.get("worstGapMs").getAsDouble();
        double drawAvg = o.get("drawAvgMs").getAsDouble();
        double drawMax = o.get("drawMaxMs").getAsDouble();
        synchronized (BY_STYLE) {
            Totals t = BY_STYLE.get(style);
            if (t == null) {
                t = new Totals();
                BY_STYLE.put(style, t);
            }
            t.samples++;
            t.frames += frames;
            t.late += late;
            t.fpsWeighted += fps * frames;
            t.fpsMin = Math.min(t.fpsMin, fps);
            t.fpsLast = fps;
            t.drawWeighted += drawAvg * frames;
            t.drawMax = Math.max(t.drawMax, drawMax);
            t.worstGap = Math.max(t.worstGap, worstGap);
            t.lastAtMs = nowMs;
        }
        return style + " " + num(fps) + " fps, " + late + " late of " + frames + ", worst gap " + num(worstGap)
                + " ms, draw " + num(drawAvg) + " ms avg, " + num(drawMax) + " max";
    }

    /** Per style: samples, frames, fpsAvg/Min/Last, latePct, worstGapMs, drawAvgMs/MaxMs, lastAtMs. */
    static JsonObject snapshot() {
        JsonObject all = new JsonObject();
        synchronized (BY_STYLE) {
            for (Map.Entry<String, Totals> e : BY_STYLE.entrySet()) {
                Totals t = e.getValue();
                JsonObject s = new JsonObject();
                s.addProperty("samples", t.samples);
                s.addProperty("frames", t.frames);
                s.addProperty("fpsAvg", round2(t.fpsWeighted / t.frames));
                s.addProperty("fpsMin", round2(t.fpsMin));
                s.addProperty("fpsLast", round2(t.fpsLast));
                s.addProperty("latePct", round2(t.late * 100.0 / t.frames));
                s.addProperty("worstGapMs", round2(t.worstGap));
                s.addProperty("drawAvgMs", round2(t.drawWeighted / t.frames));
                s.addProperty("drawMaxMs", round2(t.drawMax));
                s.addProperty("lastAtMs", t.lastAtMs);
                all.add(e.getKey(), s);
            }
        }
        return all;
    }

    static void clearForTest() {
        synchronized (BY_STYLE) {
            BY_STYLE.clear();
        }
    }

    /** The sample as an object, or null when it is missing, malformed, too short or misnamed. */
    private static JsonObject parse(String json) {
        if (json == null) {
            return null;
        }
        try {
            JsonElement e = JsonParser.parseString(json);
            if (!e.isJsonObject()) {
                return null;
            }
            JsonObject o = e.getAsJsonObject();
            String[] numbers = {"frames", "fps", "late", "worstGapMs", "drawAvgMs", "drawMaxMs"};
            for (String k : numbers) {
                if (!o.has(k) || !o.get(k).isJsonPrimitive() || !o.get(k).getAsJsonPrimitive().isNumber()) {
                    return null;
                }
            }
            if (!o.has("style") || !o.get("style").isJsonPrimitive()
                    || !o.get("style").getAsString().matches("[a-z0-9]{1,20}")) {
                return null;
            }
            return o.get("frames").getAsInt() < MIN_FRAMES ? null : o;
        } catch (RuntimeException notJson) {
            return null;
        }
    }

    private static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }

    private static String num(double v) {
        return BigDecimal.valueOf(round2(v)).stripTrailingZeros().toPlainString();
    }
}
