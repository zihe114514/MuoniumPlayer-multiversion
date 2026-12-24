package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.dto.Music;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import com.muoniumplayer.party.MpPartyClient;
import com.muoniumplayer.core.ncm.netease.NeteaseListenTogetherService;
import com.muoniumplayer.core.ncm.kugou.KuGouListenTogetherService;

/** One encoded entity. Only the transfer worker reconnects. A URL alone never proves byte identity. */
final class ResumableAudio extends InputStream {
    private static final int MAX_RETRIES = 2;
    private final Proxy proxy;
    private final int connectTimeout, readTimeout;
    private final Music song;
    private final PlaybackFiles.CacheIdentity identity;
    private final Music.PlaybackQuality resolvedQuality;
    private final MessageDigest prefix = digest();
    private final byte[] single = new byte[1];
    private String url;
    private Map<String,String> headers;
    private volatile HttpURLConnection connection;
    private volatile boolean closed;
    private InputStream input;
    private String etag;
    private long size = -1, position;
    private int retries;
    private boolean refreshed, recovering;

    private ResumableAudio(String url, Map<String,String> headers, Proxy proxy, int connect, int read, Music song) {
        this.url = url;
        this.headers = headers;
        this.proxy = proxy;
        this.connectTimeout = connect;
        this.readTimeout = read;
        this.song = song;
        resolvedQuality = song == null ? null : song.getPlaybackQuality();
        identity = song == null ? null : PlaybackFiles.cacheIdentity(song);
    }

    static ResumableAudio open(String url, Map<String,String> headers, Proxy proxy,
                               int connect, int read, Music song) throws IOException {
        ResumableAudio audio = new ResumableAudio(url, headers, proxy, connect, read, song);
        try {
            audio.connect();
            return audio;
        } catch (IOException | RuntimeException failure) {
            audio.close();
            throw failure;
        }
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static HttpURLConnection request(String url, Map<String,String> headers, Proxy proxy,
                                     int connect, int read, long offset, String tag) throws IOException {
        URL target = new URL(url);
        for (int redirects = 0; redirects <= 5; redirects++) {
            if (PlaybackTransfer.cancelled()) throw new InterruptedIOException("Transfer cancelled");
            if (!target.getProtocol().equals("https") && !target.getProtocol().equals("http"))
                throw new ProtocolException("Unsupported audio transport");
            HttpURLConnection c = (HttpURLConnection) (proxy == null ? target.openConnection() : target.openConnection(proxy));
            c.setConnectTimeout(connect);
            c.setReadTimeout(read);
            c.setInstanceFollowRedirects(false);
            if (headers != null) headers.forEach(c::setRequestProperty);
            c.setRequestProperty("Accept-Encoding", "identity");
            if (tag != null) {
                c.setRequestProperty("Range", "bytes=" + offset + "-");
                c.setRequestProperty("If-Range", tag);
            }
            try (var pending = PlaybackTransfer.connecting(c)) {
                int status = c.getResponseCode();
                if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) return c;
                String next = c.getHeaderField("Location");
                if (next == null) throw new ProtocolException("Missing audio redirect");
                URL redirected = new URL(target, next);
                if ("https".equals(target.getProtocol()) && !"https".equals(redirected.getProtocol()))
                    throw new ProtocolException("Unsafe audio redirect");
                if (!target.getHost().equalsIgnoreCase(redirected.getHost()) || target.getPort() != redirected.getPort())
                    headers = AudioStreamHeaders.forUrl(redirected.toExternalForm());
                target = redirected;
            } catch (IOException | RuntimeException error) {
                c.disconnect();
                throw error;
            }
            c.disconnect();
        }
        throw new ProtocolException("Too many audio redirects");
    }

    static void validateRange(HttpURLConnection c, long start, long total, String tag) throws IOException {
        String range = c.getHeaderField("Content-Range");
        if (c.getResponseCode() != 206 || !tag.equals(c.getHeaderField("ETag"))
                || !("bytes " + start + "-" + (total - 1) + "/" + total).equalsIgnoreCase(range)
                || c.getContentLengthLong() >= 0 && c.getContentLengthLong() != total - start
                || !identityEncoding(c)) throw new ProtocolException("Mismatched audio range");
    }

    private static boolean identityEncoding(HttpURLConnection c) {
        return c.getContentEncoding() == null || "identity".equalsIgnoreCase(c.getContentEncoding());
    }

    private void check() throws InterruptedIOException {
        if (closed || PlaybackTransfer.cancelled()) throw new InterruptedIOException("Transfer cancelled");
    }

