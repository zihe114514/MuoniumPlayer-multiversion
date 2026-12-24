package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.ncm.kugou.KuGouMusicApi;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.music.library.LocalMusicLibrary;
import com.muoniumplayer.core.ncm.qishui.QishuiMusicService;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import static com.muoniumplayer.core.ncm.music.CloudMusic.downloadMusic;
import static com.muoniumplayer.core.ncm.music.CloudMusic.quietDownload;

/** 实播、预备与房间预取共享原始音频落盘序列。仅实际需要 PCM 的调用方再要求解码。 */
final class PlaybackFiles {
    static final String KUGOU_RECOVERY_QUALITY = "RecoveryStandard";

    private PlaybackFiles() {}

    /**
     * 缓存名里「音质之前」的那一段。
     *
     * <p>酷狗源多带一段 {@link KuGouMusicApi#AUDIO_CACHE_EPOCH}：交付校验上线前落盘的酷狗缓存
     * 可能装着另一首歌（上游对取不到的 hash 会静默交付别人的文件），而缓存名只由「曲目 + 音质」
     * 决定，键不变就会被一直命中，只修取流等于没修。换掉这一段，旧文件自然失配，
     * 随后由容量兜底回收。</p>
     *
     * <p>汽水同理带一段 {@link QishuiMusicService#audioCacheEpoch()}：登录态/账号 VIP/后端可用性
     * 任一翻转就换一代——后端未就绪窗口里落盘的试听文件，不能在就绪后继续被当成完整版命中
     * （键原样不变的话，点歌直接命中缓存，重新解析出的完整流 URL 会被丢弃）。其它音源
     * 没有这个问题，名字保持原样，不牵连它们的缓存。</p>
     *
     * <p>酷狗在世代标记之后再带一段<b>权益世代</b>（{@link com.muoniumplayer.core.ncm.kugou.KuGouMembership#audioCacheEpoch()}）：
     * 概念版下同一个「标准档」可能是 mp3，也可能是免费听的 ogg——两者是不同的文件。
     * 键不加这一段的话，非会员时落盘的 ogg 会在开通会员后继续被命中，重新解析出的 mp3 被丢弃。
     * 「身份 + 能否解锁常规档」一翻，键就换一代，理由与汽水那段相同。</p>
     *
     * <p>Apple 的「试听兜底」也走键位隔离：preview 是 30 秒文件，落进完整版键位后，
     * 用户哪天换了账号重新导入 cookies，点歌却还命中那份半首的缓存。{@code pv_}
     * 标记让两代文件互不相认；标记在行上（{@code applePreviewOnly}），完整版
     * 链路重试时会清掉。</p>
     */
    private static String audioCachePrefix(Music song) {
        return song.getStableKey() + "_"
                + (song.isKuGou() ? KuGouMusicApi.AUDIO_CACHE_EPOCH
                        + "e" + com.muoniumplayer.core.ncm.kugou.KuGouMembership.audioCacheEpoch() + "_" : "")
                + (song.isQishui() ? QishuiMusicService.audioCacheEpoch() + "_" : "")
                + (song.isApple() && song.isApplePreviewOnly() ? "pv_" : "");
    }

    /** 下载缓存的主键（不含扩展名），淘汰分组的组名也因此天然带上世代标记。 */
    private static String audioCacheKey(Music song, String qualityId) {
        return audioCachePrefix(song) + qualityId;
    }

    private static final ReentrantLock[] AUDIO_PREPARATION_LOCKS = new ReentrantLock[64];
    static {
        Arrays.setAll(AUDIO_PREPARATION_LOCKS, index -> new ReentrantLock());
    }

    private static ReentrantLock audioPreparationLock(Music song, String fallback) {
        String key = song == null ? fallback : song.getStableKey();
        int slot = (key.hashCode() & Integer.MAX_VALUE) % AUDIO_PREPARATION_LOCKS.length;
        return acquirePreparation(AUDIO_PREPARATION_LOCKS[slot], slot, 5000);
    }

    static ReentrantLock acquirePreparation(ReentrantLock lock, int slot, long timeoutMillis) {
        try {
            if (lock.tryLock(timeoutMillis, TimeUnit.MILLISECONDS)) return lock;
            String message = "Audio preparation busy after " + timeoutMillis + " ms: slot " + slot;
            System.err.println("[Music] " + message);
            throw new IllegalStateException(message);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Audio preparation cancelled", cancelled);
        }
    }

