// ABOUTME: Tests ArtTiming: per-style aggregation of the art page's frame timing, and what it refuses.
// ABOUTME: Samples are the JSON text evaluateJavascript returns from art.html's ART_TIMING().
package com.aphex3k.eo1;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;

import org.junit.Before;
import org.junit.Test;

public class ArtTimingTest {

    private static String sample(String style, int frames, double fps, int late, double worstGap, double drawAvg, double drawMax) {
        return "{\"style\":\"" + style + "\",\"seed\":7,\"frames\":" + frames + ",\"late\":" + late + ",\"fps\":" + fps
                + ",\"worstGapMs\":" + worstGap + ",\"wallMs\":60000,\"drawAvgMs\":" + drawAvg + ",\"drawMaxMs\":" + drawMax + "}";
    }

    @Before
    public void reset() {
        ArtTiming.clearForTest();
    }

    @Test
    public void recordsOneSampleUnderItsStyle() {
        assertNotNull(ArtTiming.record(sample("snowfall", 1500, 25.0, 30, 120.0, 8.5, 31.0), 1000L));
        JsonObject s = ArtTiming.snapshot().getAsJsonObject("snowfall");
        assertEquals(1, s.get("samples").getAsInt());
        assertEquals(1500, s.get("frames").getAsInt());
        assertEquals(25.0, s.get("fpsAvg").getAsDouble(), 0.001);
        assertEquals(25.0, s.get("fpsMin").getAsDouble(), 0.001);
        assertEquals(25.0, s.get("fpsLast").getAsDouble(), 0.001);
        assertEquals(2.0, s.get("latePct").getAsDouble(), 0.001);
        assertEquals(120.0, s.get("worstGapMs").getAsDouble(), 0.001);
        assertEquals(8.5, s.get("drawAvgMs").getAsDouble(), 0.001);
        assertEquals(31.0, s.get("drawMaxMs").getAsDouble(), 0.001);
        assertEquals(1000L, s.get("lastAtMs").getAsLong());
    }

    @Test
    public void aggregatesSamplesWeightedByFrames() {
        ArtTiming.record(sample("woodland", 1000, 30.0, 0, 40.0, 10.0, 20.0), 1L);
        ArtTiming.record(sample("woodland", 3000, 20.0, 300, 200.0, 20.0, 45.0), 2L);
        JsonObject s = ArtTiming.snapshot().getAsJsonObject("woodland");
        assertEquals(2, s.get("samples").getAsInt());
        assertEquals(4000, s.get("frames").getAsInt());
        assertEquals(22.5, s.get("fpsAvg").getAsDouble(), 0.001);
        assertEquals(20.0, s.get("fpsMin").getAsDouble(), 0.001);
        assertEquals(20.0, s.get("fpsLast").getAsDouble(), 0.001);
        assertEquals(7.5, s.get("latePct").getAsDouble(), 0.001);
        assertEquals(200.0, s.get("worstGapMs").getAsDouble(), 0.001);
        assertEquals(17.5, s.get("drawAvgMs").getAsDouble(), 0.001);
        assertEquals(45.0, s.get("drawMaxMs").getAsDouble(), 0.001);
        assertEquals(2L, s.get("lastAtMs").getAsLong());
    }

    @Test
    public void keepsStylesApart() {
        ArtTiming.record(sample("hearth", 900, 30.0, 0, 34.0, 2.0, 5.0), 1L);
        ArtTiming.record(sample("crystal", 900, 29.0, 3, 60.0, 1.0, 4.0), 1L);
        JsonObject all = ArtTiming.snapshot();
        assertEquals(30.0, all.getAsJsonObject("hearth").get("fpsAvg").getAsDouble(), 0.001);
        assertEquals(29.0, all.getAsJsonObject("crystal").get("fpsAvg").getAsDouble(), 0.001);
    }

    @Test
    public void refusesWhatIsNotAUsefulSample() {
        assertNull(ArtTiming.record(null, 1L));
        assertNull(ArtTiming.record("null", 1L));
        assertNull(ArtTiming.record("not json", 1L));
        assertNull(ArtTiming.record("[1,2]", 1L));
        assertNull("a hidden page draws almost nothing", ArtTiming.record(sample("snowfall", 12, 30.0, 0, 33.0, 1.0, 2.0), 1L));
        assertNull("ids follow the art registry's rule", ArtTiming.record(sample("Snow Fall", 900, 30.0, 0, 33.0, 1.0, 2.0), 1L));
        assertNull(ArtTiming.record(sample("snowfall<script>", 900, 30.0, 0, 33.0, 1.0, 2.0), 1L));
        assertNull(ArtTiming.record("{\"style\":\"snowfall\",\"frames\":900}", 1L));
        assertEquals(0, ArtTiming.snapshot().size());
    }

    @Test
    public void describesASampleForTheLog() {
        String line = ArtTiming.record(sample("treelights", 1800, 29.6, 4, 66.0, 3.25, 12.5), 1L);
        assertTrue(line, line.startsWith("treelights "));
        assertTrue(line, line.contains("29.6 fps"));
        assertTrue(line, line.contains("4 late of 1800"));
        assertTrue(line, line.contains("draw 3.25 ms avg, 12.5 max"));
    }

    @Test
    public void snapshotIsACopy() {
        ArtTiming.record(sample("snowfall", 900, 30.0, 0, 33.0, 1.0, 2.0), 1L);
        ArtTiming.snapshot().getAsJsonObject("snowfall").addProperty("samples", 99);
        assertFalse(ArtTiming.snapshot().getAsJsonObject("snowfall").get("samples").getAsInt() == 99);
    }
}
