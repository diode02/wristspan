package dev.watchvoice.audio;

/**
 * Decides when the user has stopped talking, from loudness alone. Android-free for unit tests.
 *
 * <p>The watch microphone is quiet between words (about -80 dBFS, speech about -42 dBFS), so a
 * level above an adaptive noise floor is enough. The thresholds were tuned on real recordings.
 * Short clicks, such as the watch buttons, are ignored. Without clear speech it gives up after
 * {@link #NO_SPEECH}.
 */
public final class SpeechEndDetector {
    /** Each level covers 20 ms. */
    static final int FRAME_MS = 20;
    /** Skips the click of the button that starts the recording. */
    static final int START_SKIP = 300 / FRAME_MS;
    static final int SILENCE = 1500 / FRAME_MS;
    /** People pause longer while dictating, so wait longer once they have talked for a while. */
    static final int LONG_SILENCE = 3000 / FRAME_MS;
    static final int LONG_SPEECH = 6000 / FRAME_MS;
    static final int NO_SPEECH = 10_000 / FRAME_MS;

    private static final double MIN_FLOOR_DB = -82, START_FLOOR_DB = -72;
    private static final double FLOOR_RISE_DB = 0.04;
    private static final double ABOVE_FLOOR_DB = 15, MIN_SPEECH_DB = -65;
    /** Speech needs this many loud levels among the last WINDOW. */
    private static final int NEEDED = 6, WINDOW = 10;

    private double floor = START_FLOOR_DB;
    private int index, recentLoud;
    private int first = -1, last;
    private boolean ended;

    /** False while nothing louder than the background has been heard. */
    public boolean heardSpeech() {
        return first >= 0;
    }

    /** Adds the next 20 ms level. Returns true once, when speech has ended or never came. */
    public boolean add(double db) {
        int now = index++;
        floor = Math.max(MIN_FLOOR_DB, Math.min(db, floor + FLOOR_RISE_DB));
        boolean loud = now >= START_SKIP && db > Math.max(floor + ABOVE_FLOOR_DB, MIN_SPEECH_DB);
        recentLoud = ((recentLoud << 1) | (loud ? 1 : 0)) & ((1 << WINDOW) - 1);
        if (Integer.bitCount(recentLoud) >= NEEDED) {
            if (first < 0) first = now;
            last = now;
            return false;
        }
        if (ended) return false;
        ended = first < 0 ? now >= NO_SPEECH : now - last >= (last - first >= LONG_SPEECH ? LONG_SILENCE : SILENCE);
        return ended;
    }

    /** Level of 16-bit samples in dBFS, ignoring any constant offset. */
    static double level(long sum, long squares, int count) {
        double mean = (double) sum / count;
        double variance = Math.max(0, (double) squares / count - mean * mean);
        return 10 * Math.log10(variance + 1) - 90.3;
    }
}