    /** Snapshot the source identity and entitlement generation across asynchronous work. */
    static CacheIdentity cacheIdentity(Music song) {
        return new CacheIdentity(audioCachePrefix(song), CloudMusic.quality);
    }

    record CacheIdentity(String prefix, Quality quality) {
        boolean current(Music song) {
            return quality == CloudMusic.quality && prefix.equals(audioCachePrefix(song));
        }
    }

    /** 音质在请求开始时确定。探测不下载、不解码，缺失时返回 null。 */
    static File cachedAudioFile(String playUrl, String type, Music song, Quality quality,
                                boolean downloadIfMissing) {
        return cachedAudioFile(playUrl, type, song, quality, downloadIfMissing, false);
    }

    /**
     * 边下边播的落盘回调：把已经完整下载的临时实体收进共用序列算出的那个缓存键位。
     * 只收实体路径与探测到的容器，键由唯一那条序列自己算——预下载与实播必须命中同一份。
     */
    @FunctionalInterface
    interface ProgressivePublisher {
        File publish(java.nio.file.Path raw, String container);
    }

    /** 边下边播：只问磁盘，命中与否都交给唯一那条序列算键。 */
    static File progressiveCacheProbe(Music song, Quality quality) {
        return cachedAudioFile(null, null, song, quality, false);
    }

    /** 边下边播：把完整实体落到共用序列的键位上（不触发下载，只做收尾记账）。 */
    static ProgressivePublisher progressivePublisher(Music song, Quality quality) {
        return (raw, container) -> {
            if (raw == null) return null;
            File file = raw.toFile();
            if (!file.isFile()) return null;
            try {
                File cached = cachedAudioFile(null, container, song, quality, false, false, null, file);
                // 其他下载先占了同一个键时，只接受与本次流完全一致的内容。
                if (cached == null || !cached.isFile()
                        || file.exists() && java.nio.file.Files.mismatch(raw, cached.toPath()) != -1) return null;
                return cached;
            } catch (IOException | RuntimeException cacheFailure) {
                // 落盘失败不影响这次播放：边下边播的 PCM 已经在内存映射里，缓存只是下次加速。
                System.err.println("[MuoniumPlayer/Stream] Cache publication failed: "
                        + cacheFailure.getClass().getSimpleName());
                return null;
            }
        };
    }

    static File cachedAudioFile(String playUrl, String type, Music song, Quality quality,
                                        boolean downloadIfMissing, boolean forceReload) {
        return cachedAudioFile(playUrl, type, song, quality, downloadIfMissing, forceReload, null);
    }

    static File cachedAudioFile(String playUrl, String type, Music song, Quality quality,
                                        boolean downloadIfMissing, boolean forceReload, String isolatedQuality) {
        return cachedAudioFile(playUrl, type, song, quality, downloadIfMissing, forceReload,
                isolatedQuality, null);
    }

    /**
     * @param publishRaw 边下边播已经完整下载好的临时实体。非空时只做「收进缓存键位」的收尾
     *                   （探测容器、记账、清理其余音质、容量兜底），绝不发第二次下载。
     */
    private static File cachedAudioFile(String playUrl, String type, Music song, Quality quality,
                                        boolean downloadIfMissing, boolean forceReload,
                                        String isolatedQuality, File publishRaw) {
        if (MediaStorage.memoryOnly() && song != null && !song.isLocal()) {
            if (downloadIfMissing) throw new IllegalStateException("当前模式不写入歌曲缓存");
            return null;
        }
        // 只读探测不能被后台下载挡住；半成品不会以音频扩展名暴露。
        if (!downloadIfMissing) return cachedAudioFileLocked(playUrl, type, song, quality, false, false, isolatedQuality, publishRaw);
        // 手动点歌可能与自动预取命中同一曲；复用在途缓存，而不是互删同一个 .download。
        var lock = audioPreparationLock(song, playUrl);
        try {
            if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("Audio preparation cancelled");
            try (var guard = song.isLocal() ? null : CacheGuard.song(song.getStableKey())) {
                return cachedAudioFileLocked(playUrl, type, song, quality, downloadIfMissing, forceReload, isolatedQuality, publishRaw);
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot acquire shared song cache", failure);
            }
        } finally {
            lock.unlock();
        }
    }

