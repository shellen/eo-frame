package com.aphex3k.eo1;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.aphex3k.media.MediaAsset;
import com.aphex3k.media.MediaType;
import com.google.gson.Gson;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Random;

public class DaypartRuleTest {

    private static Configuration parse(String json) {
        return new Gson().fromJson(json, Configuration.class);
    }

    private static final String DOC = "{\"schedules\":["
            + "{\"name\":\"morning news\",\"when\":[\"* 6-8 * * 1-5\"],"
            + "\"weights\":{\"web-1\":1,\"immich-1\":2.5},\"holdMinutes\":{\"web-1\":10}},"
            + "{\"name\":\"evening\",\"when\":[\"* 18-22 * * *\"],\"weights\":{\"local\":1}},"
            + "{\"weights\":{\"immich-1\":3,\"local\":1}}]}";

    @Test
    public void dayparsParseFromJsonIncludingFractionalWeights() {
        Configuration c = parse(DOC);
        assertEquals(3, c.schedules.size());
        assertEquals(2.5, c.schedules.get(0).weights.get("immich-1"), 0);
        assertTrue(c.schedules.get(2).isDefault());
        assertEquals("default", c.schedules.get(2).label());
    }

    @Test
    public void theFirstMatchingDaypartWinsAndTheDefaultCoversTheRest() {
        Configuration c = parse(DOC);
        Calendar wedMorning = new GregorianCalendar(2026, Calendar.DECEMBER, 9, 7, 59);
        Calendar satMorning = new GregorianCalendar(2026, Calendar.DECEMBER, 12, 7, 0);
        Calendar evening = new GregorianCalendar(2026, Calendar.DECEMBER, 9, 22, 30);
        Calendar nine = new GregorianCalendar(2026, Calendar.DECEMBER, 9, 9, 0);
        assertEquals("morning news", DaypartRule.active(c.schedules, wedMorning).label());
        assertEquals("default", DaypartRule.active(c.schedules, satMorning).label());
        assertEquals("evening", DaypartRule.active(c.schedules, evening).label());
        assertEquals("default", DaypartRule.active(c.schedules, nine).label());
        assertNull(DaypartRule.active(null, nine));
    }

    @Test
    public void withoutADefaultNothingIsActiveOutsideTheWindows() {
        Configuration c = parse("{\"schedules\":[{\"when\":[\"* 6 * * *\"],\"weights\":{\"a\":1}}]}");
        assertNull(DaypartRule.active(c.schedules, new GregorianCalendar(2026, 0, 1, 12, 0)));
    }

    @Test
    public void unnamedNegativeAndNonFiniteWeightsCountAsZero() {
        ScheduleDaypart d = parse("{\"schedules\":[{\"weights\":{\"a\":-1,\"b\":0,\"c\":2}}]}").schedules.get(0);
        assertEquals(0, DaypartRule.weight(d, "a"), 0);
        assertEquals(0, DaypartRule.weight(d, "b"), 0);
        assertEquals(0, DaypartRule.weight(d, "missing"), 0);
        assertEquals(2, DaypartRule.weight(d, "c"), 0);
        d.weights.put("d", Double.NaN);
        assertEquals(0, DaypartRule.weight(d, "d"), 0);
    }

    @Test
    public void pickSourceFollowsTheWeights() {
        ScheduleDaypart d = parse("{\"schedules\":[{\"weights\":{\"a\":1,\"b\":3}}]}").schedules.get(0);
        Random r = new Random(7L);
        int a = 0;
        for (int i = 0; i < 4000; i++) {
            if ("a".equals(DaypartRule.pickSource(d, Arrays.asList("a", "b", "z"), r))) {
                a++;
            }
        }
        assertTrue("a picked " + a, a > 850 && a < 1150);
        assertNull(DaypartRule.pickSource(d, Arrays.asList("z"), r));
    }

    @Test
    public void holdIsPerSourceAndCapped() {
        ScheduleDaypart d = parse("{\"schedules\":[{\"holdMinutes\":{\"a\":10,\"b\":500,\"c\":0}}]}").schedules.get(0);
        assertEquals(600_000L, DaypartRule.holdMs(d, "a"));
        assertEquals(DaypartRule.MAX_HOLD_MINUTES * 60_000L, DaypartRule.holdMs(d, "b"));
        assertEquals(0L, DaypartRule.holdMs(d, "c"));
        assertEquals(0L, DaypartRule.holdMs(d, "missing"));
        assertEquals(0L, DaypartRule.holdMs(null, "a"));
    }

    @Test
    public void normalizeDropsUnreadableWindowsWithoutTurningThemIntoTheDefault() {
        Configuration c = parse("{\"schedules\":["
                + "{\"name\":\"bad\",\"when\":[\"not cron\"],\"weights\":{\"a\":1}},"
                + "{\"name\":\" ok \",\"when\":[\" * 6 * * * \",\"nope\"],\"weights\":{\"a\":1,\"b\":-2},"
                + "\"holdMinutes\":{\"a\":90,\"b\":0}},"
                + "{\"weights\":{\"a\":1}},{\"name\":\"second default\",\"weights\":{\"b\":1}}]}");
        assertTrue(Configuration.normalize(c));
        assertEquals(2, c.schedules.size());
        ScheduleDaypart ok = c.schedules.get(0);
        assertEquals("ok", ok.name);
        assertEquals(Arrays.asList("* 6 * * *"), ok.when);
        assertFalse(ok.weights.containsKey("b"));
        assertEquals((double) DaypartRule.MAX_HOLD_MINUTES, ok.holdMinutes.get("a"), 0);
        assertFalse(ok.holdMinutes.containsKey("b"));
        assertTrue(c.schedules.get(1).isDefault());
        assertFalse("idempotent", Configuration.normalize(c));
    }

    @Test
    public void aConfigurationWithoutSchedulesIsUntouched() {
        Configuration c = parse("{\"interval\":5}");
        Configuration.normalize(c);
        assertNull(c.schedules);
    }

    private static MediaAsset asset(String backendId, String fileName) {
        return new MediaAsset("x", backendId, MediaType.IMAGE, -1, null, fileName, null, null, null, 0, 0);
    }

    @Test
    public void aNamedKindSplitsTheLocalUploadsAndAnUnnamedOneLeavesThemTogether() {
        MediaAsset front = asset("local", "nyt-frontpage-2026-12-08.jpg");
        MediaAsset photo = asset("local", "IMG_0001.jpg");
        MediaAsset art = asset("art-2", null);
        MediaAsset immich = asset("immich-1", "IMG_0001.jpg");
        ScheduleDaypart split = parse("{\"schedules\":[{\"weights\":{\"nyt\":1,\"photos\":2,\"art\":1}}]}").schedules.get(0);
        assertEquals("nyt", DaypartRule.sourceOf(split, front));
        assertEquals("photos", DaypartRule.sourceOf(split, photo));
        assertEquals("art", DaypartRule.sourceOf(split, art));
        assertEquals("a kind belongs to the phone page's uploads, not to Immich", "immich-1", DaypartRule.sourceOf(split, immich));

        ScheduleDaypart whole = parse("{\"schedules\":[{\"weights\":{\"local\":1},\"holdMinutes\":{\"nyt\":10}}]}").schedules.get(0);
        assertEquals("local", DaypartRule.sourceOf(whole, front));
        assertEquals("the kind's hold applies even though the weights group by backend",
                600_000L, DaypartRule.holdMs(whole, front));
        assertEquals(0L, DaypartRule.holdMs(whole, photo));
    }
}
