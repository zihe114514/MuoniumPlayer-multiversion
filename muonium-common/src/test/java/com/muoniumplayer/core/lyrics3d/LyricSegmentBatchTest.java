package com.muoniumplayer.core.lyrics3d;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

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
        quad(vertices, index, x, .1f);
    }

    private static void quad(float[] vertices, int index, float x, float width) {
        for (int corner = 0; corner < 4; corner++) {
            int offset = index * 36 + corner * 9;
            vertices[offset] = x + (corner >= 2 ? width : 0f);
            vertices[offset + 1] = corner == 1 || corner == 2 ? .1f : 0f;
            vertices[offset + 8] = index;
        }
    }

    private int compact(int count) {
        return batch.compact(vertices, pages, additive, starts, sizes, count, matrix, 100, 100);
    }

    @Test void onlyRejectWholePlanesOutsideOneSideWithValidProjection() {
        assertTrue(LyricSegmentBatch.outsidePlane(matrix, 2, 0, 3, 4));
        assertTrue(LyricSegmentBatch.outsidePlane(matrix, -4, 0, 2, 4));
        assertTrue(LyricSegmentBatch.outsidePlane(matrix, 0, 2, 4, 1));
        assertFalse(LyricSegmentBatch.outsidePlane(matrix, 1.01f, 0, 3, 4));
        assertFalse(LyricSegmentBatch.outsidePlane(matrix, -.2f, -.2f, 10, 10));
        assertFalse(LyricSegmentBatch.outsidePlane(matrix, -4, -4, 8, 8));
        matrix[15] = -1;
        assertTrue(LyricSegmentBatch.outsidePlane(matrix, -4, -4, 8, 8));
        matrix[3] = 1;
        assertFalse(LyricSegmentBatch.outsidePlane(matrix, -2, 20, 4, 1));
        matrix[3] = 0;
        matrix[15] = .001f;
        assertFalse(LyricSegmentBatch.outsidePlane(matrix, 2, 2, 4, 1));
        matrix[15] = 1;
        matrix[12] = Float.NaN;
        assertFalse(LyricSegmentBatch.outsidePlane(matrix, 2, 2, 4, 1));
    }

    @Test void preservesTheUnmovedPrefixAndCopiesARunEndingAtBit63() {
        float[] v = new float[64 * 36];
        for (int i = 0; i < 64; i++) quad(v, i, i == 12 ? .5f : -.5f, .1f);
        int[] start = {0, 12, 13}, size = {12, 1, 51};
        int groups = batch.compact(v, new Object[]{"a", "b", "a"}, new boolean[3],
                start, size, 3, matrix, 320, 180);
        assertEquals(2, groups);
        assertEquals(63, size[0]);
        for (int i = 0; i < 64; i++)
            assertEquals(i < 12 ? i : i == 63 ? 12 : i + 1, (int) v[i * 36 + 8]);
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

    @Test void separatesAdjacentInkAndShadowWithoutInvertingTheirOwnGlow() {
        // In capture order each glyph has shadow, glow, ink. Consecutive ink
        // and shadow share a page. Neighbouring glows overlap one another.
        float[] v = new float[6 * 36];
        for (int q = 0; q < 6; q++) {
            float center = q < 3 ? -.15f : .15f;
            float radius = q % 3 == 1 ? .18f : .05f;
            quad(v, q, center - radius, radius * 2);
        }
        int[] start = {0, 1, 2, 4, 5}, size = {1, 1, 2, 1, 1};
        assertEquals(3, batch.compact(v, pages, additive, start, size, 5, matrix, 100, 100));
        int[] order = {0, 3, 1, 4, 2, 5};
        for (int i = 0; i < 6; i++) assertEquals((float) order[i], v[i * 36 + 8]);
        for (int i = 0; i < 3; i++) {
            assertEquals(i * 2, start[i]);
            assertEquals(2, size[i]);
            assertEquals(i == 1, additive[i]);
            assertEquals(i == 1 ? "glow" : "ink", pages[i]);
        }
    }

    @Test void perspectiveCanMakeDifferentWorldPositionsOverlap() {
        matrix[11] = 1;
        quad(0, -.4f);
        quad(1, .2f);
        quad(2, .6f);
        for (int i = 0; i < 4; i++) vertices[2 * 36 + i * 9 + 2] = 2f;
        assertEquals(3, compact(3));
        matrix[11] = 0;
        assertEquals(2, compact(3));
    }

    @Test void manyPagesAndLongRunsPreserveEveryOverlappingPairAndAllVertexData() {
        Random random = new Random(625);
        int n = 240;
        float[] v = new float[n * 36];
        Object[] textures = new Object[n];
        boolean[] blend = new boolean[n];
        int[] start = new int[n], size = new int[n], order = new int[n];
        for (int pass = 0; pass < 32; pass++) {
            int runs = 0;
            for (int q = 0; q < n; runs++) {
                start[runs] = q;
                int end = q < 64 ? 64 : n;
                size[runs] = Math.min(end - q, q == 64 ? 70 : 1 + random.nextInt(3));
                textures[runs] = random.nextInt(4);
                blend[runs] = random.nextBoolean();
                Arrays.fill(order, q, q + size[runs], runs);
                q += size[runs];
            }
            for (int q = 0; q < n; q++) quad(v, q, 1.8f * random.nextFloat() - .9f, .1f);
            v[36 * 44] = Float.NaN;
            float[] original = v.clone();
            Object[] originalPages = textures.clone();
            boolean[] originalBlend = blend.clone();
            int groups = batch.compact(v, textures, blend, start, size, runs, matrix, 100, 100);
            assertTrue(groups <= runs);
            int next = 0;
            int[] placed = new int[n];
            for (int g = 0; g < groups; g++) {
                assertEquals(next, start[g]);
                for (int i = 0; i < size[g]; i++, next++) {
                    int q = (int) v[next * 36 + 8];
                    assertEquals(0, placed[q]);
                    placed[q] = next + 1;
                    assertEquals(originalPages[order[q]], textures[g]);
                    assertEquals(originalBlend[order[q]], blend[g]);
                    assertTrue(Arrays.equals(original, q * 36, (q + 1) * 36, v, next * 36, (next + 1) * 36));
                }
            }
            assertEquals(n, next);
            for (int j = 1; j < n; j++) {
                for (int i = 0; i < j; i++) {
                    if (placed[i] < placed[j]) continue;
                    float a = original[i * 36], b = original[j * 36];
                    assertTrue(a + .1f + .04f < b || b + .1f + .04f < a);
                }
            }
        }
    }
}