    private static File cachedAudioFileLocked(String playUrl, String type, Music song, Quality quality,
                                              boolean downloadIfMissing, boolean forceReload, String isolatedQuality,
                                              File publishRaw) {
        File musicCacheDir = MusicAudioCache.directory();
        if (!downloadIfMissing && !musicCacheDir.isDirectory()) return null;
        if (!musicCacheDir.exists() && !musicCacheDir.mkdirs() && !musicCacheDir.isDirectory()) {
            throw new IllegalStateException("Unable to create music cache directory: " + musicCacheDir.getAbsolutePath());
        }

        String cacheKey = audioCacheKey(song, isolatedQuality == null ? quality.getQuality() : isolatedQuality);
        if (song.isLocal() && playUrl != null && playUrl.startsWith(Music.LOCAL_PSEUDO_URL_PREFIX)) {
            return prepareLocal(song, cacheKey);
        }
        if ((downloadIfMissing || publishRaw != null) && !song.isLocal()) MediaCache.remember(musicCacheDir.toPath().getParent(), song);
        String namedKey = AudioCacheFiles.namedKey(musicCacheDir, cacheKey, song.getStableKey(), song.getName());
        if (publishRaw != null) {
            // 边下边播：实体已经完整落在 publishRaw，按真实字节定名后收进同一个键位。
            String actualType = AudioContainerSupport.normalizeReportedContainer(type);
            if (!AudioContainerSupport.isSupportedContainer(actualType)) {
                actualType = AudioContainerSupport.detectContainer(publishRaw);
            }
            if (!AudioContainerSupport.isSupportedContainer(actualType)) return null;
            File music = new File(musicCacheDir, namedKey + "." + actualType);
            if (!music.exists()) {
                AudioCacheFiles.moveCacheFile(publishRaw, music);
                CachedStart.published(music, song);
            }
            if (isolatedQuality == null) removeOtherQualityCaches(musicCacheDir, song, quality.getQuality());
            MusicAudioCache.touch(music);
            MusicAudioCache.enforceLimitAsync();
            return music;
        }
        File cachedMusic = forceReload ? null
                : AudioCacheFiles.findCachedAudioFile(musicCacheDir, cacheKey, type, namedKey);
        if (cachedMusic != null) {
            if (!downloadIfMissing) MediaCache.remember(musicCacheDir.toPath().getParent(), song);
            // 命中也要记一笔：容量淘汰只看 lastModified 的话，一首常听但下载得早的歌
            // 会被当成最冷的缓存删掉。
            MusicAudioCache.touch(cachedMusic);
            return cachedMusic;
        }
        if (!downloadIfMissing) {
            return null;
        }

        // Apple 完整版兑换：伪 URL 不指向网络资源，完整版由本机管线产出到缓存键位上。
        // 失败携带归因抛出 —— 上层 playSong 的 brokenStream 救援把它推进换源替身链，
        // 用户视角是「自动换了源」。
        if (playUrl != null && playUrl.startsWith(
                com.muoniumplayer.core.ncm.apple.ApplePlaybackResolver.PSEUDO_URL_PREFIX)) {
            return prepareApple(musicCacheDir, namedKey, song, quality, cacheKey);
        }

        return download(playUrl, song, quality, forceReload, isolatedQuality, musicCacheDir, cacheKey, namedKey);
    }

    private static File prepareApple(File musicCacheDir, String namedKey, Music song, Quality quality,
                                     String cacheKey) {
        final File nativeFile = com.muoniumplayer.core.ncm.apple.AppleNativeEngine
                .ensureLocalAudioFile(musicCacheDir, namedKey, song, quality);
        if (nativeFile == null) {
            final String detail =
                    com.muoniumplayer.core.ncm.apple.AppleNativeEngine.lastFailureDetail();
            throw new IllegalStateException("本机引擎未产出完整音频: "
                    + (detail.isEmpty() ? cacheKey : detail));
        }
        removeOtherQualityCaches(musicCacheDir, song, quality.getQuality());
        MusicAudioCache.touch(nativeFile);
        MusicAudioCache.enforceLimitAsync();
        return nativeFile;
    }

    private static File prepareLocal(Music song, String cacheKey) {
        final File localFile = LocalMusicLibrary.fileOf(song);
        if (localFile == null) {
            throw new IllegalStateException("本地文件已移动或删除: "
                    + (song == null ? cacheKey : song.getName()));
        }
        File decoded = AudioCacheFiles.getDecodedWavFile(localFile);
        if (AudioCacheFiles.isReusableDecodedWavFast(localFile, decoded)) return localFile;
        // 扩展名可以骗人（.ogg 改名 .mp3 混进来），字节不会。坏容器在这里拦下，
        // 归因说清是「文件本身不是受支持的音频」，与下载链的容器校验同一立场。
        final String container = AudioContainerSupport.detectContainer(localFile);
        if (!AudioContainerSupport.isSupportedContainer(container)) {
            try {
                NativeAudioPreparation.probe(localFile);
            } catch (IOException | LinkageError failure) {
                throw new IllegalStateException("本地音频 native 探测失败: " + localFile.getName(), failure);
            }
            throw new IllegalStateException("本地文件没有可解码的音轨: " + localFile.getName());
        }
        MusicAudioCache.touch(localFile);
        return localFile;
    }

