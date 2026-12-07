package com.example.taskertorch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The brain of the caption saver. It knows nothing about Android, so it can be tested on a computer.
 *
 * It is fed what Telegram shows on the screen (many times a second) and works out:
 *  - the REAL video time, read from Telegram's own time display ("02:14 / 04:15");
 *  - which text box holds the captions, and every caption line (no line is ever dropped);
 *  - the video's name, when Telegram shows it;
 *  - when the video is PAUSED, when captions are MISSING, and when the video has ENDED or was LEFT.
 *
 * At the end it builds the transcript: real start time, real end time, the real times of any
 * stretch where the video played but no caption appeared, and the text in readable paragraphs.
 */
public final class CaptionEngine {

    // ------------------------------------------------------------------ public types

    /** Called when something needs the user's attention. Everything is called on one thread. */
    public interface Listener {
        /** A live warning to show the user (for example: no captions for 10 seconds). */
        void onWarning(String title, String message);

        /** The video stopped moving. Positions are in seconds. */
        void onPaused(long positionSec, long durationSec);

        /** The capture should stop now: "video ended" or "left the video". */
        void onAutoStop(String reason);
    }

    /** One piece of text found on the screen. [key] says which box it came from. */
    public static final class Node {
        public final String key;
        public final String text;

        public Node(String key, String text) {
            this.key = key;
            this.text = text;
        }
    }

    /** A stretch of the video (in seconds) that played without any new caption. */
    public static final class Gap {
        public final long fromSec;
        public final long toSec;

        Gap(long fromSec, long toSec) {
            this.fromSec = fromSec;
            this.toSec = toSec;
        }
    }

    /** The finished capture. */
    public static final class Result {
        public final String name;
        public final long startSec;      // video time of the first caption (-1 if unknown)
        public final long endSec;        // video time of the last caption (-1 if unknown)
        public final long durationSec;   // length of the video (-1 if unknown)
        public final String stopReason;
        public final List<Gap> gaps;
        public final Gap trailingGap;    // no caption between the last caption and the end of the video (or null)
        public final List<TranscriptMerger.Segment> segments;
        public final int words;
        public final int captionUpdates;

        Result(String name, long startSec, long endSec, long durationSec, String stopReason,
               List<Gap> gaps, Gap trailingGap, List<TranscriptMerger.Segment> segments, int words,
               int captionUpdates) {
            this.name = name;
            this.startSec = startSec;
            this.endSec = endSec;
            this.durationSec = durationSec;
            this.stopReason = stopReason;
            this.gaps = gaps;
            this.trailingGap = trailingGap;
            this.segments = segments;
            this.words = words;
            this.captionUpdates = captionUpdates;
        }

        public boolean hasCaptions() {
            return !segments.isEmpty();
        }

