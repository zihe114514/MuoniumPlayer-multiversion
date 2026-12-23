package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.render.skija.SkijaNatives;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.PaintStrokeJoin;
import com.muoniumplayer.testsupport.RequiresSkijaNative;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.FilterTileMode;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.RuntimeEffect;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

/** Real SkSL compilation and raster pixels; not a GPU timing or in-game visual acceptance. */
@RequiresSkijaNative
class PlayerTransitionShaderTest {
    @BeforeAll
    static void loadNative() {
        assertTrue(SkijaNatives.ensureLoaded());
    }

    @Test
    void fastReopenReusesIconMasksUntilScaleChangeOrTimeout() throws Exception {
        var field = SPlayerIcons.class.getDeclaredField("MASKS");
        field.setAccessible(true);
        var icons = (java.util.Map<?, ?>) field.get(null);
        try (Surface scratch = Surface.makeRasterN32Premul(80, 80)) {
            assertTrue(SkijaGfx.renderTo(scratch.getCanvas(), () -> {
                PlayerMotionPaint.begin(2, true);
                try {
                    assertTrue(SPlayerIcons.draw(SPlayerIcons.HOME, 18, 20, 12, -1));
                } finally {
                    PlayerMotionPaint.end(true);
                }
                Object first = icons.get(SPlayerIcons.HOME);
                assertNotNull(first);
                long closed = System.nanoTime();
                PlayerMotionPaint.park(closed);
                PlayerMotionPaint.expire(closed + 1_000_000_000L);
                PlayerMotionPaint.begin(2, true);
                try {
                    PlayerMotionPaint.expire(closed + 5_000_000_000L);
                    assertSame(first, icons.get(SPlayerIcons.HOME));
                } finally {
                    PlayerMotionPaint.end(true);
                }
                PlayerMotionPaint.begin(3, true);
                try {
                    assertFalse(icons.containsKey(SPlayerIcons.HOME));
                    assertTrue(SPlayerIcons.draw(SPlayerIcons.HOME, 18, 20, 12, -1));
                } finally {
                    PlayerMotionPaint.end(true);
                }
                PlayerMotionPaint.park(0);
                PlayerMotionPaint.expire(3_999_999_999L);
                assertNotNull(icons.get(SPlayerIcons.HOME));
                PlayerMotionPaint.expire(4_000_000_000L);
                assertTrue(icons.isEmpty());
            }));
        } finally {
            PlayerMotionPaint.clear();
        }
    }

    @Test
    void fractionalHoverDoesNotDoublePaintTheCachedButtonOrClipItsNeighbour() {
        try (Surface surface = Surface.makeRasterN32Premul(96, 40);
             Paint neutral = new Paint().setColor(0x800000ff);
             Paint hover = new Paint().setColor(0x80ff0000);
             Bitmap bitmap = new Bitmap()) {
            var canvas = surface.getCanvas();
            canvas.clear(0).scale(2, 2);
            PlayerBarCache.Band band = new PlayerBarCache.Band(false);
            band.include(new Panel().setBounds(4.25, 2, 16, 16));
            canvas.save();
            band.exclude(canvas, 0, 0, 48, 20);
            canvas.drawRect(Rect.makeXYWH(4, 2, 16.5f, 16), neutral);
            canvas.drawRect(Rect.makeXYWH(22, 2, 16, 16), neutral);
            canvas.restore();
            canvas.drawRect(Rect.makeXYWH(4, 2, 16.5f, 16), hover);
            assertTrue(bitmap.allocN32Pixels(96, 40));
            assertTrue(surface.readPixels(bitmap, 0, 0));
            assertEquals(0x80ff0000, bitmap.getColor(8, 15));
            assertEquals(0x80ff0000, bitmap.getColor(40, 15));
            assertEquals(0x800000ff, bitmap.getColor(44, 15));
        }
    }

