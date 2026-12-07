package com.example.taskertorch;

import java.util.ArrayList;
import java.util.List;

/**
 * Joins the caption snapshots (what the caption box showed, one after another) into a transcript.
 *
 * Captions grow word by word, get corrected, and scroll. This keeps ALL the words:
 *  - the same text again          -> ignored (nothing new)
 *  - the caption grew             -> keep the longer text
 *  - a part of what we have       -> ignored (nothing new)
 *  - the start was corrected      -> keep the corrected text (the raw log still has the old one)
 *  - the caption scrolled         -> add only the new tail
 *  - anything else                -> a NEW line; the old line is kept as it is
 *  - a snapshot that follows a stretch with no caption -> ALWAYS a new line (text is never joined
 *    across a gap), and the line remembers that gap so it can be shown in the right place
 *
 * When unsure, it keeps both lines (a repeated phrase is better than a missing one).
 * It is plain Java so it can be tested on a computer.
 */
public final class TranscriptMerger {

    /** The caption text at one moment. [timeMs] is the VIDEO time in milliseconds. */
    public static final class Snapshot {
        public final long timeMs;
        public final String text;
        /** If this snapshot comes right after a stretch with no caption: that stretch in seconds, else -1. */
        public final long gapFromSec;
        public final long gapToSec;

        public Snapshot(long timeMs, String text) {
            this(timeMs, text, -1, -1);
        }

        public Snapshot(long timeMs, String text, long gapFromSec, long gapToSec) {
            this.timeMs = timeMs;
            this.text = text;
            this.gapFromSec = gapFromSec;
            this.gapToSec = gapToSec;
        }
    }

    /** One finished line of the transcript. */
    public static final class Segment {
        public final long startMs;
        public final String text;
        /** The stretch with no caption just BEFORE this line, in seconds. -1 when there was none. */
        public final long gapFromSec;
        public final long gapToSec;

        public Segment(long startMs, String text) {
            this(startMs, text, -1, -1);
        }

        public Segment(long startMs, String text, long gapFromSec, long gapToSec) {
            this.startMs = startMs;
            this.text = text;
            this.gapFromSec = gapFromSec;
            this.gapToSec = gapToSec;
        }
    }

    // A scroll is only trusted when at least this many characters overlap.
    private static final int MIN_OVERLAP = 8;

    private TranscriptMerger() {
    }

    public static List<Segment> merge(List<Snapshot> snapshots) {
        List<Segment> out = new ArrayList<>();
        String current = "";
        long start = 0;
        long currentGapFrom = -1;
        long currentGapTo = -1;

        for (Snapshot snap : snapshots) {
            String s = normalize(snap.text);
            if (s.isEmpty()) continue;

            // After a stretch with no caption the old line is finished, whatever the new text looks like.
            if (snap.gapToSec >= 0 && !current.isEmpty()) {
                out.add(new Segment(start, current, currentGapFrom, currentGapTo));
                current = "";
            }

            if (current.isEmpty()) {
                current = s;
                start = snap.timeMs;
                currentGapFrom = snap.gapFromSec;
                currentGapTo = snap.gapToSec;
                continue;
            }
            if (s.equals(current)) continue;

            // The caption grew: keep the longer text.
            if (s.startsWith(current)) {
                current = s;
                continue;
            }
            // A shorter piece of what we already have: nothing new.
            if (current.startsWith(s) || current.contains(s)) continue;

            // The beginning was corrected: the new text replaces the old draft.
            int prefix = commonPrefix(current, s);
            if (prefix >= 8 && prefix * 10 >= Math.min(current.length(), s.length()) * 6) {
                current = s;
                continue;
            }

            // The caption scrolled: the end of the old text is the start of the new text.
            int overlap = tailHeadOverlap(current, s);
            if (overlap >= MIN_OVERLAP) {
                current = current + s.substring(overlap);
                continue;
            }

            // Something new: keep the old line as it is and start a new one.
            out.add(new Segment(start, current, currentGapFrom, currentGapTo));
            current = s;
            start = snap.timeMs;
            currentGapFrom = -1;
            currentGapTo = -1;
        }

        if (!current.isEmpty()) out.add(new Segment(start, current, currentGapFrom, currentGapTo));
        return out;
    }

    /** Line breaks and repeated spaces become one space. The words themselves are not touched. */
    static String normalize(String text) {
        if (text == null) return "";
        return text.replaceAll("\\s+", " ").trim();
    }

    private static int commonPrefix(String a, String b) {
        int max = Math.min(a.length(), b.length());
        int i = 0;
        while (i < max && a.charAt(i) == b.charAt(i)) i++;
        return i;
    }

    /** The longest end of [a] that is also the start of [b]. */
    private static int tailHeadOverlap(String a, String b) {
        int max = Math.min(a.length(), b.length());
        for (int k = max; k >= 1; k--) {
            if (a.regionMatches(a.length() - k, b, 0, k)) return k;
        }
        return 0;
    }
}