        /**
         * The transcript text, all in ONE file. Real video times appear: in the header, as a START line,
         * as an END line, and as a "NO CAPTION" line at the exact place where captions were missing.
         * If [markEveryMin] > 0 there is also a small mark every few minutes.
         */
        public String render(int markEveryMin, String capturedAt) {
            StringBuilder b = new StringBuilder();
            b.append("CaptionKeeper transcript\n");
            b.append("Video: ").append(name).append('\n');
            b.append("Captured: ").append(capturedAt).append(" (phone time)\n");
            b.append("Video length: ").append(hms(durationSec)).append('\n');
            b.append("Captions start at video time: ").append(hms(startSec)).append('\n');
            b.append("Captions end at video time:   ").append(hms(endSec)).append('\n');
            b.append("Stopped because: ").append(stopReason).append('\n');
            if (gaps.isEmpty()) {
                b.append("No caption visible while the video played: none (no stretch of ")
                        .append(GAP_MIN_SEC).append(" seconds or more)\n");
            } else {
                b.append("No caption visible while the video played (video time; the speaker may have been silent,\n");
                b.append("or captions were not shown). Each one is also marked inside the text below:\n");
                for (Gap g : gaps) {
                    b.append("   ").append(hms(g.fromSec)).append(" to ").append(hms(g.toSec))
                            .append("  (").append(span(g.toSec - g.fromSec)).append(")\n");
                }
            }
            b.append("Nothing is summarised or shortened. The raw log has every single change.\n");
            b.append("================================================================\n\n");

            if (segments.isEmpty()) {
                b.append("No caption text was found on Telegram's screen.\n");
                b.append("Open the key report and the raw log: they show what the screen did contain.\n");
                return b.toString();
            }

            b.append("[START  video time ").append(hms(startSec)).append("]\n\n");

            long markStep = markEveryMin > 0 ? markEveryMin * 60L : 0;
            long lastMark = markStep > 0 && startSec >= 0 ? startSec / markStep : 0;

            StringBuilder paragraph = new StringBuilder();
            long previousSec = -1;
            for (TranscriptMerger.Segment s : segments) {
                long sec = s.startMs / 1000;

                // Captions were missing just before this line: say so, at this exact place.
                if (s.gapToSec >= 0) {
                    flush(b, paragraph);
                    appendGapLine(b, s.gapFromSec, s.gapToSec);
                    previousSec = -1;
                }

                // A small time mark every few minutes (real video time), right above the line it belongs to.
                if (markStep > 0 && sec >= 0 && sec / markStep > lastMark) {
                    flush(b, paragraph);
                    lastMark = sec / markStep;
                    b.append("--- ").append(hms(lastMark * markStep)).append(" ---\n\n");
                    previousSec = -1;
                }

                // A new paragraph only where a sentence has ended, never in the middle of one.
                boolean sentenceEnded = endsSentence(paragraph);
                boolean pause = previousSec >= 0 && sec - previousSec >= PARAGRAPH_BREAK_SEC;
                boolean longPause = previousSec >= 0 && sec - previousSec >= PARAGRAPH_LONG_BREAK_SEC;
                boolean tooLong = paragraph.length() >= PARAGRAPH_MAX_CHARS;
                if (paragraph.length() > 0 && ((sentenceEnded && (pause || tooLong)) || longPause)) {
                    flush(b, paragraph);
                }

                if (paragraph.length() > 0) paragraph.append(' ');
                paragraph.append(s.text);
                previousSec = sec;
            }
            flush(b, paragraph);

            // The video kept playing after the last caption until its end.
            if (trailingGap != null) appendGapLine(b, trailingGap.fromSec, trailingGap.toSec);

            b.append("[END  video time ").append(hms(endSec)).append("]\n");
            return b.toString();
        }

        private static void appendGapLine(StringBuilder b, long fromSec, long toSec) {
            b.append("[NO CAPTION  from ").append(hms(fromSec)).append(" to ").append(hms(toSec))
                    .append("  (").append(span(toSec - fromSec)).append(")]\n\n");
        }

        /** "14 s" or "1 min 5 s". */
        static String span(long sec) {
            if (sec < 60) return sec + " s";
            return (sec / 60) + " min " + (sec % 60) + " s";
        }

        private static boolean endsSentence(StringBuilder text) {
            int i = text.length() - 1;
            while (i >= 0 && Character.isWhitespace(text.charAt(i))) i--;
            if (i < 0) return false;
            char c = text.charAt(i);
            return c == '.' || c == '?' || c == '!' || c == '।'; // । = the Hindi full stop
        }

        private static void flush(StringBuilder out, StringBuilder paragraph) {
            if (paragraph.length() == 0) return;
            out.append(paragraph).append("\n\n");
            paragraph.setLength(0);
        }
    }

    // ------------------------------------------------------------------ settings

    static final long PAUSE_AFTER_MS = 12_000;        // video position did not move for this long = paused
    static final long NO_CAPTION_WARN_MS = 10_000;    // video plays but no caption for this long = warn
    static final long LEFT_VIDEO_AFTER_MS = 25_000;   // no video time display for this long = left the video
    static final long END_STILL_MS = 4_000;           // standing still at the very end = ended
    static final long GAP_MIN_SEC = 10;               // shorter caption-free stretches are not reported
    static final long PARAGRAPH_BREAK_SEC = 5;        // this much video time between captions = new paragraph (at a sentence end)
    static final long PARAGRAPH_LONG_BREAK_SEC = 20;  // a long silence always starts a new paragraph
    static final int PARAGRAPH_MAX_CHARS = 700;
    private static final int MIN_CAPTION_LINES = 5;   // a text box needs this many lines to count as captions

