package repackage.processing.sound;

import com.muoniumplayer.core.ncm.music.audio.OpenALAudioDevice;
import org.junit.jupiter.api.Test;
import repackage.com.jsyn.engine.SynthesisEngine;
import repackage.com.jsyn.ports.UnitInputPort;
import repackage.com.jsyn.unitgen.Multiply;
import repackage.com.jsyn.unitgen.UnitGenerator;
import repackage.com.jsyn.unitgen.VariableRateStereoReader;
import repackage.com.softsynth.shared.time.ScheduledQueue;
import repackage.com.softsynth.shared.time.TimeStamp;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

class SteadyPlaybackTest {
    @Test void earliestCommandFollowsInsertRemovalAndClear() {
        var queue = new ScheduledQueue<String>();
        assertFalse(queue.due(1));
        queue.add(new TimeStamp(2), "late");
        queue.add(new TimeStamp(1), "a");
        queue.add(new TimeStamp(1), "b");
        assertFalse(queue.due(.99));
        assertTrue(queue.due(1));
        assertEquals("a", queue.removeNext(new TimeStamp(1)));
        assertTrue(queue.due(1));
        assertEquals(List.of("b"), queue.removeNextList(new TimeStamp(1)));
        assertFalse(queue.due(1));
        assertTrue(queue.due(2));
        queue.clear();
        assertFalse(queue.due(100));
    }

    @Test void scheduledCommandsRunAtTheirExactBlockAndRetainInsertionOrder() {
        var synth = new SynthesisEngine(null);
        synth.setRealTime(false);
        synth.start(48000, -1, 0, -1, 2);
        try {
            List<Long> order = new ArrayList<>();
            synth.scheduleCommand(24 * synth.getFramePeriod(), () -> order.add(synth.getFrameCount()));
            synth.scheduleCommand(8 * synth.getFramePeriod(), () -> order.add(synth.getFrameCount()));
            synth.scheduleCommand(8 * synth.getFramePeriod(), () -> order.add(-synth.getFrameCount()));
            synth.generateNextBuffer();
            assertEquals(List.of(8L, -8L, 24L), order);
        } finally { synth.stop(); }
    }

    @Test void replacingAndRemovingNamedInputsUpdatesThePullOrder() {
        List<String> order = new ArrayList<>();
        class Input extends UnitInputPort {
            final String label;
            Input(String name, String label) { super(name); this.label = label; }
            @Override public void pullData(long frame, int start, int limit) { order.add(label); }
        }
        var unit = new UnitGenerator() {
            @Override public void generate(int start, int limit) { order.add("out"); }
        };
        unit.addPort(new Input("first", "old"));
        var second = new Input("second", "b");
        unit.addPort(second);
        unit.addPort(new Input("first", "a"));
        unit.pullData(8, 0, 8);
        unit.pullData(8, 0, 8);
        unit.getPorts().remove(second);
        unit.pullData(16, 0, 8);
        assertEquals(List.of("a", "b", "out", "a", "out"), order);
    }

    @Test void exitStopsTheExistingSynthWithoutStartingAnUnusedDevice() throws Exception {
        var singleton = Engine.class.getDeclaredField("singleton");
        singleton.setAccessible(true);
        Object prior = singleton.get(null);
        try {
            singleton.set(null, null);
            Engine.shutdownOutput();
            assertFalse(Engine.isCreated());
            Engine active = uninitializedEngine();
            var synth = new SynthesisEngine(null) {
                int stops;
                @Override public synchronized void stop() { stops++; }
            };
            active.synth = synth;
            singleton.set(null, active);
            Engine.shutdownOutput();
            assertEquals(1, synth.stops);
        } finally {
            singleton.set(null, prior);
        }
    }

    private static Engine uninitializedEngine() throws Exception {
        // Bypass physical device discovery, like the existing deck handover fixtures.
        var access = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        access.setAccessible(true);
        return (Engine) ((sun.misc.Unsafe) access.get(null)).allocateInstance(Engine.class);
    }

