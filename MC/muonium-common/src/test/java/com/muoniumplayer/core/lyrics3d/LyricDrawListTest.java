package com.muoniumplayer.core.lyrics3d;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static com.muoniumplayer.core.lyrics3d.LyricDrawList.*;
import static org.junit.jupiter.api.Assertions.*;

class LyricDrawListTest {
    private final LyricDrawList list = new LyricDrawList();

    LyricDrawListTest() {
        list.clear();
        list.plane(new Matrix4f().get(new float[16]), 0, 0, 0, 0, 0, 1);
    }

    private void add(int texture, int mode, int color) {
        list.material(texture, mode);
        list.quad(-.25f, -.5f, .25f, .5f, 0, 0, 1, 0, 1, color, 0, 0, 1, 1);
    }

    @Test void onlyTheDeviceEncoderSwitchesPlainInkIntoLocalCoordinates() {
        var gl = new LyricScene();
        var device = new LyricScene(true);
        gl.singleBillboard();
        device.singleBillboard();
        assertFalse(gl.list().local());
        assertTrue(device.list().local());
        device.end();
        assertFalse(device.list().local());
        gl.prepareFlowers(1, 2);
        assertTrue(gl.list().local());
    }

    @Test void packedPatchesMatchIndividualVerticesAndBorrowedUploadResetsAfterGrowth() {
        for (boolean local : new boolean[]{false, true}) {
            var list = new LyricDrawList();
            var reference = new LyricDrawList();
            for (var target : new LyricDrawList[]{list, reference}) {
                target.clear();
                if (local) target.localPlanes();
                target.plane(new Matrix4f().get(new float[16]), .5, .2, -.4, 28, -8, .2f);
            }
            var initial = list.uploadView();
            var random = new java.util.Random(1408);
            for (int i = 0; i < 2049; i++) {
                int a = random.nextInt(), b = (i & 1) == 0 ? a : random.nextInt();
                float l = random.nextFloat(), t = random.nextFloat(), r = random.nextFloat(), v = random.nextFloat();
                int material = glowBasis(random.nextInt() & 0xffffff);
                list.material(1 + i % 15, material);
                reference.material(1 + i % 15, material);
                list.patch(.2f, -.1f, -.8f, .7f, .9f, .2f, 1, 0, a, b, l,t,r,v);
                reference.put(.2f, -.1f, l,t,a);
                reference.put(-.8f, .7f, l,v,b);
                reference.put(.9f, .2f, r,v,b);
                reference.put(1, 0, r,t,a);
            }
            var borrowed = list.uploadView();
            assertNotSame(initial, borrowed);
            assertTrue(borrowed.isDirect() && borrowed.isReadOnly());
            assertEquals(reference.vertices(), borrowed);
            borrowed.position(borrowed.limit());
            assertSame(borrowed, list.uploadView());
            assertEquals(reference.vertices(), borrowed);
            assertNotSame(borrowed, list.vertices());
            list.clear();
            assertEquals(0, list.uploadView().remaining());
        }
    }

    @Test void ribbonJoinsMatchOrdinaryVerticesAcrossPlanesMaterialsAndResizes() {
        var random = new java.util.Random(1119);
        var brush = new HuiguangRibbon.Brush();
        float[] xs = new float[HuiguangMotion.TRACK_SAMPLES + 1], ys = xs.clone();
        for (boolean local : new boolean[]{false, true}) {
            var mesh = new LyricDrawList();
            var reference = new LyricDrawList();
            float[] identity = new Matrix4f().get(new float[16]);
            for (var target : new LyricDrawList[]{mesh, reference}) {
                target.clear();
                if (local) target.localPlanes();
                assertFalse(target.repeatEdge());
            }
            for (int i = 0; i < 180; ++i) {
                for (var target : new LyricDrawList[]{mesh, reference}) {
                    if (i % 16 == 0) target.plane(identity, .2, -.1, 0, 31, i - 80, .002f);
                    target.material(1 + i % 13, SOFT);
                }
                for (int j = 0; j < xs.length; ++j) {
                    xs[j] = j + random.nextFloat();
                    ys[j] = i % 3 == 0 ? 7f : random.nextFloat() * 38;
                }
                if ((i & 1) == 0) {
                    xs[xs.length - 1] = xs[0];
                    ys[ys.length - 1] = ys[0];
                }
                int rgb = random.nextInt();
                float alpha = random.nextFloat();
                brush.draw(mesh, xs, ys, -9, 32, rgb, alpha);
                brush.draw(reference::put, xs, ys, -9, 32, rgb, alpha);
            }
            assertTrue(mesh.quads() > 1024);
            assertEquals(reference.vertices(), mesh.vertices());
            int[] a = new int[4], b = new int[4];
            assertEquals(reference.project(identity, 640, 360, a), mesh.project(identity, 640, 360, b));
            assertArrayEquals(a, b);
        }
    }