    private static File download(String playUrl, Music song, Quality quality, boolean forceReload,
                                 String isolatedQuality, File musicCacheDir, String cacheKey, String namedKey) {
        // 绝不把下载了一半的文件暴露给解码器或缓存查找。
        try { CacheMigration.requireSpace(musicCacheDir.toPath(), 0); }
        catch (IOException shortage) { throw new IllegalStateException("缓存盘空间不足，请清理缓存或启用仅内存播放", shortage); }
        File temporaryMusic = new File(musicCacheDir, cacheKey + ".download");
        if (temporaryMusic.exists() && !temporaryMusic.delete()) {
            throw new IllegalStateException("Unable to replace incomplete music download: " + temporaryMusic.getName());
        }

        long downloadStart = System.nanoTime();
        downloadMusic(playUrl, temporaryMusic, song);
        PlaybackPerformance.elapsed(PlaybackPerformance.Metric.DOWNLOAD, downloadStart);
        // 汽水 DRM：房间队列里的曲目是从协议元数据重造出来的 Music，playAuth 是 transient
        // 字段，压根不会随队列下发 —— 这个分支对提前下载天然不成立，留着是因为实播要它。
        if (song != null && song.isQishui() && !song.getQishuiPlayAuth().isEmpty()) {
            try {
                QishuiMusicService.decryptDownloadedAudio(temporaryMusic, song.getQishuiPlayAuth());
            } catch (java.io.IOException error) {
                throw new IllegalStateException("Unable to decrypt Qishui audio", error);
            } finally {
                song.clearQishuiPlayAuth();
            }
        }
        if (!temporaryMusic.isFile() || temporaryMusic.length() < 4L) {
            throw new IllegalStateException("music download failed or was interrupted: " + temporaryMusic.getName());
        }

        String actualType = AudioContainerSupport.detectContainer(temporaryMusic);
        if (!AudioContainerSupport.isSupportedContainer(actualType)) {
            try {
                NativeAudioPreparation.probe(temporaryMusic);
            } catch (IOException | LinkageError failure) {
                throw new IllegalStateException("Downloaded audio native probe failed: " + cacheKey, failure);
            }
            throw new IllegalStateException("Downloaded payload has no decodable audio track: " + cacheKey);
        }

        if (forceReload) {
            // The alternate URL must replace the rejected raw source and every derived product.
            // This runs only after the replacement download and native audio probe succeeded.
            AudioCacheFiles.invalidateCacheKey(musicCacheDir, cacheKey, temporaryMusic);
        }
        File music = new File(musicCacheDir, namedKey + "." + actualType);
        if (music.exists()) {
            String existingType = AudioContainerSupport.detectContainer(music);
            if (actualType.equals(existingType)) {
                temporaryMusic.delete();
            } else {
                music.delete();
                AudioCacheFiles.moveCacheFile(temporaryMusic, music);
                CachedStart.published(music, song);
            }
        } else {
            AudioCacheFiles.moveCacheFile(temporaryMusic, music);
            CachedStart.published(music, song);
        }

        if (isolatedQuality == null) removeOtherQualityCaches(musicCacheDir, song, quality.getQuality());
        MusicAudioCache.touch(music);
        // 目录只会因为下载而变大，所以容量兜底只需要挂在这一处；解码边车在实播那一句产生，
        // 淘汰按组进行，所以这里先执行也不会把边车漏在外面。
        MusicAudioCache.enforceLimitAsync();
        return music;
    }

    /** 统一探测并解码为经过校验的 float32 WAV，JSyn 只消费 PCM。 */
    static File resolvePlayableAudioFile(File sourceFile, Music song) {
        // 文件 PCM 缓存只能有一个写入者；锁在准备结束就释放，不包含模型分析。
        var lock = audioPreparationLock(song, sourceFile.getAbsolutePath());
        try {
            if (Thread.currentThread().isInterrupted()) throw new IllegalStateException("Audio preparation cancelled");
            File target = AudioCacheFiles.getDecodedWavFile(sourceFile);
            try (var guard = CacheGuard.song(CacheGuard.key(target.toPath()))) {
                return resolvePlayableAudioFileLocked(sourceFile, song);
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot acquire shared decode cache", failure);
            }
        } finally {
            lock.unlock();
        }
    }

