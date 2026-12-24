package com.muoniumplayer.core.ncm.music.cover;

import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.texture.DynamicTexture;
import com.muoniumplayer.core.utils.Location;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CoverPipelineTest {
    @Test void repeatedIdentityReadsObservePlatformChangesAndQueueCopies() {
        Music song = copy();
        String original = song.getStableKey();
        Location originalCover = song.getCoverLocation();
        assertSame(original, song.getStableKey());
        assertSame(originalCover, song.getCoverLocation());
        song.setSource(com.muoniumplayer.core.ncm.music.MusicPlatform.QQ);
        assertNotEquals(original, song.getStableKey());
        assertNotEquals(originalCover, song.getCoverLocation());
        assertEquals(originalCover, copy().getCoverLocation());
        assertNotEquals(song.getCoverLocation(), song.getSmallCoverLocation());
        assertNotEquals(song.getDynamicCoverLocation(), song.getBlurredCoverLocation());
    }

    @Test void rapidSelectionsDropOldArtworkButAllowAnActualConsumerToAdoptThePair() {
        var requests = new CoverRequests();
        var selected = new java.util.concurrent.atomic.AtomicInteger();
        for (int i = 0; i < 100; i++) {
            int index = i;
            var song = copy();
            var main = requests.begin(song.getCoverLocation(), song, false, "", () -> selected.get() == index);
            var blur = main.replaceIfCurrent(song.getBlurredCoverLocation());
            selected.incrementAndGet();
            main.publish(target -> fail("stale colors"));
            main.upload(() -> fail("stale upload"));
            blur.upload(() -> fail("stale blur"));
        }
        var song = copy();
        var main = requests.begin(song.getCoverLocation(), song, false, "", () -> selected.get() == 100);
        var blur = main.replaceIfCurrent(song.getBlurredCoverLocation());
        assertNull(requests.begin(song.getCoverLocation(), song, false));
        selected.incrementAndGet();
        AtomicInteger count = new AtomicInteger();
        main.upload(count::incrementAndGet);
        blur.upload(count::incrementAndGet);
        assertEquals(2, count.get());
    }

    @Test void packedUploadAndPaletteShareOneUnchangedPixelSnapshot() {
        for (int type : new int[]{BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_INT_ARGB_PRE,
                BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_BYTE_GRAY}) {
            var image = new BufferedImage(37, 41, type);
            for (int y = 0; y < 41; y++) for (int x = 0; x < 37; x++)
                image.setRGB(x, y, ((x * 7) << 24) | (x << 16) | (y << 8) | (x + y));
            int[] expected = image.getRGB(0, 0, 37, 41, null, 0, 37);
            var shared = new CoverCache.Cover(null, image);
            var packed = shared.pixels();
            shared.colors();
            assertSame(packed, shared.pixels());
            assertArrayEquals(expected, packed.argb());
            assertEquals(37, packed.width());
            assertEquals(41, packed.height());
            var first = copy();
            var second = copy();
            shared.colors().applyTo(first);
            CoverColors.extract(image).applyTo(second);
            assertArrayEquals(first.getCoverPalette(), second.getCoverPalette());
            assertArrayEquals(first.getRepresentativeColors(), second.getRepresentativeColors());
        }
    }

    private static Music copy() {
        return new Music("A", "A", "", 42L, List.of(), List.of(), null, 1000L, 0L, 0L, List.of());
    }

    @Test
    void automaticBudgetOnlyRemovesNetworkArtwork(@TempDir Path temp) throws IOException {
        Path network = Files.write(temp.resolve(CoverCache.key("fixture") + ".img"), new byte[16]);
        Path local = Files.write(temp.resolve("cover.png"), new byte[30]);
        Path notes = Files.write(temp.resolve("notes.txt"), new byte[88]);
        CoverCache.trim(temp, 1);
        assertFalse(Files.exists(network));
        assertTrue(Files.exists(local));
        assertTrue(Files.exists(notes));
    }

    @Test
    void preloadedAndLateCopiesCannotTakeOverTheActiveColors() {
        Music previous = CloudMusic.currentlyPlaying;
        Music audible = copy();
        Music otherSlot = copy();
        assertEquals(audible, otherSlot);
        try {
            CloudMusic.currentlyPlaying = audible;
            CoverColors.extract(CoverPerformanceProbe.fixture(80, 60, 1)).applyTo(audible);
            int[] theme = CoverThemePalette.snapshot();
            int[] gradient = CoverGradientColors.snapshot();
            assertTrue(theme.length > 0 && gradient.length > 0);
            int themeVersion = CoverThemePalette.version();
            int gradientVersion = CoverGradientColors.version();

            CoverColors.extract(CoverPerformanceProbe.fixture(64, 80, 2)).applyTo(otherSlot);
            CoverColors.publishCoverColors(otherSlot);
            assertEquals(themeVersion, CoverThemePalette.version());
            assertEquals(gradientVersion, CoverGradientColors.version());
            assertArrayEquals(theme, CoverThemePalette.snapshot());
            assertArrayEquals(gradient, CoverGradientColors.snapshot());

            CloudMusic.currentlyPlaying = otherSlot;
            CoverColors.publishCoverColors(otherSlot);
            assertArrayEquals(otherSlot.getCoverPalette(), CoverThemePalette.snapshot());
            assertArrayEquals(otherSlot.getRepresentativeColors(), CoverGradientColors.snapshot());
            int[] nextTheme = CoverThemePalette.snapshot();
            CloudMusic.currentlyPlaying = null;
            CoverColors.publishCoverColors(null);
            assertArrayEquals(nextTheme, CoverThemePalette.snapshot());
            assertEquals(0, CoverGradientColors.snapshot().length);
        } finally {
            CloudMusic.currentlyPlaying = previous;
            CoverColors.publishCoverColors(previous);
        }
    }

    @Test
    void originalKernelEdgesCropAndAlphaArePreserved() {
        for (int[] shape : new int[][]{{40, 64}, {41, 41}, {42, 97}, {151, 123}, {320, 320}}) {
            for (int mode = 0; mode < 4; mode++) {
                BufferedImage source = CoverPerformanceProbe.fixture(shape[0], shape[1], mode);
                checkImage(source);
            }
        }
        for (int type : new int[]{BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_INT_ARGB_PRE,
                BufferedImage.TYPE_BYTE_GRAY, BufferedImage.TYPE_BYTE_INDEXED}) {
            BufferedImage canvas = new BufferedImage(115, 92, type);
            Graphics2D g = canvas.createGraphics();
            try {
                g.drawImage(CoverPerformanceProbe.fixture(115, 92, 3), 0, 0, null);
            } finally {
                g.dispose();
            }
            checkImage(canvas.getSubimage(12, 9, 97, 71));
        }
    }

    private static void checkImage(BufferedImage source) {
        int w = source.getWidth(), h = source.getHeight();
        int[] original = source.getRGB(0, 0, w, h, null, 0, w);
        BufferedImage argb = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = argb.createGraphics();
        try {
            g.drawImage(source, 0, 0, null);
        } finally {
            g.dispose();
        }
        BufferedImage baseline = MusicCoverService.gaussianBlur(argb, 31);
        BufferedImage result = MusicCoverService.blurCover(source);
        assertArrayEquals(baseline.getRGB(0, 0, w, h, null, 0, w), result.getRGB(0, 0, w, h, null, 0, w));
        assertArrayEquals(original, source.getRGB(0, 0, w, h, null, 0, w));
        assertArrayEquals(CoverPalette.extract(source, 6), CoverPalette.extractPixels(original, 6));
        assertArrayEquals(CoverRepresentativeColors.extract(source, 4),
                CoverRepresentativeColors.extract(original, w, h, 4));
    }

    @Test
    void encodedArtworkDoesNotRequireAnExtraStreamCopy() throws Exception {
        for (String format : List.of("png", "jpeg")) {
            var image = new BufferedImage(95, 71, BufferedImage.TYPE_INT_RGB);
            image.setRGB(25, 30, 0xff8afe07);
            var buffer = new ByteArrayOutputStream();
            assertTrue(ImageIO.write(image, format, buffer));
            byte[] bytes = buffer.toByteArray();
            var direct = DynamicTexture.decodeImageBytes(bytes);
            var streamed = DynamicTexture.readImage(new ByteArrayInputStream(bytes));
            assertArrayEquals(streamed.getRGB(0, 0, 95, 71, null, 0, 95), direct.getRGB(0, 0, 95, 71, null, 0, 95));
        }
    }

    @Test
    void coalescesThroughUploadAndPublishesToEachObjectOnce() throws Exception {
        var requests = new CoverRequests();
        Music owner = copy();
        Location key = owner.getCoverLocation();
        var ticket = requests.begin(key, owner, false);
        int count = 128;
        var workers = Executors.newFixedThreadPool(6);
        var start = new CountDownLatch(1);
        var published = new AtomicInteger();
        var completions = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        try {
            for (int i = 0; i < count; i++) {
                if (i == count / 2) completions.add(workers.submit(() -> {
                    start.await();
                    ticket.publish(m -> published.incrementAndGet());
                    return null;
                }));
                completions.add(workers.submit(() -> {
                    start.await();
                    Music music = copy();
                    assertNull(requests.begin(key, music, false));
                    assertNull(requests.begin(key, music, false));
                    return null;
                }));
            }
            start.countDown();
            for (var future : completions) future.get(10, TimeUnit.SECONDS);
            assertNull(requests.begin(key, owner, false));
            assertNull(requests.begin(key, copy(), false));
            assertEquals(count + 2, published.get());
            ticket.upload(() -> assertTrue(ticket.current()));
            assertFalse(ticket.current());
            assertNotNull(requests.begin(key, copy(), false));
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void freshMetadataReplacesMissingArtworkAndSharedResultsAreComputedOnce() throws Exception {
        var requests = new CoverRequests();
        var key = copy().getCoverLocation();
        var unresolved = requests.begin(key, copy(), false, "");
        var resolved = requests.begin(key, copy(), false, "art-1");
        assertFalse(unresolved.current());
        assertTrue(resolved.current());
        assertNull(requests.begin(key, copy(), false, "art-1"));
        assertNotNull(requests.begin(key, copy(), false, "art-2"));
        assertFalse(resolved.current());
        var image = CoverPerformanceProbe.fixture(127, 69, 1);
        var shared = new CoverCache.Cover(null, image);
        assertSame(shared.colors(), shared.colors());
        Music firstCopy = copy();
        Music secondCopy = copy();
        shared.colors().applyTo(firstCopy);
        shared.colors().applyTo(secondCopy);
        assertArrayEquals(CoverPalette.extract(image, 6), firstCopy.getCoverPalette());
        assertArrayEquals(CoverRepresentativeColors.extract(image, 4), firstCopy.getRepresentativeColors());
        assertNotSame(firstCopy.getCoverPalette(), secondCopy.getCoverPalette());
        assertNotSame(firstCopy.getRepresentativeColors(), secondCopy.getRepresentativeColors());
        var first = shared.background();
        assertSame(first, shared.background());
        assertNotNull(first.get(10, TimeUnit.SECONDS));
    }

    @Test
    void supersededAndFailedWorkCannotRetireNewRequests() {
        var requests = new CoverRequests();
        var main = Location.of("test/cover");
        var small = Location.of("test/thumb");
        var blur = Location.of("test/blur");
        var old = requests.begin(main, copy(), false);
        var oldBlur = old.replaceIfCurrent(blur);
        var other = requests.begin(small, null, false);
        var fresh = requests.begin(main, copy(), true);
        assertNull(old.replaceIfCurrent(blur));
        var freshBlur = fresh.replaceIfCurrent(blur);
        old.publish(m -> fail("stale palette"));
        old.upload(() -> fail("stale texture"));
        oldBlur.upload(() -> fail("stale blur"));
        assertTrue(other.current());
        assertTrue(freshBlur.current());
        assertTrue(fresh.current());
        assertThrows(IllegalStateException.class, () -> fresh.upload(() -> { throw new IllegalStateException(); }));
        assertNotNull(requests.begin(main, copy(), false));
        other.finish();
        assertNotNull(requests.begin(small, null, false));
    }
}
