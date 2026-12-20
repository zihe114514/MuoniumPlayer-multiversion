package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.platform.NativeImage;
import com.muoniumplayer.testsupport.ProjectPaths;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 字形图集页的像素写入与按格上传。2026-12-11 的回归：上传目标坐标被写死成 (0,0)、像素按
 * ARGB 小端整型写进 RGBA 内存，26.3 上 3D 歌词文字整体消失；当时这组断言把错误顺序当成了
 * 正确结果，所以这里按 NativeImage 的真实内存序与上传调用的参数逐项钉住。
 */
@RequiresSkijaNative
class LyricGlyphAtlasBridgePixelsTest {
    /** ARGB → NativeImage 内存里的那个字（小端整型读出来是 ABGR）。 */
    private static int abgr(int argb) {
        return (argb & 0xFF00FF00) | ((argb & 0xFF) << 16) | ((argb >>> 16) & 0xFF);
    }

    @Test
    void cellsKeepTheirOffsetAndTheNativeImageChannelOrder() {
        try (NativeImage actual = new NativeImage(8, 4, true);
             NativeImage cell = new NativeImage(3, 2, false);
             NativeImage expected = new NativeImage(8, 4, true)) {
            int sentinel = 0xA0402010;
            for (int row = 0; row < 4; row++) {
                for (int col = 0; col < 8; col++) {
                    actual.setPixelABGR(col, row, sentinel);
                    expected.setPixelABGR(col, row, sentinel);
                }
            }
            int[] pixels = {0x80402010, 0xFFFFFFFF, 0, 0xFF112233, 0x00010203, 0x400080FF};
            LyricGlyphAtlasBridge.writePagePixels(actual, cell, 2, 1, pixels);
            assertArrayEquals(Arrays.stream(pixels).map(LyricGlyphAtlasBridgePixelsTest::abgr).toArray(),
                    cell.getPixelsABGR(), "the upload must match the mirrored rectangle");
            for (int row = 0; row < 2; row++) {
                for (int col = 0; col < 3; col++) {
                    expected.setPixelABGR(2 + col, 1 + row, abgr(pixels[row * 3 + col]));
                }
            }
            assertArrayEquals(expected.getPixelsABGR(), actual.getPixelsABGR());
            // NativeImage 逐像素存 R、G、B、A 四个字节；ARGB 0x80402010 = A:80 R:40 G:20 B:10。
            ByteBuffer bytes = actual.getPixelBytes();
            int offset = (1 * 8 + 2) * 4;
            assertEquals(0x40, bytes.get(offset) & 255, "red must be the first byte of a pixel");
            assertEquals(0x20, bytes.get(offset + 1) & 255);
            assertEquals(0x10, bytes.get(offset + 2) & 255);
            assertEquals(0x80, bytes.get(offset + 3) & 255);
            assertEquals(sentinel, actual.getPixelsABGR()[0]);
        }
    }

    @Test
    void invalidRectanglesDoNotTouchThePage() {
        try (NativeImage image = new NativeImage(8, 4, true);
             NativeImage cell = new NativeImage(3, 2, true)) {
            int[] before = image.getPixelsABGR();
            int[] pixels = new int[64];
            Arrays.fill(pixels, 0xFFFFFFFF);
            assertThrows(IllegalArgumentException.class,
                    () -> LyricGlyphAtlasBridge.writePagePixels(image, cell, 6, 0, pixels));
            assertThrows(IllegalArgumentException.class,
                    () -> LyricGlyphAtlasBridge.writePagePixels(image, cell, 0, 0, new int[5]));
            assertThrows(IllegalArgumentException.class,
                    () -> LyricGlyphAtlasBridge.writePagePixels(image, cell, 0, 3, pixels));
            assertArrayEquals(new int[6], cell.getPixelsABGR());
            assertArrayEquals(before, image.getPixelsABGR());
        }
    }

    @Test
    void cellUploadKeepsItsDestinationAndTheProvenOverload() throws Exception {
        String source = Files.readString(
                ProjectPaths.sourceFile("com/muoniumplayer/compat/mc/LyricGlyphAtlasBridge.java"),
                StandardCharsets.UTF_8).replace("\r\n", "\n");
        int upload = source.indexOf("void uploadSub(int x, int y, int w, int h, int[] pixelsArgb) {");
        assertTrue(upload >= 0, "expected the per-cell upload entry");
        String body = source.substring(upload, source.indexOf("\n        }\n", upload));
        // 26.4 NativeImage.writeToGpuTexture(encoder, texture, mip, depthLayer, x, y)。
        // 格子坐标必须一路传到上传调用 —— 写死 (0,0) 会把所有字叠进图集左上角。
        assertTrue(body.contains("cell.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), this.getTexture(), 0, 0, x, y);"),
                "the cell must be uploaded at its own atlas position through the NativeImage overload");
        assertFalse(body.contains("writeToTexture(this.getTexture(), upload"),
                "a raw byte upload lost the destination coordinates and the channel order once");
        assertFalse(source.contains("allocateDirect"),
                "keep the in-game proven NativeImage path; per-frame uploads are bounded by the bake budget");
    }
}
