package com.muoniumplayer.render.skija;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeviceLyricBatchCropTest {
    @Test
    void firstFadingFrameKeepsTheDirectDrawPosition() {
        // 1280×720, at the handoff from the world plane to a translucent flower layer.
        float[] plane = new float[16];
        plane[5] = 1;
        plane[13] = .26559898f;
        plane[15] = 1;
        float[] local = new float[16];
        DeviceLyricBatch.crop(plane, local, 1280, 720, 372, 182, 640, 256);
        assertEquals((plane[13] + 1) * 360, 182 + (local[13] + 1) * 128, .001);
    }

    @Test
    void movingCropAndGrowingLayerCannotMoveAPerspectiveProjectedPoint() {
        float[] local = new float[16];
        for (float sign : new float[]{1, -1}) {
            float[] input = {.4f, .05f, .1f, .03f, .08f, sign * .6f, 0, -.02f,
                    .02f, -.08f, 1, .1f, -.2f, .5f, .1f, 2};
            for (int[] region : new int[][]{{372, 302, 640, 256}, {370, 256, 640, 384},
                    {352, 192, 768, 512}, {0, 0, 1408, 768}}) {
                DeviceLyricBatch.crop(input, local, 1280, 720, region[0], region[1], region[2], region[3]);
                for (float x : new float[]{-.5f, 0, .5f}) {
                    float[] point = {x, .25f, .125f, 1};
                    for (int axis = 0; axis < 2; axis++) {
                        double world = pixel(input, point, axis, axis == 0 ? 1280 : 720);
                        double composed = region[axis] + pixel(local, point, axis, region[axis + 2]);
                        assertEquals(world, composed, .001);
                    }
                    for (int i = 0; i < 16; i += 4) {
                        assertEquals(input[i + 2], local[i + 2]);
                        assertEquals(input[i + 3], local[i + 3]);
                    }
                }
            }
        }
    }

    private static double pixel(float[] m, float[] point, int axis, int size) {
        double value = 0, w = 0;
        for (int i = 0; i < 4; i++) {
            value += m[4 * i + axis] * point[i];
            w += m[4 * i + 3] * point[i];
        }
        return (value / w + 1) * size * .5;
    }
}
