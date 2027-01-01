package com.muoniumplayer.core.ncm.music.acoustics;

import com.muoniumplayer.core.ncm.music.acoustics.AcousticPassage.Material;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticPassage.Point;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticPassage.Route;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticPassage.Transmission;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AcousticPassageTest {
    private static final Point SOURCE = new Point(.5, 1.5, .5);
    private static final Point EAR = new Point(6.5, 1.5, .5);

    private static AcousticPassage panel(Material type, double thick) {
        AcousticPassage p = new AcousticPassage(SOURCE, EAR);
        p.cell(3, 1, 0, type);
        p.box(0, 0, 0, thick, 1, 1);
        return p;
    }

    @Test
    void rotatingADoorClearsTheActualRayAndAPaneIsNotStone() {
        var door = panel(Material.WOOD, 3.0 / 16).transmission();
        var pane = panel(Material.GLASS, .125).transmission();
        var stone = panel(Material.MASONRY, 1).transmission();
        var open = new AcousticPassage(SOURCE, EAR);
        open.cell(3, 1, 0, Material.WOOD);
        open.box(0, 0, 0, 1, 1, 3.0 / 16);
        assertEquals(1, open.transmission().amplitude());
        assertFalse(open.transmission().needsSearch());
        assertTrue(door.needsSearch());
        assertTrue(door.amplitude() > stone.amplitude() && door.amplitude() < pane.amplitude());
        assertTrue(door.cutoff() > stone.cutoff() && door.cutoff() < pane.cutoff());
        assertEquals(.01, stone.amplitude(), 1e-8);
    }

    @Test
    void obliqueAndSplitBoxesUseActualThickness() {
        var split = panel(Material.MASONRY, .25);
        split.box(.25, 0, 0, 1, 1, 1);
        assertEquals(40, split.transmission().lossDb(), 1e-6);
        split.cell(4, 1, 0, Material.MASONRY);
        split.box(0, 0, 0, 1, 1, 1);
        assertEquals(66, split.transmission().lossDb(), 1e-6);
        var diagonal = new AcousticPassage(new Point(0, .5, 0), new Point(3, .5, 3));
        diagonal.cell(1, 0, 1, Material.MASONRY);
        diagonal.box(0, 0, 0, 1, 1, 1);
        assertEquals(14 + 26 * Math.sqrt(2), diagonal.transmission().lossDb(), 1e-6);
    }

    // 墙沿 X 占据两格，唯一的洞口在 Z=1..2。每次都实际裁剪三段，不允许穿墙。
    private static boolean clear(Point a, Point b, boolean open) {
        var p = new AcousticPassage(a, b);
        p.cell(3, 0, 0, Material.MASONRY);
        p.box(0, -20, -20, 2, 20, open ? 1 : 20);
        p.box(0, -20, 2, 2, 20, 20);
        return p.transmission().lossDb() == 0;
    }

    private static AcousticPassage wall() {
        AcousticPassage p = panel(Material.MASONRY, 1);
        p.cell(4, 1, 0, Material.MASONRY);
        p.box(0, 0, 0, 1, 1, 1);
        return p;
    }

    @Test
    void twoCornersRequireAllLegsAndDisappearWhenSealed() {
        var p = wall();
        int[] calls = {0};
        Route route = p.search((a, b) -> {
            calls[0]++;
            return clear(a, b, true);
        });
        assertNotNull(route);
        assertTrue(route.twoCorners());
        assertTrue(route.launch().x() < 3 && route.arrival().x() > 5);
        assertTrue(route.meters() > 6 && route.excess() <= 8);
        assertTrue(calls[0] <= 63);
        assertNull(p.search((a, b) -> clear(a, b, false)));
        // 模拟仅中间一段跨过未知区段。
        assertNull(p.search((a, b) -> clear(a, b, true) && !(a.x() < 3 && b.x() > 5)));
        assertNotNull(p.search((a, b) -> clear(a, b, true)));
    }

    @Test
    void staggeredMineUsesTheCrossPassage() {
        Point ear = new Point(8.5, 1.5, 4.5);
        var barrier = staggeredWalls(SOURCE, ear);
        Route route = barrier.search((a, b) -> staggeredWalls(a, b).transmission().lossDb() == 0);
        assertNotNull(route);
        assertTrue(route.twoCorners());
        assertEquals(4.5, route.launch().x(), 1e-6);
        assertEquals(4.5, route.arrival().x(), 1e-6);
        assertEquals(12, route.meters(), 1e-6);
        assertEquals(180, route.bend(), 1e-6);
    }

    private static AcousticPassage staggeredWalls(Point a, Point b) {
        AcousticPassage p = new AcousticPassage(a, b);
        p.cell(0, 0, 0, Material.MASONRY);
        p.box(-20, -20, 1, 4, 20, 20);
        p.box(5, -20, -20, 20, 20, 4);
        return p;
    }

    @Test
    void selectedPathKeepsLaunchArrivalDelayAndSpectrumTogether() {
        var p = wall();
        Route route = p.search((a, b) -> clear(a, b, true));
        assertNotNull(route);
        RoomPlan through = scene(p.transmission(), null);
        RoomPlan viaDoor = scene(p.transmission(), route).withTransition(.3f);
        RoomPlan open = scene(new Transmission(0, 0), null);
        assertTrue(viaDoor.diffracted);
        assertEquals(route.launch(), viaDoor.launch);
        assertEquals(route.arrival().x(), viaDoor.speakerX);
        assertEquals(route.meters(), viaDoor.directPathMeters, 1e-5);
        assertEquals(route.amplitude(), viaDoor.directGain, 1e-6);
        assertEquals(route.cutoff(), viaDoor.directCutoffHz, 1e-6);
        assertTrue(viaDoor.directGain > through.directGain && viaDoor.directGain < open.directGain);
        assertTrue(viaDoor.wet > through.wet && viaDoor.wet < open.wet);
        RoomPlan pane = scene(panel(Material.GLASS, .125).transmission(), route);
        assertFalse(pane.diffracted);
        assertNull(pane.launch);
        assertEquals(6, pane.directPathMeters);
        assertEquals(.5, pane.speakerX);
    }

    private static RoomPlan scene(Transmission barrier, Route route) {
        return SceneResponse.respond(new ListenerSample() {
            public boolean submerged() { return false; }
            public boolean openSky() { return false; }
            public float enclosure() { return 1; }
            public float precipitation() { return 0; }
            public float firstHitMeanMeters() { return 4; }
            public float bounceSegmentMeanMeters() { return 5; }
            public float meanReflectivity() { return 1; }
            public float reachableFraction() { return 0; }
            public int tapCount() { return 0; }
            public float[] tapDelaysSec() { return new float[0]; }
            public float[] tapGains() { return new float[0]; }
            public float[] tapPans() { return new float[0]; }
            public EnergyField bandHistogram() { return new EnergyField(); }
            public boolean hasDirectSource() { return true; }
            public float directDistanceMeters() { return 6; }
            public double speakerX() { return .5; }
            public Transmission transmission() { return barrier; }
            public Route passage() { return route; }
            public boolean hasDiffraction() { return route != null; }
            public double diffractionEdgeX() { return route.arrival().x(); }
            public double diffractionEdgeY() { return route.arrival().y(); }
            public double diffractionEdgeZ() { return route.arrival().z(); }
        }, 1);
    }
}
