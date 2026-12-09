package com.aphex3k.eo1;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

/** The "Describe it" sentence grammar on the phone page. */
public class ScheduleSentenceTest {

    private static final List<ScheduleSentence.Backend> NONE = Collections.emptyList();

    private static ScheduleSentence.Result parse(String s) {
        return ScheduleSentence.parse(s, NONE);
    }

    /** Does any of the daypart's expressions match h:m on the given weekday (0 = Sunday)? */
    private static boolean covers(ScheduleDaypart d, int dow, int h, int m) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(2026, Calendar.DECEMBER, 6 + dow, h, m); // 2026-12-06 is a Sunday
        for (String w : d.when) {
            if (CronExpression.parse(w).matches(c)) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void theOwnersSentence() {
        ScheduleSentence.Result r = ScheduleSentence.parse(
                "Show NYT in the mornings until 9:30am then shift to a mixture of gen art, photos"
                        + " and if music is playing then of course show the album art or lyrics.",
                Arrays.asList(new ScheduleSentence.Backend("immich-1", "immich"),
                        new ScheduleSentence.Backend("local", "local")));
        assertEquals(Boolean.TRUE, r.musicTakeover);
        assertEquals(r.notUnderstood.toString(), 0, r.notUnderstood.size());
        assertEquals(2, r.dayparts.size());
        ScheduleDaypart news = r.dayparts.get(0);
        assertEquals(Arrays.asList("* 6-8 * * *", "0-29 9 * * *"), news.when);
        assertEquals(Collections.singletonMap("nyt", 1.0), news.weights);
        assertEquals("6am-9:30am", news.name);
        assertTrue(covers(news, 2, 6, 0));
        assertTrue(covers(news, 2, 9, 29));
        assertFalse(covers(news, 2, 9, 30));
        assertFalse(covers(news, 2, 5, 59));
        ScheduleDaypart rest = r.dayparts.get(1);
        assertTrue(rest.isDefault());
        assertEquals(1.0, rest.weights.get("art"), 0);
        assertEquals(1.0, rest.weights.get("photos"), 0);
        assertEquals(1.0, rest.weights.get("immich-1"), 0);
        assertNull(rest.weights.get("music"));
    }

    @Test
    public void theOutputPassesTheSettingsShapeCheck() {
        ScheduleSentence.Result r = parse("news 7am to 9am on weekdays, photos otherwise");
        String json = new Gson().toJson(r.dayparts);
        assertEquals(2, WebServer.validateDayparts(JsonParser.parseString(json)).size());
    }

    @Test
    public void fromToWithDays() {
        ScheduleSentence.Result r = parse("news from 7 to 9am on weekdays then photos");
        ScheduleDaypart d = r.dayparts.get(0);
        assertEquals(Arrays.asList("* 7-8 * * 1-5"), d.when);
        assertEquals("7am-9am weekdays", d.name);
        assertTrue(r.dayparts.get(1).isDefault());
    }

    @Test
    public void aBareSideTakesTheShorterReading() {
        ScheduleDaypart d = parse("art from 9 to 5pm").dayparts.get(0);
        assertEquals(Arrays.asList("* 9-16 * * *"), d.when);
    }

    @Test
    public void bareHoursAreReadAndSaidSo() {
        ScheduleSentence.Result r = parse("art after 5");
        assertEquals(Arrays.asList("* 17-23 * * *"), r.dayparts.get(0).when);
        assertTrue(r.notes.toString(), r.notes.toString().contains("5pm"));
    }

    @Test
    public void nightWrapsPastMidnight() {
        ScheduleDaypart d = parse("art at night").dayparts.get(0);
        assertEquals(Arrays.asList("* 22-23 * * *", "* 0-5 * * *"), d.when);
    }

    @Test
    public void periodsChainAndLaterStartsDefaultToTheEarlierEnd() {
        ScheduleSentence.Result r = parse(
                "news until 9, then photos until 5pm, then art in the evening");
        assertEquals(3, r.dayparts.size());
        assertEquals("midnight-9am", r.dayparts.get(0).name);
        assertEquals("9am-5pm", r.dayparts.get(1).name);
        assertEquals("5pm-10pm", r.dayparts.get(2).name);
        assertTrue(r.notes.toString().contains("midnight"));
    }

    @Test
    public void weightsAndHolds() {
        ScheduleSentence.Result r = parse("mostly photos with some art, news for 10 minutes");
        ScheduleDaypart d = r.dayparts.get(0);
        assertEquals(3.0, d.weights.get("photos"), 0);
        assertEquals(1.0, d.weights.get("art"), 0);
        assertEquals(2.0, d.weights.get("nyt"), 0);
        assertEquals(10.0, d.holdMinutes.get("nyt"), 0);
    }

    @Test
    public void holdsAreCapped() {
        ScheduleSentence.Result r = parse("news for 90 minutes");
        assertEquals(60.0, r.dayparts.get(0).holdMinutes.get("nyt"), 0);
        assertTrue(r.notes.toString().contains("capped"));
    }

    @Test
    public void musicCanBeToldNotToTakeOver() {
        assertEquals(Boolean.FALSE,
                parse("photos. when music is playing don't switch").musicTakeover);
        assertEquals(Boolean.FALSE,
                parse("photos; if music is playing keep the slideshow").musicTakeover);
        assertNull(parse("photos").musicTakeover);
    }

    @Test
    public void unknownWordsAreQuotedBack() {
        ScheduleSentence.Result r = parse("photos and kittens in the mornings");
        assertEquals(Arrays.asList("kittens"), r.notUnderstood);
        assertEquals(1, r.dayparts.size());
    }

    @Test
    public void aTimeWithNoSourceIsLeftOutAndSaidSo() {
        ScheduleSentence.Result r = parse("in the evening");
        assertTrue(r.dayparts.isEmpty());
        assertFalse(r.notes.isEmpty());
    }

    @Test
    public void aMiddleUntimedPartFillsTheGap() {
        ScheduleSentence.Result r = parse(
                "news until 9am, then photos, then art from 6pm to 10pm");
        assertEquals("9am-6pm", r.dayparts.get(1).name);
        assertEquals(3, r.dayparts.size());
    }

    @Test
    public void literalBackendIdsAndLibraryNames() {
        ScheduleSentence.Result r = ScheduleSentence.parse("flickr and web-2",
                Arrays.asList(new ScheduleSentence.Backend("flickr-1", "flickr"),
                        new ScheduleSentence.Backend("web-2", "web")));
        ScheduleDaypart d = r.dayparts.get(0);
        assertTrue(d.weights.containsKey("flickr-1"));
        assertTrue(d.weights.containsKey("web-2"));
        assertTrue(r.notUnderstood.isEmpty());
    }

    @Test
    public void emptyTextSaysWhatToType() {
        ScheduleSentence.Result r = parse("  ");
        assertTrue(r.dayparts.isEmpty());
        assertEquals(1, r.notes.size());
    }

    @Test
    public void theWebAnswerCarriesEverythingThePageShows() {
        assertEquals("scheduleParse", WebServer.route("POST", "/schedule/parse"));
        com.google.gson.JsonObject o = WebServer.scheduleParseJson(
                parse("photos and kittens. if music is playing show the lyrics"));
        assertTrue(o.get("ok").getAsBoolean());
        assertEquals(1, o.getAsJsonArray("schedules").size());
        assertTrue(o.get("musicTakeover").getAsBoolean());
        assertEquals("kittens", o.getAsJsonArray("notUnderstood").get(0).getAsString());
        assertTrue(o.has("notes"));
        assertFalse(WebServer.scheduleParseJson(parse("photos")).has("musicTakeover"));
    }

    @Test
    public void aWholeDayWithABreakInForMusic() {
        ScheduleSentence.Result r = parse("News in the morning until 9:30, then show gen art and"
                + " photos thru the day but always break in with album art or covers anytime,"
                + " around 6pm go back to showing News and then around 7pm show gen art.");
        assertEquals(r.notUnderstood.toString(), 0, r.notUnderstood.size());
        assertEquals(Boolean.TRUE, r.musicTakeover);
        assertEquals(4, r.dayparts.size());
        assertEquals("6am-9:30am", r.dayparts.get(0).name);
        assertEquals(Collections.singletonMap("nyt", 1.0), r.dayparts.get(0).weights);
        assertEquals("9:30am-6pm", r.dayparts.get(1).name);
        assertTrue(r.dayparts.get(1).weights.containsKey("art"));
        assertTrue(r.dayparts.get(1).weights.containsKey("photos"));
        assertEquals("6pm-7pm", r.dayparts.get(2).name);
        assertEquals(Collections.singletonMap("nyt", 1.0), r.dayparts.get(2).weights);
        ScheduleDaypart night = r.dayparts.get(3);
        assertEquals("7pm-6am", night.name);
        assertEquals(Collections.singletonMap("art", 1.0), night.weights);
        assertTrue(covers(night, 3, 23, 0));
        assertTrue(covers(night, 3, 5, 59));
        assertFalse(covers(night, 3, 6, 0));
    }

    @Test
    public void aRestOfTheDayPartStopsTheLastPartWrapping() {
        ScheduleSentence.Result r = parse("news from 6am to 9am, art after 7pm, otherwise photos");
        assertEquals("7pm-midnight", r.dayparts.get(1).name);
        assertTrue(r.dayparts.get(2).isDefault());
    }

    @Test
    public void twoBareHoursShareAHalfOfTheDay() {
        ScheduleSentence.Result r = parse("news from 6 to 9, art after 7pm");
        assertEquals("6am-9am", r.dayparts.get(0).name);
        assertEquals("7pm-6am", r.dayparts.get(1).name);
        assertTrue(r.notes.toString().contains("6am-9am"));
        assertEquals("1pm-5pm", parse("art from 1 to 5").dayparts.get(0).name);
    }
}
