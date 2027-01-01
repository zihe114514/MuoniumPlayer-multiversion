package com.muoniumplayer.core.lyrics3d;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.*;

/** 只检查传给两套着色器的几何、索引和量化数据，不需要图形设备。 */
class HuiguangTrailTilesTest {
    private final HuiguangTrailCanvas.TileGrid grid = new HuiguangTrailCanvas.TileGrid();
    private final FloatBuffer paths = FloatBuffer.allocate(HuiguangTrailCanvas.TileGrid.PATH_FLOATS);
    private final IntBuffer bits = IntBuffer.allocate(HuiguangTrailCanvas.TileGrid.MAX_TILES * 2);

    @AfterEach void release() {
        HuiguangTrailCanvas.close();
    }

    private static void append(float x, float y, float length, int color) {
        float[] xs = new float[21], ys = new float[21];
        for (int i = 0; i <= 20; i++) {
            xs[i] = x + i * length / 20;
            ys[i] = y + (float) Math.sin(i * .6f);
        }
        HuiguangTrailCanvas.appendStroke(xs, ys, 0, 0, color, .8f);
    }

    private void read() {
        grid.writePaths(paths.clear());
        grid.writeMasks(bits.clear());
        paths.flip();
        bits.flip();
        assertEquals(0, bits.limit() % 4);
    }

    private int tile(int x, int y) {
        int shift = (int) paths.get(2);
        int index = ((x - grid.left()) >> shift)
                + ((y - grid.top()) >> shift) * (int) paths.get(3);
        assertTrue(index >= 0 && index < HuiguangTrailCanvas.TileGrid.MAX_TILES);
        return index;
    }

    @Test void compactAndWideMasksKeepStrokeOrderAcrossBothSignBits() {
        var strokes = HuiguangTrailCanvas.beginStrokes(256, 128, 0, 0, 64);
        for (int i = 0; i < 32; i++) append(10, 20, 12, 0xff0000 | i);
        assertTrue(grid.pack(strokes, false));
        read();
        assertEquals(-1, bits.get(tile(20, 40)));
        assertEquals(4 + 32 * 56, paths.limit());
        assertEquals(31 / 255f, paths.get(4 + 31 * 56 + 46));
        assertEquals((int) (204 * .85f) * ((204 / 255f) / 255f), paths.get(4 + 50));

        for (int i = 32; i < 64; i++) append(99, 40, 13, 0x327500 | i);
        assertFalse(grid.pack(strokes, false), "第 33 笔以后的数据不可截断");
        assertTrue(grid.pack(strokes, true));
        read();
        int a = tile(20, 40) * 2, b = tile(198, 80) * 2;
        assertEquals(-1, bits.get(a));
        assertEquals(0, bits.get(a + 1));
        assertEquals(0, bits.get(b));
        assertEquals(-1, bits.get(b + 1));
        assertEquals(4 + 64 * 56, paths.limit());
        assertEquals(63 / 255f, paths.get(4 + 63 * 56 + 46));
        assertEquals((int) (204 * .85f) / 255f, paths.get(4 + 50));
    }

    @Test void fullSizeSparseCanvasKeepsTheRoundCapsAndEverySharedEndpoint() {
        var strokes = HuiguangTrailCanvas.beginStrokes(800, 800, 0, 0, 4);
        append(-50, -10, 1, 0xffffff);
        append(-10, 3, 790, 0x123456);
        append(10, 796, 791, 0xabcdef);
        append(900, 5, 1, 0x000000);
        assertEquals(2, strokes.count());
        for (boolean wide : new boolean[]{false, true}) {
            assertTrue(grid.pack(strokes, wide));
            read();
            assertEquals(0, grid.left());
            assertEquals(0, grid.top());
            assertEquals(1600, grid.width());
            assertEquals(1600, grid.height());
            assertTrue(paths.get(2) > 3, "稀疏大图应放大分块而不丢失笔画");
            for (int i = 0; i < strokes.count(); i++) {
                float[] xy = strokes.points(i);
                for (int j = 0; j < 42; j += 2) {
                    for (int dy = -6; dy <= 6; dy++) {
                        for (int dx = -6; dx <= 6; dx++) {
                            int x = (int) xy[j] + dx, y = (int) xy[j + 1] + dy;
                            if (x < 0 || y < 0 || x >= 1600 || y >= 1600) continue;
                            assertNotEquals(0, bits.get(tile(x, y) * (wide ? 2 : 1)) & (1 << i));
                        }
                    }
                }
            }
        }
    }

    @Test void staleBitsNeverSurviveShorterLinesWarmupOrFallback() {
        var strokes = HuiguangTrailCanvas.beginStrokes(96, 48, 0, 0, 12);
        for (int i = 0; i < 12; i++) append(10, 20, 50, 0x51ace0);
        assertTrue(grid.pack(strokes, true));
        strokes = HuiguangTrailCanvas.beginStrokes(96, 48, 0, 0, 2);
        append(12, 15, 20, 0x123456);
        assertTrue(grid.pack(strokes, false));
        read();
        for (int i = 0; i < bits.limit(); i++) assertEquals(0, bits.get(i) & ~1);
        HuiguangTrailCanvas.appendStroke(new float[21], new float[21], 0, 0, 0xff0000, 1f);
        assertFalse(grid.pack(strokes, true));
        assertFalse(grid.pack(strokes, false));
        grid.emptyTile();
        read();
        assertEquals(4, paths.limit());
        assertEquals(4, bits.limit());
        for (int i = 0; i < bits.limit(); i++) assertEquals(0, bits.get(i));
    }
}
