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
    void invalidPreferencesKeepRendererAndSubmissionPeriodSafe() {
        RenderMode.load("unknown", 500);
        assertFalse(RenderMode.requested());
        assertEquals(240, RenderMode.fps());
        RenderMode.load("host", -1);
        assertTrue(RenderMode.fps() >= 1 && RenderMode.fps() <= 240);
        RenderMode.limit(0);
        assertEquals(1, RenderMode.fps());
    }
}
