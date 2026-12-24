package com.muoniumplayer.core.audio.ffmpeg;

import java.net.URI;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

/** A file, or an HTTP(S) resource (including HLS playlists). No IO in factories. */
public final class AudioInput {
    private final String location;
    private final Path file;
    private final boolean network;
    private final DecodeOptions options;
    private final java.io.InputStream sequential;
    private final long length;

    private AudioInput(String location, Path file, boolean network, DecodeOptions options,
                       java.io.InputStream sequential, long length) {
        this.location = location;
        this.file = file;
        this.network = network;
        this.sequential = sequential;
        this.length = length;
        this.options = Objects.requireNonNull(options);
    }
    public static AudioInput file(Path path) {
        Path absolute = Objects.requireNonNull(path).toAbsolutePath();
        return new AudioInput(absolute.toString(), absolute, false, DecodeOptions.defaults(), null, -1);
    }
    public static AudioInput uri(URI uri) {
        Objects.requireNonNull(uri, "uri");
        String scheme = Objects.requireNonNullElse(uri.getScheme(), "").toLowerCase(Locale.ROOT);
        if (scheme.equals("file")) return file(Path.of(uri));
        if ((!scheme.equals("http") && !scheme.equals("https")) || uri.getHost() == null || uri.getFragment() != null) {
            throw new IllegalArgumentException("Expected a file or absolute HTTP(S) URI without fragment");
        }
        return new AudioInput(uri.toASCIIString(), null, true, DecodeOptions.defaults(), null, -1);
    }
    public AudioInput withOptions(DecodeOptions value) { return new AudioInput(location, file, network, value, sequential, length); }
    /** Caller owns the stream, and closes it after the decoder. Uses no nested protocols. */
    public static AudioInput sequential(java.io.InputStream input, long contentLength) {
        return new AudioInput("", null, true, DecodeOptions.defaults(),
                Objects.requireNonNull(input), contentLength);
    }
    /** Caller supplies the complete encoded audio entity for containers that need random access. */
    public static AudioInput buffered(byte[] contents) {
        Objects.requireNonNull(contents, "contents");
        return sequential(new BufferedAudio(contents), contents.length);
    }

    /** Random access within a single verified entity. Native callbacks may only set the cursor. */
    public interface SeekableEntity {
        long seek(long offset, int origin);
    }

    public boolean buffered() { return sequential instanceof BufferedAudio || sequential instanceof SeekableEntity; }

    public long seekBuffered(long offset, int origin) {
        if (sequential instanceof SeekableEntity entity) return entity.seek(offset, origin);
        return sequential instanceof BufferedAudio buffer ? buffer.seek(offset, origin) : -1;
    }

    private static final class BufferedAudio extends java.io.ByteArrayInputStream {
        BufferedAudio(byte[] contents) { super(contents); }

        long seek(long offset, int origin) {
            int base = switch (origin) {
                case 0 -> 0;
                case 1 -> pos;
                case 2 -> count;
                default -> -1;
            };
            if (base < 0 || offset < -base || offset > count - base) return -1;
            pos = base + (int) offset;
            return pos;
        }
    }

    public java.io.InputStream sequentialStream() { return sequential; }
    public long contentLength() { return length; }
    public DecodeOptions options() { return options; }
    public boolean network() { return network; }
    public String location() { return location; }
    public Path filePath() { return file; }
    // Avoid exposing signed URLs, credentials and headers in diagnostic messages.
    @Override public String toString() { return network ? "AudioInput[HTTP(S)]" : "AudioInput[file]"; }
}