    // Boxes that can never hold captions.
    private static final Set<String> IGNORED_KINDS = new HashSet<>(java.util.Arrays.asList(
            "ImageButton", "ImageView", "SeekBar", "ProgressBar", "Button", "CheckBox"));
    private static final Set<String> CHROME_TEXTS = new HashSet<>(java.util.Arrays.asList(
            "forward", "more options", "go back", "back", "share", "download", "close"));

    // "02:14 / 04:15" or "1:02:14 / 1:59:00"
    private static final Pattern POSITION = Pattern.compile(
            "^\\s*((?:\\d+:)?\\d{1,2}:\\d{2})\\s*/\\s*((?:\\d+:)?\\d{1,2}:\\d{2})\\s*$");
    // "2 minutes 24 seconds of 4 minutes 15 seconds"
    private static final Pattern SEEK_DESCRIPTION = Pattern.compile(
            "(?i)(?:(\\d+)\\s*hours?)?\\s*(?:(\\d+)\\s*minutes?)?\\s*(?:(\\d+)\\s*seconds?)\\s*of\\s*"
                    + "(?:(\\d+)\\s*hours?)?\\s*(?:(\\d+)\\s*minutes?)?\\s*(?:(\\d+)\\s*seconds?)");
    private static final Pattern TIME_LIKE = Pattern.compile("^[0-9: /.\\-]+$");
    private static final Pattern Y_BUCKET = Pattern.compile("\\|y(\\d+)$");

    // ------------------------------------------------------------------ state

    private static final class Event {
        final long posSec;     // real video time when this text appeared (-1 if unknown)
        final long realMs;     // phone clock when this text appeared
        final String text;

        Event(long posSec, long realMs, String text) {
            this.posSec = posSec;
            this.realMs = realMs;
            this.text = text;
        }
    }

    /** All the boxes of one kind (for example every "EditText"), because captions move between boxes. */
    private static final class Group {
        final List<Event> events = new ArrayList<>();
        int usableCount = 0;
        long usableLength = 0;
        long lastUsableMs = -1;
    }

    private static final class KeyStat {
        int count = 0;
        long totalLength = 0;
        String first = "";
        String last = "";
    }

    private final double speed;
    private final String typedName;
    private final Listener listener;

    private final Map<String, String> lastTextByKey = new HashMap<>();
    private final Map<String, Group> groups = new LinkedHashMap<>();
    private final Map<String, KeyStat> keyStats = new LinkedHashMap<>();

    private long posSec = -1;
    private long durSec = -1;
    private long posChangedMs = -1;
    private long lastPlayerSeenMs = -1;
    private long playerFirstSeenMs = -1;
    private int seekY = -1;
    private String title = null;

    private boolean pausedNotified = false;
    private boolean noCaptionWarned = false;
    private boolean stopRequested = false;
    private boolean pendingEnd = false;
    private String stopReason = null;

    public CaptionEngine(double speed, String typedName, Listener listener) {
        this.speed = speed;
        this.typedName = typedName == null ? "" : typedName.trim();
        this.listener = listener;
    }

    // ------------------------------------------------------------------ feeding the screen

    /** [nodes] is every visible text on Telegram's screen right now. [nowMs] is the phone clock. */
    public void onScreen(long nowMs, List<Node> nodes) {
        if (stopRequested) return;

        // Pass 1: the video's real time. Only a time display that CHANGED is trusted, because Telegram
        // keeps two time displays and the one that is not in use can show an old value.
        long newest = -1;
        long newestDuration = -1;
        boolean playerPresent = false;
        for (Node n : nodes) {
            String kind = kindOf(n.key);
            if ("SeekBar".equals(kind)) {
                int y = yOf(n.key);
                if (y > 0) seekY = y;
            }
            long[] parsed = parsePosition(n.text, kind);
            if (parsed == null) continue;
            playerPresent = true;
            if (n.text.equals(lastTextByKey.get(n.key))) continue; // unchanged: could be an old value
            if (parsed[0] > newest) {
                newest = parsed[0];
                newestDuration = parsed[1];
            }
        }
        if (playerPresent) {
            lastPlayerSeenMs = nowMs;
            if (playerFirstSeenMs < 0) playerFirstSeenMs = nowMs;
        }
        if (newest >= 0) applyPosition(nowMs, newest, newestDuration);

        // Pass 2: every text that changed. This also runs in the very moment the video ends,
        // because the last caption often appears together with the video going back to 00:00.
        for (Node n : nodes) {
            if (n.text.equals(lastTextByKey.get(n.key))) continue;
            lastTextByKey.put(n.key, n.text);
            recordKey(n);
            detectTitle(n);
            addEvent(nowMs, n);
        }

        if (pendingEnd) endVideo("video ended");
    }

