package com.muoniumplayer.core.audio.output;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * One owned OpenAL output with a bounded float ring. The dedicated worker is the
 * sole native owner. Control calls never wait for the producer lock, so stop and
 * close can wake a producer blocked by a paused or stalled output.
 */
public final class OpenAlPcmSink implements StreamingPcmSink {
    static final int BLOCK_FRAMES = 1024;
    static final int RING_FRAMES = BLOCK_FRAMES * 8;
    private static final long CONTROL_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(10);
    private static final long STALL_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(3);
    private static final long HEALTH_POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(250);
    private static final long REOPEN_RETRY_WINDOW_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final long REOPEN_RETRY_SLEEP_MILLIS = 200L;

    private static final Set<OpenAlPcmSink> ACTIVE_SINKS =
            Collections.newSetFromMap(new IdentityHashMap<>());

    public record ReloadSummary(int reloaded, int failed, String deviceName, IOException failure) { }

    private final int sampleRate;
    private final int channels;
    private final Object state = new Object();
    private final Object producer = new Object();
    private final float[] ring;
    private final float[] block;
    private final PcmOutputDriver initialDriver;
    private final Supplier<PcmOutputDriver> driverFactory;
    private final CountDownLatch ready = new CountDownLatch(1);
    private final CountDownLatch finished = new CountDownLatch(1);
    private final Thread worker;
    private volatile PcmOutputCapabilities capabilities;
    private volatile int outputChannels;
    private volatile boolean float32;
    private volatile String deviceName = "";
    private volatile int contextRate;
    private volatile long drainedRestarts;
    private long previousRestarts;
    private volatile long reopenCount;
    private volatile int queueFrames;

    /** Nonblocking owner-published readings. Queue length is an upper estimate, not DAC latency. */
    public record Diagnostics(int contextRate, boolean float32, int queueFrames,
                              long drainedRestarts, long reopens) {}

    public Diagnostics diagnostics() {
        return new Diagnostics(contextRate, float32, queueFrames, drainedRestarts, reopenCount);
    }
    private boolean musicOutput;

    /** Configure the JSyn stream before publishing it to the producer. Other sinks keep full capacity. */
    public static OpenAlPcmSink openMusic(int sampleRate, int channels) throws IOException {
        OpenAlPcmSink sink = open(sampleRate, channels);
        sink.enableMusicPacing();
        return sink;
    }

    void enableMusicPacing() {
        synchronized (state) {
            musicOutput = true;
        }
    }

    // Account for all three stages together. Leave at least four driver blocks and one
    // refill block. Each observed drain restores two blocks of headroom for this device.
    static int musicBudget(int rate, long restarts) {
        int blocks = Math.max(5, (rate + 10 * BLOCK_FRAMES - 1) / (10 * BLOCK_FRAMES));
        return (blocks + 2 * (int) Math.min(4L, restarts)) * BLOCK_FRAMES;
    }

    private int readSample;
    private int writeSample;
    private int bufferedFrames;
    private int inFlightFrames;
    private int nativeFrames;
    private long generation;
    private long clearRequested;
    private long clearApplied;
    private long controlRequested;
    private long controlApplied;
    private long reopenRequested;
    private long reopenApplied;
    private IOException reopenError;
    private boolean paused;
    private float gain = 1f;
    private boolean accepting = true;
    private boolean closing;
    private IOException failure;

    /** Requires ALC_EXT_thread_local_context; never changes the process context. */
    public static OpenAlPcmSink open(int sampleRate, int channels) throws IOException {
        return open(sampleRate, channels, (Supplier<PcmOutputDriver>) OpenAlOutputDriver::new);
    }

    static OpenAlPcmSink open(int sampleRate, int channels, PcmOutputDriver driver) throws IOException {
        return openInternal(sampleRate, channels, Objects.requireNonNull(driver), null);
    }