    @Test void changingBlendRuleNeverBreaksOrderOrRequiresASecondSampler() {
        add(13, INK, 0xBB000000);
        add(42, LIGHT, 0x77778899);
        add(13, INK, 0xff3377bb);
        add(42, SOFT, 0x77ffffff);
        var v = list.vertices();
        assertTrue(v.isReadOnly());
        assertEquals(1, list.runs());
        assertEquals(4, list.quads());
        assertEquals(13, list.texture(0, 0));
        assertEquals(42, list.texture(0, 1));
        assertEquals(0, list.texture(0, 2));
        assertEquals(0, v.get(20));
        assertEquals(LIGHT | 1, v.get(4 * VERTEX_BYTES + 20));
        assertEquals(0, v.get(8 * VERTEX_BYTES + 20));
        assertEquals(SOFT | 1, v.get(12 * VERTEX_BYTES + 20));
        assertEquals(0x33, v.get(8 * VERTEX_BYTES + 12) & 255);
        assertEquals(0xbb, v.get(8 * VERTEX_BYTES + 14) & 255);
        assertEquals(0xff, v.get(8 * VERTEX_BYTES + 15) & 255);
        assertEquals(0, v.getShort(16));
        assertEquals(65535, v.getShort(VERTEX_BYTES + 18) & 65535);
    }

    @Test void glowCoefficientsKeepIndependentLightAndInkColors() {
        add(7, glowBasis(0xfe2389), 0x30405566);
        var v = list.vertices();
        assertEquals(48, v.get(20));
        assertEquals(0x89, v.get(21) & 255);
        assertEquals(0x23, v.get(22) & 255);
        assertEquals(0xfe, v.get(23) & 255);
        assertEquals(0x40, v.get(12) & 255);
        assertEquals(0x30, v.get(15) & 255);
    }

    @Test void rolloverIsLosslessAndNextFrameDoesNotBindOldPages() {
        for (int i = 0; i < 2501; i++) add(1 + i, INK, -1);
        assertEquals(2501, list.quads());
        assertEquals(11, UNITS);
        assertEquals(228, list.runs());
        assertEquals(UNITS, list.peakUnits());
        assertEquals(2501 * 4 * VERTEX_BYTES, list.vertices().remaining());
        for (int i = 0; i < 2501; i++) {
            int run = i / UNITS;
            assertTrue(i >= list.start(run) && i < list.end(run));
            assertEquals(i + 1, list.texture(run, i % UNITS));
        }
        list.clear();
        assertEquals(0, list.vertices().remaining());
        assertEquals(0, list.runs());
        assertEquals(0, list.peakUnits());
        add(88, INK, -1);
        assertEquals(88, list.texture(0, 0));
        assertEquals(1, list.peakUnits());
        for (int i = 1; i < UNITS; i++) assertEquals(0, list.texture(0, i));
        assertThrows(IllegalArgumentException.class, () -> list.material(0, SOFT));
        list.put(0, 0, 0, 0, -1);
        assertThrows(IllegalStateException.class, list::vertices);
    }

    @Test void projectOnlyRejectsInvisibleGeometryAndKeepsEyeCrossings() {
        int[] box = new int[4];
        float[] m = new Matrix4f().get(new float[16]);
        assertFalse(list.project(m, 800, 400, box));
        add(1, INK, -1);
        assertTrue(list.project(m, 800, 400, box));
        assertArrayEquals(new int[]{298, 98, 502, 302}, box);
        m[12] = 3;
        assertFalse(list.project(m, 800, 400, box));
        m[15] = -1;
        assertFalse(list.project(m, 800, 400, box));
        m[3] = 8;
        assertTrue(list.project(m, 800, 400, box));
        assertArrayEquals(new int[]{0, 0, 800, 400}, box);
    }

    @Test void billboardAppliesBaseCameraTranslationScaleAndPivotExactlyOnce() {
        list.plane(new Matrix4f().translate(10, 2, 0).get(new float[16]), 1, 2, 3, 0, 0, 2);
        list.material(7, SOFT);
        list.quad(1, 2, 3, 4, 2, 3, 0, 1, 1, -1, 0, 0, 1, 1);
        var data = list.vertices();
        assertEquals(5, data.getFloat(0));
        assertEquals(0, data.getFloat(4));
        assertEquals(3, data.getFloat(8));
    }