    private static File resolvePlayableAudioFileLocked(File sourceFile, Music song) {
        File decodedFile = AudioCacheFiles.getDecodedWavFile(sourceFile);
        if (AudioCacheFiles.isReusableDecodedWavFast(sourceFile, decodedFile)) return decodedFile;
        long transcodeStartedAt = System.currentTimeMillis();
        String trackName = trackDisplayName(song, null);
        String targetFormat = audioFileExtension(decodedFile.getName());
        final boolean quietTranscode = quietDownload();
        final String[] openedContainer = new String[1];
        try {
            final java.util.function.DoubleConsumer transcodeProgress = progress -> {
                if (!quietTranscode) {
                    DownloadDynamicIsland.updateTranscodeProgress(trackName, progress);
                }
            };
            // Open, probe and decode in one native session without a duplicate upfront probe.
            CacheMigration.requireSpace(MusicAudioCache.directory().toPath(), song == null ? 0L : Math.max(0L, song.getDuration()) * 384L);
            long decodeStart = System.nanoTime();
            NativeAudioPreparation.decodeToWav(sourceFile, decodedFile, transcodeProgress, info -> {
                String container = AudioContainerSupport.containerFromDemuxer(info.container());
                openedContainer[0] = container;
                if (!quietTranscode) {
                    DownloadDynamicIsland.beginTranscode(trackName, container, targetFormat);
                }
            }, PlaybackTransfer.decodeToken());
            PlaybackPerformance.elapsed(PlaybackPerformance.Metric.DECODE, decodeStart);
        } catch (IOException | LinkageError failure) {
            if (!quietTranscode) {
                if (openedContainer[0] != null) {
                    DownloadDynamicIsland.cancelTranscode(trackName);
                }
            }
            // The transaction owns only its .part; source and previous completed PCM survive.
            throw new IllegalStateException("Native audio decode failed: " + sourceFile.getName(), failure);
        }
        MusicAudioCache.enforceLimitAsync();
        if (!quietTranscode) {
            if (openedContainer[0] != null) {
                DownloadDynamicIsland.finishTranscode(trackName, openedContainer[0], targetFormat,
                        System.currentTimeMillis() - transcodeStartedAt);
            }
        }
        return decodedFile;
    }

    /** 取缓存文件的后缀作为转码卡片上的格式标签，例如 ".decoded.wav" 取到 "wav"。 */
    static String audioFileExtension(String fileName) {
        if (fileName == null) {
            return null;
        }
        int extensionIndex = fileName.lastIndexOf('.');
        if (extensionIndex < 0 || extensionIndex == fileName.length() - 1) {
            return null;
        }
        return fileName.substring(extensionIndex + 1).toLowerCase(java.util.Locale.ROOT);
    }

    private static void removeOtherQualityCaches(File musicCacheDir, Music song, String currentQuality) {
        MultiThreadingUtil.runAsync(() -> {
            File[] cacheFiles = musicCacheDir.listFiles();
            if (cacheFiles == null) {
                return;
            }

            // 前缀从同一个构造函数取：换了缓存名规则（例如酷狗的世代标记）也不会漏删别的音质。
            String allQualitiesPrefix = audioCachePrefix(song);
            String currentQualityPrefix = allQualitiesPrefix + currentQuality;
            for (File file : cacheFiles) {
                if (song.isKuGou() && file.getName().startsWith(allQualitiesPrefix + KUGOU_RECOVERY_QUALITY + ".")) {
                    continue; // 独立的应急文件不冒充原音质，由容量上限回收。
                }
                if (file.getName().endsWith(".decoded.wav") && file.getName().startsWith(allQualitiesPrefix)
                        && !file.getName().startsWith(currentQualityPrefix + ".")) {
                    CacheGuard.delete(musicCacheDir.toPath().getParent(), file.toPath());
                }
            }
        });
    }

    static String trackDisplayName(Music song, File file) {
        String name = song == null ? null : song.getName();
        if (name != null && !name.trim().isEmpty()) return name;
        return file == null || file.getName() == null ? "当前歌曲" : file.getName();
    }
}
