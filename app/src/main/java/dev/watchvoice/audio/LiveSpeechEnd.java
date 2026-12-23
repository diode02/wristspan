package dev.watchvoice.audio;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.HandlerThread;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.function.Consumer;

/**
 * Decodes the watch's Opus packets while they arrive and reports the end of speech. Nothing is
 * stored. If the decoder fails, it goes quiet and the user ends the recording on the watch.
 */
public final class LiveSpeechEnd implements AutoCloseable {
    private static final int FRAME_US = 5000;

    private final HandlerThread thread = new HandlerThread("speech-end");
    private final Handler handler;
    private final Consumer<Boolean> onEnd;
    private final Consumer<String> onFailure;
    private final SpeechEndDetector detector = new SpeechEndDetector();
    // Used only on the handler thread.
    private final ArrayDeque<byte[]> packets = new ArrayDeque<>();
    private final ArrayDeque<Integer> inputs = new ArrayDeque<>();
    private MediaCodec codec;
    private int rate = 48000, channels = 2;
    private long timeUs, sum, squares;
    private int count;

    /**
     * Callbacks run on this object's own thread. {@code onEnd} gets whether any speech was heard.
     */
    public LiveSpeechEnd(Consumer<Boolean> onEnd, Consumer<String> onFailure) {
        this.onEnd = onEnd;
        this.onFailure = onFailure;
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(this::start);
    }

    /** Adds one 5 ms Opus packet. */
    public void add(byte[] packet) {
        handler.post(() -> {
            if (codec == null) return;
            packets.add(packet);
            feed();
        });
    }

    @Override public void close() {
        handler.post(this::release);
        thread.quitSafely();
    }

    private void start() {
        try {
            MediaFormat format =
                    MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 48000, 2);
            ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
            head.put("OpusHead".getBytes(StandardCharsets.US_ASCII))
                    .put((byte) 1)
                    .put((byte) 2)
                    .putShort((short) 0)
                    .putInt(16000)
                    .putShort((short) 0)
                    .put((byte) 0)
                    .flip();
            format.setByteBuffer("csd-0", head);
            format.setByteBuffer("csd-1", nanos(0)); // Codec delay.
            format.setByteBuffer("csd-2", nanos(80_000_000)); // Seek pre-roll.
            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS);
            codec.setCallback(callback, handler);
            codec.configure(format, null, null, 0);
            codec.start();
        } catch (IOException | RuntimeException e) {
            fail(e);
        }
    }

    private static ByteBuffer nanos(long value) {
        ByteBuffer buffer = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder());
        buffer.putLong(value).flip();
        return buffer;
    }

    private final MediaCodec.Callback callback = new MediaCodec.Callback() {
        @Override public void onInputBufferAvailable(MediaCodec source, int index) {
            if (source != codec) return;
            inputs.add(index);
            feed();
        }

        @Override public void onOutputBufferAvailable(
                MediaCodec source, int index, MediaCodec.BufferInfo info) {
            if (source != codec) return;
            try {
                ByteBuffer data = codec.getOutputBuffer(index);
                if (data != null && info.size > 0) {
                    data.position(info.offset).limit(info.offset + info.size);
                    measure(data.order(ByteOrder.nativeOrder()).asShortBuffer());
                }
                codec.releaseOutputBuffer(index, false);
            } catch (RuntimeException e) {
                fail(e);
            }
        }

        @Override public void onOutputFormatChanged(MediaCodec source, MediaFormat format) {
            rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        }

        @Override public void onError(MediaCodec source, MediaCodec.CodecException e) {
            if (source == codec) fail(e);
        }
    };

    private void feed() {
        try {
            while (codec != null && !packets.isEmpty() && !inputs.isEmpty()) {
                byte[] packet = packets.remove();
                int index = inputs.remove();
                ByteBuffer input = codec.getInputBuffer(index);
                input.clear();
                input.put(packet);
                codec.queueInputBuffer(index, 0, packet.length, timeUs, 0);
                timeUs += FRAME_US;
            }
        } catch (RuntimeException e) {
            fail(e);
        }
    }

    /** One channel is enough: both carry the same voice. */
    private void measure(ShortBuffer pcm) {
        int window = rate * SpeechEndDetector.FRAME_MS / 1000;
        for (int i = pcm.position(); i < pcm.limit(); i += channels) {
            int sample = pcm.get(i);
            sum += sample;
            squares += (long) sample * sample;
            if (++count < window) continue;
            boolean ended = detector.add(SpeechEndDetector.level(sum, squares, count));
            sum = squares = count = 0;
            if (ended) onEnd.accept(detector.heardSpeech());
        }
    }

    private void fail(Exception e) {
        release();
        onFailure.accept(e.getClass().getSimpleName());
    }

    private void release() {
        MediaCodec old = codec;
        codec = null;
        packets.clear();
        inputs.clear();
        if (old != null) old.release();
    }
}