    @Test void billboardMatchesTheHostMatrixForRotatedCamerasAndTiltedPlanes() {
        var random = new java.util.Random(5328);
        for (int i = 0; i < 200; i++) {
            float yaw = random.nextFloat() * 720 - 360, pitch = random.nextFloat() * 180 - 90;
            var base = new Matrix4f().rotateX(random.nextFloat() * 3).rotateY(random.nextFloat() * 6)
                    .translate(.5f, -.75f, 2);
            float scale = random.nextFloat() * .4f + .001f;
            list.clear();
            list.plane(base.get(new float[16]), 3.5, -6, 9.25, yaw, pitch, scale);
            list.material(42, INK);
            list.quad(-77, 39, 20, 42, 0, 0, 1, 0, 1, -1, 0, 0, 1, 1);
            var v = list.vertices();
            float[] m = base.translate(3.5f, -6, 9.25f).rotateY((float) Math.toRadians(-yaw))
                    .rotateX((float) Math.toRadians(pitch)).scale(-scale, -scale, scale).get(new float[16]);
            for (int k = 0; k < 3; k++) {
                assertEquals(m[k] * -77 + m[k + 4] * 39 + m[k + 12], v.getFloat(k * 4), 3e-5f);
            }
        }
    }

    @Test void flatFlowerVerticesUseTheCorrectPlaneForEveryLayerAndEverySamplerRollover() {
        var world = new LyricDrawList();
        world.clear();
        list.localPlanes();
        float[] base = new Matrix4f().rotateX(.6f).rotateY(.3f).get(new float[16]);
        float[] camera = new Matrix4f().rotateY(-.6f).translate(.5f, -.01f, .15f).get(new float[16]);
        camera[3] = .18f;
        camera[7] = -.12f;
        float[] uniform = new float[16];
        for (int row = 0; row < 9; row++) {
            float dx = .025f * (row - 4);
            float alpha = (row + 1) / 9f;
            for (var target : new LyricDrawList[]{world, list}) {
                target.plane(base, dx, .15f, -.25f, row * 27, row * -13, .05f);
                target.layer(alpha);
                for (int i = 0; i < 500; i++) {
                    target.material(i == 499 ? 15 : (i % UNITS) + 1, STRIP);
                    target.patch(-1, -2, -1, 2, 1, 2, 1, -2, 0x70506080, 0xddeeaaff,
                            0, .37f, 1, (i & 1) == 0 ? .37f : .63f);
                }
            }
        }
        assertEquals(18, list.runs());
        assertEquals(4500, list.quads());
        var normal = world.vertices();
        var packed = list.vertices();
        assertEquals(list.quads() * PLANE_VERTEX_BYTES * 4, packed.limit());
        for (int k = 0; k < list.runs(); k++) {
            list.matrix(k, camera, uniform);
            assertEquals(world.opacity(k), list.opacity(k));
            for (int n = list.start(k) * 4; n < list.end(k) * 4; n++) {
                int a = n * VERTEX_BYTES, b = n * PLANE_VERTEX_BYTES;
                for (int i = 0; i < 4; i++) {
                    float reference = normal.getFloat(a) * camera[i] + normal.getFloat(a + 4) * camera[4 + i]
                            + normal.getFloat(a + 8) * camera[8 + i] + camera[12 + i];
                    float actual = packed.getFloat(b) * uniform[i] + packed.getFloat(b + 4) * uniform[4 + i]
                            + uniform[12 + i];
                    assertEquals(reference, actual, 1e-5f);
                }
                for (int offset = 0; offset < 12; offset += 4)
                    assertEquals(normal.getInt(a + 12 + offset), packed.getInt(b + 8 + offset));
            }
        }
        int[] expected = new int[4], actual = new int[4];
        assertTrue(world.project(camera, 1600, 900, expected));
        assertTrue(list.project(camera, 1600, 900, actual));
        assertArrayEquals(expected, actual);
        list.clear();
        assertFalse(list.local());
        add(1, INK, -1);
        assertEquals(4 * VERTEX_BYTES, list.vertices().remaining());
    }

    @Test void brushConsumesAllSamplesNowAndDoesNotNeedAnOffscreenCanvasForShortEdges() {
        var brush = new HuiguangRibbon.Brush();
        var xs = new float[21];
        var ys = new float[21];
        for (int i = 0; i < 21; i++) {
            xs[i] = i * .02f;
            ys[i] = i * (20 - i) * .125f;
        }
        list.material(1, SOFT);
        brush.draw(list, xs, ys, 2, 7, 0xc08040, .8f);
        assertTrue(list.quads() > 6);
        var out = list.vertices();
        float first = out.getFloat(0);
        xs[0] = 500;
        assertEquals(first, out.getFloat(0));
        for (int i = 0; i < out.limit(); i += VERTEX_BYTES) {
            assertTrue(Float.isFinite(out.getFloat(i) + out.getFloat(i + 4)));
        }
        int n = list.quads();
        xs[9] = Float.NaN;
        brush.draw(list, xs, ys, 0, 0, -1, .6f);
        assertEquals(n, list.quads());
    }
}
