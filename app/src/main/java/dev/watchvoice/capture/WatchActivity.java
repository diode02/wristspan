package dev.watchvoice.capture;

/**
 * Tracks whether an activity (a run, a walk, strength training) is open on the watch, from the
 * {@code 0d 00 06} status frames the watch sends about once a second. COROS must keep running
 * then. The frames also carry location and heart rate, which are not read. See
 * docs/coros-protocol.md. Android-free; use from one thread.
 */
final class WatchActivity {
    /** The longest silence seen while connected during an activity was 27 s. */
    static final long SILENCE_MS = 10 * 60_000;

    /**
     * An end counts once it has lasted this long. Pressing the voice button on a start screen
     * makes the watch report "left" and then "start screen" again just before the voice session.
     */
    static final long SETTLE_MS = 2000;

    private enum Phase { UNKNOWN, OPEN, ENDED }

    private Phase phase = Phase.UNKNOWN;
    private long heardAt;
    /** When a first end was reported for an open activity, or -1. */
    private long endingAt = -1;

    /** The link to the watch is up. Silence before this says nothing about the activity. */
    void linked(long now) {
        if (phase != Phase.OPEN) phase = Phase.UNKNOWN;
        heardAt = now;
    }

    /** Whether an activity is open, including its start screen and pauses. */
    boolean open(long now) {
        if (phase != Phase.OPEN) return false;
        if (endingAt >= 0 && now - endingAt >= SETTLE_MS) phase = Phase.ENDED;
        else if (now - heardAt >= SILENCE_MS) phase = Phase.UNKNOWN;
        return phase == Phase.OPEN;
    }

    /** Returns whether the frame was an activity status frame. */
    boolean received(byte[] frame, long now) {
        if (frame.length < 5 || frame[0] != 0x0d || frame[1] != 0 || frame[2] != 6
                || frame.length != (frame[3] & 255) + 5) return false;
        int state;
        try {
            state = state(frame);
        } catch (IllegalArgumentException e) {
            return true;
        }
        open(now); // Settle an earlier end first.
        heardAt = now;
        switch (state) {
            case 1: // start screen
            case 2: // recording
            case 3: // paused
                opened();
                break;
            case 0: // left or discarded
            case 4: // finished
            case 5: // set aside; the watch stops sending until it is resumed
                if (phase != Phase.OPEN) phase = Phase.ENDED;
                else if (endingAt < 0) endingAt = now;
                break;
            case NO_STATE:
                // Live data only. One such frame can follow the end of an activity.
                if (phase == Phase.UNKNOWN) opened();
                break;
            default: // Unknown state: keep COROS running.
                opened();
        }
        return true;
    }

    private void opened() {
        phase = Phase.OPEN;
        endingAt = -1;
    }

    private static final int NO_STATE = -1;

    /** Field 2 is the status block; its field 3 is the state, left out when it is 0. */
    private static int state(byte[] frame) {
        int[] at = {4};
        int end = frame.length - 1;
        while (at[0] < end) {
            long tag = varint(frame, at, end);
            if ((tag & 7) == 0) {
                varint(frame, at, end);
                continue;
            }
            int blockEnd = blockEnd(frame, at, end, tag);
            if (tag >> 3 != 2) {
                at[0] = blockEnd;
                continue;
            }
            while (at[0] < blockEnd) {
                long inner = varint(frame, at, blockEnd);
                if ((inner & 7) == 0) {
                    long value = varint(frame, at, blockEnd);
                    if (inner >> 3 == 3) return (int) Math.min(value, Integer.MAX_VALUE);
                } else {
                    at[0] = blockEnd(frame, at, blockEnd, inner);
                }
            }
            return 0;
        }
        return NO_STATE;
    }

    private static int blockEnd(byte[] b, int[] at, int end, long tag) {
        if ((tag & 7) != 2) throw new IllegalArgumentException("Unsupported wire type");
        long length = varint(b, at, end);
        if (length > end - at[0]) throw new IllegalArgumentException("Truncated field");
        return at[0] + (int) length;
    }

    private static long varint(byte[] b, int[] at, int end) {
        long n = 0;
        for (int shift = 0; shift < 63; shift += 7) {
            if (at[0] >= end) throw new IllegalArgumentException("Truncated varint");
            int v = b[at[0]++] & 255;
            n |= (long) (v & 127) << shift;
            if ((v & 128) == 0) return n;
        }
        throw new IllegalArgumentException("Invalid varint");
    }
}
