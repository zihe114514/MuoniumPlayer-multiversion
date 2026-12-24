package com.muoniumplayer.core.ncm.music;

import com.muoniumplayer.core.audio.ffmpeg.CancellationToken;
import com.muoniumplayer.core.ncm.apple.AppleNativeEngine;
import com.muoniumplayer.core.ncm.apple.ApplePlaybackResolver;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.ncm.qishui.QishuiAudioDecryptor;
import com.muoniumplayer.core.ncm.youtube.YouTubeMusicService;
import com.muoniumplayer.core.utils.network.HttpUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.Semaphore;

/** Transport selected after the provider resolves the current account's playable track. */
record OnlineAudio(String url, Map<String, String> headers, String type, Music song, String authorization) {
    private static final Semaphore ASSEMBLY = new Semaphore(1, true);
    private static final java.util.Set<String> SEQUENTIAL = java.util.Set.of("mp3", "flac", "ogg", "wav", "aac");
    private static final int MAX_BYTES = (int) Math.min(64L << 20, Runtime.getRuntime().maxMemory() / 20);

    static OnlineAudio resolve(String url, String type, Music song) {
        String authorization = song.isQishui() ? song.getQishuiPlayAuth() : "";
        return new OnlineAudio(url, AudioStreamHeaders.forUrl(url), type, song, authorization);
    }

    @Override public String toString() { return "OnlineAudio[" + type + "]"; }

    boolean apple() {
        return apple(song, url);
    }

    static boolean apple(Music song, String url) {
        return song != null && song.isApple() && url.startsWith(ApplePlaybackResolver.PSEUDO_URL_PREFIX);
    }

    boolean buffered() {
        if (song == null) return false;
        return apple() || !authorization.isEmpty() || song.isYouTube() || song.isBilibili()
                || song.isBodian() || song.isQishui()
                || type == null || !SEQUENTIAL.contains(type);
    }

    InputStream open() throws IOException {
        if (song != null && song.isYouTube()) return YouTubeMusicService.openStream(song.getSourceId(), url);
        InputStream input = HttpUtils.get(url, null, headers, 5_000, 12_000);
        if (input == null) throw new IOException("音源未返回音频");
        return PlaybackTransfer.watch(input);
    }

    /** Container indexes may be at EOF. Keep one complete encoded entity only during decoding. */
    byte[] complete(CancellationToken cancel) throws IOException, InterruptedException {
        boolean acquired = false;
        try {
            ASSEMBLY.acquire();
            acquired = true;
            cancel.throwIfCancelled();
            if (apple()) {
                try {
                    byte[] data = AppleNativeEngine.authorizedAudio(song, MAX_BYTES);
                    if (data == null || data.length > MAX_BYTES) throw new IOException("Apple 音频不可用或过大");
                    return data;
                } catch (InterruptedException interrupted) {
                    throw interrupted;
                } catch (Exception failure) {
                    throw new IOException("Apple 音频准备失败", failure);
                }
            }
            try (InputStream input = open()) {
                // Both provider streams expose declared total bytes via available(), or <1 if unknown.
                byte[] data = readEntity(input, input.available(), cancel);
                return authorization.isEmpty() ? data : QishuiAudioDecryptor.decodeAuthorizedAudio(data, authorization);
            }
        } finally {
            if (acquired) ASSEMBLY.release();
            if (!authorization.isEmpty() && authorization.equals(song.getQishuiPlayAuth())) song.clearQishuiPlayAuth();
        }
    }

    static byte[] readEntity(InputStream input, int length, CancellationToken cancel) throws IOException {
        cancel.throwIfCancelled();
        if (length > MAX_BYTES) throw new IOException("音频超出内存缓冲上限");
        // Avoid a second full-size copy when the server supplies Content-Length.
        byte[] data = new byte[length > 0 ? length : Math.min(MAX_BYTES, 64 * 1024)];
        int used = 0;
        while (true) {
            cancel.throwIfCancelled();
            if (used == data.length) {
                int next = input.read();
                if (next < 0) break;
                if (length > 0 || used == MAX_BYTES) throw new IOException("音频超出长度限制");
                data = java.util.Arrays.copyOf(data, Math.min(MAX_BYTES, used * 2));
                data[used++] = (byte) next;
            }
            int count = input.read(data, used, Math.min(64 * 1024, data.length - used));
            if (count < 0) break;
            used += count;
        }
        cancel.throwIfCancelled();
        if (used == 0 || length > 0 && used != length) throw new IOException("音频长度异常");
        return used == data.length ? data : java.util.Arrays.copyOf(data, used);
    }
}
