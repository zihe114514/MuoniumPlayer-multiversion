package com.muoniumplayer.core.audio.output;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(15)
class OpenAlPcmSinkTest {
    @Test void pollPacingStaysResponsiveAtLowHeadroom() {
        assertEquals(2, OpenAlPcmSink.pollMillis(false, 0, 128, 48000));
        assertEquals(2, OpenAlPcmSink.pollMillis(false, 1024, 8192, 48000));
        assertEquals(2, OpenAlPcmSink.pollMillis(false, 4096, 8192, 192000));
        assertEquals(6, OpenAlPcmSink.pollMillis(false, 4096, 8192, 48000));
        assertEquals(32, OpenAlPcmSink.pollMillis(false, 0, 0, 48000));
        assertEquals(32, OpenAlPcmSink.pollMillis(true, 2048, 512, 48000));
    }

    @Test void ownsEveryDriverCallOnOneDedicatedThreadAndClosesOnce() throws Exception {
        FakeDriver driver = new FakeDriver();
        OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, driver);
        sink.write(new float[32], 0, 16);
        sink.drain();
        sink.close();
        sink.close();
        assertNotEquals(Thread.currentThread(), driver.owner);
        assertEquals(1, driver.closes);
        assertEquals(1, driver.opens);
        assertEquals(0, sink.latencySeconds());
        assertThrows(IOException.class, () -> sink.write(new float[2], 0, 1));
    }

    @Test void musicPacingCountsNativeFramesAndReleasesTheWriterWithoutDroppingSamples() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.consume = false;
        try (OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, driver)) {
            sink.enableMusicPacing();
            int budget = OpenAlPcmSink.musicBudget(48000, 0);
            assertEquals(5120, budget);
            assertEquals(7168, OpenAlPcmSink.musicBudget(48000, 1));
            assertTrue(OpenAlPcmSink.musicBudget(96000, 0) >= 9600);
            float[] pcm = new float[2 * (budget + 1024)];
            pcm[pcm.length - 1] = .125f;
            var writer = java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    sink.write(pcm, 0, pcm.length / 2);
                } catch (IOException error) {
                    throw new AssertionError(error);
                }
            });
            await(() -> sink.diagnostics().queueFrames() == budget && driver.pending == 4);
            assertFalse(writer.isDone());
            driver.consume = true;
            writer.get(3, TimeUnit.SECONDS);
            sink.drain();
            assertEquals(pcm.length, driver.received.size());
            assertEquals(.125f, driver.received.get(pcm.length - 1));
        }
    }

    @Test void copiesCallerDataAndReusesOneUploadBlockAcrossRingWrap() throws Exception {
        FakeDriver driver = new FakeDriver();
        try (OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, driver)) {
            sink.pause();
            float[] first = {0.125f, -0.25f, 0.5f, -0.75f};
            sink.write(first, 0, 2);
            java.util.Arrays.fill(first, 99f);
            sink.resume();
            float[] wrapped = new float[24000];
            for (int i = 0; i < wrapped.length; i++) wrapped[i] = i / 24000f;
            sink.write(wrapped, 0, wrapped.length / 2);
            sink.drain();
            assertEquals(0.125f, driver.received.get(0));
            assertEquals(-0.25f, driver.received.get(1));
            assertEquals(0.5f, driver.received.get(2));
            assertEquals(-0.75f, driver.received.get(3));
            for (int i = 0; i < wrapped.length; i++) assertEquals(wrapped[i], driver.received.get(i + 4));
            assertEquals(1, driver.inputIdentities.size(), "Worker must reuse its preallocated block");
            assertTrue(driver.maximumPending <= 4);
        }
    }

    @Test void stopWakesBoundedWriterAndResumeStartsAFreshQueue() throws Exception {
        FakeDriver driver = new FakeDriver();
        try (OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, driver)) {
            sink.pause();
            AtomicReference<Throwable> result = new AtomicReference<>();
            Thread writer = blockedWriter(sink, result);
            await(() -> sink.latencySeconds() >= OpenAlPcmSink.RING_FRAMES / 48000.0);
            assertTrue(writer.isAlive(), "Queue backpressure must actually block");
            assertEquals(OpenAlPcmSink.RING_FRAMES / 48000.0, sink.latencySeconds(), 1e-9);
            sink.stop();
            writer.join(3000);
            assertFalse(writer.isAlive());
            assertInstanceOf(InterruptedIOException.class, result.get());
            assertEquals(0, sink.latencySeconds());
            assertThrows(InterruptedIOException.class, () -> sink.write(new float[2], 0, 1));
            sink.resume();
            sink.write(new float[] {0.25f, -0.25f}, 0, 1);
            sink.drain();
            assertEquals(List.of(0.25f, -0.25f), driver.received);
        }
    }

    @Test void closeWakesWriterWhilePausedAndDoesNotNeedProducerLock() throws Exception {
        FakeDriver driver = new FakeDriver();
        OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, driver);
        sink.pause();
        AtomicReference<Throwable> result = new AtomicReference<>();
        Thread writer = blockedWriter(sink, result);
        await(() -> sink.latencySeconds() >= OpenAlPcmSink.RING_FRAMES / 48000.0);
        sink.close();
        writer.join(3000);
        assertFalse(writer.isAlive());
        assertInstanceOf(IOException.class, result.get());
        assertEquals(1, driver.closes);
    }

    @Test void interruptedWriteRetainsFlagAndCloseStillWaitsForCleanup() throws Exception {
        FakeDriver driver = new FakeDriver();
        OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, driver);
        sink.pause();
        AtomicReference<Throwable> result = new AtomicReference<>();
        AtomicReference<Boolean> flag = new AtomicReference<>();
        Thread writer = new Thread(() -> {
            try { sink.write(new float[(OpenAlPcmSink.RING_FRAMES + 1) * 2], 0, OpenAlPcmSink.RING_FRAMES + 1); }
            catch (Throwable e) { result.set(e); }
            try { sink.close(); } catch (IOException e) { result.set(e); }
            flag.set(Thread.currentThread().isInterrupted());
        });
        writer.start();
        await(() -> sink.latencySeconds() >= OpenAlPcmSink.RING_FRAMES / 48000.0);
        writer.interrupt();
        writer.join(3000);
        assertFalse(writer.isAlive());
        assertInstanceOf(InterruptedIOException.class, result.get());
        assertEquals(Boolean.TRUE, flag.get());
        assertEquals(1, driver.closes);
    }

    @Test void flushCancelsOldWriteAndPreservesPauseAndGain() throws Exception {
        FakeDriver driver = new FakeDriver();
        try (OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, driver)) {
            sink.pause();
            sink.setGain(0.125f);
            AtomicReference<Throwable> result = new AtomicReference<>();
            Thread writer = blockedWriter(sink, result);
            await(() -> sink.latencySeconds() >= OpenAlPcmSink.RING_FRAMES / 48000.0);
            sink.flush();
            writer.join(3000);
            assertFalse(writer.isAlive());
            assertInstanceOf(InterruptedIOException.class, result.get());
            assertTrue(driver.paused);
            assertEquals(0.125f, driver.gain);
            assertEquals(0, sink.latencySeconds());
            sink.write(new float[] {0.5f, -0.5f}, 0, 1);
            assertThrows(IOException.class, sink::drain);
            sink.resume();
            sink.drain();
            assertEquals(List.of(0.5f, -0.5f), driver.received);
        }
    }

    @Test void outputFailureWakesBlockedProducerAndAlwaysCloses() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.failSubmit = true;
        OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, driver);
        assertThrows(IOException.class, () -> {
            sink.write(new float[40000], 0, 20000);
            sink.drain();
        });
        assertThrows(IOException.class, sink::close);
        assertEquals(1, driver.closes);
    }

    @Test void stoppingAWaitingDrainIsCancellationRatherThanNaturalCompletion() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.consume = false;
        try (OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, driver)) {
            sink.write(new float[2048], 0, 1024);
            AtomicReference<Throwable> result = new AtomicReference<>();
            Thread drain = new Thread(() -> {
                try { sink.drain(); } catch (Throwable e) { result.set(e); }
            }, "test-pcm-drain");
            drain.setDaemon(true);
            drain.start();
            await(() -> drain.getState() == Thread.State.WAITING);
            sink.stop();
            drain.join(3000);
            assertFalse(drain.isAlive());
            assertInstanceOf(InterruptedIOException.class, result.get());
        }
    }

    @Test void stalledDeviceFailsInsteadOfHangingProducerForever() throws Exception {
        FakeDriver driver = new FakeDriver();
        driver.consume = false;
        OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, driver);
        IOException failure = assertThrows(IOException.class,
                () -> sink.write(new float[40000], 0, 20000));
        assertTrue(failure.getMessage().contains("stopped consuming"));
        assertThrows(IOException.class, sink::close);
        assertEquals(1, driver.closes);
    }

    @Test void failedInitializationIsCleanedBeforeOpenReturns() {
        FakeDriver driver = new FakeDriver();
        driver.failOpen = true;
        assertThrows(IOException.class, () -> OpenAlPcmSink.open(48000, 2, driver));
        assertEquals(1, driver.closes);
    }

    @Test void validatesFramesRatesChannelsGainAndStoppedDrain() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> OpenAlPcmSink.open(0, 2, new FakeDriver()));
        assertThrows(IllegalArgumentException.class, () -> OpenAlPcmSink.open(48000, 5, new FakeDriver()));
        FakeDriver driver = new FakeDriver();
        try (OpenAlPcmSink sink = OpenAlPcmSink.open(96000, 6, driver)) {
            assertEquals(96000, sink.sampleRate());
            assertEquals(6, sink.channels());
            assertEquals(6, sink.outputChannels());
            assertTrue(sink.usesFloat32());
            assertThrows(IndexOutOfBoundsException.class, () -> sink.write(new float[5], 0, 1));
            assertThrows(IndexOutOfBoundsException.class, () -> sink.write(new float[6], 1, 1));
            assertThrows(IndexOutOfBoundsException.class, () -> sink.write(new float[6], 0, Integer.MAX_VALUE));
            assertThrows(IllegalArgumentException.class, () -> sink.setGain(Float.NaN));
            assertThrows(IllegalArgumentException.class, () -> sink.setGain(-0.1f));
            assertThrows(IllegalArgumentException.class, () -> sink.setGain(1.1f));
            sink.stop();
            assertThrows(InterruptedIOException.class, sink::drain);
        }
    }

    @Test void capabilityMasksDoNotInventLayoutsOrPhysicalHardware() {
        PcmOutputCapabilities caps = new PcmOutputCapabilities((1 << 1) | (1 << 2) | (1 << 6), 1 << 2, false);
        assertTrue(caps.supportsChannels(1));
        assertTrue(caps.supportsChannels(2));
        assertTrue(caps.supportsChannels(6));
        assertFalse(caps.supportsChannels(8));
        assertFalse(caps.supportsChannels(4));
        assertFalse(caps.supportsChannels(34));
        assertFalse(caps.supportsFloat32(6));
        assertTrue(caps.supportsPcm16(6));
    }

    @Test void deviceLostAndDefaultChangedTriggerAutomaticReopenAndPreserveState() throws Exception {
        FakeDriver first = new FakeDriver();
        first.deviceName = "USB Headset";
        FakeDriver second = new FakeDriver();
        second.deviceName = "Realtek Speakers";
        FakeDriver third = new FakeDriver();
        third.deviceName = "USB Headset";
        List<FakeDriver> drivers = List.of(first, second, third);
        AtomicInteger index = new AtomicInteger();

        try (OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, () -> drivers.get(index.getAndIncrement()))) {
            sink.setGain(0.35f);
            sink.write(new float[] {0.25f, -0.25f}, 0, 1);
            sink.drain();
            assertEquals("USB Headset", sink.currentDeviceName());

            first.health = PcmOutputDriver.Health.DEVICE_LOST;
            // Driver.open only starts the handoff. Wait for the owner to publish the replacement.
            await(() -> sink.diagnostics().reopens() == 1);
            assertEquals(1, second.opens);
            assertEquals(1, first.closes);
            assertEquals(0.35f, second.gain);
            assertFalse(second.paused);
            assertEquals("Realtek Speakers", sink.currentDeviceName());

            sink.pause();
            second.health = PcmOutputDriver.Health.DEFAULT_CHANGED;
            await(() -> sink.diagnostics().reopens() == 2);
            assertEquals(1, third.opens);
            assertEquals(1, second.closes);
            assertTrue(third.paused);
            assertEquals(0.35f, third.gain);
            assertEquals("USB Headset", sink.currentDeviceName());

            sink.resume();
            sink.write(new float[] {0.5f, -0.5f}, 0, 1);
            sink.drain();
            assertEquals(List.of(0.5f, -0.5f), third.received);
        }
        assertEquals(1, third.closes);
    }

    @Test void commandsDuringReopenAreAcknowledgedOnlyAfterReachingTheNewDriver() throws Exception {
        FakeDriver first = new FakeDriver();
        FakeDriver second = new FakeDriver();
        CountDownLatch applying = new CountDownLatch(1);
        CountDownLatch proceed = new CountDownLatch(1);
        second.beforeGain = () -> {
            applying.countDown();
            try {
                assertTrue(proceed.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        };
        AtomicInteger index = new AtomicInteger();
        var drivers = List.of(first, second);
        try (var sink = OpenAlPcmSink.open(48000, 2, () -> drivers.get(index.getAndIncrement()))) {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread pause = new Thread(() -> {
                try { sink.pause(); }
                catch (Throwable t) { failure.compareAndSet(null, t); }
            }, "test-reopen-pause");
            Thread gain = new Thread(() -> {
                try { sink.setGain(.25f); }
                catch (Throwable t) { failure.compareAndSet(null, t); }
            }, "test-reopen-gain");
            first.health = PcmOutputDriver.Health.DEVICE_LOST;
            try {
                assertTrue(applying.await(3, TimeUnit.SECONDS));
                assertEquals(0, sink.diagnostics().reopens());
                pause.start();
                gain.start();
                // Both callers have submitted their commands and are waiting for the owner.
                await(() -> pause.getState() == Thread.State.TIMED_WAITING
                        && gain.getState() == Thread.State.TIMED_WAITING);
            } finally {
                proceed.countDown();
            }
            pause.join(3000);
            gain.join(3000);
            assertFalse(pause.isAlive());
            assertFalse(gain.isAlive());
            assertNull(failure.get());
            assertEquals(1, sink.diagnostics().reopens());
            assertTrue(second.paused);
            assertEquals(.25f, second.gain);
        }
        assertEquals(1, second.closes);
    }

    @Test void threeSecondStallWatchdogReopensAndFailsOnlyIfReplacementAlsoStalls() throws Exception {
        FakeDriver stalled = new FakeDriver();
        stalled.consume = false;
        stalled.deviceName = "Stalled Device";
        FakeDriver recovered = new FakeDriver();
        recovered.consume = true;
        recovered.deviceName = "Recovered Device";
        List<FakeDriver> recoverySequence = List.of(stalled, recovered);
        AtomicInteger idx1 = new AtomicInteger();

        try (OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, () -> recoverySequence.get(idx1.getAndIncrement()))) {
            sink.write(new float[4096], 0, 2048);
            await(() -> sink.diagnostics().reopens() == 1, 6);
            assertEquals(1, recovered.opens);
            assertEquals(1, stalled.closes);
            sink.write(new float[] {0.75f, -0.75f}, 0, 1);
            sink.drain();
            assertTrue(recovered.received.contains(0.75f));
        }

        FakeDriver dead1 = new FakeDriver();
        dead1.consume = false;
        FakeDriver dead2 = new FakeDriver();
        dead2.consume = false;
        List<FakeDriver> hopelessSequence = List.of(dead1, dead2);
        AtomicInteger idx2 = new AtomicInteger();

        OpenAlPcmSink doomed = OpenAlPcmSink.open(48000, 2, () -> hopelessSequence.get(idx2.getAndIncrement()));
        IOException failure = assertThrows(IOException.class,
                () -> doomed.write(new float[40000], 0, 20000));
        assertTrue(failure.getMessage().contains("stopped consuming"));
        assertThrows(IOException.class, doomed::close);
        assertEquals(1, dead1.closes);
        assertEquals(1, dead2.closes);
    }

    @Test void manualReloadReopensActiveSinkAndUpdatesDeviceName() throws Exception {
        FakeDriver first = new FakeDriver();
        first.deviceName = "Old Device";
        FakeDriver second = new FakeDriver();
        second.deviceName = "New Default Device";
        List<FakeDriver> drivers = List.of(first, second);
        AtomicInteger index = new AtomicInteger();

        try (OpenAlPcmSink sink = OpenAlPcmSink.open(48000, 2, () -> drivers.get(index.getAndIncrement()))) {
            sink.setGain(0.6f);
            OpenAlPcmSink.ReloadSummary summary = OpenAlPcmSink.reloadAllActive();
            assertEquals(1, summary.reloaded());
            assertEquals(0, summary.failed());
            assertEquals("New Default Device", summary.deviceName());
            assertEquals("New Default Device", sink.currentDeviceName());
            assertEquals(1, first.closes);
            assertEquals(1, second.opens);
            assertEquals(0.6f, second.gain);
        }
    }

    private static Thread blockedWriter(OpenAlPcmSink sink, AtomicReference<Throwable> result) {
        Thread writer = new Thread(() -> {
            try { sink.write(new float[(OpenAlPcmSink.RING_FRAMES + 1) * sink.channels()], 0, OpenAlPcmSink.RING_FRAMES + 1); }
            catch (Throwable e) { result.set(e); }
        }, "test-pcm-producer");
        writer.setDaemon(true);
        writer.start();
        return writer;
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        await(condition, 3);
    }

    private static void await(BooleanSupplier condition, int seconds) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() >= until) fail("Condition did not become true");
            Thread.sleep(1);
        }
    }

    static final class FakeDriver implements PcmOutputDriver {
        Thread owner;
        volatile boolean paused;
        volatile Health health = Health.OK;
        String deviceName = "";
        volatile boolean consume = true;
        boolean failOpen;
        boolean failSubmit;
        int opens;
        int closes;
        int channels;
        volatile int pending;
        int pendingFrames;
        int maximumPending;
        volatile float gain = 1f;
        Runnable beforeGain;
        final List<Float> received = new ArrayList<>();
        final Set<float[]> inputIdentities = Collections.newSetFromMap(new IdentityHashMap<>());
        private void check() { assertEquals(owner, Thread.currentThread()); }
        @Override public void open(int rate, int channels) throws IOException {
            owner = Thread.currentThread(); opens++; this.channels = channels;
            if (failOpen) throw new IOException("test open failure");
        }
        @Override public PcmOutputCapabilities capabilities() { check(); return new PcmOutputCapabilities(326, 326, true); }
        @Override public int outputChannels() { check(); return channels; }
        @Override public boolean usesFloat32() { check(); return true; }
        @Override public Health pollHealth() { check(); return health; }
        @Override public String deviceName() { return deviceName; }
        @Override public int freeBuffers() {
            check();
            if (!paused && consume) { pending = 0; pendingFrames = 0; }
            return 4 - pending;
        }
        @Override public void submit(float[] samples, int frames) throws IOException {
            check();
            if (failSubmit) throw new IOException("test upload failure");
            assertTrue(pending < 4);
            pending++; pendingFrames += frames; maximumPending = Math.max(maximumPending, pending);
            inputIdentities.add(samples);
            for (int i = 0; i < frames * channels; i++) received.add(samples[i]);
        }
        @Override public int queuedFrames() { check(); return pendingFrames; }
        @Override public void setGain(float gain) {
            check();
            if (beforeGain != null) beforeGain.run();
            this.gain = gain;
        }
        @Override public void pause() { check(); paused = true; }
        @Override public void resume() { check(); paused = false; }
        @Override public void clear() { check(); pending = pendingFrames = 0; }
        @Override public void close() { check(); closes++; }
    }
}