    @Test void queuedDisconnectReleasesRegistrationAndAllowsImmediateReplay() throws Exception {
        withEngine((engine, synth) -> {
            for (int i = 0; i < 100; i++) {
                var circuit = new JSynCircuit(new VariableRateStereoReader().output);
                engine.play(circuit);
                synth.generateNextBuffer();
                engine.stop(circuit);
                engine.play(circuit);
                synth.generateNextBuffer();
                assertEquals(1, engine.addedUnits.size());
                assertTrue(circuit.getOutput().isConnected());
                engine.stop(circuit);
                synth.generateNextBuffer();
                assertFalse(circuit.getOutput().isConnected());
                assertTrue(engine.addedUnits.isEmpty());
            }
        });
    }

    @Test void queuedAndReadingCommandsCanBothBePausedWithoutLosingTheReadHead() throws Exception {
        withEngine((engine, synth) -> {
            var sample = new AudioSample(48000, 48000);
            assertFalse(sample.isPlaying());
            sample.play();
            assertTrue(sample.isPlaying());
            assertFalse(sample.hasStartedReading());
            sample.pause();
            synth.generateNextBuffer();
            assertFalse(sample.isPlaying());
            assertFalse(sample.player.dataQueue.hasMore());
            assertEquals(0, sample.positionFrame());

            sample.play();
            synth.generateNextBuffer();
            var queue = sample.player.dataQueue;
            for (int i = 0; i < 128; ++i) queue.readNextMonoDouble(synth.getFramePeriod());
            assertTrue(sample.hasStartedReading());
            assertEquals(128, sample.positionFrame());
            sample.pause();
            synth.generateNextBuffer();
            assertFalse(sample.isPlaying());
            assertFalse(sample.hasStartedReading());
            assertEquals(128, sample.positionFrame());

            sample.play();
            assertFalse(sample.hasStartedReading());
            synth.generateNextBuffer();
            queue.readNextMonoDouble(synth.getFramePeriod());
            assertTrue(sample.hasStartedReading());
            assertEquals(129, sample.positionFrame());
            sample.stop();
            synth.generateNextBuffer();
            assertTrue(engine.addedUnits.isEmpty());
        });
    }

    @Test void oldEndCannotStopAReplacementAndOnlyTheNewCommandFinishes() throws Exception {
        withEngine((engine, synth) -> {
            var sample = new AudioSample(3, 48000);
            var ends = new java.util.concurrent.atomic.AtomicInteger();
            sample.setOnFinished(ends::incrementAndGet);
            var queue = sample.player.dataQueue;
            sample.play();
            synth.generateNextBuffer();
            for (int i = 0; i < 3; ++i) queue.readNextMonoDouble(synth.getFramePeriod());
            sample.jumpFrame(0);
            queue.firePendingCallbacks();
            assertTrue(sample.isPlaying());
            assertFalse(sample.hasStartedReading());
            assertEquals(0, ends.get());
            synth.generateNextBuffer();
            for (int i = 0; i < 3; ++i) queue.readNextMonoDouble(synth.getFramePeriod());
            queue.firePendingCallbacks();
            assertFalse(sample.isPlaying());
            assertFalse(sample.hasStartedReading());
            assertEquals(1, ends.get());
            synth.generateNextBuffer();
            assertTrue(engine.addedUnits.isEmpty());
        });
    }

    private static void withEngine(java.util.function.BiConsumer<Engine, SynthesisEngine> exercise) throws Exception {
        var singleton = Engine.class.getDeclaredField("singleton");
        singleton.setAccessible(true);
        Object previous = singleton.get(null);
        Engine engine = uninitializedEngine();
        var synth = new SynthesisEngine(OpenALAudioDevice.createIfAvailable());
        synth.setRealTime(false);
        synth.start(48000, -1, 0, -1, 2);
        try {
            engine.synth = synth;
            var units = Engine.class.getDeclaredField("addedUnits");
            units.setAccessible(true);
            units.set(engine, ConcurrentHashMap.newKeySet());
            var volumes = new Multiply[]{new Multiply(), new Multiply()};
            var field = Engine.class.getDeclaredField("volume");
            field.setAccessible(true);
            field.set(engine, volumes);
            for (var volume : volumes) synth.add(volume);
            singleton.set(null, engine);
            exercise.accept(engine, synth);
        } finally {
            singleton.set(null, previous);
            synth.stop();
        }
    }
}