    static OpenAlPcmSink open(int sampleRate, int channels, Supplier<PcmOutputDriver> driverFactory) throws IOException {
        Objects.requireNonNull(driverFactory, "driverFactory");
        PcmOutputDriver first = Objects.requireNonNull(driverFactory.get(), "driver");
        return openInternal(sampleRate, channels, first, driverFactory);
    }

    private static OpenAlPcmSink openInternal(int sampleRate, int channels, PcmOutputDriver initialDriver,
                                              Supplier<PcmOutputDriver> driverFactory) throws IOException {
        if (sampleRate <= 0 || sampleRate > 768000) {
            throw new IllegalArgumentException("Invalid sample rate: " + sampleRate);
        }
        if (!PcmOutputCapabilities.validChannels(channels)) {
            throw new IllegalArgumentException("Expected 1/2/6/8 channels; remap the layout upstream");
        }
        OpenAlPcmSink sink = new OpenAlPcmSink(sampleRate, channels, initialDriver, driverFactory);
        sink.worker.start();
        try {
            if (!sink.ready.await(10, TimeUnit.SECONDS)) {
                sink.requestClose();
                throw new IOException("OpenAL output initialization timed out");
            }
        } catch (InterruptedException e) {
            sink.requestClose();
            Thread.currentThread().interrupt();
            throw interrupted("Interrupted while opening OpenAL output", e);
        }
        synchronized (sink.state) {
            if (sink.failure == null && !sink.closing) return sink;
        }
        // Initialization failure is published after owner-thread resource cleanup.
        throw sink.failure != null ? sink.failure : new IOException("OpenAL output closed during initialization");
    }

    private OpenAlPcmSink(int sampleRate, int channels, PcmOutputDriver initialDriver,
                          Supplier<PcmOutputDriver> driverFactory) {
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.initialDriver = initialDriver;
        this.driverFactory = driverFactory;
        ring = new float[RING_FRAMES * channels];
        block = new float[BLOCK_FRAMES * channels];
        worker = new Thread(this::run, "muonium-openal-output");
        worker.setDaemon(true);
    }

    public static boolean hasDefaultOutputDevice() {
        return OpenAlOutputDriver.isDefaultOutputAvailable();
    }

    public static ReloadSummary reloadAllActive() {
        List<OpenAlPcmSink> snapshot;
        synchronized (ACTIVE_SINKS) {
            snapshot = new ArrayList<>(ACTIVE_SINKS);
        }
        int reloaded = 0;
        int failed = 0;
        String latestDevice = "";
        IOException firstFailure = null;
        for (OpenAlPcmSink sink : snapshot) {
            try {
                if (sink.reloadOutput()) {
                    reloaded++;
                    String name = sink.currentDeviceName();
                    if (!name.isEmpty()) latestDevice = name;
                }
            } catch (IOException e) {
                failed++;
                if (firstFailure == null) firstFailure = e;
            }
        }
        return new ReloadSummary(reloaded, failed, latestDevice, firstFailure);
    }

    public static String activeDeviceNameSummary() {
        List<OpenAlPcmSink> snapshot;
        synchronized (ACTIVE_SINKS) {
            snapshot = new ArrayList<>(ACTIVE_SINKS);
        }
        for (OpenAlPcmSink sink : snapshot) {
            String name = sink.currentDeviceName();
            if (!name.isEmpty()) return name;
        }
        return "";
    }

    public String currentDeviceName() {
        return deviceName;
    }

    /** Reopens the underlying output driver on the owner thread and waits for acknowledgement. */
    public boolean reloadOutput() throws IOException {
        if (driverFactory == null) return false;
        long command;
        synchronized (state) {
            if (closing || failure != null) return false;
            reopenError = null;
            command = ++reopenRequested;
            state.notifyAll();
            long until = System.nanoTime() + CONTROL_TIMEOUT_NANOS;
            while (reopenApplied < command) {
                if (failure != null) throw failure;
                if (closing) return false;
                awaitDeadline(until, "OpenAL reload timed out");
            }
            if (reopenError != null) throw reopenError;
            return true;
        }
    }

