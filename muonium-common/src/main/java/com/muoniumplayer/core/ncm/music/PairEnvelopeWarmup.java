package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.automix.analysis.AutomixEnvelope;
import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.automix.inference.AutomixWork;

import java.io.File;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** 待办随播放牌存活，只有已提交的扫描按文件跨牌去重。 */
final class PairEnvelopeWarmup {
    private PairEnvelopeWarmup() {}

    /** 同一首曲目只允许一个后台整曲包络扫描在跑，避免多个播放/预热入口重复解码。 */
    private static final Set<String> PAIR_ENVELOPE_IN_FLIGHT =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 整曲包络预热最早的提交位置。起播后头几秒是解码收尾、封面、歌词、响度测量挤在一起
     * 的时候，而这一份整曲扫描只服务于「下一次交接」——晚一点没人受影响，挤在起播
     * 那一刻就是一次可感知的卡顿。所以这里不立刻提交，只登记；由监督 tick 播到这个位置
     * 再真正排进独占队列（见 {@link #submitPairSearchEnvelopeWarmup}）。
     */
    private static final long PAIR_ENVELOPE_WARMUP_AFTER_MILLIS = 8_000L;

    /** 普通 Folia 起播后异步扫描出场包络；这里只登记，提交由监督 tick 择机完成。 */
    static void register(AudioPlayer deck) {
        if (!AutomixSettings.isEnabled() || !AutomixSettings.isFoliaEngine() || deck == null) return;
        final File source = deck.getSourceFile();
        final long duration = (long) deck.getTotalTimeMillis();
        if (source == null || !source.isFile() || duration <= 0L || AutomixEnvelope.load(source) != null) return;
        final String key;
        try {
            key = AutomixEnvelope.cacheKey(source);
        } catch (Throwable unavailable) {
            return;
        }
        deck.envelopeWarmup.set(key);
    }

    /** 监督 tick 每轮问一句：播过了错峰位置，就把登记过的包络预热排进独占队列。 */
    static void flush(AudioPlayer deck) {
        if (deck == null) return;
        String key = deck.envelopeWarmup.get();
        if (key == null || !due(deck.getCurrentTimeMillis())) return;
        File source = deck.getSourceFile();
        if (source == null || !deck.envelopeWarmup.compareAndSet(key, null)) return;
        // 同一路径的音频可能被替换。只有到点的牌读取一次文件元数据。
        try {
            if (!key.equals(AutomixEnvelope.cacheKey(source))) return;
        } catch (SecurityException denied) {
            return;
        }
        submitPairSearchEnvelopeWarmup(source, (long) deck.getTotalTimeMillis(), key);
    }

    static boolean due(float positionMillis) {
        return positionMillis >= PAIR_ENVELOPE_WARMUP_AFTER_MILLIS;
    }

    private static void submitPairSearchEnvelopeWarmup(File source, long duration, String key) {
        if (!PAIR_ENVELOPE_IN_FLIGHT.add(key)) return;
        try {
            CompletableFuture<Void> future = AutomixWork.submit(() -> {
                AutomixWork.checkCancelled();
                try {
                    AutomixEnvelope.ensure(source, duration);
                } catch (Throwable failure) {
                    System.out.println("[Automix/Envelope] 配对搜索预热失败 " + source.getName() + "：" + failure);
                }
            });
            // 完成时统一摘除，避免旧任务二次清理误删下一次登记。
            future.whenComplete((ignored, failure) -> PAIR_ENVELOPE_IN_FLIGHT.remove(key));
        } catch (Throwable rejected) {
            PAIR_ENVELOPE_IN_FLIGHT.remove(key);
        }
    }
}
