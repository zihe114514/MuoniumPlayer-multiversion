package com.muoniumplayer.compat.mc;

import java.util.ArrayList;
import java.util.Random;
import net.minecraft.client.renderer.DynamicGpuData.ChunkSectionInfo;
import net.minecraft.client.renderer.DynamicGpuData.IndexedDraw;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SectionDrawCacheTest {
    @Test void exactHitsReuseRecordsAndLeavingAFadeNeverMutatesAnEarlierPass() {
        var cache = new SectionDrawCache();
        var sections = new ArrayList<ChunkSectionInfo>();
        cache.begin(sections);
        var a = cache.section(32, 80, -64, .25f, 410, 439);
        var b = cache.draw(16, 1, 2, 3, 0);
        cache.begin(sections);
        assertSame(a, cache.section(32, 80, -64, .25f, 410, 439));
        assertSame(b, cache.draw(16, 1, 2, 3, 0));
        cache.begin(sections);
        assertNotSame(a, cache.section(32, 80, -64, .26f, 410, 439));
        assertNotSame(b, cache.draw(16, 1, 2, 3, 1));
        assertEquals(new ChunkSectionInfo(32, 80, -64, .25f, 410, 439), a);
        assertEquals(new IndexedDraw(16, 1, 2, 3, 0), b);
    }

    @Test void everyLayerAndVertexUploadMustCheckBothFaceOffsets() {
        var cache = new SectionDrawCache();
        var sections = new ArrayList<ChunkSectionInfo>();
        cache.begin(sections);
        var first = cache.section(1, 2, 3, 1f, 8, 14);
        var second = cache.section(1, 2, 3, 1f, 32, 38);
        assertNotSame(first, second);
        cache.begin(sections);
        assertNotSame(first, cache.section(1, 2, 3, 1f, 8, 16));
        assertNotSame(second, cache.section(1, 2, 3, 1f, 33, 38));
        assertEquals(new ChunkSectionInfo(1, 2, 3, 1f, 8, 14), first);
        assertEquals(new ChunkSectionInfo(1, 2, 3, 1f, 32, 38), second);
    }

    @Test void groupsAreNeverBorrowedAcrossPassesEvenAfterAnInterruptedExtraction() {
        var cache = new SectionDrawCache();
        var info = new ArrayList<ChunkSectionInfo>();
        cache.begin(info);
        var first = cache.newGroup();
        for (int k = 0; k < 4096; k++) first.add(cache.draw(k, 1, k, 17, 0));
        for (int k = 0; k < 64; k++) cache.newGroup().add(cache.draw(1, 1, k, k, k));
        cache.end();
        cache.begin(info);
        var next = cache.newGroup();
        assertTrue(next.isEmpty());
        next.add(cache.draw(41, 2, 3, 4, 5));
        cache.begin(info);
        assertTrue(cache.newGroup().isEmpty());
        cache.end();
        assertEquals(4096, first.size());
        assertEquals(new IndexedDraw(4095, 1, 4095, 17, 0), first.get(4095));
        assertEquals(new IndexedDraw(41, 2, 3, 4, 5), next.get(0));
    }

    @Test void movingAndReorderingPastCacheCapacityKeepsEveryDrawField() {
        var cache = new SectionDrawCache();
        var sections = new ArrayList<ChunkSectionInfo>();
        var random = new Random(264);
        for (int n : new int[]{50, 400, 17000, 0, 600, 28}) {
            cache.begin(sections);
            for (int i = 0; i < n; i++) {
                int x = random.nextInt(), y = random.nextInt(), z = random.nextInt();
                float visibility = random.nextFloat();
                assertEquals(new ChunkSectionInfo(x, y, z, visibility, i, n), cache.section(x, y, z, visibility, i, n));
                assertEquals(new IndexedDraw(i, n, x, y, z), cache.draw(i, n, x, y, z));
            }
        }
    }
}
