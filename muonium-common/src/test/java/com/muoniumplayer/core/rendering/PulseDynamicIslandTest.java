package com.muoniumplayer.core.rendering;

import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.automix.ui.AutomixTransitionAnimation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PulseDynamicIslandTest {
    @Test
    void shortTapsKeepTheirFeedbackAndRepeatedTapsContinueFromTheCurrentValue() {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        assertEquals(0, renderer.controlPress(3, 1000));
        renderer.tapControl(3, 1010);
        assertTrue(renderer.controlPress(3, 1050) > .9);
        double before = renderer.controlPress(3, 1150);
        renderer.tapControl(3, 1150);
        assertEquals(before, renderer.controlPress(3, 1150), 1e-9);
        for (long now = 1160; now <= 1700; now += 10) renderer.controlPress(3, now);
        assertEquals(0, renderer.controlPress(3, 1800), 1e-9);
        renderer.reset();
        assertEquals(0, renderer.controlPress(3, 1810));
    }

    @Test
    void playbackAndScrubbingReverseContinuouslyWithoutChangingTheSurface() {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        assertEquals(1, renderer.playback(true, 1000));
        renderer.playback(false, 1010);
        assertTrue(renderer.playback(false, 1160) < .1);
        double before = renderer.playback(false, 1170);
        assertEquals(before, renderer.playback(true, 1170), 1e-9);
        for (long now = 1171; now < 1600; now++) {
            double value = renderer.playback((now / 45) % 2 == 0, now);
            assertTrue(value >= 0 && value <= 1);
        }
        assertEquals(0, renderer.scrubbing(false, 2000));
        renderer.scrubbing(true, 2010);
        assertTrue(renderer.scrubbing(true, 2160) > .9);
        before = renderer.scrubbing(true, 2170);
        assertEquals(before, renderer.scrubbing(false, 2170), 1e-9);
        assertTrue(renderer.scrubbing(false, 2250) > 0);
        assertEquals(0, renderer.scrubbing(false, 3170), .0001);
        assertEquals(0, renderer.sizeProgress(3170, true));
        assertEquals(0, renderer.sizeProgress(3170, false));
    }

    @Test
    void expansionGrowsDirectlyAndReversesWithoutResettingPositionOrVelocity() {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        boolean enabled = HudConfig.dynamicIslandEnabled, expand = HudConfig.islandHoverExpand;
        int trigger = HudConfig.islandExpandTrigger;
        try {
            HudConfig.dynamicIslandEnabled = HudConfig.islandHoverExpand = true;
            HudConfig.islandExpandTrigger = 0;
            renderer.tickExpansion(true, false, true, 1000, null, null);
            for (long now = 1000; now <= 1540; now += 5) {
                assertTrue(renderer.sizeProgress(now, true) >= 0 && renderer.sizeProgress(now, true) < 1.03);
                assertTrue(renderer.sizeProgress(now, false) >= 0 && renderer.sizeProgress(now, false) < 1.03);
            }
            assertTrue(renderer.openness(1260) > .99);
            assertTrue(renderer.sizeProgress(1320, true) > 1);
            assertEquals(1, renderer.openness(1900));
            double width = renderer.sizeProgress(1160, true), height = renderer.sizeProgress(1160, false);
            double content = renderer.expandedVisibility(1160);
            renderer.tickExpansion(false, false, true, 1160, null, null);
            assertEquals(width, renderer.sizeProgress(1160, true), 1e-9);
            assertEquals(height, renderer.sizeProgress(1160, false), 1e-9);
            assertEquals(content, renderer.expandedVisibility(1160), 1e-9);
            assertEquals(0, renderer.openness(2100));
            renderer.tickExpansion(true, false, true, 1700, null, null);
            assertEquals(1, renderer.openness(2600));
            renderer.collapse();
            renderer.tickExpansion(true, false, true, 2300, null, null);
            assertEquals(0, renderer.sizeProgress(3200, true));
            renderer.tickExpansion(true, false, true, 2800, null, null);
            assertEquals(0, renderer.openness(3700));
            renderer.tickExpansion(false, false, true, 2900, null, null);
            renderer.tickExpansion(true, false, true, 3000, null, null);
            assertEquals(1, renderer.openness(3900));
        } finally {
            HudConfig.dynamicIslandEnabled = enabled;
            HudConfig.islandHoverExpand = expand;
            HudConfig.islandExpandTrigger = trigger;
        }
    }

    @Test
    void rapidReversalsPreserveBothPositionAndSpeed() {
        PulseDynamicIsland.Expansion motion = new PulseDynamicIsland.Expansion();
        motion.snap(0, 1000);
        for (int i = 0; i < 30; i++) {
            long now = 1000 + i * 47;
            double position = motion.at(now), velocity = motion.velocityAt(now);
            motion.to(i % 2 == 0 ? 1 : 0, now, i % 2 == 0 ? .387 : .479, i % 2 == 0 ? .792 : .894, 0);
            assertEquals(position, motion.at(now), 1e-12);
            assertEquals(velocity, motion.velocityAt(now), 1e-12);
            assertTrue(motion.at(now + 16) >= -.03 && motion.at(now + 16) <= 1.03);
        }
        assertEquals(0, motion.at(1000 + 29 * 47 + 1000));
        assertEquals(0, motion.velocityAt(1000 + 29 * 47 + 1000));
    }

    @Test
    void openingAndInterruptedTracksMatchUpstreamSamples() throws Exception {
        boolean enabled = HudConfig.dynamicIslandEnabled, expand = HudConfig.islandHoverExpand;
        int trigger = HudConfig.islandExpandTrigger;
        try {
            HudConfig.dynamicIslandEnabled = HudConfig.islandHoverExpand = true;
            HudConfig.islandExpandTrigger = 0;
            String scenario = "";
            PulseDynamicIsland renderer = null;
            boolean opening = false;
            for (String line : java.nio.file.Files.readString(com.muoniumplayer.testsupport.ProjectPaths.repoRoot().resolve("muonium-common/src/test/resources/islandcn-motion.csv")).split("\n")) {
                if (line.startsWith("scenario,")) continue;
                String[] fields = line.strip().split(",");
                if (!scenario.equals(fields[0])) {
                    scenario = fields[0];
                    renderer = new PulseDynamicIsland();
                }
                long now = Long.parseLong(fields[1]);
                if (scenario.equals("normal")) opening = now < 2100;
                else if (now == 1000 || now == 1220 || now == 1260 || now == 1400 || now == 1550 || now == 1720) opening = true;
                else if (now == 1160 || now == 1230 || now == 1350 || now == 1510 || now == 1700 || now == 1900) opening = false;
                renderer.tickExpansion(opening, false, true, now, null, null);
                double[] actual = {renderer.sizeProgress(now, true), renderer.sizeProgress(now, false),
                        renderer.cornerProgress(now), renderer.expandedVisibility(now), renderer.titleVisibility(now)};
                for (int i = 0; i < actual.length; i++) assertEquals(Double.parseDouble(fields[i + 2]), actual[i], .00011,
                        scenario + " at " + now + " channel " + i);
            }
        } finally {
            HudConfig.dynamicIslandEnabled = enabled;
            HudConfig.islandHoverExpand = expand;
            HudConfig.islandExpandTrigger = trigger;
        }
    }

    @Test
    void secondaryActivityHasNoDefaultAndRetargetsWithoutLosingItsOwner() {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        DownloadDynamicIsland.SecondaryActivity saved = DownloadDynamicIsland.secondaryActivity();
        try {
            if (saved != null) DownloadDynamicIsland.clearSecondaryActivity(saved.key());
            assertEquals(0, renderer.tickSecondary(1000));
            DownloadDynamicIsland.setSecondaryActivity("session", "mic-vocal", 0xFFFF453A, null);
            assertEquals(0, renderer.tickSecondary(1010));
            assertTrue(renderer.secondaryProgress(1250) > 1);
            assertEquals(1, renderer.secondaryProgress(1610), 1e-9);
            DownloadDynamicIsland.clearSecondaryActivity("stale-session");
            assertEquals("session", DownloadDynamicIsland.secondaryActivity().key());
            double before = renderer.secondaryProgress(1140);
            DownloadDynamicIsland.clearSecondaryActivity("session");
            assertEquals(before, renderer.tickSecondary(1140), 1e-9);
            assertEquals(0, renderer.secondaryProgress(1560));
            assertNull(DownloadDynamicIsland.secondaryActivity());
        } finally {
            DownloadDynamicIsland.clearSecondaryActivity("session");
            if (saved != null) DownloadDynamicIsland.setSecondaryActivity(saved.key(), saved.icon(), saved.color(), saved.onActivate());
            renderer.reset();
        }
    }

    @Test
    void expandedControlsAndSeekEndpointsMatchReferenceLayout() {
        assertEquals(1, PulseDynamicIsland.targetAt(176, 105));
        assertEquals(2, PulseDynamicIsland.targetAt(39, 142));
        assertEquals(3, PulseDynamicIsland.targetAt(107, 142));
        assertEquals(4, PulseDynamicIsland.targetAt(176, 142));
        assertEquals(5, PulseDynamicIsland.targetAt(245, 142));
        assertEquals(6, PulseDynamicIsland.targetAt(311, 147));
        assertEquals(0, PulseDynamicIsland.targetAt(110, 48));
        assertEquals(0, PulseDynamicIsland.seekFraction(-100));
        assertEquals(.5, PulseDynamicIsland.seekFraction(173));
        assertEquals(1, PulseDynamicIsland.seekFraction(500));
    }

    @Test
    void bothStylesKeepStableIdsAndRemovedIdsMigrate() {
        assertArrayEquals(new DownloadDynamicIsland.DynamicIslandStyle[]{
                        DownloadDynamicIsland.DynamicIslandStyle.CLASSIC_CARD, DownloadDynamicIsland.DynamicIslandStyle.PULSE},
                DownloadDynamicIsland.DynamicIslandStyle.values());
        assertEquals(DownloadDynamicIsland.DynamicIslandStyle.CLASSIC_CARD, DownloadDynamicIsland.DynamicIslandStyle.fromId(8));
        for (int id : new int[]{-1, 0, 1, 2, 3, 4, 5, 6, 7, 9, 100}) {
            assertEquals(DownloadDynamicIsland.DynamicIslandStyle.PULSE,
                    DownloadDynamicIsland.DynamicIslandStyle.fromId(id));
        }
        assertFalse(DownloadDynamicIsland.needsMusicCardBackdrop());
        assertFalse(AutomixTransitionAnimation.hasStandaloneOverlay());
    }

    @Test
    void classicControlsUseTheHistoricalGeometry() {
        assertEquals(336, ClassicMusicIsland.WIDTH);
        assertEquals(148, ClassicMusicIsland.HEIGHT);
        assertEquals(1, ClassicMusicIsland.targetAt(168, 78));
        double[] controls = {38, 104, 168, 232, 298};
        for (int i = 0; i < controls.length; i++) assertEquals(i + 2, ClassicMusicIsland.targetAt(controls[i], 113));
        assertEquals(0, ClassicMusicIsland.targetAt(105, 29));
        assertEquals(0, ClassicMusicIsland.targetAt(-1, 113));
        assertEquals(0, ClassicMusicIsland.targetAt(337, 113));
        assertEquals(0, ClassicMusicIsland.seekFraction(47));
        assertEquals(.5, ClassicMusicIsland.seekFraction(168));
        assertEquals(1, ClassicMusicIsland.seekFraction(289));
    }

    @Test
    void switchingStyleCancelsExpandedInputAndUsesTheMatchingGeometry() {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        int saved = HudConfig.dynamicIslandStyle;
        boolean enabled = HudConfig.dynamicIslandEnabled, hover = HudConfig.islandHoverExpand;
        int trigger = HudConfig.islandExpandTrigger;
        try {
            HudConfig.dynamicIslandEnabled = HudConfig.islandHoverExpand = true;
            HudConfig.islandExpandTrigger = 0;
            HudConfig.dynamicIslandStyle = 9;
            renderer.tickExpansion(true, false, true, 1000, null, null);
            assertEquals(1, renderer.openness(2000));
            HudConfig.dynamicIslandStyle = 8;
            renderer.syncStyle();
            assertEquals(0, renderer.openness(2000));
            assertFalse(renderer.hasCapture());
            assertEquals("经典音乐卡", DownloadDynamicIsland.getStyleName());
            assertEquals(336, PulseDynamicIsland.designWidth());
            assertEquals(148, PulseDynamicIsland.designHeight());
            assertEquals(1, PulseDynamicIsland.selectedTargetAt(168, 78));
            assertEquals(.5, PulseDynamicIsland.selectedSeekFraction(168));
            HudConfig.dynamicIslandStyle = 9;
            renderer.syncStyle();
            assertEquals("律动胶囊", DownloadDynamicIsland.getStyleName());
            assertEquals(352, PulseDynamicIsland.designWidth());
            assertEquals(175, PulseDynamicIsland.designHeight());
            assertEquals(0, PulseDynamicIsland.selectedTargetAt(168, 78));
        } finally {
            HudConfig.dynamicIslandStyle = saved;
            HudConfig.dynamicIslandEnabled = enabled;
            HudConfig.islandHoverExpand = hover;
            HudConfig.islandExpandTrigger = trigger;
            renderer.reset();
        }
    }

    @Test
    void coverSwitchFollowsRecordedWidthsAndSettlesAfterTheFlip() {
        long[] times = {0, 38, 76, 114, 133, 152, 190, 227, 284, 322, 379, 493, 644, 758};
        int[] widths = {198, 194, 177, 136, 106, 35, 38, 103, 178, 192, 198, 193, 195, 198};
        for (int i = 0; i < times.length; i++) {
            assertEquals(widths[i], 198 * Math.cos(Math.toRadians(PulseDynamicIsland.coverAngle(times[i]))), 1);
        }
        assertEquals(0, PulseDynamicIsland.coverFlash(0));
        assertEquals(0, PulseDynamicIsland.coverFlash(169));
        assertTrue(PulseDynamicIsland.coverFlash(190) > .3);
        assertTrue(PulseDynamicIsland.coverFlash(208) > .3);
        assertEquals(.154, PulseDynamicIsland.coverFlash(379), 1e-9);
        assertEquals(0, PulseDynamicIsland.coverFlash(550), 1e-9);
        assertEquals(0, PulseDynamicIsland.coverMix(170));
        assertEquals(1, PulseDynamicIsland.coverMix(379));
        assertEquals(.532, PulseDynamicIsland.coverBlur(133), 1e-9);
        assertEquals(0, PulseDynamicIsland.coverBlur(190));
        assertTrue(PulseDynamicIsland.coverBlur(208) > PulseDynamicIsland.coverBlur(133));
        assertTrue(PulseDynamicIsland.coverBlur(550) > PulseDynamicIsland.coverBlur(700));
        assertEquals(0, PulseDynamicIsland.coverBlur(PulseDynamicIsland.COVER_DURATION));
        assertEquals(0, PulseDynamicIsland.coverAngle(0));
        assertEquals(-90, PulseDynamicIsland.coverAngle(170), 1e-9);
        assertEquals(0, PulseDynamicIsland.coverAngle(379), 1e-9);
        assertTrue(PulseDynamicIsland.coverAngle(493) > 12);
        assertEquals(0, PulseDynamicIsland.coverAngle(PulseDynamicIsland.COVER_DURATION), 1e-9);
    }

    @Test
    void coverWaitsForArtworkAndRapidSkippingRetainsTheVisibleCover() throws Exception {
        PulseDynamicIsland renderer = new PulseDynamicIsland();
        Location first = Location.of("music/first/cover.png"), second = Location.of("music/second/cover.png");
        Location third = Location.of("music/third/cover.png");
        renderer.acceptCover("first", first, true, 1000);
        assertEquals(Long.MIN_VALUE, value(renderer, "coverChangedAt"));
        renderer.acceptCover("second", second, false, 1500);
        assertEquals(first, value(renderer, "coverLocation"));
        renderer.acceptCover("second", second, true, 2000);
        assertEquals(first, value(renderer, "previousCoverLocation"));
        assertEquals(2000L, value(renderer, "coverChangedAt"));
        renderer.acceptCover("second", second, true, 2030);
        assertEquals(2000L, value(renderer, "coverChangedAt"));
        renderer.acceptCover("third", third, true, 2050);
        assertEquals(first, value(renderer, "previousCoverLocation"));
        assertEquals(2000L, value(renderer, "coverChangedAt"));
        renderer.acceptCover("first", first, true, 2400);
        assertEquals(third, value(renderer, "coverLocation"));
        assertEquals(2000L, value(renderer, "coverChangedAt"));
        renderer.acceptCover("first", first, true, 3200);
        assertEquals(third, value(renderer, "previousCoverLocation"));
        renderer.reset();
        assertNull(value(renderer, "coverLocation"));
        assertNull(value(renderer, "previousCoverLocation"));
    }

    private static Object value(PulseDynamicIsland renderer, String name) throws Exception {
        java.lang.reflect.Field field = PulseDynamicIsland.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(renderer);
    }

    @Test
    void masterCurveIsBoundedMonotonicAndHasExactEndpoints() {
        assertEquals(0, PulseDynamicIsland.curve(-1));
        assertEquals(1, PulseDynamicIsland.curve(2));
        double previous = 0;
        for (int i = 0; i <= 1000; i++) {
            double next = PulseDynamicIsland.curve(i / 1000.0);
            assertTrue(next >= previous && next <= 1);
            previous = next;
        }
    }

    @Test
    void retargetingKeepsPositionAndUsesElapsedTime() {
        PulseDynamicIsland.Motion motion = new PulseDynamicIsland.Motion();
        motion.snap(0, 0);
        motion.to(1, 0, 200);
        double midway = motion.at(100);
        assertEquals(PulseDynamicIsland.curve(.5), midway, 1e-9);
        assertEquals(midway, motion.to(0, 100, 200), 1e-9);
        assertEquals(midway * (1 - PulseDynamicIsland.curve(.5)), motion.at(200), 1e-9);
        assertEquals(0, motion.at(300), 1e-9);
        assertEquals(0, motion.at(1000), 1e-9);
    }

    @Test
    void spectralFloorsRejectNoiseAndAllSixBarsCanReachFullHeight() {
        for (int band = 0; band < 6; band++) {
            assertEquals(0, PulseDynamicIsland.level(0, band));
            assertTrue(PulseDynamicIsland.level(.7, band) > PulseDynamicIsland.level(.4, band));
            assertEquals(1, PulseDynamicIsland.level(1, band));
            assertEquals(1, PulseDynamicIsland.level(2, band));
            assertEquals(0, PulseDynamicIsland.level(-1, band));
        }
    }
}
