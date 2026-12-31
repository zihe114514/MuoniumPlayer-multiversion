package com.muoniumplayer.render.skija;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HudRegionsTest {
    private static final float[] IDENTITY = {1,0,0, 0,1,0, 0,0,1};

    @Test
    void transformsRoundOutAndFlipExactlyOnce() {
        HudRegions r = new HudRegions();
        r.reset(200, 100);
        r.include(new float[]{2,0,1, 0,3,10, 0,0,1}, -.4, .25, 40.5, 10, 2);
        assertEquals(1, r.size(200, 100));
        assertEquals(0, r.x(0));
        assertEquals(84, r.width(0));
        assertEquals(8, r.y(0));
        assertEquals(35, r.height(0));
        assertEquals(57, r.bottomUpY(0));
        assertEquals(0, r.size(201, 100));
    }

    @Test
    void aBridgeMergesPreviouslyDisjointOverlaysWithoutDoubleBlending() {
        HudRegions base = new HudRegions(), island = new HudRegions();
        base.reset(500, 500);
        island.reset(500, 500);
        base.include(IDENTITY, 0, 0, 10, 10, 0);
        base.include(IDENTITY, 20, 0, 10, 10, 0);
        base.include(IDENTITY, 0, 400, 100, 20, 0);
        island.include(IDENTITY, 5, 5, 20, 10, 0);
        base.union(island);
        assertEquals(2, base.size(500, 500));
        assertEquals(30 * 15 + 100 * 20, base.width(0)*base.height(0)+base.width(1)*base.height(1));
        assertEquals(1, island.size(500, 500));
    }

    @Test
    void replayUsesSealedCoordinatesAndRejectsUntrackedDraws() {
        HudRegions source = new HudRegions(), out = new HudRegions();
        source.reset(150, 80);
        source.include(new float[]{2,0,30, 0,2,10, 0,0,1}, 2, 3, 10, 10, 3);
        int[] generation = {1};
        for (String mode : new String[]{"valid", "untracked", "resize", "missing"}) {
            int w = mode.equals("resize") ? 152 : 150;
            out.begin(w, 80, generation[0], () -> generation[0], () -> fail("must not transform twice"));
            if (mode.equals("untracked")) ++generation[0];
            if (mode.equals("missing")) source.reset(150, 80);
            HudRegions.recordedItem(source);
            ++generation[0];
            HudRegions.endItem();
            out.finish();
            if (mode.equals("valid")) {
                assertEquals(1, out.size(w, 80));
                assertEquals(31, out.x(0));
                assertEquals(13, out.y(0));
                assertEquals(26, out.width(0));
                assertEquals(26, out.height(0));
            } else assertEquals(0, out.size(w, 80), mode);
        }
    }

    @Test
    void uncertainTransformsExcessiveAreaAndFragmentationFallBack() {
        HudRegions r = new HudRegions();
        for (float[] bad : new float[][]{null, {1,0,Float.NaN,0,1,0,0,0,1}, {1,.1f,0,0,1,0,0,0,1}}) {
            r.reset(100,100);
            r.include(IDENTITY, 0,0,1,1,0);
            r.include(bad, 1,1,1,1,0);
            assertEquals(0, r.size(100,100));
        }
        r.reset(100,100);
        r.include(IDENTITY, 0,0,100,75,0);
        assertEquals(0, r.size(100,100));
        r.reset(100,100);
        for (int i=0;i<5;i++) r.include(IDENTITY, i*10,0,1,1,0);
        assertEquals(0, r.size(100,100));
    }

    @Test
    void onlyAccountedWritesAreEligibleAndAnAbortedScopeCannotLeak() {
        HudRegions r = new HudRegions();
        int[] generation = {1};
        for (String reason : new String[]{"before","after","interrupted","abort","ok"}) {
            r.begin(100, 100, generation[0], () -> generation[0], () -> IDENTITY);
            if ("before".equals(reason)) generation[0]++;
            HudRegions.item(4,4,10,10,1);
            generation[0]++;
            if (!"interrupted".equals(reason)) HudRegions.endItem();
            if ("after".equals(reason)) generation[0]++;
            if ("abort".equals(reason)) r.abort();
            else r.finish();
            assertEquals("ok".equals(reason) ? 1 : 0, r.size(100,100), reason);
        }
    }
}