    @Override public int sampleRate() { return sampleRate; }
    @Override public int channels() { return channels; }
    @Override public PcmOutputCapabilities capabilities() { return capabilities; }
    @Override public int outputChannels() { return outputChannels; }
    @Override public boolean usesFloat32() { return float32; }

    // Writers and all control changes signal state. While queued, discount the whole current
    // native buffer (possibly almost consumed) and wake well before the remaining audio runs out.
    static long pollMillis(boolean inactive, int queued, int buffered, int rate) {
        if (inactive || (queued == 0 && buffered == 0)) return 32L;
        if (queued <= BLOCK_FRAMES || rate <= 0) return 2L;
        return Math.min(6L, Math.max(2L, (queued - BLOCK_FRAMES) * 1000L / rate / 8L));
    }

    @Override
    public void write(float[] samples, int offset, int frames) throws IOException {
        Objects.requireNonNull(samples, "samples");
        if (offset < 0 || frames < 0 || offset > samples.length
                || (long) frames * channels > samples.length - offset) {
            throw new IndexOutOfBoundsException("PCM block does not contain complete frames");
        }
        synchronized (producer) {
            synchronized (state) {
                ensureWritable();
                long epoch = generation;
                int remaining = frames;
                while (remaining > 0) {
                    checkInterrupted();
                    ensureWritable();
                    if (generation != epoch) throw interrupted("PCM write cancelled by stop/flush", null);
                    if (clearApplied != clearRequested) { awaitState(0L); continue; }
                    int room = RING_FRAMES - bufferedFrames;
                    if (musicOutput) {
                        int pending = bufferedFrames + nativeFrames + inFlightFrames;
                        room = Math.min(room, Math.max(0, musicBudget(sampleRate, drainedRestarts) - pending));
                    }
                    int count = Math.min(remaining, room);
                    if (count == 0) {
                        awaitState(0L);
                        continue;
                    }
                    int samplesToCopy = count * channels;
                    int first = Math.min(samplesToCopy, ring.length - writeSample);
                    System.arraycopy(samples, offset, ring, writeSample, first);
                    System.arraycopy(samples, offset + first, ring, 0, samplesToCopy - first);
                    writeSample = (writeSample + samplesToCopy) % ring.length;
                    bufferedFrames += count;
                    remaining -= count;
                    offset += samplesToCopy;
                    state.notifyAll();
                }
            }
        }
    }

    @Override public void setGain(float gain) throws IOException {
        if (!Float.isFinite(gain) || gain < 0f || gain > 1f) {
            throw new IllegalArgumentException("Gain must be finite and in [0,1]");
        }
        synchronized (state) {
            ensureOpen();
            this.gain = gain;
            awaitControl(++controlRequested);
        }
    }

    @Override public void flush() throws IOException {
        synchronized (state) {
            ensureOpen();
            generation++;
            clearRequested++;
            awaitControl(++controlRequested);
        }
    }

    @Override public void pause() throws IOException { control(true, false); }
    @Override public void resume() throws IOException { control(false, false); }
    @Override public void stop() throws IOException { control(false, true); }

    private void control(boolean pause, boolean stop) throws IOException {
        synchronized (state) {
            ensureOpen();
            paused = pause;
            if (stop) {
                accepting = false;
                generation++;
                clearRequested++;
            } else if (!pause) {
                accepting = true;
            }
            awaitControl(++controlRequested);
        }
    }

    private void awaitControl(long command) throws IOException {
        state.notifyAll();
        long until = System.nanoTime() + CONTROL_TIMEOUT_NANOS;
        while (controlApplied < command) {
            ensureOpen();
            awaitDeadline(until, "OpenAL control timed out");
        }
    }

    @Override
    public void drain() throws IOException {
        synchronized (state) {
            ensureWritable();
            if (paused) throw new IOException("Cannot drain paused OpenAL output");
            long epoch = generation;
            while (bufferedFrames + inFlightFrames + nativeFrames > 0) {
                ensureWritable();
                if (paused || generation != epoch) throw interrupted("PCM drain cancelled", null);
                awaitState(0L);
            }
            ensureWritable();
            if (paused || generation != epoch) throw interrupted("PCM drain cancelled", null);
        }
    }

