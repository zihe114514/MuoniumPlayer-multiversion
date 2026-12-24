package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher;
import com.muoniumplayer.core.ncm.netease.NeteaseListenTogetherService;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.utils.Tuple;
import com.muoniumplayer.party.MpPartyClient;

import java.io.File;
import java.io.IOException;

import static com.muoniumplayer.core.ncm.music.CloudMusic.PLAYER_STATE_LOCK;
import static com.muoniumplayer.core.ncm.music.CloudMusic.applyPlaybackSpeedTo;
import static com.muoniumplayer.core.ncm.music.CloudMusic.quality;
import static com.muoniumplayer.core.ncm.music.PlaybackFiles.KUGOU_RECOVERY_QUALITY;
import static com.muoniumplayer.core.ncm.music.PlaybackFiles.audioFileExtension;
import static com.muoniumplayer.core.ncm.music.PlaybackFiles.cachedAudioFile;
import static com.muoniumplayer.core.ncm.music.PlaybackFiles.resolvePlayableAudioFile;
import static com.muoniumplayer.core.ncm.music.PlaybackFiles.trackDisplayName;

/** 实播与预装共用的文件回退、渐进流和播放牌创建。调用方负责会话有效性及提交。 */
final class PlaybackDeckFactory {
    private PlaybackDeckFactory() {}

    static File getMusicFile(Tuple<String, String> playUrl, Music song) {
        if (MediaStorage.memoryOnly() && !song.isLocal()) {
            throw new IllegalStateException("当前来源无法纯内存播放，请关闭「仅内存播放」后重试");
        }
        String url = playUrl.getA();
        String reportedType = AudioContainerSupport.normalizeReportedContainer(playUrl.getB());
        if (url == null || url.trim().isEmpty()) {
            throw new IllegalArgumentException("Music URL is empty");
        }

        // CDN 扩展名和 API 上报的类型仅供参考。缓存以
        // 下面下载到的字节来命名，这也让 M4A/AAC 在 API
        // 上报通用或不正确的 MIME 类型时能安全回退。
        try {
            return getCachedOrTempFile(url, reportedType, song);
        } catch (RuntimeException primaryFailure) {
            for (Tuple<String, String> backup : Music.kuGouBackupUrls(playUrl)) {
                if (PlaybackTransfer.cancelled()) throw primaryFailure;
                try {
                    return getCachedOrTempFile(backup.getA(),
                            AudioContainerSupport.normalizeReportedContainer(backup.getB()), song, true);
                } catch (RuntimeException backupFailure) {
                    primaryFailure.addSuppressed(backupFailure);
                }
            }
            if (PlaybackTransfer.cancelled()) throw primaryFailure;
            Tuple<String, String> recovery = song.kuGouStandardRecoveryUrl(playUrl);
            if (recovery != null) {
                try {
                    return prepareKuGouRecoveryFile(song, recovery);
                } catch (RuntimeException recoveryFailure) {
                    primaryFailure.addSuppressed(recoveryFailure);
                }
            }
            if (PlaybackTransfer.cancelled()) throw primaryFailure;
            return getValidationFallbackFile(song, url, primaryFailure);
        }
    }

    private static File prepareKuGouRecoveryFile(Music song, Tuple<String, String> recovery) {
        try {
            return prepareKuGouRecoveryAddress(song, recovery, false);
        } catch (RuntimeException primaryFailure) {
            for (Tuple<String, String> backup : Music.kuGouBackupUrls(recovery)) {
                if (PlaybackTransfer.cancelled()) break;
                try {
                    return prepareKuGouRecoveryAddress(song, backup, true);
                } catch (RuntimeException backupFailure) {
                    primaryFailure.addSuppressed(backupFailure);
                }
            }
            throw primaryFailure;
        }
    }

    private static File prepareKuGouRecoveryAddress(Music song, Tuple<String, String> address, boolean forceReload) {
        String type = AudioContainerSupport.normalizeReportedContainer(address.getB());
        return resolvePlayableAudioFile(cachedAudioFile(address.getA(), type, song, Quality.STANDARD,
                true, forceReload, KUGOU_RECOVERY_QUALITY), song);
    }

    static boolean isKuGouRecoveryFile(File prepared) {
        return prepared != null && prepared.getName().contains("_" + KUGOU_RECOVERY_QUALITY + ".");
    }

    static String kuGouRecoveryFormat(File prepared) {
        if (!isKuGouRecoveryFile(prepared)) return null;
        File raw = NativeAudioPreparation.originalSource(prepared);
        return raw == null ? "audio" : audioFileExtension(raw.getName());
    }

    /**
 * 一个 URL 在语法上可能有效，但实际返回的是 DASH 视频或其他非音频 MP4
 * 载荷。一旦字节级校验拒绝了这样的主响应，在把歌曲判定为不可播放之前，
 * 先重试一条符合来源的流：网易云回退到其标准 MP3 端点，
 * GD Studio 曲目回退到另一个健康的 GD 源。
 */
    private static File getValidationFallbackFile(Music song, String failedUrl, RuntimeException primaryFailure) {
        if (Thread.currentThread().isInterrupted()
                || song == null || !(song.isNetease() || song.isGd())) {
            throw primaryFailure;
        }

        Tuple<String, String> standardPlayUrl = song.isGd()
                ? song.getGdCrossSourceFallbackPlayUrl()
                : song.getStandardMp3PlayUrl();
        if (standardPlayUrl == null || standardPlayUrl.getA() == null
                || standardPlayUrl.getA().trim().isEmpty()
                || standardPlayUrl.getA().equals(failedUrl)) {
            throw primaryFailure;
        }

        try {
            System.err.println("[NCM] Primary response failed byte-level audio validation for "
                    + song.getStableKey() + "; retrying "
                    + (song.isGd() ? "another GD source." : "standard MP3."));
            return getCachedOrTempFile(standardPlayUrl.getA(),
                    AudioContainerSupport.normalizeReportedContainer(standardPlayUrl.getB()), song, true);
        } catch (RuntimeException standardFailure) {
            primaryFailure.addSuppressed(standardFailure);
            throw primaryFailure;
        }
    }

