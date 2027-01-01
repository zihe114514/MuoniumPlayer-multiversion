package com.muoniumplayer.player;

import com.google.gson.JsonParser;
import com.muoniumplayer.library.LibraryTrackJson;
import com.muoniumplayer.util.Tuple;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;

/** Isolated end-to-end check. The second half never arrives until the audio clock advances. */
public final class StreamingCheck {
    private StreamingCheck() {}

    public static CompletableFuture<Void> start(Path sample) {
        return CompletableFuture.runAsync(() -> {
            try { verify(sample); }
            catch (Exception error) { throw new CompletionException(error); }
        });
    }

    private static void verify(Path sample) throws Exception {
        var home = Path.of("").toRealPath();
        if (!home.getFileName().toString().startsWith("MuoniumDesktop-check-")
                || !home.resolve("test-user").equals(Path.of(System.getenv("LOCALAPPDATA")).toRealPath())
                || !sample.toRealPath().startsWith(home) || !MusicAudioCache.directory().toPath()
                    .toAbsolutePath().normalize().startsWith(home))
            throw new IOException("Streaming diagnostics require an isolated profile");
        byte[] wave = Files.readAllBytes(sample);
        var track = LibraryTrackJson.deserializeTrack(JsonParser.parseString("""
                {"id":24681357912345,"name":"离线缓冲验证","ar":[{"name":"本地测试","id":1}],"al":{"name":"测试","id":2},"dt":45000}
                """));
        var playing = new CountDownLatch(1);
        try (var local = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            local.setSoTimeout(10000);
            var send = new FutureTask<Void>(() -> {
                try (var client = local.accept()) {
                    client.setSoTimeout(5000);
                    var headers = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
                    for (String line; (line = headers.readLine()) != null && !line.isEmpty();) { }
                    var out = client.getOutputStream();
                    out.write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: audio/wav\r\nContent-Length: "
                            + wave.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    int split = wave.length / 2;
                    out.write(wave, 0, split);
                    out.flush();
                    if (!playing.await(9, TimeUnit.SECONDS)) throw new IOException("Playback waited for the entire file");
                    out.write(wave, split, wave.length - split);
                }
                return null;
            });
            var producer = new Thread(send, "Desktop-Verify-Audio");
            producer.setDaemon(true);
            producer.start();
            long started = System.nanoTime();
            var url = "http://127.0.0.1:" + local.getLocalPort() + "/silence.wav";
            AudioPlayer deck = null;
            try {
                deck = PlaybackDeckFactory.tryProgressivePlayer(Tuple.of(url, "wav"), track, false, 0);
                if (deck == null) throw new IOException("No streaming decoder");
                deck.setVolume(0f);
                deck.play();
                long end = System.nanoTime() + 5_000_000_000L;
                while (deck.getCurrentTimeMillis() < 100 && System.nanoTime() < end) Thread.sleep(10);
                if (deck.getCurrentTimeMillis() < 100 || !deck.streamPending() || deck.bufferedPrefixMillis() <= 0
                        || PlaybackFiles.progressiveCacheProbe(track, CloudMusic.quality) != null)
                    throw new IOException("Early playback or incomplete cache protection failed");
                var output = com.muoniumplayer.audio.openal.OpenALAudioDevice.diagnostics();
                if (output == null || output.contextRate() <= 0) throw new IOException("First streamed track did not open OpenAL");
                long elapsed = (System.nanoTime() - started) / 1_000_000;
                playing.countDown();
                send.get(12, TimeUnit.SECONDS);
                File complete;
                end = System.nanoTime() + 6_000_000_000L;
                while ((complete = PlaybackFiles.progressiveCacheProbe(track, CloudMusic.quality)) == null
                        && System.nanoTime() < end) Thread.sleep(40);
                if (deck.progressiveFailure() != null) throw deck.progressiveFailure();
                if (complete == null || Files.mismatch(sample, complete.toPath()) != -1)
                    throw new IOException("Completed audio cache does not match the source");
                System.out.println("PASS streaming before EOF, first 100 ms played in " + elapsed + " ms, exact cache, OpenAL " + output.contextRate() + " Hz");
            } finally {
                playing.countDown();
                if (deck != null) deck.close();
                if (!send.isDone()) send.cancel(true);
            }
        }
    }
}