    @Override public double latencySeconds() {
        synchronized (state) {
            return (bufferedFrames + inFlightFrames + nativeFrames) / (double) sampleRate;
        }
    }

    private void requestClose() {
        synchronized (state) {
            closing = true;
            accepting = false;
            generation++;
            state.notifyAll();
        }
    }

    @Override
    public void close() throws IOException {
        requestClose();
        boolean interrupted = Thread.interrupted();
        long until = System.nanoTime() + CONTROL_TIMEOUT_NANOS;
        try {
            for (;;) {
                long remaining = until - System.nanoTime();
                if (remaining <= 0) {
                    worker.interrupt();
                    throw new IOException("OpenAL owner did not finish native cleanup in time");
                }
                try {
                    if (finished.await(remaining, TimeUnit.NANOSECONDS)) break;
                } catch (InterruptedException e) {
                    // Cancellation of a decoder/writer must not skip native cleanup.
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
        synchronized (state) {
            if (failure != null) throw failure;
        }
    }

    private void run() {
        PcmOutputDriver activeDriver = initialDriver;
        try {
            activeDriver.open(sampleRate, channels);
            capabilities = activeDriver.capabilities();
            outputChannels = activeDriver.outputChannels();
            float32 = activeDriver.usesFloat32();
            deviceName = safeDeviceName(activeDriver);
            contextRate = activeDriver.contextRate();
            synchronized (ACTIVE_SINKS) {
                ACTIVE_SINKS.add(this);
            }
            ready.countDown();
            long lastProgress = System.nanoTime();
            long lastHealthCheck = lastProgress;
            int previousNativeFrames = 0;
            boolean stalledSinceReopen = false;
            boolean errorSinceReopen = false;
            for (;;) {
                long targetReopen = 0L;
                boolean manualReopen = false;
                synchronized (state) {
                    if (closing) break;
                    if (reopenApplied != reopenRequested && driverFactory != null) {
                        manualReopen = true;
                        targetReopen = reopenRequested;
                    } else {
                        if (clearApplied != clearRequested) {
                            activeDriver.clear();
                            bufferedFrames = inFlightFrames = nativeFrames = 0;
                            readSample = writeSample = 0;
                            clearApplied = clearRequested;
                            lastProgress = System.nanoTime();
                        }
                        if (controlApplied != controlRequested) {
                            activeDriver.setGain(gain);
                            if (paused || !accepting) activeDriver.pause(); else activeDriver.resume();
                            controlApplied = controlRequested;
                            state.notifyAll();
                        }
                    }
                }
                if (manualReopen) {
                    activeDriver = reopenDriver(activeDriver, "manual reload", true, targetReopen);
                    lastProgress = System.nanoTime();
                    lastHealthCheck = lastProgress;
                    previousNativeFrames = 0;
                    stalledSinceReopen = false;
                    errorSinceReopen = false;
                    continue;
                }
                long now = System.nanoTime();
                if (driverFactory != null && now - lastHealthCheck >= HEALTH_POLL_NANOS) {
                    lastHealthCheck = now;
                    PcmOutputDriver.Health health = activeDriver.pollHealth();
                    if (health != PcmOutputDriver.Health.OK) {
                        String reason = health == PcmOutputDriver.Health.DEVICE_LOST
                                ? "audio device lost" : "default audio device changed";
                        activeDriver = reopenDriver(activeDriver, reason, false, reopenRequested);
                        lastProgress = System.nanoTime();
                        lastHealthCheck = lastProgress;
                        previousNativeFrames = 0;
                        stalledSinceReopen = false;
                        errorSinceReopen = false;
                        continue;
                    }
                }
                int free;
                int queued;
                try {
                    free = activeDriver.freeBuffers();
                    queued = activeDriver.queuedFrames();
                } catch (IOException io) {
                    if (driverFactory != null && !errorSinceReopen) {
                        errorSinceReopen = true;
                        activeDriver = reopenDriver(activeDriver, "output query failed", false, reopenRequested);
                        lastProgress = System.nanoTime();
                        lastHealthCheck = lastProgress;
                        previousNativeFrames = 0;
                        stalledSinceReopen = false;
                        continue;
                    }
                    throw io;
                }
                int frames = 0;
                boolean needStallReopen = false;
                synchronized (state) {
                    nativeFrames = queued;
                    queueFrames = bufferedFrames + inFlightFrames + nativeFrames;
                    if (queued < previousNativeFrames) {
                        stalledSinceReopen = false;
                        errorSinceReopen = false;
                    }
                    if (!paused && accepting && free > 0 && bufferedFrames > 0) {
                        frames = Math.min(bufferedFrames, BLOCK_FRAMES);
                        int samples = frames * channels;
                        int first = Math.min(samples, ring.length - readSample);
                        System.arraycopy(ring, readSample, block, 0, first);
                        System.arraycopy(ring, 0, block, first, samples - first);
                        readSample = (readSample + samples) % ring.length;
                        bufferedFrames -= frames;
                        inFlightFrames = frames;
                    }
                    if (queued < previousNativeFrames || queued == 0 || paused || !accepting) {
                        lastProgress = System.nanoTime();
                    }
                    previousNativeFrames = queued;
                    if (System.nanoTime() - lastProgress > STALL_TIMEOUT_NANOS) {
                        if (driverFactory != null && !stalledSinceReopen) {
                            needStallReopen = true;
                        } else {
                            throw new IOException("OpenAL output stopped consuming PCM (device unavailable)");
                        }
                    }
                    state.notifyAll();
                    if (!needStallReopen && frames == 0 && !closing
                            && controlApplied == controlRequested
                            && reopenApplied == reopenRequested) {
                        state.wait(pollMillis(paused || !accepting, queued, bufferedFrames, sampleRate));
                    }
                }
                if (needStallReopen) {
                    stalledSinceReopen = true;
                    activeDriver = reopenDriver(activeDriver, "3s stall watchdog", false, reopenRequested);
                    lastProgress = System.nanoTime();
                    lastHealthCheck = lastProgress;
                    previousNativeFrames = 0;
                    continue;
                }
                if (frames > 0) {
                    try {
                        activeDriver.submit(block, frames);
                        drainedRestarts = previousRestarts + activeDriver.drainedRestarts();
                    } catch (IOException io) {
                        synchronized (state) {
                            inFlightFrames = 0;
                            state.notifyAll();
                        }
                        if (driverFactory != null && !errorSinceReopen) {
                            errorSinceReopen = true;
                            activeDriver = reopenDriver(activeDriver, "output submit failed", false, reopenRequested);
                            lastProgress = System.nanoTime();
                            lastHealthCheck = lastProgress;
                            previousNativeFrames = 0;
                            stalledSinceReopen = false;
                            continue;
                        }
                        throw io;
                    }
                    lastProgress = System.nanoTime();
                    synchronized (state) {
                        nativeFrames = activeDriver.queuedFrames();
                        inFlightFrames = 0;
                        state.notifyAll();
                    }
                }
            }
        } catch (Throwable e) {
            fail(e);
        } finally {
            synchronized (ACTIVE_SINKS) {
                ACTIVE_SINKS.remove(this);
            }
            if (activeDriver != null) {
                try { activeDriver.close(); } catch (Throwable e) { fail(e); }
            }
            synchronized (state) {
                closing = true;
                accepting = false;
                bufferedFrames = inFlightFrames = nativeFrames = 0;
                state.notifyAll();
            }
            ready.countDown();
            finished.countDown();
        }
    }

    private PcmOutputDriver reopenDriver(PcmOutputDriver oldDriver, String reason,
                                         boolean singleTry, long targetReopen) throws IOException {
        if (oldDriver != null) {
            try { oldDriver.close(); } catch (Throwable ignored) { }
        }
        synchronized (state) {
            nativeFrames = 0;
            inFlightFrames = 0;
            state.notifyAll();
        }
        long deadline = singleTry ? System.nanoTime() : System.nanoTime() + REOPEN_RETRY_WINDOW_NANOS;
        IOException lastError = null;
        for (;;) {
            synchronized (state) {
                if (closing) {
                    throw interrupted("OpenAL output closed during reload", null);
                }
            }
            PcmOutputDriver next = null;
            try {
                next = Objects.requireNonNull(driverFactory.get(), "driver");
                next.open(sampleRate, channels);
                // Opening a device may block. Sample the controls after open and acknowledge
                // only this snapshot. A newer request stays pending for the next owner turn.
                long applied;
                float currentGain;
                boolean shouldPause;
                synchronized (state) {
                    applied = controlRequested;
                    currentGain = gain;
                    shouldPause = paused || !accepting;
                }
                next.setGain(currentGain);
                if (shouldPause) next.pause(); else next.resume();
                capabilities = next.capabilities();
                outputChannels = next.outputChannels();
                float32 = next.usesFloat32();
                deviceName = safeDeviceName(next);
                contextRate = next.contextRate();
                previousRestarts = drainedRestarts;
                synchronized (state) {
                    if (clearApplied != clearRequested) {
                        bufferedFrames = 0;
                        readSample = writeSample = 0;
                        clearApplied = clearRequested;
                    }
                    controlApplied = applied;
                    reopenError = null;
                    if (targetReopen > reopenApplied) {
                        reopenApplied = targetReopen;
                    }
                    reopenCount++;
                    state.notifyAll();
                }
                System.out.println("[MuoniumPlayer/Audio] Reloaded OpenAL output (" + reason + ")"
                        + (deviceName.isEmpty() ? "" : ": " + deviceName));
                return next;
            } catch (Throwable problem) {
                if (next != null) {
                    try { next.close(); } catch (Throwable ignored) { }
                }
                lastError = problem instanceof IOException ? (IOException) problem
                        : new IOException("OpenAL output reload failed", problem);
                if (singleTry || System.nanoTime() >= deadline) {
                    synchronized (state) {
                        reopenError = lastError;
                        if (targetReopen > reopenApplied) {
                            reopenApplied = targetReopen;
                        }
                        state.notifyAll();
                    }
                    throw lastError;
                }
                synchronized (state) {
                    if (closing) {
                        throw interrupted("OpenAL output closed during reload", null);
                    }
                    try {
                        state.wait(REOPEN_RETRY_SLEEP_MILLIS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw interrupted("OpenAL reload interrupted", interrupted);
                    }
                }
            }
        }
    }

    private static String safeDeviceName(PcmOutputDriver driver) {
        try {
            String name = driver.deviceName();
            return name == null ? "" : name.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private void fail(Throwable cause) {
        IOException error = cause instanceof IOException ? (IOException) cause
                : new IOException("OpenAL output failed", cause);
        synchronized (state) {
            if (failure == null) failure = error;
            else if (failure != error) failure.addSuppressed(error);
            state.notifyAll();
        }
    }

    private void ensureOpen() throws IOException {
        if (failure != null) throw failure;
        if (closing) throw new IOException("OpenAL output is closed");
    }

    private void ensureWritable() throws IOException {
        ensureOpen();
        if (!accepting) throw interrupted("OpenAL output was stopped; resume before writing", null);
    }

    private void awaitDeadline(long until, String message) throws IOException {
        long remaining = until - System.nanoTime();
        if (remaining <= 0) throw new IOException(message);
        awaitState(Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remaining)));
    }

    private void awaitState(long millis) throws IOException {
        try { state.wait(millis); }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw interrupted("PCM operation interrupted", e);
        }
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw interrupted("PCM write interrupted", null);
    }

    private static InterruptedIOException interrupted(String message, Throwable cause) {
        InterruptedIOException error = new InterruptedIOException(message);
        if (cause != null) error.initCause(cause);
        return error;
    }
}
