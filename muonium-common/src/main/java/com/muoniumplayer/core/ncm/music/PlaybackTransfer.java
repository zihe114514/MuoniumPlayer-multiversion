package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.utils.other.multithreading.BackgroundWork;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Lifetime of one exclusive preparation. Shared downloads and room warmups do not bind a transfer. */
final class PlaybackTransfer {
    private static final ThreadLocal<PlaybackTransfer> CURRENT = new ThreadLocal<>();
    private final CancellationToken token = new CancellationToken();
    private final AtomicReference<Stream> reading = new AtomicReference<>();

    interface Binding extends AutoCloseable {
        @Override void close();
    }

    Binding bind() {
        PlaybackTransfer previous = CURRENT.get();
        CURRENT.set(this);
        return () -> {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        };
    }

    static CancellationToken decodeToken() {
        PlaybackTransfer owner = CURRENT.get();
        return owner == null ? new CancellationToken() : owner.token;
    }

    static boolean cancelled() {
        PlaybackTransfer owner = CURRENT.get();
        return Thread.currentThread().isInterrupted() || owner != null && owner.token.isCancelled();
    }

    static InputStream watch(InputStream source) throws IOException {
        PlaybackTransfer owner = CURRENT.get();
        if (owner == null) return source;
        Stream stream = owner.new Stream(source);
        owner.reading.set(stream);
        try {
            owner.token.throwIfCancelled();
            return stream;
        } catch (IOException cancelled) {
            stream.close();
            throw cancelled;
        }
    }

    void cancel() {
        token.cancel();
        Stream stream = reading.getAndSet(null);
        if (stream != null) {
            // HttpURLConnection.close may block. Never run it under the player lock or on the client.
            BackgroundWork.submit(() -> {
                try {
                    stream.close();
                } catch (IOException failure) {
                    System.err.println("[Music] Closing cancelled stream: " + failure.getClass().getSimpleName());
                }
            });
        }
    }

    private final class Stream extends FilterInputStream {
        private final AtomicBoolean closed = new AtomicBoolean();
        Stream(InputStream source) { super(source); }

        @Override public void close() throws IOException {
            if (!closed.compareAndSet(false, true)) return;
            reading.compareAndSet(this, null);
            super.close();
        }
    }
}
