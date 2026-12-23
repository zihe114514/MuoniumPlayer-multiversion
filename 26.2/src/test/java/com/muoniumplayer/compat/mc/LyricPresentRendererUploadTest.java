package com.muoniumplayer.compat.mc;

import org.junit.jupiter.api.Test;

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
}