    /** Call about once a second. Checks for pause, missing captions, end of video, leaving the video. */
    public void tick(long nowMs) {
        if (stopRequested) return;

        if (lastPlayerSeenMs >= 0 && nowMs - lastPlayerSeenMs >= LEFT_VIDEO_AFTER_MS) {
            endVideo("left the video");
            return;
        }
        if (posSec < 0 || posChangedMs < 0) return;

        long stillFor = nowMs - posChangedMs;
        boolean atEnd = durSec > 0 && posSec >= durSec - 3;
        if (atEnd && stillFor >= END_STILL_MS) {
            endVideo("video ended");
            return;
        }

        if (!atEnd && stillFor >= PAUSE_AFTER_MS && !pausedNotified) {
            pausedNotified = true;
            listener.onPaused(posSec, durSec);
            listener.onWarning("Video paused", "The video stopped at " + hms(posSec) + ".");
        }

        boolean playing = stillFor < 6_000;
        long lastCaption = lastCaptionMs();
        if (lastCaption < 0) lastCaption = playerFirstSeenMs;
        if (playing && lastCaption >= 0 && nowMs - lastCaption >= NO_CAPTION_WARN_MS) {
            if (!noCaptionWarned) {
                noCaptionWarned = true;
                listener.onWarning("No captions",
                        "No captions for 10 seconds, is CC switched on? (video time " + hms(posSec) + ")");
            }
        } else if (lastCaption >= 0 && nowMs - lastCaption < NO_CAPTION_WARN_MS) {
            noCaptionWarned = false; // captions are back: warn again next time they stop
        }
    }

    // ------------------------------------------------------------------ for the screen of the app

    /** The name to use: what the user typed, else Telegram's name for the video, else "video". */
    public String name() {
        if (!typedName.isEmpty()) return typedName;
        if (title != null && !title.isEmpty()) return title;
        return "video";
    }

    public long positionSec() {
        return posSec;
    }

    public long durationSec() {
        return durSec;
    }

    public boolean isStopRequested() {
        return stopRequested;
    }

    /** True once a text box with enough caption lines was found. */
    public boolean captionsFound() {
        return pickGroup() != null;
    }

    public int captionLines() {
        String g = pickGroup();
        return g == null ? 0 : groups.get(g).usableCount;
    }

