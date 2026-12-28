package dev.watchvoice.capture;

import dev.watchvoice.groq.WatchScreen;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/** Phone-to-watch voice replies observed from COROS (see docs/coros-protocol.md). */
final class CorosVoiceWire {
    static final UUID SERVICE = UUID.fromString("dc522617-9a51-4bbf-b0e0-d3c538b30c60");
    static final UUID REPLY = UUID.fromString("92a5f7a4-5e4b-4133-a06c-8010132eb798");
    static final int STATE_TEXT = 3, STATE_DONE = 4, STATE_RESULT = 2;
    static final int INTENT_ALARM = 1, INTENT_TIMER = 13, INTENT_REMINDER = 255;
    static final int INTENT_OPEN_SPORT = 5, INTENT_OPEN_DAILY = 6;
    static final int SLOT_TIME = 1, SLOT_NOTE = 2, SLOT_WEEK_REPEAT = 259;
    static final int SLOT_TIMER_DURATION = 271;
    static final int SLOT_SPORT = 256, SLOT_DAILY = 257, SLOT_SETTING_VALUE = 274;
    /** The watch's own "how to say an alarm or reminder time" help screens. */
    static final String TIP_ALARM_TIME = "vc_set_alarm_tip,vc_set_alarmtime_tip";
    static final String TIP_REMINDER_TIME = "vc_set_reminder_tip,va_daily_note_tip";
    /** 2014-01-01 00:00 UTC, the watch's time origin. */
    static final long WATCH_EPOCH = 1388534400L;
    /** Longest timer WristSpan sends: 23 h 59 min 59 s. */
    static final int MAX_TIMER_SECONDS = 24 * 3600 - 1;
    /** Keeps a reply frame well inside the link MTU COROS negotiates. */
    static final int MAX_TEXT_BYTES = 64;

    private CorosVoiceWire() {}

    static byte[] text(long session, String text) {
        return frame(fields(session, STATE_TEXT, fit(text, MAX_TEXT_BYTES)));
    }

    static byte[] done(long session) {
        return frame(fields(session, STATE_DONE, null));
    }

    /** Starts the watch's own countdown timer, as COROS does for "set a timer for …". */
    static byte[] timer(long session, int seconds) {
        if (seconds < 1 || seconds > MAX_TIMER_SECONDS)
            throw new IllegalArgumentException("Timer out of range");
        return result(session, INTENT_TIMER, new long[][] {{SLOT_TIMER_DURATION, seconds}}, "");
    }

    /** Opens a watch screen, tool or activity start screen. It does not start the activity. */
    static byte[] open(long session, WatchScreen screen) {
        return switch (screen) {
            case SLEEP -> daily(session, 262, -1);
            case WEATHER -> daily(session, 270, -1);
            case HEART_RATE -> daily(session, 261, -1);
            case HEART_RATE_BROADCAST -> daily(session, 522, -1);
            case FLASHLIGHT -> daily(session, 548, 1);
            case NAVIGATION -> daily(session, 525, -1);
            case RUN -> sport(session, 0);
            case TRAIL_RUN -> sport(session, 2);
            case HIKE -> sport(session, 4);
            case WALK -> sport(session, 5);
            case STRENGTH -> sport(session, 23);
        };
    }

    /** COROS sends setting value -1 to open a screen and 1 to switch a tool on. */
    private static byte[] daily(long session, int type, int value) {
        return result(session, INTENT_OPEN_DAILY,
                new long[][] {{SLOT_DAILY, type}, {SLOT_SETTING_VALUE, value}}, "");
    }

    /** COROS leaves out the value of sport 0 (run). */
    private static byte[] sport(long session, int type) {
        long[] sport = type == 0 ? new long[] {SLOT_SPORT} : new long[] {SLOT_SPORT, type};
        return result(session, INTENT_OPEN_SPORT,
                new long[][] {sport, {SLOT_SETTING_VALUE, 1}}, "");
    }

    /** Sets a one-off watch alarm. The watch shows it with a short countdown to cancel. */
    static byte[] alarm(long session, Instant at) {
        return alarm(session, at, 0);
    }

    /**
     * Sets a watch alarm. {@code repeatDays} is the week_repeat mask (Monday bit 0 … Sunday bit
     * 6), or 0 for a one-off alarm, which COROS sends with no repeat value.
     */
    static byte[] alarm(long session, Instant at, int repeatDays) {
        if (repeatDays < 0 || repeatDays > 0x7f)
            throw new IllegalArgumentException("Invalid repeat days");
        long[] repeat =
                repeatDays == 0
                        ? new long[] {SLOT_WEEK_REPEAT}
                        : new long[] {SLOT_WEEK_REPEAT, repeatDays};
        return result(session, INTENT_ALARM, new long[][] {{SLOT_TIME, watchTime(at)}, repeat}, "");
    }

    /** Creates a watch reminder. The watch asks the user to confirm or delete it. */
    static byte[] reminder(long session, Instant at, String note) {
        String text = fit(note, MAX_TEXT_BYTES);
        int length = text.getBytes(StandardCharsets.UTF_8).length;
        long[][] slots =
                length == 0
                        ? new long[][] {{SLOT_TIME, watchTime(at)}}
                        : new long[][] {{SLOT_TIME, watchTime(at)}, {SLOT_NOTE, length}};
        return result(session, INTENT_REMINDER, slots, text);
    }

