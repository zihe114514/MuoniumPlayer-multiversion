package com.muoniumplayer.core.ncm.music.acoustics;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SpeakerDirectivityTest {
    private static final SpeakerState BOX = SpeakerState.place(0, 0, 0, "overworld");
    private static final SpeakerState FRONT = BOX.facing(0, 0, 5);

    private static RoomPlan plan(SpeakerState source, boolean edge) {
        return new RoomPlan(20000, 0, 1, 1, 0, 0, .28f, 0, 0, 1,
                null, null, null, null, 1, 20000, 0, 2,
                false, 1, .5f, true, 0, 0, edge ? 1 : 0, 0, edge, edge ? 4 : 2, source);
    }

    @Test
    void preservesDirectionOnMoveAndTransition() {
        assertFalse(BOX.directional());
        assertSame(BOX, BOX.facing(Double.NaN, 1, 0));
        assertSame(BOX, BOX.facing(0, 0, 0));
        SpeakerState moved = FRONT.movedTo(SpeakerState.place(3, 0, 1, "overworld"));
        assertEquals(FRONT.id(), moved.id());
        assertEquals(3, moved.x());
        assertEquals(0, moved.offAxis(0, 0, 1));
        assertEquals(.5, moved.offAxis(1, 0, 0));
        assertEquals(1, moved.offAxis(0, 0, -1));
        assertSame(moved, plan(moved, false).withTransition(.4f).emitter);
    }

    @Test
    void frequencyResponseAndCoincidentListener() {
        for (int rate : new int[]{44100, 48000}) {
            RoomPlan p = plan(FRONT, false);
            double bass = response(p, rate, 80, -2);
            double mid = response(p, rate, 1200, -2);
            double treble = response(p, rate, 10000, -2);
            assertEquals(1, response(p, rate, 10000, 2), 1e-6);
            assertEquals(1, response(plan(BOX, false), rate, 10000, -2), 1e-6);
            assertTrue(bass > .87 && bass < 1);
            assertTrue(mid > .5 && mid < .75);
            assertTrue(treble > .18 && treble < .35);
            assertEquals(1, response(p, rate, 10000, -.001), .00001);
            // 听者在背面，绕射的第一段向前，不能按最后一段把高频再压一次。
            assertEquals(1, response(plan(FRONT, true), rate, 10000, -2), 1e-6);
            System.out.printf("rate=%d rear dB 80/1200/10000 Hz = %.2f / %.2f / %.2f%n",
                    rate, 20 * Math.log10(bass), 20 * Math.log10(mid), 20 * Math.log10(treble));
        }
    }

    private static double response(RoomPlan p, int rate, double hz, double z) {
        SpeakerDirectivity filter = new SpeakerDirectivity();
        filter.rebuild(rate);
        filter.update(p, 0, 0, z);
        double input = 0, output = 0;
        for (int i = 0; i < rate / 5; i++) {
            double x = Math.sin(2 * Math.PI * hz * i / rate);
            double y = filter.process(x);
            if (i >= rate / 10) {
                input += x * x;
                output += y * y;
            }
        }
        return Math.sqrt(output / input);
    }

    @Test
    void softwarePairKeepsTheSourceChannelAndTravelTimeWhenTurningAround() {
        try {
            var left = boxAt(2);
            var right = boxAt(-4);
            SceneAcoustics.route(new Object(), true);
            SceneAcoustics.applyPair(StereoPlan.of(left, right));
            for (int view : new int[]{1, -1}) {
                SceneAcoustics.setListenerPose(0, 0, 0, 0, 0, view, 0, 1, 0);
                for (int channel = 0; channel < 2; channel++) {
                    double[] pcm = new double[6144 * 2];
                    pcm[4096 * 2 + channel] = .25;
                    SceneAcoustics.flush();
                    SceneAcoustics.render(pcm, 2, 48000);
                    int l = onset(pcm, 0), r = onset(pcm, 1);
                    assertEquals(4096 + (int) ((channel == 0 ? 2 : 4) * 48000.0 / 343), Math.min(l, r));
                    assertEquals((channel == 0) == (view == 1), l < r);
                    assertTrue(Math.abs(l - r) > 20);
                }
            }
        } finally {
            SceneAcoustics.route(null, false);
            SceneAcoustics.setListenerPose(0, 0, 0, 0, 0, 1, 0, 1, 0);
            SceneAcoustics.flush();
        }
    }

    private static int onset(double[] pcm, int ear) {
        for (int i = ear; i < pcm.length; i += 2) {
            if (Math.abs(pcm[i]) > 1e-5) return i / 2;
        }
        throw new AssertionError("耳道没有收到脉冲");
    }

    private static RoomPlan boxAt(int x) {
        SpeakerState source = SpeakerState.place(x, 0, 0, "overworld").facing(-x, 0, 0);
        return new RoomPlan(20000, 0, 1, 1, 0, 0, .28f, 0, 0, 1,
                null, null, null, null, 1, 20000, 0, Math.abs(x),
                false, 1, .5f, true, x, 0, 0, 0, false, Math.abs(x), source);
    }

    @Test
    void reflectingWallUsesLaunchDirectionForBothImageAndRayEnergy() {
        var front = facingWall(FRONT);
        var back = facingWall(BOX.facing(0, 0, -1));
        int a = image(front), b = image(back);
        assertEquals(.62, back.tapGains[b] / front.tapGains[a], .001);
        assertEquals(.20 / .62, back.tapHighRatio[b] / front.tapHighRatio[a], .001);
        assertTrue(back.histogram.totalEnergy(2) < front.histogram.totalEnergy(2));
        assertEquals(front.firstHitMean, back.firstHitMean);
    }

    private static int image(AcousticRayField.Stats field) {
        for (int i = 0; i < field.tapCount; i++) {
            if (Math.abs(field.tapDelays[i] - 6.0 / 343) < 1e-7 && Math.abs(field.tapArrX[i]) < 1e-5)
                return i;
        }
        throw new AssertionError("缺少正对墙面的镜面反射");
    }

    private static AcousticRayField.Stats facingWall(SpeakerState source) {
        var wall = new AcousticRayField.Tracer() {
            public SpeakerState emitter() { return source; }
            public Object blockKeyAt(double x, double y, double z) { return null; }
            public AcousticRayField.Hit cast(double x, double y, double z, double tx, double ty,
                                             double tz, Object ignore) {
                if (tz < 3 || z >= 3) return null;
                double t = (3 - z) / (tz - z);
                return new AcousticRayField.Hit(x + t * (tx - x), y + t * (ty - y), 3, 0, 0, -1, "wall");
            }
        };
        return AcousticRayField.cast(wall, 0, 0, 0, 0, 0, 0, 96);
    }

    @Test
    void rayPowerAndSmoothRotation() {
        double[] energy = new double[3];
        SpeakerDirectivity.emit(energy, FRONT.offAxis(0, 0, -1));
        assertArrayEquals(new double[]{.93 * .93, .62 * .62, .20 * .20}, energy, 1e-9);
        SpeakerDirectivity filter = new SpeakerDirectivity();
        filter.rebuild(48000);
        filter.update(plan(FRONT, false), 0, 0, 2);
        for (int i = 0; i < 512; i++) filter.process(1);
        filter.update(plan(FRONT, false), 0, 0, -2);
        assertEquals(1, filter.process(1), .001);
        for (int i = 0; i < 12000; i++) filter.process(1);
        assertEquals(.93, filter.process(1), .001);
    }
}
