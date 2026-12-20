package dev.watchvoice.capture;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Phone-to-watch voice replies observed from COROS (see docs/coros-protocol.md). */
final class CorosVoiceWire {
    static final UUID SERVICE = UUID.fromString("dc522617-9a51-4bbf-b0e0-d3c538b30c60");
    static final UUID REPLY = UUID.fromString("92a5f7a4-5e4b-4133-a06c-8010132eb798");
    static final int STATE_TEXT = 3, STATE_DONE = 4, STATE_RESULT = 2;
    static final int INTENT_TIMER = 13, SLOT_TIMER_DURATION = 271;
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
        ByteArrayOutputStream slot = new ByteArrayOutputStream();
        slot.write(0x08);
        varint(slot, SLOT_TIMER_DURATION);
        slot.write(0x10);
        varint(slot, seconds);
        ByteArrayOutputStream slots = new ByteArrayOutputStream();
        slots.write(0x0a);
        varint(slots, slot.size());
        slots.write(slot.toByteArray(), 0, slot.size());
        // Slot block: list length, slot list, then text length (no text).
        ByteArrayOutputStream block = new ByteArrayOutputStream();
        block.write(slots.size());
        block.write(slots.toByteArray(), 0, slots.size());
        block.write(0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x10);
        varint(out, session);
        out.write(0x18);
        varint(out, STATE_RESULT);
        out.write(0x20);
        varint(out, INTENT_TIMER);
        out.write(0x2a);
        varint(out, block.size());
        out.write(block.toByteArray(), 0, block.size());
        return resultFrame(out.toByteArray());
    }

    static boolean isAck(byte[] data) {
        return data.length == 5 && (data[0] & 255) == 0xc3 && data[1] == 0 && data[2] == 1;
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

    private static void varint(ByteArrayOutputStream out, long value) {
        if (value < 0) throw new IllegalArgumentException("Negative varint");
        while (value >= 0x80) {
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
