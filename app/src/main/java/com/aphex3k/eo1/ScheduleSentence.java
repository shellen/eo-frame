package com.aphex3k.eo1;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a plain-English sentence into dayparts, for the phone page's "Describe it" box:
 *
 * <pre>
 * Show NYT in the mornings until 9:30am, then a mixture of gen art and photos.
 * If music is playing, show the album art.
 * </pre>
 *
 * <p>It is a fixed phrase grammar, not a language model: the frame has no network dependency to
 * add and an answer that changed between two identical requests would be worse than no answer. So
 * it never guesses silently. Every assumption it makes ("read 5 as 5pm") comes back as a note, and
 * every word it could not place comes back quoted in {@link Result#notUnderstood}; the page shows
 * both beside the parts it produced, and nothing is saved until the operator presses Save.
 *
 * <p>Android-free on purpose (the {@code VideoRoutingRule} reason): the grammar is the whole
 * product rule, and a JVM test is the only thing that can hold it.
 */
public final class ScheduleSentence {

    private ScheduleSentence() {
    }

    /** One configured backend, as far as the parser cares: its id and its type. */
    public static final class Backend {
        final String id;
        final String type;

        public Backend(String id, String type) {
            this.id = id == null ? "" : id;
            this.type = type == null ? "" : type;
        }
    }

    /** What a sentence meant. */
    public static final class Result {
        /** Timed parts first in the order written, then at most one default. */
        public final List<ScheduleDaypart> dayparts = new ArrayList<>();
        /** True or false when the sentence said what music should do; null when it did not. */
        @Nullable public Boolean musicTakeover;
        /** Words or phrases the grammar could not place, quoted back. */
        public final List<String> notUnderstood = new ArrayList<>();
        /** Assumptions made along the way, each a sentence. */
        public final List<String> notes = new ArrayList<>();
    }

    static final int MAX_PARTS = 12;
    static final int DAY = 24 * 60;

    // ---- the vocabulary -------------------------------------------------------------------

    /** Phrase → kind. Matched longest first, so "album art" is music before "art" is art. */
    private static final String[][] SOURCE_WORDS = {
            {"new york times", DaypartRule.KIND_NYT},
            {"ny times", DaypartRule.KIND_NYT},
            {"nyt", DaypartRule.KIND_NYT},
            {"front pages", DaypartRule.KIND_NYT},
            {"front page", DaypartRule.KIND_NYT},
            {"newspapers", DaypartRule.KIND_NYT},
            {"newspaper", DaypartRule.KIND_NYT},
            {"headlines", DaypartRule.KIND_NYT},
            {"news", DaypartRule.KIND_NYT},
            {"generative art", DaypartRule.KIND_ART},
            {"gen art", DaypartRule.KIND_ART},
            {"artwork", DaypartRule.KIND_ART},
            {"patterns", DaypartRule.KIND_ART},
            {"art", DaypartRule.KIND_ART},
            {"photographs", DaypartRule.KIND_PHOTOS},
            {"photos", DaypartRule.KIND_PHOTOS},
            {"photo", DaypartRule.KIND_PHOTOS},
            {"pictures", DaypartRule.KIND_PHOTOS},
            {"pics", DaypartRule.KIND_PHOTOS},
            {"images", DaypartRule.KIND_PHOTOS},
            {"album grids", DaypartRule.KIND_SPOTIFY},
            {"album grid", DaypartRule.KIND_SPOTIFY},
            {"spotify", DaypartRule.KIND_SPOTIFY},
            {"album art", DaypartRule.KIND_MUSIC},
            {"album covers", DaypartRule.KIND_MUSIC},
            {"covers", DaypartRule.KIND_MUSIC},
            {"album cover", DaypartRule.KIND_MUSIC},
            {"now playing", DaypartRule.KIND_MUSIC},
            {"music page", DaypartRule.KIND_MUSIC},
            {"lyrics", DaypartRule.KIND_MUSIC},
            {"music", DaypartRule.KIND_MUSIC},
            {"immich", "@immich"},
            {"flickr", "@flickr"},
    };

    /** Words that carry no meaning of their own here; never reported as not understood. */
    private static final String[] FILLER = {
            "show", "shows", "showing", "display", "put", "up", "the", "a", "an", "in", "on", "of",
            "and", "or", "with", "to", "me", "my", "mixture", "mix", "blend", "combination",
            "shift", "switch", "change", "move", "go", "goes", "plus", "also", "just", "only",
            "please", "i", "want", "like", "would", "should", "it", "its", "frame", "wall",
            "screen", "during", "every", "each", "day", "days", "of course", "course", "then",
            "mostly", "mainly", "primarily", "lots", "lot", "some", "little", "bit", "occasional",
            "occasionally", "few", "more", "less", "time", "times", "be", "is", "are", "at",
            "from", "between", "until", "till", "til", "before", "after", "for", "all", "other",
            "rest", "otherwise", "back", "again", "return", "returning", "start", "starts",
            "around", "about", "always", "anytime", "whenever", "everything", "else", "stuff", "things", "but", "random",
            "rotate", "rotating", "cycle", "between", "keep", "use", "do", "s", "you",
    };

    private static final Pattern MUSIC_CLAUSE = Pattern.compile(
            "(?:,\\s*)?(?:\\band\\s+|\\bbut\\s+)?\\b(?:if|when|whenever|while|once)\\s+"
                    + "(?:the\\s+|some\\s+|any\\s+)?(?:music|song|songs|sonos|spotify)\\s+"
                    + "(?:is\\s+|are\\s+|starts\\s+|comes\\s+)?(?:playing|plays|play|on|going)\\b"
                    + "[^.;!\\n]*");

    private static final Pattern MUSIC_NEGATIVE = Pattern.compile(
            "\\b(?:don't|dont|do not|never|not|ignore)\\b");
    /** "keep the slideshow going" says no; "keep showing the lyrics" does not. */
    private static final Pattern MUSIC_KEEP = Pattern.compile("\\b(?:keep|stay|leave)\\b");
    private static final Pattern MUSIC_SHOW = Pattern.compile(
            "\\b(?:album|lyrics|music page|now playing|music|cover|takes? over|switch)\\b");

    private static final Pattern MUSIC_BREAK = Pattern.compile(
            "\\b(?:break|breaks|cut|cuts|jump|jumps|barge|butt)\\s+in\\b(?:\\s+with\\b)?"
                    + "|\\binterrupt(?:s|ing)?\\b(?:\\s+with\\b)?");
    private static final Pattern MUSIC_WORDS = Pattern.compile(
            "\\b(?:album art|album covers?|covers?|lyrics|now playing|music page|music)\\b");
    private static final Pattern BREAK_FILLER = Pattern.compile(
            "\\b(?:always|anytime|any time|whenever|when(?:ever)? (?:it's|music is) playing"
                    + "|the|or|and|with|show|showing)\\b");
    private static final Pattern THROUGH_DAY = Pattern.compile(
            "\\b(?:through(?:out)?|during|for|all through)\\s+the\\s+day\\b"
                    + "|\\ball day long\\b");

    private static final Pattern CLAUSE_SPLIT = Pattern.compile(
            "[.;!\\n]+|\\band then\\b|\\bthen\\b|\\bafter that\\b|\\bafterwards\\b|\\blater\\b"
                    + "|\\bbut\\b"
                    + "|,(?=[^,.;!]*\\b(?:otherwise|the rest|any other time|all other times)\\b)"
                    + "|,(?=\\s*(?:around|about|at|after|from|by|starting|since|in the"
                    + "|during|at night|overnight|on weekends|on weekdays)\\b)"
                    + "|,?\\s*\\band\\b\\s+(?=(?:from|between|after|until|till|before|in the"
                    + "|during|on weekends|on weekdays|on weekend|at night|overnight|evenings?"
                    + "|mornings?|afternoons?|nights?|otherwise|the rest)\\b)");

    private static final String T =
            "(noon|midnight|\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)?)";

    private static final Pattern RANGE_WORDS = Pattern.compile(
            "\\b(?:from|between)\\s+" + T + "\\s*(?:to|until|till|til|and|through|-)\\s*" + T
                    + "(?![\\w:])");
    private static final Pattern RANGE_DASH = Pattern.compile(
            "(?<![\\w:])" + T + "\\s*(?:-|to)\\s*" + T + "(?![\\w:])");
    private static final Pattern UNTIL = Pattern.compile(
            "\\b(?:until|till|til|before|up to|up until|through)\\s+" + T + "(?![\\w:])");
    private static final Pattern AFTER = Pattern.compile(
            "\\b(?:after|from|starting at|starting around|starting|since|beginning at"
                    + "|at around|at about|around|about|by|at)\\s+" + T
                    + "(?![\\w:])");
    private static final Pattern HOLD = Pattern.compile(
            "\\b(?:for|hold(?:ing)?(?: it)? for|stay(?:ing)? for)\\s+(\\d{1,3})\\s*"
                    + "(?:minutes|minute|mins|min)\\b(?:\\s+(?:each|at a time|apiece))?");

    private static final Pattern DEFAULT_WORDS = Pattern.compile(
            "\\b(?:otherwise|the rest of the time|the rest of the day|rest of the time"
                    + "|rest of the day|the rest|any other time|all other times|all day|anytime"
                    + "|any time|all the time|the remainder of the day)\\b");

    private static final Object[][] PERIODS = {
            {Pattern.compile("\\b(?:in the |during the |every |on )?mornings?\\b"), "morning",
                    6 * 60, 12 * 60},
            {Pattern.compile("\\b(?:in the |during the |every |on )?afternoons?\\b"),
                    "afternoon", 12 * 60, 17 * 60},
            {Pattern.compile("\\b(?:in the |during the |every |on )?evenings?\\b"), "evening",
                    17 * 60, 22 * 60},
            {Pattern.compile("\\b(?:at night|overnight|tonight|(?:in the |during the |every |on )?"
                    + "nights?)\\b"), "night", 22 * 60, 6 * 60},
    };

    private static final Object[][] DAYS = {
            {Pattern.compile("\\b(?:on )?weekdays?\\b"), "1-5", "weekdays"},
            {Pattern.compile("\\b(?:on )?(?:weekends?|the weekend)\\b"), "0,6", "weekends"},
            {Pattern.compile("\\b(?:every day|daily|everyday)\\b"), "*", ""},
    };

    private static final String[][] DAY_NAMES = {
            {"sun(?:day)?s?", "0"}, {"mon(?:day)?s?", "1"}, {"tue(?:s|sday)?s?", "2"},
            {"wed(?:nesday)?s?", "3"}, {"thu(?:r|rs|rsday)?s?", "4"}, {"fri(?:day)?s?", "5"},
            {"sat(?:urday)?s?", "6"},
    };
    private static final String[] DAY_LABELS = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};

    // ---- one clause -----------------------------------------------------------------------

    private static final class Clause {
        String text;
        String work;
        Integer start;
        Integer end;
        String period;
        String days = "*";
        String daysLabel = "";
        final Map<String, Double> weights = new LinkedHashMap<>();
        final Map<String, Double> hold = new LinkedHashMap<>();
        boolean defaultHint;

        boolean timed() {
            return start != null || end != null;
        }

        void consume(Matcher m) {
            consume(m.start(), m.end());
        }

        void consume(int s, int e) {
            StringBuilder b = new StringBuilder(work);
            for (int i = s; i < e; i++) {
                b.setCharAt(i, ' ');
            }
            work = b.toString();
        }
    }

    // ---- entry point ----------------------------------------------------------------------

    public static Result parse(@Nullable String text, @Nullable List<Backend> backends) {
        Result r = new Result();
        List<Backend> bs = backends == null ? new ArrayList<Backend>() : backends;
        String s = normalize(text);
        if (s.trim().isEmpty()) {
            r.notes.add("Nothing to read: type a sentence such as "
                    + "\"news in the mornings until 9:30, then art and photos\".");
            return r;
        }

        // Music first: its clause ("if music is playing then show the album art") contains a
        // "then" that is not a change of daypart, so it has to leave before clauses are split.
        Matcher mm = MUSIC_CLAUSE.matcher(s);
        StringBuilder rest = new StringBuilder();
        int last = 0;
        while (mm.find()) {
            String span = mm.group();
            String after = span.replaceFirst("^.*?\\b(?:playing|plays|play|on|going)\\b", "");
            boolean negative = MUSIC_NEGATIVE.matcher(span).find()
                    || (MUSIC_KEEP.matcher(after).find() && !MUSIC_SHOW.matcher(after).find());
            r.musicTakeover = !negative;
            rest.append(s, last, mm.start()).append(" . ");
            last = mm.end();
        }
        rest.append(s.substring(last));
        s = rest.toString();
        if (r.musicTakeover != null) {
            r.notes.add(r.musicTakeover
                    ? "While music plays, the music page takes over the frame."
                    : "Music will not take over the frame.");
        }

        List<Clause> clauses = new ArrayList<>();
        List<String> parts = new ArrayList<>();
        for (String part : CLAUSE_SPLIT.split(s)) {
            splitTimedCommas(part, parts);
        }
        for (String part : parts) {
            String t = part.trim().replaceAll("^[,\\s]+|[,\\s]+$", "");
            if (t.isEmpty()) {
                continue;
            }
            Clause c = readClause(t, bs, r);
            if (c != null) {
                clauses.add(c);
            }
        }

        assemble(clauses, r);
        return r;
    }

    private static final Pattern TIME_HINT = Pattern.compile(
            "\\b(?:\\d{1,2}(?::\\d{2})?\\s*(?:am|pm)?|noon|midnight|mornings?|afternoons?"
                    + "|evenings?|nights?|overnight)\\b");

    /**
     * "news from 6 to 9, art after 7pm" is two parts, while "gen art, photos and news" is one
     * list: a comma separates parts only when the text on both sides names a time.
     */
    private static void splitTimedCommas(String part, List<String> out) {
        String[] pieces = part.split(",");
        StringBuilder cur = new StringBuilder();
        for (String piece : pieces) {
            if (cur.length() > 0 && TIME_HINT.matcher(cur).find()
                    && TIME_HINT.matcher(piece).find()) {
                out.add(cur.toString());
                cur.setLength(0);
            } else if (cur.length() > 0) {
                cur.append(',');
            }
            cur.append(piece);
        }
        out.add(cur.toString());
    }

    // ---- normalizing ----------------------------------------------------------------------

    static String normalize(@Nullable String text) {
        if (text == null) {
            return "";
        }
        String s = text.toLowerCase(Locale.US);
        s = s.replace('’', '\'').replace('‘', '\'');
        s = s.replaceAll("[‐-―−]", "-");
        s = s.replace(' ', ' ').replace(' ', ' ');
        s = s.replace("&", " and ");
        s = s.replaceAll("\\bthru\\b", "through");
        s = s.replaceAll("\\ba\\.?\\s?m\\.?(?=[^a-z]|$)", "am");
        s = s.replaceAll("\\bp\\.?\\s?m\\.?(?=[^a-z]|$)", "pm");
        // 9.30 → 9:30, before "." becomes a clause break.
        s = s.replaceAll("\\b(\\d{1,2})\\.(\\d{2})\\b", "$1:$2");
        s = s.replaceAll("(\\d)\\s+(am|pm)\\b", "$1$2");
        s = s.replaceAll("\\s+", " ");
        return s;
    }

    // ---- reading a clause -----------------------------------------------------------------

    @Nullable
    private static Clause readClause(String text, List<Backend> backends, Result r) {
        Clause c = new Clause();
        c.text = text;
        c.work = " " + text + " ";

        // "Always break in with album art": album art only exists while music plays, so this
        // is the music takeover in other words, not a part of the day.
        Matcher bm = MUSIC_BREAK.matcher(c.work);
        if (bm.find() && MUSIC_WORDS.matcher(c.work).find()) {
            c.consume(bm);
            for (Pattern p : new Pattern[] {MUSIC_WORDS, BREAK_FILLER}) {
                Matcher x = p.matcher(c.work);
                while (x.find()) {
                    c.consume(x);
                }
            }
            if (r.musicTakeover == null) {
                r.musicTakeover = true;
                r.notes.add("While music plays, the music page takes over the frame.");
            }
            for (String word : leftovers(c.work)) {
                if (!r.notUnderstood.contains(word)) {
                    r.notUnderstood.add(word);
                }
            }
            return null;
        }

        // "Through the day" adds nothing: an untimed part already runs until the next one.
        Matcher td = THROUGH_DAY.matcher(c.work);
        while (td.find()) {
            c.consume(td);
        }

        Matcher m = DEFAULT_WORDS.matcher(c.work);
        while (m.find()) {
            c.defaultHint = true;
            c.consume(m);
        }

        m = HOLD.matcher(c.work);
        Integer holdMin = null;
        while (m.find()) {
            holdMin = Integer.parseInt(m.group(1));
            c.consume(m);
        }

        readDays(c);
        readTimes(c, r);
        readSources(c, backends);

        if (holdMin != null) {
            int h = holdMin;
            if (h > DaypartRule.MAX_HOLD_MINUTES) {
                r.notes.add("Holds are capped at " + DaypartRule.MAX_HOLD_MINUTES
                        + " minutes; used " + DaypartRule.MAX_HOLD_MINUTES + " instead of " + h
                        + ".");
                h = DaypartRule.MAX_HOLD_MINUTES;
            }
            if (h > 0) {
                for (String k : c.weights.keySet()) {
                    c.hold.put(k, (double) h);
                }
            }
        }

        for (String word : leftovers(c.work)) {
            if (!r.notUnderstood.contains(word)) {
                r.notUnderstood.add(word);
            }
        }

        if (c.weights.isEmpty()) {
            if (c.timed() || c.defaultHint || c.period != null) {
                r.notes.add("Found no source to show in \"" + text + "\", so that part was left"
                        + " out.");
            }
            return null;
        }
        return c;
    }

    private static void readDays(Clause c) {
        for (Object[] d : DAYS) {
            Matcher m = ((Pattern) d[0]).matcher(c.work);
            if (m.find()) {
                c.days = (String) d[1];
                c.daysLabel = (String) d[2];
                c.consume(m);
                return;
            }
        }
        boolean[] on = new boolean[7];
        boolean any = false;
        for (int i = 0; i < DAY_NAMES.length; i++) {
            Matcher m = Pattern.compile("\\b(?:on |every )?" + DAY_NAMES[i][0] + "\\b")
                    .matcher(c.work);
            while (m.find()) {
                on[i] = true;
                any = true;
                c.consume(m);
            }
        }
        if (!any) {
            return;
        }
        StringBuilder f = new StringBuilder();
        StringBuilder l = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            if (on[i]) {
                if (f.length() > 0) {
                    f.append(',');
                    l.append(' ');
                }
                f.append(i);
                l.append(DAY_LABELS[i]);
            }
        }
        c.days = f.toString();
        c.daysLabel = l.toString();
    }

    private static void readTimes(Clause c, Result r) {
        Integer pStart = null;
        Integer pEnd = null;
        for (Object[] p : PERIODS) {
            Matcher m = ((Pattern) p[0]).matcher(c.work);
            if (m.find()) {
                c.period = (String) p[1];
                pStart = (Integer) p[2];
                pEnd = (Integer) p[3];
                c.consume(m);
                break;
            }
        }

        Matcher m = RANGE_WORDS.matcher(c.work);
        if (!m.find()) {
            m = RANGE_DASH.matcher(c.work);
            if (!m.find()) {
                m = null;
            }
        }
        if (m != null) {
            int[] pair = resolvePair(m.group(1), m.group(2), c.period, r);
            c.start = pair[0];
            c.end = pair[1];
            c.consume(m);
        } else {
            Matcher u = UNTIL.matcher(c.work);
            if (u.find()) {
                c.end = asEnd(resolve(u.group(1), c.period, r));
                c.consume(u);
            }
            Matcher a = AFTER.matcher(c.work);
            if (a.find()) {
                c.start = asStart(resolve(a.group(1), c.period, r));
                c.consume(a);
            }
        }
        if (c.period != null) {
            if (c.start == null) {
                c.start = pStart;
            }
            if (c.end == null) {
                c.end = pEnd;
            }
        }
    }

    private static void readSources(Clause c, List<Backend> backends) {
        // Backend ids typed literally ("web-2") name themselves.
        for (Backend b : backends) {
            if (b.id.isEmpty()) {
                continue;
            }
            Matcher m = Pattern.compile("(?<![\\w-])" + Pattern.quote(b.id.toLowerCase(Locale.US))
                    + "(?![\\w-])").matcher(c.work);
            while (m.find()) {
                addSource(c, b.id, weightBefore(c.work, m.start()), backends);
                c.consume(m);
            }
        }
        List<String[]> words = new ArrayList<>();
        for (String[] w : SOURCE_WORDS) {
            words.add(w);
        }
        // Longest phrase first, stable for equal lengths.
        for (int i = 1; i < words.size(); i++) {
            String[] x = words.get(i);
            int j = i - 1;
            while (j >= 0 && words.get(j)[0].length() < x[0].length()) {
                words.set(j + 1, words.get(j));
                j--;
            }
            words.set(j + 1, x);
        }
        for (String[] w : words) {
            Matcher m = Pattern.compile("\\b" + Pattern.quote(w[0]) + "\\b").matcher(c.work);
            while (m.find()) {
                double weight = weightBefore(c.work, m.start());
                c.consume(m);
                if (w[1].startsWith("@")) {
                    String type = w[1].substring(1);
                    for (Backend b : backends) {
                        if (b.type.equals(type)) {
                            addSource(c, b.id, weight, backends);
                        }
                    }
                } else {
                    addSource(c, w[1], weight, backends);
                }
            }
        }
        // Equal weights are written as 1, so "a mixture of art and photos" reads as 1:1.
        boolean same = true;
        Double first = null;
        for (Double v : c.weights.values()) {
            if (first == null) {
                first = v;
            } else if (!first.equals(v)) {
                same = false;
            }
        }
        if (same) {
            for (Map.Entry<String, Double> e : c.weights.entrySet()) {
                e.setValue(1.0);
            }
        }
    }

    /** "photos" also names every Immich and Flickr library, whose assets have no kind. */
    private static void addSource(Clause c, String key, double weight, List<Backend> backends) {
        put(c, key, weight);
        if (DaypartRule.KIND_PHOTOS.equals(key)) {
            for (Backend b : backends) {
                if ("immich".equals(b.type) || "flickr".equals(b.type)) {
                    put(c, b.id, weight);
                }
            }
        }
    }

    private static void put(Clause c, String key, double weight) {
        Double old = c.weights.get(key);
        if (old == null || old < weight) {
            c.weights.put(key, weight);
        }
    }

    private static final Pattern MOSTLY = Pattern.compile(
            "\\b(?:mostly|mainly|primarily|lots of|lot of|plenty of|more|heavy on)\\s*$");
    private static final Pattern SOME = Pattern.compile(
            "\\b(?:some|a little|a bit of|a few|occasional|occasionally|less|a sprinkle of"
                    + "|sprinkle of|a touch of|now and then)\\s*$");

    /** 3 after "mostly", 1 after "some", 2 otherwise; looks at the few words just before. */
    private static double weightBefore(String work, int at) {
        int from = Math.max(0, at - 24);
        String before = work.substring(from, at).replaceAll("\\s+", " ");
        if (MOSTLY.matcher(before).find()) {
            return 3;
        }
        if (SOME.matcher(before).find()) {
            return 1;
        }
        return 2;
    }

    private static List<String> leftovers(String work) {
        String s = work;
        for (String f : FILLER) {
            if (f.contains(" ")) {
                s = s.replace(f, " ");
            }
        }
        List<String> out = new ArrayList<>();
        for (String w : s.split("[^a-z0-9':\\-]+")) {
            String t = w.replaceAll("^[-']+|[-']+$", "");
            if (t.isEmpty()) {
                continue;
            }
            boolean filler = false;
            for (String f : FILLER) {
                if (f.equals(t)) {
                    filler = true;
                    break;
                }
            }
            if (!filler) {
                out.add(t);
            }
        }
        return out;
    }

    // ---- times ----------------------------------------------------------------------------

    private static final Pattern TOKEN = Pattern.compile(
            "^(noon|midnight)$|^(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$");

    /** {hour, minute, suffix(0 none, 1 am, 2 pm, 3 noon, 4 midnight)} or null. */
    @Nullable
    private static int[] token(String t) {
        Matcher m = TOKEN.matcher(t.trim());
        if (!m.matches()) {
            return null;
        }
        if (m.group(1) != null) {
            return m.group(1).equals("noon") ? new int[] {12, 0, 3} : new int[] {0, 0, 4};
        }
        int h = Integer.parseInt(m.group(2));
        int min = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
        if (h > 24 || min > 59) {
            return null;
        }
        int suf = m.group(4) == null ? 0 : (m.group(4).equals("am") ? 1 : 2);
        if (suf != 0 && (h == 0 || h > 12)) {
            suf = 0;
        }
        return new int[] {h, min, suf};
    }

    /** Minutes since midnight for a token, or -1. */
    private static int minutes(int[] t, int suffix, @Nullable String period, Result r,
            String raw) {
        int h = t[0];
        int min = t[1];
        if (t[2] == 3) {
            return 12 * 60;
        }
        if (t[2] == 4) {
            return 0;
        }
        if (h == 24) {
            return DAY;
        }
        if (suffix == 1) {
            return (h == 12 ? 0 : h) * 60 + min;
        }
        if (suffix == 2) {
            return (h == 12 ? 12 : h + 12) * 60 + min;
        }
        if (h == 0 || h > 12) {
            return h * 60 + min;
        }
        if (period != null) {
            switch (period) {
                case "morning":
                    return (h == 12 ? 12 : h) * 60 + min;
                case "afternoon":
                case "evening":
                    return (h == 12 ? 12 : h + 12) * 60 + min;
                case "night":
                    if (h >= 6 && h < 12) {
                        return (h + 12) * 60 + min;
                    }
                    return (h == 12 ? 0 : h) * 60 + min;
                default:
                    break;
            }
        }
        int out;
        if (h >= 7 && h <= 11) {
            out = h * 60 + min;
            r.notes.add("Read \"" + raw.trim() + "\" as " + clock(out) + ".");
        } else if (h == 12) {
            out = 12 * 60 + min;
            r.notes.add("Read \"" + raw.trim() + "\" as " + clock(out) + ".");
        } else {
            out = (h + 12) * 60 + min;
            r.notes.add("Read \"" + raw.trim() + "\" as " + clock(out) + ".");
        }
        return out;
    }

    private static int resolve(String raw, @Nullable String period, Result r) {
        int[] t = token(raw);
        if (t == null) {
            return -1;
        }
        return minutes(t, t[2] == 1 || t[2] == 2 ? t[2] : 0, period, r, raw);
    }

    private static int asStart(int m) {
        return m == DAY ? 0 : m;
    }

    private static int asEnd(int m) {
        return m == 0 ? DAY : m;
    }

    /** Resolves "9 to 5pm" by trying both readings of the bare side and keeping the shorter. */
    private static int[] resolvePair(String a, String b, @Nullable String period, Result r) {
        int[] ta = token(a);
        int[] tb = token(b);
        if (ta == null || tb == null) {
            return new int[] {-1, -1};
        }
        boolean sa = ta[2] == 1 || ta[2] == 2;
        boolean sb = tb[2] == 1 || tb[2] == 2;
        // "6 to 9" with no am/pm anywhere: both ends sit in the same half of the day, the
        // morning when it starts at 6 or later, and the reading is said out loud.
        if (period == null && ta[2] == 0 && tb[2] == 0 && ta[0] >= 1 && tb[0] <= 11
                && ta[0] < tb[0]) {
            int half = ta[0] >= 6 ? 1 : 2;
            Result scratch = new Result();
            int start = minutes(ta, half, null, scratch, a);
            int end = minutes(tb, half, null, scratch, b);
            r.notes.add("Read \"" + a.trim() + " to " + b.trim() + "\" as " + clock(start) + "-"
                    + clock(end) + ".");
            return new int[] {start, end};
        }
        if (sa == sb || ta[2] >= 3 || tb[2] >= 3 || ta[0] > 12 || tb[0] > 12 || ta[0] == 0
                || tb[0] == 0) {
            return new int[] {asStart(resolve(a, period, r)), asEnd(resolve(b, period, r))};
        }
        Result scratch = new Result();
        if (sa) {
            int start = minutes(ta, ta[2], period, scratch, a);
            int same = asEnd(minutes(tb, ta[2], period, scratch, b));
            int other = asEnd(minutes(tb, 3 - ta[2], period, scratch, b));
            int end = span(start, same) <= span(start, other) ? same : other;
            return new int[] {asStart(start), end};
        }
        int end = asEnd(minutes(tb, tb[2], period, scratch, b));
        int same = minutes(ta, tb[2], period, scratch, a);
        int other = minutes(ta, 3 - tb[2], period, scratch, a);
        int start = span(same, end) <= span(other, end) ? same : other;
        return new int[] {asStart(start), end};
    }

    private static int span(int s, int e) {
        int d = (e - s) % DAY;
        return d <= 0 ? d + DAY : d;
    }

    // ---- assembling -----------------------------------------------------------------------

    private static void assemble(List<Clause> clauses, Result r) {
        // Drop unusable times (an unparseable token) rather than inventing one.
        for (Clause c : clauses) {
            if (c.start != null && c.start < 0) {
                c.start = null;
            }
            if (c.end != null && c.end < 0) {
                c.end = null;
            }
        }
        // A sentence that walks through a day ("news from 6, ..., art from 7pm") and names no
        // rest-of-the-day part means its last part runs until the first one starts again.
        Integer dayStart = null;
        boolean namesDefault = false;
        for (int i = 0; i < clauses.size(); i++) {
            Clause c = clauses.get(i);
            if (dayStart == null && c.start != null) {
                dayStart = c.start;
            }
            if (c.defaultHint || (!c.timed() && i == clauses.size() - 1)) {
                namesDefault = true;
            }
        }
        List<ScheduleDaypart> timed = new ArrayList<>();
        ScheduleDaypart fallback = null;
        Integer prevEnd = null;
        for (int i = 0; i < clauses.size(); i++) {
            Clause c = clauses.get(i);
            Clause next = i + 1 < clauses.size() ? clauses.get(i + 1) : null;
            boolean untimed = !c.timed();
            if (untimed) {
                boolean last = next == null;
                Integer nextStart = next == null ? null : next.start;
                if (!c.defaultHint && !last && prevEnd != null && nextStart != null
                        && !prevEnd.equals(nextStart)) {
                    c.start = prevEnd;
                    c.end = nextStart;
                } else {
                    ScheduleDaypart d = part(c, null);
                    d.name = "Rest of the day";
                    if (fallback == null) {
                        fallback = d;
                    } else {
                        r.notes.add("Only one part can cover the rest of the day; \"" + c.text
                                + "\" was left out.");
                    }
                    prevEnd = null;
                    continue;
                }
            }
            if (c.start == null) {
                if (prevEnd != null) {
                    c.start = prevEnd;
                } else {
                    c.start = 0;
                    r.notes.add("\"" + c.text + "\" has no start time, so it starts at"
                            + " midnight.");
                }
            }
            if (c.end == null) {
                if (next != null && next.start != null) {
                    c.end = next.start;
                } else if (next == null && !namesDefault && dayStart != null && dayStart > 0
                        && !dayStart.equals(c.start) && i > 0) {
                    c.end = dayStart;
                    r.notes.add("\"" + c.text + "\" runs until " + clock(dayStart)
                            + ", when the day starts again.");
                } else {
                    c.end = DAY;
                }
            }
            if (c.start.equals(c.end) || (c.start == 0 && c.end == DAY)) {
                if (c.start == 0 && c.end == DAY && "*".equals(c.days)) {
                    ScheduleDaypart d = part(c, null);
                    d.name = "Rest of the day";
                    if (fallback == null) {
                        fallback = d;
                    }
                    prevEnd = null;
                    continue;
                }
                if (c.start.equals(c.end)) {
                    r.notes.add("\"" + c.text + "\" starts and ends at " + clock(c.start)
                            + ", so it was left out.");
                    continue;
                }
            }
            List<String> when = crons(c.start, c.end, c.days);
            ScheduleDaypart d = part(c, when);
            d.name = label(c.start, c.end, c.daysLabel);
            timed.add(d);
            prevEnd = c.end == DAY ? 0 : c.end;
        }
        for (ScheduleDaypart d : timed) {
            if (r.dayparts.size() >= MAX_PARTS - (fallback == null ? 0 : 1)) {
                r.notes.add("At most " + MAX_PARTS + " parts are kept; the rest were left out.");
                break;
            }
            r.dayparts.add(d);
        }
        if (fallback != null) {
            r.dayparts.add(fallback);
        }
        if (r.dayparts.isEmpty() && r.musicTakeover == null) {
            r.notes.add("Found nothing to schedule. Name a source (photos, art, news, Spotify,"
                    + " music) and, if you like, a time.");
        }
    }

    private static ScheduleDaypart part(Clause c, @Nullable List<String> when) {
        ScheduleDaypart d = new ScheduleDaypart();
        d.when = when;
        d.weights = new LinkedHashMap<>(c.weights);
        if (!c.hold.isEmpty()) {
            d.holdMinutes = new LinkedHashMap<>(c.hold);
        }
        return d;
    }

    /** Cron expressions covering [start, end) minutes, wrapping past midnight. */
    static List<String> crons(int start, int end, String days) {
        List<String> out = new ArrayList<>();
        if (end > start) {
            segment(start, end, days, out);
        } else {
            segment(start, DAY, days, out);
            segment(0, end, days, out);
        }
        return out;
    }

    private static void segment(int s, int e, String days, List<String> out) {
        if (e <= s) {
            return;
        }
        int sh = s / 60;
        int sm = s % 60;
        int eh = e / 60;
        int em = e % 60;
        String tail = " * * " + days;
        if (sh == eh) {
            out.add(range(sm, em - 1, 0, 59) + " " + sh + tail);
            return;
        }
        int firstFull = sh;
        if (sm > 0) {
            out.add(range(sm, 59, 0, 59) + " " + sh + tail);
            firstFull = sh + 1;
        }
        int lastFull = eh - 1;
        if (firstFull <= lastFull) {
            out.add("* " + range(firstFull, lastFull, 0, 23) + tail);
        }
        if (em > 0) {
            out.add(range(0, em - 1, 0, 59) + " " + eh + tail);
        }
    }

    private static String range(int a, int b, int min, int max) {
        if (a == min && b == max) {
            return "*";
        }
        return a == b ? String.valueOf(a) : a + "-" + b;
    }

    static String clock(int m) {
        int mm = m % DAY;
        int h = mm / 60;
        int min = mm % 60;
        if (mm == 0) {
            return "midnight";
        }
        if (mm == 12 * 60) {
            return "noon";
        }
        String suffix = h < 12 ? "am" : "pm";
        int h12 = h % 12 == 0 ? 12 : h % 12;
        return min == 0 ? h12 + suffix : h12 + ":" + (min < 10 ? "0" : "") + min + suffix;
    }

    private static String label(int start, int end, String days) {
        String l = clock(start) + "-" + clock(end);
        if (!days.isEmpty()) {
            l = l + " " + days;
        }
        return l.length() > 40 ? l.substring(0, 40).trim() : l;
    }
}
