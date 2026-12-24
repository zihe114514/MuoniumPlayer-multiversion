package com.muoniumplayer.core.ncm.music;

import lombok.SneakyThrows;
import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.youtube.YouTubeMusicService;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.utils.network.HttpUtils;
import com.muoniumplayer.core.utils.other.WrappedInputStream;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Proxy;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Map;

/**
 * 下载实现及其既有的进度发布契约。
 *
 * <p>播放器内下载状态和灵动岛通知都
 * 在传输生命周期中的原有点发布。</p>
 */
final class MusicDownloadService {

    /** 音频载荷很大；停滞的 CDN 读取在 8 秒后不得视为失败。 */
    private static final int STREAM_CONNECT_TIMEOUT_MILLIS = 15_000;
    private static final int STREAM_READ_TIMEOUT_MILLIS = 45_000;

    // A slow, cancelled response must not complete or dismiss the next download's progress.
    private static final Object PROGRESS = new Object();
    private static long generation;

    static void resetProgress() {
        synchronized (PROGRESS) {
            generation++;
            MuoniumPlayerExtension.getInstance().musicInfo.downloading = false;
            DownloadDynamicIsland.cancelDownload();
        }
    }

    private MusicDownloadService() {
    }

    @SneakyThrows
    static void downloadMusic(String playUrl, File music, Proxy proxy) {
        downloadMusic(playUrl, music, proxy, null);
    }

