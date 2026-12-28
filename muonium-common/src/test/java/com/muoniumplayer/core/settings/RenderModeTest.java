package com.muoniumplayer.core.settings;

import com.google.gson.JsonObject;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.render.d3d12.RenderMode;
import java.util.Arrays;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RenderModeTest {
    private final String backend = RenderMode.key();
    private final int fps = RenderMode.fps();

    @AfterEach
    void restore() {
        RenderMode.stopped();
        RenderMode.load(backend, fps);
    }

    @Test
    void rendererIsLocalOnlyAndDoesNotTravelWithPresets() {
        var page = Arrays.stream(HudSettingsModel.categories())
                .filter(category -> category.title.equals("渲染方式")).findFirst().orElseThrow();
        var controls = page.groups[0].entries;
        controls[0].setChoice("跟随游戏");
        assertFalse(RenderMode.requested());
        assertFalse(controls[1].isVisible());
        controls[0].setChoice("Direct3D 12");
        if (!RenderMode.windowsX64()) {
            assertEquals("host", HudConfig.localSnapshot().get("renderBackend").getAsString());
            assertFalse(controls[1].isVisible());
            assertFalse(HudConfig.toJson().has("renderBackend"));
            assertFalse(HudConfig.toJson().has("dx12Fps"));
            return;
        }
        assertTrue(controls[1].isVisible());
        controls[1].setChoice("90 FPS");
        JsonObject local = HudConfig.localSnapshot();
        assertEquals("dx12", local.get("renderBackend").getAsString());
        assertEquals(90, local.get("dx12Fps").getAsInt());
        JsonObject preset = HudConfig.toJson();
        assertFalse(preset.has("renderBackend"));
        assertFalse(preset.has("dx12Fps"));
        RenderMode.load("host", 60);
        HudConfig.applyJson(local);
        assertEquals("host", RenderMode.key());
        assertEquals(60, RenderMode.fps());
        RenderMode.load(local.get("renderBackend").getAsString(), local.get("dx12Fps").getAsInt());
        assertEquals("Direct3D 12", controls[0].getValueText());
        assertEquals("90 FPS", controls[1].getValueText());
        if (RenderMode.eligible()) {
            RenderMode.running(1280, 720, false);
            var info = page.groups[1].entries;
            assertTrue(info[0].getValueText().contains("1280 × 720"));
            assertTrue(info[2].getValueText().contains("独立线程"));
            RenderMode.fallback(new IllegalStateException(new UnsatisfiedLinkError("ABI mismatch")));
            assertTrue(info[0].getValueText().contains("未启用"));
            assertTrue(info[2].getValueText().contains("不匹配"));
        }
    }

    @Test
    void backendListKeepsUnsupportedChoicesVisibleButCannotActivateThem() {
        var controls = Arrays.stream(HudSettingsModel.categories())
                .filter(category -> category.title.equals("渲染方式")).findFirst().orElseThrow().groups[0].entries;
        var option = controls[0];
        assertArrayEquals(new String[]{"跟随游戏", "Direct3D 12", "Vulkan"}, option.getChoices());
        assertFalse(option.isLocked());
        assertTrue(option.isChoiceEnabled("跟随游戏"));
        assertEquals(!RenderMode.windowsX64(), option.hasChoiceLimit());
        for (var mode : new RenderMode.Backend[]{RenderMode.Backend.DX12, RenderMode.Backend.VULKAN}) {
            assertEquals(RenderMode.windowsX64(), option.isChoiceEnabled(mode.label));
            RenderMode.load(mode.key, 120);
            assertEquals(RenderMode.windowsX64() ? mode : RenderMode.Backend.HOST, RenderMode.selected());
            if (!RenderMode.windowsX64()) {
                assertEquals("仅 Windows x64", option.choiceLimitHint());
                option.setChoice(mode.label);
                option.activate();
                RenderMode.select(mode);
                assertEquals("跟随游戏", option.getValueText());
                assertFalse(controls[1].isVisible());
                assertFalse(RenderMode.eligible());
                assertTrue(RenderMode.details().contains("Windows x64"));
            }
        }
    }

    @Test
    void selectingTheSameBackendPreservesTheActualPresentAndFallbackState() {
        RenderMode.select(true);
        org.junit.jupiter.api.Assumptions.assumeTrue(RenderMode.eligible(), "Requires a Windows x64 host");
        RenderMode.startingComposition();
        RenderMode.select(true);
        assertTrue(RenderMode.current().contains("正在初始化 DirectComposition"));
        RenderMode.composition(960, 540, false, null);
        assertTrue(RenderMode.current().contains("960 × 540"));
        assertTrue(RenderMode.details().contains("独立 Present"));
        RenderMode.liveComposition(960, 540);
        assertTrue(RenderMode.details().contains("采样频率跟随游戏"));

        RenderMode.fallback(new IllegalStateException("DX12 native ABI mismatch: 2"));
        RenderMode.select(true);
        assertTrue(RenderMode.current().contains("未启用"));
        assertTrue(RenderMode.details().contains("不匹配"));
        RenderMode.select(false);
        RenderMode.stopped();
        RenderMode.select(true);
        assertTrue(RenderMode.current().contains("等待初始化"));
        assertFalse(RenderMode.details().contains("不匹配"));
    }

    @Test
    void switchingUiOnVulkanKeepsGameDeviceAndLocalPreferences() {
        var page = Arrays.stream(HudSettingsModel.categories())
                .filter(category -> category.title.equals("渲染方式")).findFirst().orElseThrow();
        var controls = page.groups[0].entries;
        RenderMode.window("Vulkan", "Test adapter");
        try {
            controls[0].setChoice("Vulkan");
            if (!RenderMode.windowsX64()) {
                assertTrue(RenderMode.gameVulkan());
                assertFalse(RenderMode.requested());
                assertEquals("Vulkan · 跟随游戏", RenderMode.current());
                assertFalse(controls[1].isVisible());
                return;
            }
            assertTrue(RenderMode.vulkan());
            assertEquals("vulkan", HudConfig.localSnapshot().get("renderBackend").getAsString());
            assertFalse(HudConfig.toJson().has("renderBackend"));
            assertTrue(controls[1].isVisible());
            RenderMode.load("vulkan", 144);
            assertEquals("Vulkan", controls[0].getValueText());
            RenderMode.composition(320, 180, false, "UI GPU");
            assertEquals("Vulkan · Test adapter / 界面 · UI GPU", RenderMode.device());
            RenderMode.composition(320, 180, false, "Test adapter");
            assertEquals("Vulkan · Test adapter", RenderMode.device());
            assertEquals(RenderMode.independent(), RenderMode.eligible());
            controls[0].setChoice("Direct3D 12");
            assertEquals("dx12", RenderMode.key());
            assertEquals(RenderMode.independent(), RenderMode.eligible());
            assertEquals(144, RenderMode.fps());
            assertTrue(RenderMode.gameVulkan());
            controls[0].setChoice("跟随游戏");
            RenderMode.stopped();
            assertEquals("Vulkan · 跟随游戏", RenderMode.current());
            assertFalse(controls[1].isVisible());
        } finally {
            RenderMode.window("OpenGL", "等待窗口就绪");
        }
    }

    @Test
    void unlimitedIsLocalAndAppliesToBothIndependentBackends() {
        var rate = Arrays.stream(HudSettingsModel.categories())
                .filter(category -> category.title.equals("渲染方式")).findFirst().orElseThrow().groups[0].entries[1];
        assertArrayEquals(new String[]{"30 FPS", "60 FPS", "90 FPS", "120 FPS", "144 FPS", "240 FPS", "无限制"},
                rate.getChoices());
        for (String backend : new String[]{"dx12", "vulkan"}) {
            RenderMode.load(backend, 240);
            assertEquals(1_000_000_000L / 240, RenderMode.frameIntervalNanos());
            rate.activate();
            assertEquals("无限制", rate.getValueText());
            assertEquals(0L, RenderMode.frameIntervalNanos());
            rate.activate();
            assertEquals("30 FPS", rate.getValueText());
            rate.setChoice("无限制");
            JsonObject local = HudConfig.localSnapshot();
            assertEquals(-1, local.get("dx12Fps").getAsInt());
            assertFalse(HudConfig.toJson().has("dx12Fps"));
            RenderMode.limit(60);
            RenderMode.load(backend, local.get("dx12Fps").getAsInt());
            assertEquals(RenderMode.UNLIMITED, RenderMode.fps());
            assertEquals(0L, RenderMode.frameIntervalNanos());
            rate.setChoice("144 FPS");
            assertEquals(1_000_000_000L / 144, RenderMode.frameIntervalNanos());
            assertEquals("144 FPS", rate.getValueText());
        }
    }

    @Test
    void invalidPreferencesKeepRendererAndSubmissionPeriodSafe() {
        RenderMode.load("unknown", 500);
        assertFalse(RenderMode.requested());
        assertEquals(240, RenderMode.fps());
        RenderMode.load("host", 0);
        int boot = RenderMode.fps();
        assertTrue(boot == RenderMode.UNLIMITED || boot >= 1 && boot <= 240);
        RenderMode.load("host", -2);
        assertEquals(boot, RenderMode.fps());
        RenderMode.limit(0);
        assertEquals(1, RenderMode.fps());
    }
}