    @Test
    void sharedPaintResetsFiltersCapsJoinsAndBlending() {
        SkijaGfx.fillBlurred(0xff00ff00, 2).setAntiAlias(false);
        Paint fill = SkijaGfx.fill(0xff112233);
        assertTrue(fill.isAntiAlias());
        assertNull(fill.getMaskFilter());
        assertEquals(PaintMode.FILL, fill.getMode());
        assertEquals(0xff112233, fill.getColor());
        SkijaGfx.stroke(-1, 4).setStrokeCap(PaintStrokeCap.ROUND)
                .setStrokeJoin(PaintStrokeJoin.ROUND).setBlendMode(BlendMode.SRC);
        Paint stroke = SkijaGfx.stroke(-1, 2);
        assertEquals(PaintStrokeCap.BUTT, stroke.getStrokeCap());
        assertEquals(PaintStrokeJoin.MITER, stroke.getStrokeJoin());
        assertEquals(BlendMode.SRC_OVER, stroke.getBlendMode());
        assertEquals(PaintMode.STROKE, stroke.getMode());
        assertEquals(2f, stroke.getStrokeWidth());
    }

    @Test
    void exposureProgramCompilesWithFourPackedUniforms() {
        try (RuntimeEffect effect = RuntimeEffect.makeForShader(PlayerTransitionContentCache.MOTION_SHADER)) {
            assertEquals(64, effect.getUniformSize());
        }
    }

    @Test
    void noExposurePreservesPixelsAndOpacityIsPremultiplied() {
        try (Surface sourceSurface = Surface.makeRasterN32Premul(32, 32);
             Paint color = new Paint().setColor(0xFFFF4000);
             Surface output = Surface.makeRasterN32Premul(32, 32);
             RuntimeEffect effect = RuntimeEffect.makeForShader(PlayerTransitionContentCache.MOTION_SHADER)) {
            sourceSurface.getCanvas().drawRect(Rect.makeXYWH(0, 0, 32, 32), color);
            try (Image image = sourceSurface.makeImageSnapshot();
                 Shader source = image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null);
                 Data data = uniforms(.5f, 0f, 1f, 0f, 0f);
                 Shader shader = effect.makeShader(data, new Shader[]{source});
                 Paint paint = new Paint().setShader(shader)) {
                output.getCanvas().clear(0);
                output.getCanvas().drawRect(Rect.makeXYWH(0, 0, 32, 32), paint);
                byte[] pixels = pixels(output);
                int i = (16 * 32 + 16) * 4;
                assertEquals(128, pixels[i + 3] & 255, 1);
                assertEquals(128, pixels[i + 2] & 255, 1);
                assertEquals(32, pixels[i + 1] & 255, 1);
            }
        }
    }

    @Test
    void finiteExposureSoftensAnEdgeWithoutLeakingOutsideTheViewport() {
        try (Surface sourceSurface = Surface.makeRasterN32Premul(32, 32);
             Paint white = new Paint().setColor(0xFFFFFFFF);
             Surface output = Surface.makeRasterN32Premul(32, 32);
             RuntimeEffect effect = RuntimeEffect.makeForShader(PlayerTransitionContentCache.MOTION_SHADER)) {
            sourceSurface.getCanvas().clear(0xFF000000);
            sourceSurface.getCanvas().drawRect(Rect.makeXYWH(16, 0, 16, 32), white);
            try (Image image = sourceSurface.makeImageSnapshot();
                 Shader source = image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, null);
                 Data data = uniforms(1f, 1f, 1f, 4f, 0f);
                 Shader shader = effect.makeShader(data, new Shader[]{source});
                 Paint paint = new Paint().setShader(shader)) {
                output.getCanvas().clear(0);
                output.getCanvas().drawRect(Rect.makeXYWH(0, 0, 32, 32), paint);
                byte[] pixels = pixels(output);
                int edge = (16 * 32 + 14) * 4;
                assertTrue((pixels[edge + 2] & 255) > 0 && (pixels[edge + 2] & 255) < 255);
                assertEquals(0, pixels[(2 * 32 + 2) * 4 + 3] & 255,
                        "sampling must not leak beyond the cached viewport");
            }
        }
    }

    private static Data uniforms(float opacity, float exposure, float ratio, float dx, float dy) {
        ByteBuffer bytes = ByteBuffer.allocate(64).order(ByteOrder.nativeOrder());
        for (float value : new float[]{1, 1, 0, 0, 4, 4, 28, 28, ratio, dx, dy, 0,
                opacity, exposure, 0, 0}) bytes.putFloat(value);
        return Data.makeFromBytes(bytes.array());
    }

    private static byte[] pixels(Surface surface) {
        try (Bitmap bitmap = new Bitmap()) {
            bitmap.allocPixels(ImageInfo.makeN32Premul(32, 32));
            assertTrue(surface.readPixels(bitmap, 0, 0));
            return bitmap.readPixels();
        }
    }
}
