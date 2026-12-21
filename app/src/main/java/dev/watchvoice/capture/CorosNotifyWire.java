package dev.watchvoice.capture;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Phone notifications as COROS pushes them to the watch (handle 0x28), decoded from HCI
 * captures: {@code 79 <packets left> ff}, then fields {@code <tag> <len> <bytes>}: 0x00 package,
 * 0x10 app name, 0x20 "title:text", 0x30 one flag byte (00 for a message), then {@code 00}.
 * WristSpan sends only single-packet frames.
 */
final class CorosNotifyWire {
    static final UUID NOTIFY = UUID.fromString("6e400002-b5a3-f393-e0a9-77757c7f7f70");
    static final int MAX_FRAME = 240;

    private CorosNotifyWire() {}

    static byte[] message(String packageName, String app, String title, String text) {
        byte[] pkg = packageName.getBytes(StandardCharsets.UTF_8);
        byte[] name = CorosVoiceWire.fit(app, 32).getBytes(StandardCharsets.UTF_8);
        String head = CorosVoiceWire.fit(title, 32) + ":";
        int fixed = 3 + 2 + pkg.length + 2 + name.length + 2 + 3 + 1;
        int room = Math.min(255, MAX_FRAME - fixed) - head.getBytes(StandardCharsets.UTF_8).length;
        if (pkg.length > 64 || room < 8) throw new IllegalArgumentException("Notification too long");
        byte[] body = (head + CorosVoiceWire.fit(text, room)).getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x79);
        out.write(0x00);
        out.write(0xff);
        field(out, 0x00, pkg);
        field(out, 0x10, name);
        field(out, 0x20, body);
        field(out, 0x30, new byte[] {0});
        out.write(0x00);
        return out.toByteArray();
    }

    private static void field(ByteArrayOutputStream out, int tag, byte[] value) {
        out.write(tag);
        out.write(value.length);
        out.write(value, 0, value.length);
    }
}
