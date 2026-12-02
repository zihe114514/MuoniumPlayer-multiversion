package com.muoniumplayer.core.ncm.music;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import repackage.processing.sound.Engine;

/** Passive final-mix capture. Only a visible consumer schedules FFT; audio thread only copies PCM. */
public final class AudioSpectrumAnalyzer {
    public static final int BANDS = SpectrumTransform.BANDS;
    private static final SpectrumCapture RAW = new SpectrumCapture();
    private static volatile Frame rawFrame = new Frame(new float[BANDS], 0L);
    private static repackage.com.jsyn.unitgen.VariableRateDataReader rawReader;
    private static final SpectrumCapture CAPTURE = new SpectrumCapture();
    private static final SpectrumTransform TRANSFORM = new SpectrumTransform();
    private static final float[] LEFT = new float[SpectrumCapture.SIZE], RIGHT = new float[SpectrumCapture.SIZE];
    private static final float[] WORK = new float[BANDS];
    private static final long[] METADATA = new long[2];
    private static final AtomicBoolean PENDING = new AtomicBoolean();
    private static volatile Frame latest = new Frame(new float[BANDS],0L);
    private static boolean attached;
    private static volatile boolean unavailable;
    private static long nextAnalysis;
    private static final Runnable ANALYZE = () -> {
        try {
            if (RAW.requested(System.nanoTime()) && RAW.copyTo(LEFT, RIGHT, METADATA)) {
                TRANSFORM.analyze(LEFT, RIGHT, (int) METADATA[0], WORK);
                rawFrame = new Frame(WORK.clone(), METADATA[1]);
            }
            if (!CAPTURE.requested(System.nanoTime()) || !CAPTURE.copyTo(LEFT,RIGHT,METADATA)) return;
            TRANSFORM.analyze(LEFT,RIGHT,(int)METADATA[0],WORK);
            latest=new Frame(WORK.clone(),METADATA[1]);
        } catch (Throwable failure) {
            unavailable=true;
            CAPTURE.suspend();
        } finally { PENDING.set(false); }
    };
    private static final class Worker {
        static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(task -> {
            Thread thread=new Thread(task,"Muonium-Spectrum");
            thread.setDaemon(true); thread.setPriority(Thread.MIN_PRIORITY); return thread;
        });
    }
    public static final class Frame {
        private final float[] bands;
        public final long capturedAt;
        private Frame(float[] bands,long capturedAt) { this.bands=bands; this.capturedAt=capturedAt; }
        public void copyTo(float[] destination) { System.arraycopy(bands,0,destination,0,BANDS); }
        /** 单个频段 0..1；越界一律给 0，调用方不用自己防。 */
        public float band(int index) {
            if (index < 0 || index >= BANDS) return 0f;
            return bands[index];
        }
    }
    private AudioSpectrumAnalyzer() { }
    /** Render-thread entry point. At most one FFT task may be queued or executing. */
    public static Frame requestFrame(long now) {
        if (unavailable) return latest;
        try {
            if (!attached) {
                // 输出观察者是单槽位：改走 EngineOutputTap 分发器，把槽让给多路监听
                // （语音广播与频谱共用同一条最终混音 PCM）。
                EngineOutputTap.install();
                EngineOutputTap.addListener((pcm,channels,rate) -> CAPTURE.accept(pcm,channels,rate,System.nanoTime()));
                attached=true;
            }
            CAPTURE.request(now);
            if (now >= nextAnalysis && PENDING.compareAndSet(false,true)) {
                nextAnalysis=now+33_333_333L;
                try { Worker.EXECUTOR.execute(ANALYZE); }
                catch (RuntimeException failure) { PENDING.set(false); throw failure; }
            }
        } catch (Throwable failure) { unavailable=true; CAPTURE.suspend(); }
        return latest;
    }
    public static Frame requestUnscaledFrame(long now, AudioPlayer deck) {
        repackage.com.jsyn.unitgen.VariableRateDataReader reader = deck.player == null ? null : deck.player.player;
        if (reader != rawReader) {
            if (rawReader != null) rawReader.sampleObserver = null;
            RAW.suspend();
            rawFrame = new Frame(new float[BANDS], 0L);
            rawReader = reader;
            if (reader != null) reader.sampleObserver = (pcm, channels, rate) -> RAW.accept(pcm, channels, rate, System.nanoTime());
        }
        RAW.request(now);
        requestFrame(now);
        return rawFrame;
    }
    public static void suspend() { CAPTURE.suspend(); }
}