    /**
     * 把一首歌落到目标文件。
     *
     * <p>{@code song} 只用来判断「这条流要不要分片取」：YouTube 的 googlevideo 对单条链接
     * 只放行 1 MiB 的字节窗口，裸 GET 更是直接 403，所以 YouTube 曲目走
     * {@link YouTubeMusicService#openStream} 一段段拼，其余来源保持单次 GET。</p>
     */
    @SneakyThrows
    static void downloadMusic(String playUrl, File music, Proxy proxy, Music song) {
        // 一些 CDN 拒绝匿名请求（Bilibili 在没有浏览器
        //User-Agent 加 bilibili Referer 时应答 403），因此主机特定头随传输一起发送。
        Map<String, String> streamHeaders = AudioStreamHeaders.forUrl(playUrl);
        // 房间的提前下载：不碰 musicInfo.downloading（那是当前曲目的下载进度面板的数据源），
        // 也不弹下载卡片。见 CloudMusic#quietDownload 为什么必须按线程记。
        final boolean quiet = CloudMusic.quietDownload();
        final long ticket;
        if (!quiet) {
            synchronized (PROGRESS) {
                if (PlaybackTransfer.cancelled()) throw new java.io.InterruptedIOException("Music download cancelled");
                ticket = ++generation;
                MuoniumPlayerExtension.getInstance().musicInfo.downloading = true;
                MuoniumPlayerExtension.getInstance().musicInfo.downloadProgress = 0;
                MuoniumPlayerExtension.getInstance().musicInfo.downloadSpeed = "0 b/s";
                DownloadDynamicIsland.beginDownload();
            }
        } else ticket = 0;

        long started = System.nanoTime();
        try {
            InputStream transfer = song != null && song.isYouTube()
                    ? YouTubeMusicService.openStream(song.getSourceId(), playUrl)
                    : HttpUtils.get(playUrl, null, streamHeaders,
                            STREAM_CONNECT_TIMEOUT_MILLIS, STREAM_READ_TIMEOUT_MILLIS, proxy);
            InputStream stream = new WrappedInputStream(PlaybackTransfer.watch(transfer),
                    new WrappedInputStream.ProgressListener() {
                        com.muoniumplayer.core.utils.timing.Timer timer = new com.muoniumplayer.core.utils.timing.Timer();

                        @Override
                        public void onProgress(double progress) {
                            if (!quiet) synchronized (PROGRESS) {
                                if (ticket != generation || PlaybackTransfer.cancelled()) return;
                                MuoniumPlayerExtension.getInstance().musicInfo.downloadProgress = progress;
                                DownloadDynamicIsland.updateProgress(progress);
                                if (progress >= 1) {
                                    MuoniumPlayerExtension.getInstance().musicInfo.downloading = false;
                                }
                            }
                        }

                        final long kilo = 1024;
                        final long mega = kilo * kilo;
                        final long giga = mega * kilo;
                        final long tera = giga * kilo;

                        String getSize(long size) {
                            String text;
                            double kb = (double) size / kilo;
                            double mb = kb / kilo;
                            double gb = mb / kilo;
                            double tb = gb / kilo;
                            if (size < kilo) {
                                text = size + " Bytes";
                            } else if (size < mega) {
                                text = String.format("%.2f", kb) + " KB";
                            } else if (size < giga) {
                                text = String.format("%.2f", mb) + " MB";
                            } else if (size < tera) {
                                text = String.format("%.2f", gb) + " GB";
                            } else {
                                text = String.format("%.2f", tb) + " TB";
                            }
                            return text;
                        }

                        int lastBytesRead = 0;

                        @Override
                        public void bytesRead(int bytesRead) {
                            int checkDelay = 500;
                            if (timer.isDelayed(checkDelay)) {
                                timer.reset();
                                int diff = (bytesRead - lastBytesRead) * (1000 / checkDelay);
                                if (!quiet) synchronized (PROGRESS) {
                                    if (ticket != generation || PlaybackTransfer.cancelled()) return;
                                    String speed = getSize(diff) + "/s";
                                    MuoniumPlayerExtension.getInstance().musicInfo.downloadSpeed = speed;
                                    DownloadDynamicIsland.updateSpeed(speed);
                                }
                                lastBytesRead = bytesRead;
                            }
                        }
                    });

            try (stream; OutputStream output = Files.newOutputStream(music.toPath(), StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                writeTo(stream, output, started, System::nanoTime);
            }
            if (PlaybackTransfer.cancelled()) throw new java.io.InterruptedIOException("Music download cancelled");
            if (!quiet) synchronized (PROGRESS) {
                if (ticket != generation) return;
                MuoniumPlayerExtension.getInstance().musicInfo.downloadProgress = 1.0;
                MuoniumPlayerExtension.getInstance().musicInfo.downloading = false;
                DownloadDynamicIsland.finishDownload();
            }
        } catch (Throwable throwable) {
            if (!PlaybackTransfer.cancelled()) throwable.printStackTrace();
            if (!quiet) synchronized (PROGRESS) {
                if (ticket == generation) resetProgress();
            }
            music.delete();
        }
    }

    /**
     * 音频体积在几 MB 到几十 MB，1 KB 的搬运缓冲区意味着一次下载要来回几万次；同时
     * {@link WrappedInputStream} 的进度回调是按块触发的，块太小回调本身就成了开销。
     * 64 KB 与磁盘写入的簇大小同量级，再往上收益就平了。
     */
    private static final int TRANSFER_BUFFER_BYTES = 64 * 1024;

    @SneakyThrows
    static void writeTo(InputStream source, OutputStream destination) {
        writeTo(source, destination, System.nanoTime(), System::nanoTime);
    }

    @SneakyThrows
    static void writeTo(InputStream source, OutputStream destination, long start,
                        java.util.function.LongSupplier clock) {
        long window = clock.getAsLong();
        long bytes = 0;
        byte[] buffer = new byte[TRANSFER_BUFFER_BYTES];
        int length;
        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                throw new java.io.InterruptedIOException("Music download cancelled");
            }
            length = source.read(buffer);
            long now = clock.getAsLong();
            if (now - start >= 180_000_000_000L) throw new java.net.SocketTimeoutException("音频下载超时");
            if (length == -1) break;
            bytes += length;
            if (now - window >= 45_000_000_000L) {
                if (bytes < 16 * 1024) throw new java.net.SocketTimeoutException("音频下载持续无有效进展");
                window = now;
                bytes = 0;
            }
            if (Thread.currentThread().isInterrupted()) {
                throw new java.io.InterruptedIOException("Music download cancelled");
            }
            destination.write(buffer, 0, length);
        }
        destination.flush();
    }
}