    private void connect() throws IOException {
        for (;;) {
            check();
            try {
                String tag = position > 0 && size > position ? etag : null;
                connection = request(url, headers, proxy, connectTimeout, readTimeout, position, tag);
                check();
                int status = connection.getResponseCode();
                if ((status == 401 || status == 403 || status == 410) && refresh()) {
                    disconnect();
                    continue;
                }
                if (status == 429) {
                    String delay = connection.getHeaderField("Retry-After");
                    if (!"0".equals(delay) && !"1".equals(delay) && !"2".equals(delay))
                        throw new ProtocolException("Audio rate limited");
                    retry(new IOException("Audio rate limited"), Integer.parseInt(delay) * 1000);
                    continue;
                }
                if (status == 408 || status == 500 || status == 502 || status == 503 || status == 504)
                    throw new IOException("Transient audio HTTP " + status);
                if (status == 206 && tag != null) validateRange(connection, position, size, tag);
                else if (status == 200 && identityEncoding(connection)) verifyEntity();
                else throw new ProtocolException("Unexpected audio HTTP " + status);
                input = connection.getInputStream();
                if (position > 0 && status == 200) verifyPrefix();
                return;
            } catch (IOException failure) {
                retry(failure, 0);
            }
        }
    }

    private boolean refresh() throws IOException {
        if (refreshed || song == null || song.isQishui() || song.isApple() || song.isProviderPreview()
                || !identity.current(song) || CloudMusic.quietDownload() || MpPartyClient.inRoom()
                || NeteaseListenTogetherService.isActive() || KuGouListenTogetherService.isActive()) return false;
        refreshed = true;
        check();
        var fresh = song.getPlayUrl();
        check();
        if (fresh == null || !identity.current(song) || song.isProviderPreview()
                || song.getPlaybackQuality() != resolvedQuality) return false;
        String next = fresh.getA();
        if (next == null || next.equals(url) || !(next.startsWith("https://") || next.startsWith("http://"))) return false;
        PlaybackPerformance.Count.REFRESHED.mark();
        url = next;
        headers = AudioStreamHeaders.forUrl(next);
        // Validators are scoped to the resource. Prove the entire prefix again after a URL change.
        etag = null;
        return true;
    }

    private void verifyEntity() throws IOException {
        long length = connection.getContentLengthLong();
        if ((size >= 0 && length >= 0 && length != size) || length > Integer.MAX_VALUE)
            throw new ProtocolException("Audio length changed");
        if (length >= 0) size = length;
        String value = connection.getHeaderField("ETag");
        if (etag != null && value != null && !etag.equals(value)) throw new ProtocolException("Audio changed");
        etag = value != null && value.startsWith("\"") && value.endsWith("\"") ? value : null;
    }

    private void verifyPrefix() throws IOException {
        MessageDigest replay = digest();
        byte[] data = new byte[32768];
        for (long left = position; left > 0;) {
            check();
            int n = input.read(data, 0, (int) Math.min(data.length, left));
            if (n <= 0) throw new EOFException("Incomplete audio replay");
            replay.update(data, 0, n);
            left -= n;
        }
        try {
            if (!MessageDigest.isEqual(replay.digest(), ((MessageDigest) prefix.clone()).digest()))
                throw new ProtocolException("Different audio prefix");
        } catch (CloneNotSupportedException unsupported) {
            throw new ProtocolException("Cannot validate audio prefix");
        }
    }

    private void retry(IOException cause, int minimumDelay) throws IOException {
        disconnect();
        check();
        if (cause instanceof ProtocolException || retries >= MAX_RETRIES) throw cause;
        recovering = true;
        PlaybackPerformance.Count.RECONNECT.mark();
        try { Thread.sleep(Math.max(minimumDelay, ++retries == 1 ? 150 : 600)); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Audio recovery cancelled");
        }
        check();
    }

    @Override public int read(byte[] data, int offset, int length) throws IOException {
        java.util.Objects.checkFromIndexSize(offset, length, data.length);
        if (length == 0) return 0;
        for (;;) {
            check();
            if (position == size) return -1;
            if (input == null) connect();
            check();
            try {
                int n = input.read(data, offset, length);
                if (n < 0 && position < size) throw new EOFException("Truncated audio");
                if (n > 0) {
                    if (recovering) {
                        recovering = false;
                        PlaybackPerformance.Count.RECOVERED.mark();
                    }
                    prefix.update(data, offset, n);
                    position += n;
                }
                return n;
            } catch (IOException failure) {
                retry(failure, 0);
            }
        }
    }

    @Override public int read() throws IOException {
        return read(single, 0, 1) == -1 ? -1 : single[0] & 255;
    }
    @Override public int available() { return (int) Math.max(0, size); }

    AudioRange range() {
        return etag == null || size <= 0 || !"bytes".equalsIgnoreCase(connection.getHeaderField("Accept-Ranges"))
                ? null : new AudioRange(url, headers, size, etag);
    }

    private void disconnect() {
        HttpURLConnection c = connection;
        if (c != null) c.disconnect();
        if (!closed) input = null;
    }

    @Override public void close() {
        closed = true;
        disconnect();
    }
}
