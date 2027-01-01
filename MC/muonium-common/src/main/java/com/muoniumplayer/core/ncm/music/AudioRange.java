package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.audio.ffmpeg.AudioInput;
import java.io.*;
import java.net.HttpURLConnection;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Secondary FFmpeg cursor. No bytes from this cursor can enter the sequential cache file. */
final class AudioRange extends InputStream implements AudioInput.SeekableEntity {
    private final String url;
    private final Map<String,String> headers;
    private final long length;
    private final String etag;
    private long cursor, next;
    private volatile HttpURLConnection connection;
    private InputStream body;
    private int opens, retries;
    private BooleanSupplier current;
    private final byte[] one = new byte[1];

    AudioRange(String url, Map<String,String> headers, long length, String etag) {
        this.url = url;
        this.headers = headers;
        this.length = length;
        this.etag = etag;
    }

    AudioInput begin(BooleanSupplier current) {
        cursor = next = 0;
        opens = retries = 0;
        this.current = current;
        return AudioInput.sequential(this, length);
    }

    @Override public long seek(long offset, int origin) {
        long base = switch (origin) {
            case 0 -> 0;
            case 1 -> cursor;
            case 2 -> length;
            default -> -1;
        };
        if (base < 0 || offset < -base || offset > length - base) return -1;
        return cursor = base + offset;
    }

    @Override public int read(byte[] data, int off, int len) throws IOException {
        if (len == 0) return 0;
        if (cursor == length) return -1;
        while (current.getAsBoolean() && !PlaybackTransfer.cancelled()) {
            try {
                int count = readAtCursor(data, off, len);
                if (retries > 0) {
                    PlaybackPerformance.Count.RECOVERED.mark();
                    retries = 0;
                }
                return count;
            } catch (IOException failure) {
                close();
                if (failure instanceof java.net.ProtocolException || ++retries > 2 || opens >= 10) throw failure;
                if (current.getAsBoolean() && !PlaybackTransfer.cancelled()) PlaybackPerformance.Count.RECONNECT.mark();
            }
        }
        throw new InterruptedIOException("Seek superseded");
    }

    private int readAtCursor(byte[] data, int off, int len) throws IOException {
        if (body == null || next != cursor) {
            close();
            if (++opens > 10) throw new IOException("Excessive audio seeks");
            connection = ResumableAudio.request(url, headers, null, 2500, 3500, cursor, etag);
            ResumableAudio.validateRange(connection, cursor, length, etag);
            body = connection.getInputStream();
        }
        int n = body.read(data, off, (int) Math.min(len, length - cursor));
        if (n <= 0) throw new EOFException("Short audio range");
        cursor += n;
        next = cursor;
        return n;
    }

    @Override public int read() throws IOException {
        return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
    }

    void cancelReadAsync() {
        HttpURLConnection c = connection;
        if (c != null) com.muoniumplayer.core.utils.other.multithreading.BackgroundWork.submit(c::disconnect);
    }

    private void interruptRead() {
        HttpURLConnection c = connection;
        if (c != null) c.disconnect();
    }

    @Override public void close() {
        interruptRead();
        connection = null;
        body = null;
    }
}