    /** 实播在共享落盘序列之后准备 PCM，预取只需要原文件。 */
    private static File getCachedOrTempFile(String playUrl, String type, Music song) {
        return resolvePlayableAudioFile(cachedAudioFile(playUrl, type, song, quality, true), song);
    }

    private static File getCachedOrTempFile(String playUrl, String type, Music song, boolean forceReload) {
        return resolvePlayableAudioFile(
                cachedAudioFile(playUrl, type, song, quality, true, forceReload), song);
    }
    static AudioPlayer tryProgressivePlayer(Tuple<String, String> address, Music song, boolean preload, long startOffsetMillis)
            throws InterruptedException {
        if (address == null || song == null || song.isLocal()) return null;
        String url = address.getA();
        if (url == null || url.isBlank()) return null;
        String type = AudioContainerSupport.normalizeReportedContainer(address.getB());
        boolean memory = MediaStorage.memoryOnly();
        Quality requested = quality;
        boolean preview = song.isProviderPreview();
        long duration = song.getDuration();
        if (memory) {
            if (!OnlineAudio.apple(song, url) && !url.startsWith("http://") && !url.startsWith("https://")) return null;
            if (preview && !song.isApplePreviewOnly() && CrossSourceSwitcher.canAutoSwitch(song)) return null;
            duration = Math.max(0, duration);
        } else {
            if (preload || MpPartyClient.inRoom() || NeteaseListenTogetherService.isActive()
                    || !(song.isNetease() || song.isQQ() || song.isGd() || song.isKuwo() || song.isMigu()
                    || song.isBodian() && ("mp3".equals(type) || "flac".equals(type)))
                    || song.isCloudSong() || preview
                    || !Boolean.parseBoolean(System.getProperty("muonium.progressivePlayback", "true"))
                    || !ProgressiveMusic.supports(url, type, duration)
                    || PlaybackFiles.progressiveCacheProbe(song, requested) != null) return null;
        }

        OnlineAudio source = OnlineAudio.resolve(url, type, song);
        ProgressiveMusic stream = null;
        try {
            ProgressiveMusic.Publish publish = memory ? null : new ProgressiveMusic.Publish() {
                private final PlaybackFiles.CacheIdentity identity = PlaybackFiles.cacheIdentity(song);
                @Override public boolean cached() { return PlaybackFiles.progressiveCacheProbe(song, requested) != null; }
                @Override public File publish(java.nio.file.Path raw, String container) {
                    if (quality != requested || MediaStorage.memoryOnly()
                            || !identity.current(song)) return null;
                    return PlaybackFiles.progressivePublisher(song, requested).publish(raw, container);
                }
            };
            stream = ProgressiveMusic.open(source, duration,
                    memory ? null : MusicAudioCache.directory().toPath(), publish);
            if (memory && (preload || preview || duration == 0 || startOffsetMillis > 0 || MpPartyClient.inRoom())) {
                stream.awaitDecoded();
            }
            AudioPlayer deck = new AudioPlayer(stream);
            stream = null; // deck owns cancellation and spool retirement now
            try {
                deck.setVolume(CloudMusic.getVolume());
                applyPlaybackSpeedTo(deck);
                if (duration == 0) song.applyDecodedDuration((long) deck.getTotalTimeMillis());
                deck.setTrackName(trackDisplayName(song, null));
                return deck;
            } catch (RuntimeException | LinkageError setupFailure) {
                closeQuietly(deck);
                throw setupFailure;
            }
        } catch (IOException | RuntimeException | LinkageError failure) {
            if (memory) throw new IllegalStateException("内存播放不可用，请关闭「仅内存播放」后重试", failure);
            System.out.println("[MuoniumPlayer/Stream] Falling back to complete download: "
                    + failure.getClass().getSimpleName());
            return null;
        } finally {
            if (stream != null) stream.close();
        }
    }

    static AudioPlayer initializePlayer(File musicFile, Music song) {
        // 每次普通切歌都创建独立 deck；提交阶段才替换 CloudMusic.player。
        // 这样解码、声卡初始化和上一首的 close 都不在全局状态锁内发生。
        AudioPlayer next = new AudioPlayer(musicFile);
        next.setVolume(CloudMusic.getVolume());
        applyPlaybackSpeedTo(next);
        next.setTrackName(trackDisplayName(song, musicFile));
        return next;
    }
    static void closeQuietly(AudioPlayer deck) {
        if (deck == null) return;
        if (Thread.holdsLock(PLAYER_STATE_LOCK)) {
            deck.stopForReplacement();
            AudioPlayer.releaseLater(() -> closeQuietly(deck));
            return;
        }
        try {
            deck.close();
        } catch (Throwable ignored) {
            // 一个从未完成初始化的播放牌绝不能阻塞切换。
        }
    }
}
