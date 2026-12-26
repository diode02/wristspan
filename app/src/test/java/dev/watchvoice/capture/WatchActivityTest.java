package dev.watchvoice.capture;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Synthetic frames: field 1 is a time, field 2 the status block, field 4 stands for live data. */
public class WatchActivityTest {
    private final WatchActivity activity = new WatchActivity();
    private long now = 1000;

    private static byte[] frame(int... payload) {
        byte[] b = new byte[payload.length + 5];
        b[0] = 0x0d;
        b[2] = 6;
        b[3] = (byte) payload.length;
        for (int i = 0; i < payload.length; i++) b[4 + i] = (byte) payload[i];
        return b;
    }

    private static byte[] state(int state) {
        return state == 0 ? frame(0x08, 1, 0x12, 4, 0x08, 0x1a, 0x10, 0x49)
                : frame(0x08, 1, 0x12, 6, 0x08, 0x1a, 0x10, 0x49, 0x18, state);
    }

    private static final byte[] LIVE_DATA = frame(0x08, 1, 0x22, 2, 0x10, 5);

    private boolean after(byte[] frame) {
        now += 1000;
        assertTrue(activity.received(frame, now));
        return activity.open(now);
    }

    /** Whether the activity is still open once an end has had time to settle. */
    private boolean settled(byte[] frame) {
        after(frame);
        now += WatchActivity.SETTLE_MS;
        return activity.open(now);
    }

    @Test public void followsAnActivityFromStartScreenToFinish() {
        activity.linked(now);
        assertFalse(activity.open(now));
        assertTrue("start screen", after(state(1)));
        assertTrue("recording", after(state(2)));
        assertTrue("live data", after(LIVE_DATA));
        assertTrue("paused", after(state(3)));
        assertTrue("resumed", after(state(2)));
        assertFalse("finished", settled(state(4)));
        assertFalse("late live data", after(LIVE_DATA));
        assertTrue("next activity", after(state(1)));
        assertFalse("left without starting", settled(state(0)));
    }

    @Test public void anActivitySetAsideIsNotOpenUntilResumed() {
        after(state(2));
        assertFalse(settled(state(5)));
        assertTrue(after(state(3)));
    }

    @Test public void noticesAnActivityThatWasAlreadyRunning() {
        activity.linked(now);
        assertTrue(after(LIVE_DATA));
        assertFalse(settled(state(4)));
        activity.linked(now);
        assertTrue(after(LIVE_DATA));
    }

    @Test public void aVoicePressOnTheStartScreenDoesNotEndIt() {
        after(state(1));
        assertTrue(after(state(0)));
        assertTrue(after(state(1)));
        now += WatchActivity.SETTLE_MS;
        assertTrue(activity.open(now));
    }

    @Test public void repeatedEndsDoNotDelayTheEnd() {
        after(state(2));
        assertTrue(after(state(4)));
        assertTrue(after(state(0)));
        assertFalse(after(state(0)));
    }

    @Test public void staysOpenWhileTheLinkIsDown() {
        after(state(2));
        now += 2 * WatchActivity.SILENCE_MS;
        activity.linked(now);
        assertTrue(activity.open(now));
    }

    @Test public void aLongSilenceOnALiveLinkEndsIt() {
        after(state(2));
        assertTrue(activity.open(now + WatchActivity.SILENCE_MS - 1));
        assertFalse(activity.open(now + WatchActivity.SILENCE_MS));
        assertTrue("and it recovers", after(LIVE_DATA));
    }

    @Test public void ignoresOtherAndDamagedFrames() {
        assertFalse(activity.received(new byte[] {0x0d, 0, 9, 1, 0, 0x0a}, now));
        assertFalse(activity.received(new byte[] {(byte) 0xa7, 0, 0, 0}, now));
        assertFalse("bad length", activity.received(new byte[] {0x0d, 0, 6, 9, 0x08, 1}, now));
        assertTrue(activity.received(frame(0x12, 9, 0x08), now));
        assertFalse(activity.open(now));
        assertTrue("unknown state keeps COROS running", after(state(9)));
    }
}
