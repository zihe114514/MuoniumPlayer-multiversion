package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.automix.inference.FoliaMusicSeparator;
import com.muoniumplayer.automix.inference.FoliaMusicSeparator.Profile;
import com.muoniumplayer.automix.inference.FoliaStemSeparator;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.ncm.music.AudioPlayer;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.settings.MediaStorage;
import repackage.processing.sound.SoundFile;

import java.io.File;

/** 客户端持有唯一候选。后台只写磁盘断点，切歌只认预备过的同一个解码对象。 */
final class StemLookahead {
    boolean enabled;
    private Job next;
    private Job warming;
    private int untilCheck;

    private static final class Job {
        final AudioPlayer deck;
        final SoundFile sound;
        final File file;
        final Profile profile;
        final CancellationToken cancel = new CancellationToken();
        volatile String status;
        volatile boolean done;

        Job(AudioPlayer deck, Profile profile) {
            this.deck = deck;
            this.sound = deck == null ? null : deck.player;
            this.file = deck == null ? null : deck.getSourceFile();
            this.profile = profile;
        }

        boolean matches(AudioPlayer candidate) {
            return deck != null && deck == candidate && deck.player == sound && file.equals(deck.getSourceFile());
        }
    }

    static Profile actual(Profile requested) {
        return requested == Profile.FOUR && FoliaModelManager.stemKind() == FoliaModelManager.Kind.HTDEMUCS
                ? Profile.FOUR : Profile.SIX;
    }

    void warm(Profile requested) {
        if (MediaStorage.memoryOnly() || FoliaMusicSeparator.warm(requested)) return;
        if (warming != null && !warming.done) {
            if (warming.profile == requested) return;
            warming.cancel.cancel();
        }
        Job job = warming = new Job(null, requested);
        job.status = "正在预热本地模型";
        run(job, 0);
    }

    private static void run(Job job, int frames) {
        Thread worker = new Thread(() -> {
            try {
                job.cancel.throwIfCancelled();
                Profile p = actual(job.profile);
                if (job.deck == null) {
                    if (FoliaModelManager.runtimeReady() && FoliaModelManager.isInstalled(p.kind))
                        FoliaMusicSeparator.prewarm(p, job.cancel);
                } else {
                    boolean ready = PortableStemCache.prefetch(p, job.file.toPath(), frames, job.cancel);
                    job.status = ready ? "下一首开头已就绪" : "资源紧张 · 切歌后再分轨";
                }
            } catch (FoliaStemSeparator.Busy busy) {
                job.status = "模型忙 · 切歌后再分轨";
            } catch (Exception | LinkageError failure) {
                job.status = "预备未完成 · 切歌后再试";
                if (!job.cancel.isCancelled() && !(failure instanceof FoliaMusicSeparator.Missing))
                    System.err.println("[Muonium/Tracks] 后台预备失败 " + failure.getMessage());
            } finally {
                job.done = true;
            }
        }, "Muonium-Stem-Lookahead");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
    }

    void cancelNext() {
        if (next != null) next.cancel.cancel();
        next = null;
        untilCheck = 0;
    }

    void stop() {
        cancelNext();
        if (warming != null) warming.cancel.cancel();
        warming = null;
    }

    String status() {
        if (next != null) return next.status;
        if (warming != null && !warming.done) return warming.status;
        return null;
    }

    boolean consume(AudioPlayer deck, Profile profile) {
        boolean match = enabled && next != null && next.matches(deck) && next.profile == profile;
        cancelNext();
        return match;
    }

    static boolean inRange(float position, float duration) {
        float remaining = duration - position;
        return position >= 8000 && remaining >= 3500 && remaining <= 45000;
    }

    void tick(AudioPlayer current, Profile profile) {
        if (!enabled || MediaStorage.memoryOnly() || !current.isPlaying()) {
            if (enabled && !MediaStorage.memoryOnly() && next != null && CloudMusic.handingOverTo(next.deck)) return;
            if (next != null && (!enabled || MediaStorage.memoryOnly() || !next.done)) cancelNext();
            return;
        }
        if (--untilCheck > 0) return;
        untilCheck = 5;
        AudioPlayer candidate = CloudMusic.preparedStemDeck(current);
        if (next != null) {
            if (candidate == null && CloudMusic.handingOverTo(next.deck)) return;
            if (next.matches(candidate) && next.profile == profile) return;
            cancelNext();
        }
        if (candidate == null || !inRange(current.getCurrentTimeMillis(), current.getTotalTimeMillis())) return;
        Job job = new Job(candidate, profile);
        if (job.sound == null || job.file == null || job.file.equals(current.getSourceFile())
                || job.sound.sampleRate() != StageMaterial.RATE || job.sound.frames() < 1) return;
        job.status = "正在预分下一首开头";
        next = job;
        run(job, job.sound.frames());
    }
}
