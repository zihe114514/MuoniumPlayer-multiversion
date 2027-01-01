package com.muoniumplayer.desktop;

import com.muoniumplayer.app.DesktopVersion;

import com.muoniumplayer.platform.input.Keyboard;
import com.muoniumplayer.platform.input.Mouse;
import com.muoniumplayer.util.KeyboardUtils;
import com.muoniumplayer.lyrics.LyricGraphemeTimeline;
import com.muoniumplayer.lyrics.LyricParser;
import com.muoniumplayer.playback.PlaybackClock;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StandaloneTest {
    @Test void versionMatchesTheDesktopPackage() throws java.io.IOException {
        var path = java.nio.file.Path.of("src/main/resources/muonium/desktop.version");
        var version = DesktopVersion.VERSION;
        assertEquals(java.nio.file.Files.readString(path).trim(), version);
        assertFalse(version.isBlank());
    }

    @Test void fullPlayerIncludesDesktopPagesButNoGameClient() {
        ClassLoader loader = DesktopApplication.class.getClassLoader();
        for (String name : new String[]{"PlayerScreen", "SPlayerSettingsSheet", "MusicLyricsPanel",
                "MusicSearchOverlay", "panels/LibraryPanel", "panels/ControlsBar", "panels/HomePanel",
                "panels/QueuePopover"}) {
            String resource = "com/muoniumplayer/ui/player/" + name + ".class";
            assertNotNull(loader.getResource(resource), resource);
        }
        assertNotNull(loader.getResource("META-INF/muonium/ffmpeg/muonium-ffmpeg-audio.jar"));
        assertNotNull(loader.getResource("muonium/rhino/Context.class"));
        for (String name : new String[]{"net/minecraft/client/Minecraft.class", "net/fabricmc/api/ModInitializer.class",
                "net/neoforged/fml/ModList.class", "net/minecraftforge/fml/ModList.class",
                "com/muoniumplayer/live/PlayerAgentV2.class", "com/muoniumplayer/compat/mc/GameWindow.class",
                "com/muoniumplayer/core/screens/hudstudio/HudStudioScreen.class",
                "com/muoniumplayer/core/screens/onboarding/OnboardingScreen.class",
                "com/muoniumplayer/core/screens/ncm/NCMScreen.class",
                "com/muoniumplayer/party/MpPartyClient.class", "yun/shan/mpsync/MpParty.class",
                "com/muoniumplayer/core/lyrics3d/WorldLyricsRenderer.class", "com/muoniumplayer/core/update/GameRestart.class",
                "fabric.mod.json", "META-INF/neoforge.mods.toml", "META-INF/mods.toml"}) {
            assertNull(loader.getResource(name), name);
        }
        assertNotNull(loader.getResource("shaders/fluid/pixi_renderer.sksl"));
        assertNotNull(loader.getResource("muonium/textures/first-light.png"));
        assertNotNull(loader.getResource("muonium/native/windows-x86_64/MuoniumMedia.dll"));
        assertNull(loader.getResource("assets/muonium/shaders/core/sonnet_canvas.json"));
        assertNull(loader.getResource("muonium/presets/builtin/index.json"));
    }

    @Test void embeddedAudioLibraryHasTheWindowsBridge() throws java.io.IOException {
        var loader = DesktopApplication.class.getClassLoader();
        String path = "META-INF/muonium/ffmpeg/muonium-ffmpeg-audio.jar";
        try (var data = loader.getResourceAsStream(path)) {
            assertNotNull(data);
            try (var zip = new java.util.zip.ZipInputStream(data)) {
                var names = new java.util.HashSet<String>();
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    names.add(entry.getName());
                }
                assertTrue(names.contains("com/muoniumplayer/ffmpeg/bridge/FfmpegServiceProvider.class"));
                assertTrue(names.contains("org/bytedeco/ffmpeg/windows-x86_64/muoavutil.dll"));
                assertTrue(names.contains("META-INF/muonium/ffmpeg/windows/build-manifest.json"));
                assertFalse(names.stream().anyMatch(name -> name.contains("/embedded/android-arm64/")));
            }
        }
    }

    @Test void focusLossReleasesModifiersAndFractionalWheelIsConsumedOnlyOnce() {
        try {
            int ctrl = Keyboard.keyCode(org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_LCTRL);
            int f = Keyboard.keyCode(org.lwjgl.sdl.SDLScancode.SDL_SCANCODE_F);
            Keyboard.setPressed(ctrl, true);
            assertTrue(KeyboardUtils.isKeyComboCtrl(f, Keyboard.KEY_F));
            Keyboard.releaseAll();
            assertFalse(KeyboardUtils.isKeyComboCtrl(f, Keyboard.KEY_F));
            assertEquals(1, Mouse.button(org.lwjgl.sdl.SDLMouse.SDL_BUTTON_RIGHT));
            Mouse.scroll(.25);
            Mouse.scroll(.125);
            assertEquals(45, Mouse.getDWheel());
            assertEquals(0, Mouse.getDWheel());
            Mouse.setPressed(0, true);
            Mouse.scroll(-2);
            Mouse.reset();
            assertFalse(Mouse.isButtonDown(0));
            assertEquals(0, Mouse.getDWheel());
        } finally {
            Keyboard.releaseAll();
            Mouse.reset();
        }
    }

    @Test void sharedClockAndLyricsRunWithoutGameInitialization() {
        var lines = LyricParser.parseLyricText("[00:01.00]一\n[00:03.00]二", null, null);
        assertEquals(2, lines.size());
        assertEquals(1000, lines.get(0).timestamp);
        assertEquals("一", LyricGraphemeTimeline.of(lines.get(0)).get(0).text);
        var nanos = new AtomicLong();
        var clock = new PlaybackClock(nanos::get);
        assertEquals(990, clock.position(1, 1, 990, 4000, false, 50));
        nanos.set(20_000_000);
        assertTrue(clock.position(1, 1, 990, 4000, false, 50) >= lines.get(0).timestamp);
    }
}
