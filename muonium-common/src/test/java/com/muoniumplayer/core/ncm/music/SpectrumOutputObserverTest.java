package com.muoniumplayer.core.ncm.music;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;
import repackage.com.jsyn.engine.SynthesisEngine;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SpectrumOutputObserverTest {
    @Test void unscaledReaderSignalSurvivesMutedOutput() throws Exception {
        for (boolean stereo : new boolean[]{false, true}) {
            double[] reference = null;
            for (double volume : new double[]{1, .25, 0}) {
                SynthesisEngine engine = headless();
                repackage.com.jsyn.unitgen.VariableRateDataReader reader = stereo
                        ? new repackage.com.jsyn.unitgen.VariableRateStereoReader()
                        : new repackage.com.jsyn.unitgen.VariableRateMonoReader();
                engine.add(reader);
                float[] material = new float[8192];
                for (int i = 0; i < material.length; i++) material[i] = (float) Math.sin(i * .08) * .5f;
                repackage.com.jsyn.data.FloatSample sample = new repackage.com.jsyn.data.FloatSample(material, stereo ? 2 : 1);
                sample.setFrameRate(44100);
                double[][] captured = new double[1][];
                reader.sampleObserver = (pcm, channels, rate) -> captured[0] = pcm.clone();
                reader.amplitude.set(volume);
                reader.rate.set(44100);
                reader.dataQueue.queue(sample);
                reader.start();
                engine.generateNextBuffer();
                reader.generate(0, repackage.com.jsyn.Synthesizer.FRAMES_PER_BLOCK);
                assertNotNull(captured[0]);
                assertTrue(java.util.Arrays.stream(captured[0]).anyMatch(value -> Math.abs(value) > .01));
                if (reference == null) reference = captured[0];
                else assertArrayEquals(reference, captured[0], .00001);
                if (volume == 0) for (double value : reader.output.getValues(0)) assertEquals(0, value, .000001);
            }
        }
    }
    private static SynthesisEngine headless() throws Exception {
        SynthesisEngine engine=new SynthesisEngine(null);
        Method setup=SynthesisEngine.class.getDeclaredMethod("setupAudioBuffers",int.class,int.class);
        setup.setAccessible(true);setup.invoke(engine,0,2);return engine;
    }
    @Test void failingObserverIsDetachedWithoutStoppingSynthesis() throws Exception {
        SynthesisEngine engine=headless();AtomicInteger calls=new AtomicInteger();
        engine.setOutputObserver((pcm,channels,rate)->{calls.incrementAndGet();throw new IllegalStateException("visualization-only failure");});
        assertDoesNotThrow(engine::generateNextBuffer);long first=engine.getFrameCount();
        assertDoesNotThrow(engine::generateNextBuffer);
        assertEquals(1,calls.get());assertTrue(engine.getFrameCount()>first);
    }
    @Test void observerSeesTheCompletedOutputBufferAndCanBeDisabled() throws Exception {
        SynthesisEngine engine=headless();AtomicInteger calls=new AtomicInteger();
        SpectrumCapture capture=new SpectrumCapture();capture.request(1_000_000_000L);
        engine.setOutputObserver((pcm,channels,rate)->{
            assertEquals(2,channels);assertEquals(44100,rate);assertTrue(pcm.length>0);
            double[] before=pcm.clone();capture.accept(pcm,channels,rate,1_010_000_000L);
            assertArrayEquals(before,pcm);calls.incrementAndGet();
        });
        engine.generateNextBuffer();assertEquals(1,calls.get());
        engine.setOutputObserver(null);engine.generateNextBuffer();assertEquals(1,calls.get());
    }
}