    /**
     * Shows one of the watch's own help screens for an intent, such as how to say a reminder
     * time. Tips are string IDs stored on the watch, never free text.
     */
    static byte[] tip(long session, int intent, String tip) {
        if (!TIP_ALARM_TIME.equals(tip) && !TIP_REMINDER_TIME.equals(tip))
            throw new IllegalArgumentException("Unknown tip");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x10);
        varint(out, session);
        out.write(0x20);
        varint(out, intent);
        byte[] bytes = tip.getBytes(StandardCharsets.US_ASCII);
        out.write(0x2a);
        varint(out, bytes.length);
        out.write(bytes, 0, bytes.length);
        return frame(out.toByteArray());
    }

    /** Watch times are seconds since 2014-01-01 00:00 UTC. */
    static long watchTime(Instant at) {
        long seconds = at.getEpochSecond() - WATCH_EPOCH;
        if (seconds < 0) throw new IllegalArgumentException("Time before the watch epoch");
        return seconds;
    }

    /**
     * Intent result: field 5 is a slot block, {@code <slot list length> <slot list> <text length>
     * <text>}. Each slot is {id} or {id, value}; a text slot's value is its text's byte length.
     */
    private static byte[] result(long session, int intent, long[][] slots, String text) {
        ByteArrayOutputStream list = new ByteArrayOutputStream();
        for (long[] slot : slots) {
            ByteArrayOutputStream entry = new ByteArrayOutputStream();
            entry.write(0x08);
            varint(entry, slot[0]);
            if (slot.length > 1) {
                entry.write(0x10);
                varint(entry, slot[1]);
            }
            list.write(0x0a);
            varint(list, entry.size());
            list.write(entry.toByteArray(), 0, entry.size());
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream block = new ByteArrayOutputStream();
        varint(block, list.size());
        block.write(list.toByteArray(), 0, list.size());
        varint(block, bytes.length);
        block.write(bytes, 0, bytes.length);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x10);
        varint(out, session);
        out.write(0x18);
        varint(out, STATE_RESULT);
        out.write(0x20);
        varint(out, intent);
        out.write(0x2a);
        varint(out, block.size());
        out.write(block.toByteArray(), 0, block.size());
        return resultFrame(out.toByteArray());
    }

    static boolean isAck(byte[] data) {
        return data.length == 5 && (data[0] & 255) == 0xc3 && data[1] == 0 && data[2] == 1;
    }

    /** Whether the watch can show this text without a cut. */
    static boolean fits(String text) {
        return fit(text, MAX_TEXT_BYTES).equals(fit(text, Integer.MAX_VALUE));
    }

    /** Trims to whole UTF-8 characters, marking a cut with an ellipsis. */
    static String fit(String text, int maxBytes) {
        String clean = text == null ? "" : text.trim().replaceAll("\\s+", " ");
        if (clean.getBytes(StandardCharsets.UTF_8).length <= maxBytes) return clean;
        String ellipsis = "…";
        int budget = maxBytes - ellipsis.getBytes(StandardCharsets.UTF_8).length;
        int end = 0, used = 0;
        while (end < clean.length()) {
            int next = clean.offsetByCodePoints(end, 1);
            int size = clean.substring(end, next).getBytes(StandardCharsets.UTF_8).length;
            if (used + size > budget) break;
            used += size;
            end = next;
        }
        return clean.substring(0, end).trim() + ellipsis;
    }

    private static byte[] fields(long session, int state, String text) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x10);
        varint(out, session);
        if (state > 0) {
            out.write(0x18);
            varint(out, state);
        }
        if (text != null) {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            out.write(0x2a);
            varint(out, bytes.length);
            out.write(bytes, 0, bytes.length);
        }
        return out.toByteArray();
    }

    static byte[] frame(byte[] payload) {
        if (payload.length > 255) throw new IllegalArgumentException("Voice reply too long");
        byte[] b = new byte[payload.length + 5];
        b[0] = (byte) 0xc3;
        b[2] = 1;
        b[3] = (byte) payload.length;
        System.arraycopy(payload, 0, b, 4, payload.length);
        int sum = 0;
        for (int i = 1; i < b.length - 1; i++) sum += b[i] & 255;
        b[b.length - 1] = (byte) sum;
        return b;
    }

    /** Intent results use `c3 00 02 len 00 payload checksum`. */
    private static byte[] resultFrame(byte[] payload) {
        if (payload.length > 255) throw new IllegalArgumentException("Voice result too long");
        byte[] b = new byte[payload.length + 6];
        b[0] = (byte) 0xc3;
        b[2] = 2;
        b[3] = (byte) payload.length;
        System.arraycopy(payload, 0, b, 5, payload.length);
        int sum = 0;
        for (int i = 1; i < b.length - 1; i++) sum += b[i] & 255;
        b[b.length - 1] = (byte) sum;
        return b;
    }

    /** Protobuf varint. A negative value takes ten bytes, as in COROS's own frames. */
    private static void varint(ByteArrayOutputStream out, long value) {
        while ((value & ~0x7fL) != 0) {
            out.write((int) (value & 0x7f) | 0x80);
            value >>>= 7;
        }
        out.write((int) value);
    }

    static String hex(byte[] data) {
        StringBuilder s = new StringBuilder(data.length * 2);
        for (byte b : data) s.append(String.format("%02x", b & 255));
        return s.toString();
    }
}
