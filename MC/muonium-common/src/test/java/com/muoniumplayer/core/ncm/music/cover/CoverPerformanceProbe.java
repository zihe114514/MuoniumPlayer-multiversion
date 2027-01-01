package com.muoniumplayer.core.ncm.music.cover;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Album;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.sun.net.httpserver.HttpServer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Standalone only. Run in an empty instance directory with the target Fabric test classpath. */
public final class CoverPerformanceProbe {
    private static volatile Object sink;

    public static void main(String[] args) throws Exception {
        System.setProperty("muonium.accounts.instanceOnly", "true");
        System.out.println("Java " + System.getProperty("java.version"));
        if (args.length > 0 && (args[0].equals("burst") || args[0].equals("album"))) {
            burst(Integer.parseInt(args[1]), args[0].equals("album"));
            return;
        }
        for (int mode = 0; mode < 4; mode++) {
            BufferedImage image = fixture(320, 320, mode);
            measure("blur-" + mode, () -> sink = MusicCoverService.blurCover(image));
            BufferedImage out = (BufferedImage) sink;
            System.out.println("pixels=" + Arrays.hashCode(out.getRGB(0, 0, 320, 320, null, 0, 320)));
            measure("palette-" + mode, () -> sink = CoverPalette.extract(image, 6));
            System.out.println("palette=" + Arrays.toString((int[]) sink));
        }
    }

    static BufferedImage fixture(int width, int height, int mode) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Random random = new Random(42);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, switch (mode) {
                    case 0 -> 0xff000000 | random.nextInt(1 << 24);
                    case 1 -> 0xff000080 | (x * 255 / width << 16) | (y * 255 / height << 8);
                    case 2 -> x < width / 2 ? 0xff102040 : 0xfffcefc0;
                    default -> random.nextInt();
                });
            }
        }
        return image;
    }

    private static void measure(String name, Runnable work) {
        long[] times = new long[21];
        long[] bytes = new long[times.length];
        var bean = ManagementFactory.getThreadMXBean();
        var memory = bean instanceof com.sun.management.ThreadMXBean m && m.isThreadAllocatedMemoryEnabled() ? m : null;
        for (int i = -6; i < times.length; i++) {
            long allocated = memory == null ? 0 : memory.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            work.run();
            long elapsed = System.nanoTime() - start;
            if (i < 0) continue;
            times[i] = elapsed;
            bytes[i] = memory == null ? -1 : memory.getCurrentThreadAllocatedBytes() - allocated;
        }
        Arrays.sort(times);
        Arrays.sort(bytes);
        System.out.printf(Locale.ROOT, "%s median=%.3fms p95=%.3fms medianBytes=%d%n",
                name, times[10] / 1e6, times[19] / 1e6, bytes[10]);
    }

    // Hold the first response until every copy has requested its artwork. No GL calls here.
    private static void burst(int expectedUploads, boolean album) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(fixture(320, 320, 1), "png", bytes);
        byte[] encoded = bytes.toByteArray();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger downloads = new AtomicInteger();
        CountDownLatch issued = new CountDownLatch(1);
        server.createContext("/art", exchange -> {
            try (exchange) {
                downloads.incrementAndGet();
                try {
                    if (!issued.await(10, TimeUnit.SECONDS)) throw new AssertionError("request timeout");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                exchange.sendResponseHeaders(200, encoded.length);
                exchange.getResponseBody().write(encoded);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/art";
            Music[] songs = new Music[12];
            for (int i = 0; i < songs.length; i++) {
                songs[i] = new Music("A", "A", "", album ? 77L + i : 77L, List.of(), List.of(),
                        new Album(1, "A", url, List.of()), 1000L, 0L, 0L, List.of());
            }
            CloudMusic.currentlyPlaying = null;
            long start = System.nanoTime();
            for (Music song : songs) MusicCoverService.loadMusicCover(song, false);
            issued.countDown();
            while (Textures.pendingUploads() < expectedUploads && System.nanoTime() - start < 20_000_000_000L) {
                Thread.sleep(2);
            }
            long elapsed = System.nanoTime() - start;
            Thread.sleep(250);
            int[] palette = CoverPalette.extract(fixture(320, 320, 1), 6);
            int[] representatives = CoverRepresentativeColors.extract(fixture(320, 320, 1), 4);
            long ready = Arrays.stream(songs).filter(song -> Arrays.equals(song.getCoverPalette(), palette)
                    && Arrays.equals(song.getRepresentativeColors(), representatives)).count();
            System.out.printf(Locale.ROOT, "http=%d uploads=%d ready=%d time=%.1fms%n",
                    downloads.get(), Textures.pendingUploads(), ready, elapsed / 1e6);
            if (ready != songs.length || Textures.pendingUploads() != expectedUploads) throw new AssertionError();
        } finally {
            server.stop(0);
        }
    }
}
