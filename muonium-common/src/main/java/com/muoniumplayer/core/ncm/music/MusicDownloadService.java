package com.muoniumplayer.core.ncm.music;

import lombok.SneakyThrows;
import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.ncm.music.dto.Music;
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
        Thread worker = Thread.currentThread();
        downloadMusic(playUrl, music, proxy, song, () -> !worker.isInterrupted());
    }

    @SneakyThrows
    static void downloadMusic(String playUrl, File music, Proxy proxy, Music song,
                              java.util.function.BooleanSupplier current) {
        // 一些 CDN 拒绝匿名请求（Bilibili 在没有浏览器
        //User-Agent 加 bilibili Referer 时应答 403），因此主机特定头随传输一起发送。
        Map<String, String> streamHeaders = AudioStreamHeaders.forUrl(playUrl);
        // 房间的提前下载：不碰 musicInfo.downloading（那是当前曲目的下载进度面板的数据源），
        // 也不弹下载卡片。见 CloudMusic#quietDownload 为什么必须按线程记。
        final boolean quiet = CloudMusic.quietDownload();
        final long token = quiet ? 0 : DownloadDynamicIsland.beginMusicDownload(current);
        synchronized (DownloadDynamicIsland.class) {
            if (DownloadDynamicIsland.isMusicDownloadCurrent(token)) {
                MuoniumPlayerExtension.getInstance().musicInfo.downloading = true;
                MuoniumPlayerExtension.getInstance().musicInfo.downloadProgress = 0;
                MuoniumPlayerExtension.getInstance().musicInfo.downloadSpeed = "0 b/s";
            }
        }

        boolean completed = false;
        try {
            InputStream transfer = song != null && song.isYouTube()
                    ? YouTubeMusicService.openStream(song.getSourceId(), playUrl)
                    : HttpUtils.get(playUrl, null, streamHeaders,
                            STREAM_CONNECT_TIMEOUT_MILLIS, STREAM_READ_TIMEOUT_MILLIS, proxy);
            InputStream stream = new WrappedInputStream(transfer,
                    new WrappedInputStream.ProgressListener() {
                        com.muoniumplayer.core.utils.timing.Timer timer = new com.muoniumplayer.core.utils.timing.Timer();

                        @Override
                        public void onProgress(double progress) {
                            synchronized (DownloadDynamicIsland.class) {
                                if (!DownloadDynamicIsland.isMusicDownloadCurrent(token)) return;
                                MuoniumPlayerExtension.getInstance().musicInfo.downloadProgress = progress;
                                DownloadDynamicIsland.updateMusicDownload(token, progress);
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
                                String speed = getSize(diff) + "/s";
                                synchronized (DownloadDynamicIsland.class) {
                                    if (DownloadDynamicIsland.isMusicDownloadCurrent(token)) {
                                        MuoniumPlayerExtension.getInstance().musicInfo.downloadSpeed = speed;
                                        DownloadDynamicIsland.updateSpeed(speed);
                                    }
                                }
                                lastBytesRead = bytesRead;
                            }
                        }
                    });

            /*
             * 必须 try/finally 关流。原来是「writeTo 之后再 close」：一旦传输中途抛异常（CDN 断流、
             * 读超时），output 就一直开着，而 catch 分支紧接着要 music.delete() —— Windows 上删除
             * 一个仍被本进程打开的文件必然失败，于是磁盘上留下一个长度不对的半成品，下一次播放
             * 直接拿它去解码。stream 一并关掉，否则连接也回不到池里。
             */
            OutputStream output = Files.newOutputStream(music.toPath(), StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            try {
                writeTo(stream, output);
            } finally {
                closeQuietly(output);
                closeQuietly(stream);
            }
            synchronized (DownloadDynamicIsland.class) {
                if (DownloadDynamicIsland.isMusicDownloadCurrent(token)) {
                    MuoniumPlayerExtension.getInstance().musicInfo.downloadProgress = 1.0;
                    DownloadDynamicIsland.completeMusicDownload(token);
                }
            }
            completed = true;
        } catch (Throwable throwable) {
            throwable.printStackTrace();
            music.delete();
        } finally {
            synchronized (DownloadDynamicIsland.class) {
                if (DownloadDynamicIsland.isMusicDownloadCurrent(token)) {
                    MuoniumPlayerExtension.getInstance().musicInfo.downloading = false;
                }
                if (!completed) DownloadDynamicIsland.finishMusicDownload(token);
            }
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Throwable ignored) {
            // 关流失败无法补救，也不该盖掉传输阶段真正的异常。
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
        byte[] buffer = new byte[TRANSFER_BUFFER_BYTES];
        int length;
        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                throw new java.io.InterruptedIOException("Music download cancelled");
            }
            length = source.read(buffer);
            if (length == -1) break;
            if (Thread.currentThread().isInterrupted()) {
                throw new java.io.InterruptedIOException("Music download cancelled");
            }
            destination.write(buffer, 0, length);
        }
        destination.flush();
    }
}
