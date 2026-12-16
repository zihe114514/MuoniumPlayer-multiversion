package com.muoniumplayer.core.ncm.music.acoustics;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class RoomAcousticTransitionTest {
    private static final int RATE = 48000;

    private static RoomPlan reflect(float[] x, float[] y, float[] z, float yaw, RoomOpenings.Flow flow) {
        int n = x.length;
        float[] delays = new float[n], gains = new float[n], high = new float[n];
        Arrays.fill(delays, .010f);
        Arrays.fill(gains, .05f);
        Arrays.fill(high, 1);
        var stats = new AcousticRayField.Stats(1, 1, 0, 0, 4, 6, .75f, new float[3], 1,
                n, delays, gains, high, x, z, y, new EnergyField(), null, flow);
        var view = new AcousticRayField.View(stats, yaw);
        return SceneResponse.respond(new ListenerSample() {
            public boolean submerged() { return false; }
            public boolean openSky() { return false; }
            public float enclosure() { return 1; }
            public float precipitation() { return 0; }
            public float firstHitMeanMeters() { return 4; }
            public float bounceSegmentMeanMeters() { return 6; }
            public float meanReflectivity() { return .75f; }
            public float reachableFraction() { return 1; }
            public int tapCount() { return n; }
            public float[] tapDelaysSec() { return delays; }
            public float[] tapGains() { return gains; }
            public float[] tapHighRatios() { return high; }
            public float[] tapPans() { return view.pans; }
            public AcousticRayField.View reflectionView() { return view; }
            public EnergyField bandHistogram() { return stats.histogram; }
        }, 1).withTransition(.18f);
    }

    @Test void verticalArrivalsKeepBothEarsAndTurnWithTheWall() {
        float[] x = {1, 1, 0, 0}, y = {0, -10, 0, 0}, z = {0, 0, -1, 1};
        var a = reflect(x, y, z, 0, RoomOpenings.Flow.NONE);
        var b = reflect(x, y, z, (float) Math.PI, RoomOpenings.Flow.NONE);
        assertEquals(1, a.lateral[0], 1e-6);
        assertEquals(-1, b.lateral[0], 1e-6);
        assertTrue(a.lateral[1] < .1 && a.lateral[1] > 0);
        assertTrue(a.tapGainL[0] > 0 && a.tapGainL[0] < a.tapGainR[0]);
        assertTrue(a.tapHighRatio[2] > a.tapHighRatio[3]);
        assertTrue(b.tapHighRatio[2] < b.tapHighRatio[3]);
    }

    @Test void strongestReflectionHasPhysicalTimeDifferenceAndFarEarShadow() {
        var plan = reflect(new float[]{1}, new float[]{0}, new float[]{0}, 0, RoomOpenings.Flow.NONE);
        var early = new EarlyReflections();
        early.rebuild(RATE);
        early.update(plan);
        float[] out = new float[2];
        int l = -1, r = -1;
        double left = 0, right = 0;
        for (int i = 0; i < 650; i++) {
            early.process(i == 0 ? 1 : 0, i == 0 ? 1 : 0, out);
            if (out[0] > 0 && l < 0) l = i;
            if (out[1] > 0 && r < 0) r = i;
            left += out[0];
            right += out[1];
        }
        assertEquals(480, r);
        assertEquals((int) (RATE * DirectPath.earDelaySeconds(1)), l - r);
        assertEquals(plan.tapGainL[0], left, 1e-6);
        assertEquals(plan.tapGainR[0], right, 1e-6);
    }

    @Test void diffusePathsConserveBothEarEnergiesAndRejectOppositeArrivals() {
        float[] x = new float[12], y = new float[12], z = new float[12];
        Arrays.fill(x, 1);
        x[11] = -1;
        var plan = reflect(x, y, z, 0, RoomOpenings.Flow.NONE);
        assertEquals(8, plan.lateral.length);
        assertEquals(10, plan.tapCount);
        assertEquals(.05 * Math.sqrt(3), plan.tapGainR[8], 1e-6);
        assertEquals(.05, plan.tapGainL[9], 1e-6);
        double energy = 0;
        for (int i = 0; i < plan.tapCount; i++) {
            energy += plan.tapGainL[i] * plan.tapGainL[i] + plan.tapGainR[i] * plan.tapGainR[i];
        }
        assertEquals(12 * .05 * .05, energy, 1e-6);
    }

    @Test void coupledReturnIsDelayedAndDisappearsWhenSealed() {
        float[] empty = new float[0];
        var open = reflect(empty, empty, empty, 0, new RoomOpenings.Flow(0, .1f, .686f, 0));
        var sealed = reflect(empty, empty, empty, 0, RoomOpenings.Flow.NONE);
        var delay = new TailPredelay();
        delay.rebuild(RATE);
        for (var plan : new RoomPlan[]{open, sealed}) {
            delay.update(plan);
            for (int i = 0; i < RATE; i++) delay.process(0, 0);
            double sum = 0;
            int second = -1;
            for (int i = 0; i < RATE / 5; i++) {
                delay.process(i == 0 ? 1 : 0, 0);
                if (i > plan.predelaySec * RATE + 2 && delay.left > 1e-6 && second < 0) second = i;
                sum += delay.left;
                assertEquals(0f, delay.right);
            }
            assertEquals(1, sum, .001);
            if (plan == open) assertEquals((plan.predelaySec + .04) * RATE, second, 1);
            else assertEquals(-1, second);
        }
    }

    private static RoomPlan space(float decay, float delay) {
        return new RoomPlan(20000, .5f, 1, 1, delay, decay, .28f, decay, decay * .7f, 1, null, null, null);
    }

    @Test void oldRoomRingsThroughRapidCrossingsAndFlushClearsBothNetworks() {
        var tails = new RoomTails();
        tails.rebuild(RATE);
        var cave = space(3, .028f);
        var tunnel = space(.22f, .005f);
        var outside = RoomPlan.idle();
        float[] out = new float[2];
        double residual = 0;
        for (int block = 0; block < 450; block++) {
            var plan = block < 25 || block >= 120 && block < 160 ? cave : block < 240 ? tunnel : outside;
            tails.update(plan, plan.wet, .01f, 64);
            for (int f = 0; f < 64; f++) {
                float in = block == 0 && f == 0 ? 1 : 0;
                tails.process(in, in, out);
                if (block > 300) residual += out[0] * out[0] + out[1] * out[1];
            }
        }
        assertTrue(residual > 1e-7, "洞穴的脉冲应跨过短矿道与出口");
        tails.flush();
        assertFalse(tails.hasOutput());
        // FDN 内部为防非正规数持续加 1e-20，逐样本与全新网络精确对照。
        var fresh = new RoomTails();
        fresh.rebuild(RATE);
        float[] expected = new float[2];
        for (int block = 0; block < 400; block++) {
            tails.update(block < 50 ? tunnel : cave, .5f, .01f, 64);
            fresh.update(block < 50 ? tunnel : cave, .5f, .01f, 64);
            for (int f = 0; f < 64; f++) {
                tails.process(0, 0, out);
                fresh.process(0, 0, expected);
                assertArrayEquals(expected, out);
            }
        }
        for (int block = 0; block < 1300; block++) {
            tails.update(outside, 0, .01f, 64);
            for (int f = 0; f < 64; f++) tails.process(0, 0, out);
        }
        assertFalse(tails.hasOutput());
    }
}