    /** The last few caption lines, for the live view. */
    public String preview(int count) {
        String g = pickGroup();
        if (g == null) return "";
        List<Event> events = groups.get(g).events;
        StringBuilder b = new StringBuilder();
        int from = Math.max(0, events.size() - count);
        for (int i = from; i < events.size(); i++) {
            if (b.length() > 0) b.append("\n\n");
            b.append(events.get(i).text);
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ finishing

    /** Builds the finished capture. [reason] says why it stopped; null uses the automatic reason. */
    public Result finish(String reason) {
        String why = reason != null ? reason : (stopReason != null ? stopReason : "you pressed Stop");
        String key = pickGroup();
        List<Event> all = key == null ? Collections.<Event>emptyList() : groups.get(key).events;

        // Only captions with real text count (a blank caption box is not a caption).
        List<Event> events = new ArrayList<>();
        for (Event e : all) {
            if (!e.text.trim().isEmpty()) events.add(e);
        }

        // The stretches with no caption, each remembered at the caption that came right after it.
        Map<Integer, Gap> gapBefore = findGaps(events);

        List<TranscriptMerger.Snapshot> snapshots = new ArrayList<>();
        for (int i = 0; i < events.size(); i++) {
            Event e = events.get(i);
            Gap g = gapBefore.get(i);
            snapshots.add(new TranscriptMerger.Snapshot(
                    Math.max(0, e.posSec) * 1000L, e.text, g == null ? -1 : g.fromSec, g == null ? -1 : g.toSec));
        }
        List<TranscriptMerger.Segment> segments = TranscriptMerger.merge(snapshots);

        long start = events.isEmpty() ? -1 : events.get(0).posSec;
        long end = events.isEmpty() ? -1 : events.get(events.size() - 1).posSec;

        List<Gap> gaps = new ArrayList<>(gapBefore.values());
        // The video played to its end after the last caption: that stretch had no caption either.
        Gap trailing = null;
        if ("video ended".equals(why) && end >= 0 && durSec > 0 && durSec - end >= GAP_MIN_SEC) {
            trailing = new Gap(end, durSec);
            gaps.add(trailing);
        }

        int words = 0;
        for (TranscriptMerger.Segment s : segments) words += countWords(s.text);

        return new Result(name(), start, end, durSec, why, gaps, trailing, segments, words, events.size());
    }

    /** Which boxes on Telegram's screen changed, and how often (for checking). */
    public String keyReport() {
        StringBuilder b = new StringBuilder();
        b.append("CaptionKeeper key report for: ").append(name()).append('\n');
        b.append("Which text boxes on Telegram's screen changed, and how often.\n");
        b.append("The caption box should be near the top: many changes and sentence-length text.\n");
        b.append("Video time display readable: ").append(posSec >= 0 ? "yes (last " + hms(posSec) + " / " + hms(durSec) + ")" : "NO").append('\n');
        b.append("Video name from Telegram: ").append(title == null ? "not found" : title).append('\n');
        b.append("Caption box used: ").append(pickGroup() == null ? "none found" : pickGroup()).append('\n');
        b.append("================================================================\n\n");

        List<Map.Entry<String, KeyStat>> rows = new ArrayList<>(keyStats.entrySet());
        Collections.sort(rows, (a, c) -> Integer.compare(c.getValue().count, a.getValue().count));
        if (rows.isEmpty()) b.append("No text at all was read from Telegram.\n");
        int shown = 0;
        for (Map.Entry<String, KeyStat> row : rows) {
            if (shown++ >= 60) break;
            KeyStat k = row.getValue();
            long avg = k.count == 0 ? 0 : k.totalLength / k.count;
            b.append(row.getKey()).append('\n');
            b.append("   changes: ").append(k.count).append("   average length: ").append(avg).append('\n');
            b.append("   first:  ").append(shorten(k.first)).append('\n');
            b.append("   last:   ").append(shorten(k.last)).append("\n\n");
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ video time

    private void applyPosition(long nowMs, long newPos, long newDur) {
        if (newDur > 0) durSec = newDur;
        if (newPos == posSec) return;

        // The video went back to the start after reaching its end: it has finished. The position is
        // NOT updated, so captions that appear in this same moment still get the real end time.
        if (posSec >= 0 && durSec > 0 && posSec >= durSec - 15 && newPos <= 2 && posSec - newPos > 10) {
            pendingEnd = true;
            return;
        }
        posSec = newPos;
        posChangedMs = nowMs;
        pausedNotified = false; // it moved again: any earlier pause is over
    }

    private void endVideo(String reason) {
        if (stopRequested) return;
        stopRequested = true;
        stopReason = reason;
        listener.onAutoStop(reason);
    }

    /** {position, duration} in seconds, or null if this text is not a video time display. */
    static long[] parsePosition(String text, String kind) {
        Matcher m = POSITION.matcher(text);
        if (m.matches()) {
            long p = clockToSec(m.group(1));
            long d = clockToSec(m.group(2));
            if (p >= 0 && d > 0 && p <= d + 5) return new long[]{p, d};
            return null;
        }
        if ("SeekBar".equals(kind)) {
            Matcher s = SEEK_DESCRIPTION.matcher(text);
            if (s.find()) {
                long p = num(s.group(1)) * 3600 + num(s.group(2)) * 60 + num(s.group(3));
                long d = num(s.group(4)) * 3600 + num(s.group(5)) * 60 + num(s.group(6));
                if (d > 0 && p <= d + 5) return new long[]{p, d};
            }
        }
        return null;
    }

    private static long clockToSec(String clock) {
        String[] parts = clock.split(":");
        try {
            if (parts.length == 2) return Long.parseLong(parts[0]) * 60 + Long.parseLong(parts[1]);
            if (parts.length == 3) {
                return Long.parseLong(parts[0]) * 3600 + Long.parseLong(parts[1]) * 60 + Long.parseLong(parts[2]);
            }
        } catch (NumberFormatException e) {
            return -1;
        }
        return -1;
    }

    private static long num(String s) {
        return s == null ? 0 : Long.parseLong(s);
    }

    // ------------------------------------------------------------------ captions

    private void addEvent(long nowMs, Node n) {
        String kind = kindOf(n.key);
        if (IGNORED_KINDS.contains(kind)) return;
        String group = groupOf(n.key);
        Group g = groups.get(group);
        if (g == null) {
            g = new Group();
            groups.put(group, g);
        }
        g.events.add(new Event(posSec, nowMs, n.text));
        if (isUsable(n.text)) {
            g.usableCount++;
            g.usableLength += n.text.length();
            g.lastUsableMs = nowMs;
        }
    }

    /** The group that looks like the captions: many sentence-length lines. Null until there are enough. */
    private String pickGroup() {
        String best = null;
        double bestScore = 0;
        for (Map.Entry<String, Group> e : groups.entrySet()) {
            Group g = e.getValue();
            if (g.usableCount < MIN_CAPTION_LINES) continue;
            long average = g.usableLength / g.usableCount;
            if (average < 10) continue;
            double score = (double) g.usableCount * Math.min(average, 60);
            if (score > bestScore) {
                bestScore = score;
                best = e.getKey();
            }
        }
        return best;
    }

    private long lastCaptionMs() {
        String g = pickGroup();
        return g == null ? -1 : groups.get(g).lastUsableMs;
    }

    private static boolean isUsable(String text) {
        return text.length() >= 6 && !TIME_LIKE.matcher(text).matches();
    }

    /** Gaps: the video moved on by 10 seconds or more, normally, between two captions. */
    private Map<Integer, Gap> findGaps(List<Event> events) {
        Map<Integer, Gap> gaps = new java.util.TreeMap<>(); // keyed by the caption AFTER the gap
        for (int i = 1; i < events.size(); i++) {
            Event a = events.get(i - 1);
            Event b = events.get(i);
            if (a.posSec < 0 || b.posSec < 0) continue;
            long videoDelta = b.posSec - a.posSec;
            double realDelta = (b.realMs - a.realMs) / 1000.0;
            // A real gap is video time passing at about playing speed. A jump (skipping ahead) is
            // faster than that, and a pause is slower, so neither is reported as "no caption".
            boolean playedNormally = videoDelta <= realDelta * (speed + 1.0) + 4;
            if (videoDelta >= GAP_MIN_SEC && playedNormally) gaps.put(i, new Gap(a.posSec, b.posSec));
        }
        return gaps;
    }

    // ------------------------------------------------------------------ the video's name

    /** Telegram shows the video's name just above the seek bar. */
    private void detectTitle(Node n) {
        if (title != null || seekY <= 0) return;
        if (!"TextView".equals(kindOf(n.key))) return;
        int y = yOf(n.key);
        if (y < seekY - 8 || y > seekY - 1) return;
        String text = n.text.trim();
        if (text.length() < 3 || text.length() > 100) return;
        if (TIME_LIKE.matcher(text).matches() || CHROME_TEXTS.contains(text.toLowerCase(Locale.ROOT))) return;
        title = text;
    }

    // ------------------------------------------------------------------ small helpers

    private void recordKey(Node n) {
        KeyStat k = keyStats.get(n.key);
        if (k == null) {
            k = new KeyStat();
            k.first = n.text;
            keyStats.put(n.key, k);
        }
        k.count++;
        k.totalLength += n.text.length();
        k.last = n.text;
    }

    static String kindOf(String key) {
        int i = key.indexOf('|');
        return i < 0 ? key : key.substring(0, i);
    }

    static int yOf(String key) {
        Matcher m = Y_BUCKET.matcher(key);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    /** The box without its height, so a caption that moves up or down stays in the same group. */
    static String groupOf(String key) {
        return Y_BUCKET.matcher(key).replaceAll("");
    }

    private static int countWords(String text) {
        String t = text.trim();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }

    private static String shorten(String s) {
        String one = s.replace("\n", " ⏎ ");
        return one.length() <= 120 ? one : one.substring(0, 120);
    }

    /** Seconds as HH:MM:SS, or "unknown" for a negative value. */
    public static String hms(long totalSec) {
        if (totalSec < 0) return "unknown";
        return String.format(Locale.US, "%02d:%02d:%02d", totalSec / 3600, (totalSec % 3600) / 60, totalSec % 60);
    }
}
