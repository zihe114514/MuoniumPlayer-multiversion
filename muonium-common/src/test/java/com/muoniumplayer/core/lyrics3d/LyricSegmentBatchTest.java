package com.muoniumplayer.core.lyrics3d;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LyricSegmentBatchTest {
    private final LyricSegmentBatch batch = new LyricSegmentBatch();
    private final float[] matrix = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private final float[] vertices = new float[36 * 5];
    private final Object[] pages = {"ink", "glow", "ink", "glow", "ink"};
    private final boolean[] additive = {false, true, false, true, false};
    private final int[] starts = {0, 1, 2, 3, 4};
    private final int[] sizes = {1, 1, 1, 1, 1};

    private void quad(int index, float x) {
        for (int corner = 0; corner < 4; corner++) {
            int offset = index * 36 + corner * 9;
            vertices[offset] = x + (corner >= 2 ? .1f : 0f);
            vertices[offset + 1] = corner == 1 || corner == 2 ? .1f : 0f;
            vertices[offset + 8] = index;
        }
    }

    private int compact(int count) {
        return batch.compact(vertices, pages, additive, starts, sizes, count, matrix, 100, 100);
    }

    @Test void groupsOnlyDisjointRunsAndKeepsCompleteQuads() {
        for (int i = 0; i < 5; i++) quad(i, additive[i] ? .4f : -.4f);
        assertEquals(2, compact(5));
        assertEquals(3, sizes[0]);
        assertEquals(3, starts[1]);
        assertEquals(2, sizes[1]);
        int[] order = {0, 2, 4, 1, 3};
        for (int i = 0; i < order.length; i++)
            for (int j = 0; j < 4; j++) assertEquals((float) order[i], vertices[i * 36 + j * 9 + 8]);
    }

    @Test void overlapNearPlaneAndDifferentBlendOrPageRemainOrdered() {
        quad(1, 0);
        quad(2, .05f);
        assertEquals(3, compact(3));
        quad(2, .12f);
        assertEquals(3, compact(3));
        quad(2, .5f);
        matrix[15] = -1;
        assertEquals(3, compact(3));
        matrix[15] = 1;
        pages[2] = "other";
        assertEquals(3, compact(3));
        pages[2] = pages[0];
        additive[2] = true;
        assertEquals(3, compact(3));
        additive[2] = false;
        vertices[36] = Float.NaN;
        assertEquals(3, compact(3));
    }
}
