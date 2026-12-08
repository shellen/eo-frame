package com.aphex3k.eo1;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.aphex3k.media.MediaAsset;
import com.aphex3k.media.MediaBackend;
import com.aphex3k.media.MediaSource;
import com.aphex3k.media.MediaType;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Drives the daypart rotation ({@link Configuration#schedules}) through the real rotation tick, over
 * page-only backends so nothing is downloaded: which sources a daypart shows, in what share, how an
 * exhausted source recycles, and what happens when a daypart names nothing that exists.
 */
public class MediaManagerDaypartTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private final MediaManager.UiPoster direct = Runnable::run;

    /** A Wednesday, inside the morning window used below. */
    private static final Calendar MORNING = new GregorianCalendar(2026, Calendar.DECEMBER, 9, 7, 30);
    /** The same Wednesday at noon, outside it. */
    private static final Calendar NOON = new GregorianCalendar(2026, Calendar.DECEMBER, 9, 12, 0);

    private static final class Listener implements MediaManagerListener {
        final List<String> shown = new ArrayList<>();

        @Override public void handleException(Exception e) { }
        @Override public void debugInformationProvided(DebugInformation d) { }
        @Override public void displayPicture(File file, String assetKey) { shown.add(assetKey); }
        @Override public void displayVideo(File file, String assetKey) { shown.add(assetKey); }
        @Override public void displayWebsite(String url, String assetKey) { shown.add(assetKey); }

        Map<String, Integer> bySource() {
            Map<String, Integer> m = new HashMap<>();
            for (String k : shown) {
                String id = k.substring(0, k.indexOf(':'));
                m.put(id, m.containsKey(id) ? m.get(id) + 1 : 1);
            }
            return m;
        }

        int count(String source) {
            Integer n = bySource().get(source);
            return n == null ? 0 : n;
        }
    }

    /** A backend of N pages; every asset resolves to an address, so a tick never downloads. */
    private static final class Pages implements MediaBackend {
        final String id;
        final List<MediaAsset> assets = new ArrayList<>();
        final AtomicInteger fetches = new AtomicInteger();

        Pages(String id, int n) {
            this(id, n, null);
        }

        Pages(String id, int n, String namePrefix) {
            this.id = id;
            for (int i = 0; i < n; i++) {
                String name = namePrefix == null ? null : namePrefix + i + ".jpg";
                assets.add(new MediaAsset("p" + i, id, MediaType.WEB, -1, null, name, null, null, null, 0, 0));
            }
        }

        @Override public String getId() { return id; }
        @Override public String getType() { return "web"; }
        @Override public List<MediaAsset> fetchCatalog() { fetches.incrementAndGet(); return assets; }
        @Override public MediaSource resolveOriginal(MediaAsset a) { return MediaSource.remoteUrl("http://x/" + a.id); }
    }

    private static ScheduleDaypart daypart(String name, String when, Object... weightsThenHolds) {
        ScheduleDaypart d = new ScheduleDaypart();
        d.name = name;
        d.when = when == null ? null : new ArrayList<>(Arrays.asList(when));
        d.weights = new LinkedHashMap<>();
        for (int i = 0; i + 1 < weightsThenHolds.length; i += 2) {
            d.weights.put((String) weightsThenHolds[i], ((Number) weightsThenHolds[i + 1]).doubleValue());
        }
        return d;
    }

    private Pages news, photos, uploads;

    private MediaManager manager(Listener l, Calendar now, ScheduleDaypart... dayparts) {
        news = new Pages("news", 1);
        photos = new Pages("photos", 300);
        uploads = new Pages("uploads", 20);
        Configuration c = new Configuration();
        c.schedules = new ArrayList<>(Arrays.asList(dayparts));
        MediaManager mm = new MediaManager(l, Arrays.<MediaBackend>asList(news, photos, uploads), c,
                new Random(42L), new MediaCacheManager());
        mm.prefetchEnabled = false;
        mm.fixedNow = now;
        return mm;
    }

    private void ticks(MediaManager mm, int n) throws Exception {
        File cache = tmp.getRoot();
        for (int i = 0; i < n; i++) {
            mm.showNextImageLocked(cache, null, direct, false);
        }
    }

    @Test
    public void withNoSchedulesTheRotationIsTheUnchangedShuffledWalk() throws Exception {
        Listener l = new Listener();
        MediaManager mm = manager(l, MORNING);
        ticks(mm, 321);
        // One full pass: every asset exactly once, so the lone page comes up once in 321 slides.
        assertEquals(321, l.shown.size());
        assertEquals(321, new java.util.HashSet<>(l.shown).size());
        assertEquals(1, l.count("news"));
        assertNull(mm.activeDaypart());
    }

    @Test
    public void anActiveDaypartSharesTheFrameByWeightAndHidesUnnamedSources() throws Exception {
        Listener l = new Listener();
        MediaManager mm = manager(l, MORNING, daypart("morning", "* 6-8 * * 1-5", "news", 1, "photos", 2));
        ticks(mm, 600);
        assertEquals(600, l.shown.size());
        assertEquals(0, l.count("uploads"));
        double newsShare = l.count("news") / 600.0;
        // Weight 1 of 3, from a single page that has to recycle to keep its share.
        assertTrue("news share " + newsShare, newsShare > 0.27 && newsShare < 0.40);
        assertEquals("morning", mm.activeDaypart().label());
    }

    @Test
    public void outsideItsWindowADaypartLeavesThePlainWalk() throws Exception {
        Listener l = new Listener();
        MediaManager mm = manager(l, NOON, daypart("morning", "* 6-8 * * 1-5", "news", 1));
        ticks(mm, 321);
        assertEquals(321, new java.util.HashSet<>(l.shown).size());
        assertNull(mm.activeDaypart());
    }

    @Test
    public void theDefaultDaypartCoversTheRestOfTheDay() throws Exception {
        Listener l = new Listener();
        MediaManager mm = manager(l, NOON,
                daypart("morning", "* 6-8 * * 1-5", "news", 1),
                daypart(null, null, "uploads", 1));
        ticks(mm, 50);
        assertEquals(50, l.count("uploads"));
        assertEquals("default", mm.activeDaypart().label());
    }

    @Test
    public void aDaypartNamingNothingInThePoolFallsBackToThePlainWalk() throws Exception {
        Listener l = new Listener();
        MediaManager mm = manager(l, MORNING, daypart("typo", "* * * * *", "web-9", 1));
        ticks(mm, 30);
        // Never an empty wall: a mistyped id must not stop the rotation.
        assertEquals(30, l.shown.size());
    }

    @Test
    public void aSingleWeightedPageRecyclesWithoutRefetchingEveryTick() throws Exception {
        Listener l = new Listener();
        MediaManager mm = manager(l, MORNING, daypart("news only", "* * * * *", "news", 1));
        ticks(mm, 20);
        assertEquals(20, l.count("news"));
        assertEquals("one catalog fetch for twenty slides", 1, news.fetches.get());

        // Once the pass is old enough, an exhausted weighted set ends it and the catalogs refresh.
        mm.passStartedAtNanos = System.nanoTime() - (MediaManager.MIN_DAYPART_PASS_MS + 1000L) * 1_000_000L;
        ticks(mm, 2);
        assertEquals(22, l.count("news"));
        assertEquals(2, news.fetches.get());
    }

    @Test
    public void aPinnedAssetOutranksTheWeights() throws Exception {
        Listener l = new Listener();
        MediaManager mm = manager(l, MORNING, daypart("news only", "* * * * *", "news", 1));
        ticks(mm, 1);
        assertTrue(mm.queueAssetDisplay("uploads:p3"));
        ticks(mm, 2);
        assertEquals("uploads:p3", l.shown.get(1));
        assertEquals("news:p0", l.shown.get(2));
    }

    @Test
    public void aHoldAppliesOnlyToTheSourceItNames() throws Exception {
        Listener l = new Listener();
        ScheduleDaypart d = daypart("morning", "* * * * *", "news", 1, "photos", 1);
        d.holdMinutes = new LinkedHashMap<>();
        d.holdMinutes.put("news", 10d);
        MediaManager mm = manager(l, MORNING, d);
        boolean sawNews = false;
        boolean sawPhoto = false;
        for (int i = 0; i < 40 && !(sawNews && sawPhoto); i++) {
            ticks(mm, 1);
            String last = l.shown.get(l.shown.size() - 1);
            if (last.startsWith("news:")) {
                sawNews = true;
                assertEquals(600_000L, mm.currentHoldMs());
                assertTrue(mm.holdRemainingMs() > 590_000L);
            } else {
                sawPhoto = true;
                assertEquals(0L, mm.currentHoldMs());
                assertEquals(0L, mm.holdRemainingMs());
            }
        }
        assertTrue(sawNews && sawPhoto);
    }

    @Test
    public void theFrontPageCanBeWeightedApartFromThePhotosItIsUploadedBeside() throws Exception {
        Listener l = new Listener();
        // As on this fork's frames: one nyt-frontpage upload among the photos, all under "local".
        Pages local = new Pages("local", 200, "IMG_");
        local.assets.set(7, new MediaAsset("front", "local", MediaType.WEB, -1, null,
                "nyt-frontpage-2026-12-08.jpg", null, null, null, 0, 0));
        Configuration c = new Configuration();
        ScheduleDaypart d = daypart("morning", "* * * * *", "nyt", 1, "photos", 3);
        d.holdMinutes = new LinkedHashMap<>();
        d.holdMinutes.put("nyt", 10d);
        c.schedules = new ArrayList<>(Arrays.asList(d));
        MediaManager mm = new MediaManager(l, Arrays.<MediaBackend>asList(local), c,
                new Random(5L), new MediaCacheManager());
        mm.prefetchEnabled = false;
        mm.fixedNow = MORNING;
        int front = 0;
        for (int i = 0; i < 400; i++) {
            ticks(mm, 1);
            if (l.shown.get(i).equals("local:front")) {
                front++;
                assertEquals(600_000L, mm.currentHoldMs());
            }
        }
        double share = front / 400.0;
        assertTrue("front page share " + share, share > 0.18 && share < 0.32);
    }
}
