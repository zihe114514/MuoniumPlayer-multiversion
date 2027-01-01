package com.muoniumplayer.render.skija;

import com.muoniumplayer.core.lyrics3d.LyricDrawList;
import org.junit.jupiter.api.Test;

import java.util.Random;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlLyricStreamTest {
    private static final int CAP = GlLyricBatch.UploadRange.QUADS;
    private static final int WORLD = 4 * LyricDrawList.VERTEX_BYTES;
    private static final int PLANE = 4 * LyricDrawList.PLANE_VERTEX_BYTES;

    @Test void offsetFollowsTheLastCompleteQuadAndNeverReusesAnOutstandingRange() {
        var range = new GlLyricBatch.UploadRange();
        assertEquals(0, range.reserve(127, WORLD));
        assertEquals(127, range.reserve(CAP - 127, WORLD));
        assertEquals(0, range.reserve(1, WORLD));
        assertEquals(0, range.reserve(2, PLANE));
        assertEquals(2, range.reserve(3, PLANE));
        assertEquals(-1, range.reserve(CAP + 1, PLANE));
        assertEquals(0, range.reserve(CAP, PLANE));
        assertEquals(0, range.reserve(1, WORLD));
    }

    @Test void changingLayoutsAndLargeFramesKeepVertexAndIndexRangesInBounds() {
        var range = new GlLyricBatch.UploadRange();
        var random = new Random(419);
        int limit = 0, last = 0, stride = WORLD;
        for (int frame = 0; frame < 20_000; frame++) {
            if (random.nextInt(20) == 0) stride = stride == WORLD ? PLANE : WORLD;
            int n = 1 + random.nextInt(random.nextInt(10) == 0 ? CAP + 5000 : 950);
            int start = range.reserve(n, stride);
            if (n > CAP) {
                assertEquals(-1, start);
                last = limit = 0;
                continue;
            }
            int byteOffset = start * stride;
            if (last != stride || limit + n * stride > stride * CAP) assertEquals(0, byteOffset);
            else assertEquals(limit, byteOffset);
            last = stride;
            limit = byteOffset + n * stride;
            assertTrue(limit <= stride * CAP);
            assertTrue((start + n) * 6 <= CAP * 6);
        }
    }
}
