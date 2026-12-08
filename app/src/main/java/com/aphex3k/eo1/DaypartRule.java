package com.aphex3k.eo1;

import androidx.annotation.Nullable;

import com.aphex3k.media.MediaAsset;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The decisions a {@link ScheduleDaypart} makes, as pure functions: which daypart is active, which
 * source the next slide comes from, and how long a source's asset stays up. Free of {@code android.*}
 * for the reason {@code VideoRoutingRule} is: the caller is a rotation loop behind a network, and the
 * rule is the whole product decision.
 */
final class DaypartRule {

    /** Upper bound on a hold, so one source cannot park the frame (or the watchdog's limit) for hours. */
    static final int MAX_HOLD_MINUTES = 60;

    private DaypartRule() {
    }

    /**
     * The first daypart whose {@code when} matches {@code now}, else the first default, else null.
     * Declaration order decides overlaps, so an operator reads priority top to bottom.
     */
    @Nullable
    static ScheduleDaypart active(@Nullable List<ScheduleDaypart> schedules, Calendar now) {
        if (schedules == null) {
            return null;
        }
        ScheduleDaypart fallback = null;
        for (ScheduleDaypart d : schedules) {
            if (d == null) {
                continue;
            }
            if (d.isDefault()) {
                if (fallback == null) {
                    fallback = d;
                }
                continue;
            }
            for (String raw : d.when) {
                CronExpression e = CronExpression.parse(raw);
                if (e != null && e.matches(now)) {
                    return d;
                }
            }
        }
        return fallback;
    }

    /** The kinds the phone page sorts the wall into, usable as weight and hold keys. */
    static final String KIND_PHOTOS = "photos";
    static final String KIND_NYT = "nyt";
    static final String KIND_SPOTIFY = "spotify";
    static final String KIND_ART = "art";
    static final String KIND_MUSIC = "music";

    /**
     * The phone page's name for what an asset is, or null when it has none. Local uploads are sorted by
     * file name ({@link WallSources#kindOf}: the NYT front page and Spotify grids are uploads, so their
     * backend id is {@code local} like every photo's); the generated art and music pages are web entries
     * with reserved ids.
     */
    @Nullable
    static String kindOf(MediaAsset asset) {
        String id = asset.backendId == null ? "" : asset.backendId;
        if (id.equals(WallSources.MUSIC_ID)) {
            return KIND_MUSIC;
        }
        if (id.startsWith(WallSources.ART_ID_PREFIX)) {
            return KIND_ART;
        }
        if (id.equals("local") || ConfigurationBackendEntry.TYPE_LOCAL.equals(id)) {
            return WallSources.kindOf(asset.originalFileName);
        }
        return null;
    }

    /**
     * Which weight an asset draws under in this daypart. When the daypart names the asset's kind
     * ({@code "nyt"}, {@code "photos"}, ...) the kind is its source, so {@code {"nyt":1,"photos":3}}
     * splits the local uploads; otherwise its backend id is, so {@code {"local":1}} still means every
     * upload. Decided per daypart because only the weights say which split the operator meant.
     */
    static String sourceOf(@Nullable ScheduleDaypart d, MediaAsset asset) {
        String kind = kindOf(asset);
        if (kind != null && d != null && d.weights != null && d.weights.containsKey(kind)) {
            return kind;
        }
        return asset.backendId;
    }

    /**
     * How long this asset stays up under the daypart; 0 means "the interval". Its kind's hold wins
     * over its backend's, independently of how the weights group it, so {@code holdMinutes:{"nyt":10}}
     * holds the front page even when the weights only say {@code "local"}.
     */
    static long holdMs(@Nullable ScheduleDaypart d, MediaAsset asset) {
        String kind = kindOf(asset);
        long byKind = kind == null ? 0 : holdMs(d, kind);
        return byKind > 0 ? byKind : holdMs(d, asset.backendId);
    }

    /** A source's weight in this daypart; anything unnamed, negative or non-finite is 0. */
    static double weight(ScheduleDaypart d, String backendId) {
        if (d == null || d.weights == null || backendId == null) {
            return 0;
        }
        Double w = d.weights.get(backendId);
        if (w == null || w.isNaN() || w.isInfinite() || w <= 0) {
            return 0;
        }
        return w;
    }

    /**
     * Picks one of {@code candidates} at random in proportion to its weight. Null when none has a
     * positive weight. Iterates {@code candidates} in the order given, so a deterministic order plus a
     * seeded {@link Random} is a deterministic pick.
     */
    @Nullable
    static String pickSource(ScheduleDaypart d, Collection<String> candidates, Random random) {
        List<String> ids = new ArrayList<>();
        List<Double> ws = new ArrayList<>();
        double total = 0;
        for (String id : candidates) {
            double w = weight(d, id);
            if (w > 0) {
                ids.add(id);
                ws.add(w);
                total += w;
            }
        }
        if (ids.isEmpty()) {
            return null;
        }
        double r = random.nextDouble() * total;
        for (int i = 0; i < ids.size(); i++) {
            r -= ws.get(i);
            if (r < 0) {
                return ids.get(i);
            }
        }
        return ids.get(ids.size() - 1);
    }

    /** How long an asset from {@code backendId} stays up under this daypart; 0 means "the interval". */
    static long holdMs(@Nullable ScheduleDaypart d, @Nullable String backendId) {
        if (d == null || d.holdMinutes == null || backendId == null) {
            return 0;
        }
        Double m = d.holdMinutes.get(backendId);
        if (m == null || m.isNaN() || m <= 0) {
            return 0;
        }
        return Math.round(Math.min(m, MAX_HOLD_MINUTES) * 60_000d);
    }

    /** Whether any source a daypart names has a positive weight among the given ids. */
    static boolean anyWeighted(ScheduleDaypart d, Map<String, ?> present) {
        for (String id : present.keySet()) {
            if (weight(d, id) > 0) {
                return true;
            }
        }
        return false;
    }
}
