package com.aphex3k.eo1;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;

import java.util.List;
import java.util.Map;

/**
 * One entry of {@link Configuration#schedules}: a part of the day, and how the rotation shares the
 * frame between sources while it lasts.
 *
 * <pre>
 * { "name": "morning news", "when": ["* 6-8 * * 1-5"],
 *   "weights": { "web-1": 1, "immich-1": 2, "local": 1 },
 *   "holdMinutes": { "web-1": 10 } }
 * </pre>
 *
 * <p>{@code when} holds 5-field cron expressions evaluated per minute in
 * {@link Configuration#selectedTimeZoneId}, exactly like quiet hours. A daypart with no {@code when}
 * at all is the <em>default</em>: it applies whenever no other daypart matches. With no matching
 * daypart and no default, rotation is the plain shuffled walk it always was.
 *
 * <p>{@code weights} names backend ids. A source the active daypart does not name gets weight 0 and
 * is not shown while it lasts. {@code holdMinutes} optionally keeps one source's assets on the wall
 * longer than the configured interval (a front page is read, a photo is glanced at).
 *
 * <p>Gson-built and never constructed by {@code new} in product code, so it carries {@link Keep} for
 * the reason AGENTS.md gives under MQTT: without it R8 merges the class away in release builds.
 * Numbers are {@link Double} so a hand-edited {@code 1.5} parses instead of failing the whole file.
 */
@Keep
public class ScheduleDaypart {
    @Nullable public String name;
    @Nullable public List<String> when;
    @Nullable public Map<String, Double> weights;
    @Nullable public Map<String, Double> holdMinutes;

    /** True for the daypart that applies when no other one matches. */
    public boolean isDefault() {
        return when == null || when.isEmpty();
    }

    /** A label for logs and {@code /state}: the name, else the expressions, else "default". */
    public String label() {
        if (name != null && !name.trim().isEmpty()) {
            return name.trim();
        }
        return isDefault() ? "default" : String.valueOf(when);
    }
}
