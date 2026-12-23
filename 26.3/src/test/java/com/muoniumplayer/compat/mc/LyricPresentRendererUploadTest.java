package com.muoniumplayer.compat.mc;

import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.nio.FloatBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class LyricPresentRendererUploadTest {
    @Test
    void vulkanVerticesPreservePositionUvAndEveryColorByte() {
        var batch = new LyricPresentRenderer.Batch();
        batch.quadCount = 64;
        var data = java.nio.ByteBuffer.allocateDirect(256 * 24).order(java.nio.ByteOrder.nativeOrder());
        for (int i = 0; i < 256; i++) {
            int start = i * LyricPresentRenderer.FLOATS_PER_VERTEX;
            batch.floats[start] = i;
            batch.floats[start + 1] = -2;
            batch.floats[start + 2] = .5f;
            batch.floats[start + 3] = i / 255f;
            batch.floats[start + 4] = (255 - i) / 255f;
            batch.floats[start + 5] = 1;
            batch.floats[start + 6] = (i ^ 69) / 255f;
            batch.floats[start + 7] = .875f;
            batch.floats[start + 8] = .125f;
        }
        LyricPresentRenderer.packVertices(batch, data);
        assertEquals(24, LyricPresentRenderer.VERTEX_BYTES);
        assertFalse(data.hasRemaining());
        data.flip();
        for (int i = 0; i < 256; i++) {
            assertEquals((float) i, data.getFloat());
            assertEquals(-2f, data.getFloat());
            assertEquals(.5f, data.getFloat());
            assertEquals(.875f, data.getFloat());
            assertEquals(.125f, data.getFloat());
            assertEquals(i, data.get() & 255);
            assertEquals(255 - i, data.get() & 255);
            assertEquals(255, data.get() & 255);
            assertEquals(i ^ 69, data.get() & 255);
        }
    }

    @Test
    void stagingIncludesOnlyInitializedVerticesAndReusesItsStorage() {
        LyricPresentRenderer.Batch batch = new LyricPresentRenderer.Batch();
        Arrays.fill(batch.floats, Float.NaN);
        batch.quadCount = 2;
        int length = batch.quadCount * LyricPresentRenderer.FLOATS_PER_QUAD;
        for (int i = 0; i < length; i++) batch.floats[i] = i + .25f;
        FloatBuffer data = LyricPresentRenderer.uploadData(batch);
        assertTrue(data.isDirect());
        assertEquals(length, data.remaining());
        for (int i = 0; i < length; i++) assertEquals(batch.floats[i], data.get(i));

        batch.quadCount = 1;
        FloatBuffer smaller = LyricPresentRenderer.uploadData(batch);
        assertSame(data, smaller);
        assertEquals(LyricPresentRenderer.FLOATS_PER_QUAD, smaller.remaining());
        batch.quadCount = 0;
        assertEquals(0, LyricPresentRenderer.uploadData(batch).remaining());
        batch.quadCount = LyricPresentRenderer.MAX_QUADS + 1;
        assertThrows(IllegalArgumentException.class, () -> LyricPresentRenderer.uploadData(batch));
        batch.quadCount = -1;
        assertThrows(IllegalArgumentException.class, () -> LyricPresentRenderer.uploadData(batch));
    }

    @Test
    void alternatingBlendSegmentsDoNotRejectLongLyricsBeforeQuadCapacity() {
        Identifier page = Identifier.fromNamespaceAndPath("muonium", "test_page");
        LyricPresentRenderer.beginFrame();
        int rejected = LyricPresentRenderer.rejectedQuads();
        for (int i = 0; i < 600; i++) {
            LyricPresentRenderer.addQuad(page,
                    0, 0, -2, 0, 0,
                    0, 1, -2, 0, 1,
                    1, 1, -2, 1, 1,
                    1, 0, -2, 1, 0,
                    0xFFFFFFFF, (i & 1) == 0);
        }
        assertEquals(600, LyricPresentRenderer.quadCount());
        assertEquals(rejected, LyricPresentRenderer.rejectedQuads());
        assertTrue(LyricPresentRenderer.endFrame());
        LyricPresentRenderer.beginFrame();
        assertEquals(0, LyricPresentRenderer.quadCount());
    }
}
