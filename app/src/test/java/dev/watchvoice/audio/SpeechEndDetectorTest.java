package dev.watchvoice.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Synthetic loudness only; each level is 20 ms. */
public final class SpeechEndDetectorTest {
    private static final double QUIET = -81, SPEECH = -42;
    private final SpeechEndDetector detector = new SpeechEndDetector();
    private int time;

    /** Returns when speech ended, in ms from the start, or -1. */
    private int feed(double db, int ms) {
        int ended = -1;
        for (int i = 0; i < ms / SpeechEndDetector.FRAME_MS; i++) {
            time += SpeechEndDetector.FRAME_MS;
            if (detector.add(db)) ended = time;
        }
        return ended;
    }

    @Test public void endsAfterASilence() {
        assertEquals(-1, feed(QUIET, 600));
        assertEquals(-1, feed(SPEECH, 2000));
        // 1.5 s of silence, counted from the last window that still held speech.
        assertEquals(4180, feed(QUIET, 3000));
        assertEquals("fires once", -1, feed(QUIET, 3000));
    }

    @Test public void shortPausesDoNotEndSpeech() {
        feed(QUIET, 600);
        feed(SPEECH, 1000);
        assertEquals(-1, feed(QUIET, 1300));
        assertEquals(-1, feed(SPEECH, 1000));
        assertEquals(-1, feed(QUIET, 1300));
    }

    @Test public void waitsLongerDuringDictation() {
        feed(QUIET, 600);
        feed(SPEECH, 7000);
        assertEquals(-1, feed(QUIET, 2800));
        assertEquals(10680, feed(QUIET, 1000));
    }

    @Test public void ignoresSilenceClicksAndSteadyNoise() {
        assertEquals(-1, feed(SPEECH, 200)); // The button that starts the recording.
        assertEquals(-1, feed(QUIET, 3000));
        assertEquals(-1, feed(SPEECH, 80));
        assertEquals(-1, feed(QUIET, 3000));
        assertEquals(-1, feed(-70, 3000));
        assertFalse(detector.heardSpeech());
    }

    @Test public void givesUpWhenNobodySpeaks() {
        assertEquals(10020, feed(QUIET, 12000));
        assertFalse(detector.heardSpeech());
        assertEquals("fires once", -1, feed(QUIET, 12000));
    }

    @Test public void aLateStartIsNotCutOff() {
        assertEquals(-1, feed(QUIET, 9500));
        assertEquals(-1, feed(SPEECH, 2000));
        assertTrue(detector.heardSpeech());
    }

    @Test public void levelIgnoresAConstantOffset() {
        assertEquals(-90.3, SpeechEndDetector.level(100 * 50, 100 * 100 * 50, 50), 0.01);
        assertEquals(-30.3, SpeechEndDetector.level(0, 50L * 1000 * 1000, 50), 0.01);
    }
}
