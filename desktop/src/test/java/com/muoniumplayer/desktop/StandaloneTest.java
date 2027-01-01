package com.muoniumplayer.desktop;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.lyrics.LyricGraphemeTimeline;
import com.muoniumplayer.core.lyrics.LyricParser;
import com.muoniumplayer.playback.PlaybackClock;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StandaloneTest {
    @Test void fullPlayerIncludesSharedPagesButNoGameClient() {
        ClassLoader loader = DesktopApplication.class.getClassLoader();
        for (String name : new String[]{"NCMScreen", "SPlayerSettingsSheet", "MusicLyricsPanel",
                "MusicSearchOverlay", "panels/LibraryPanel", "panels/ControlsBar", "panels/HomePanel",
                "panels/QueuePopover"}) {
            String resource = "com/muoniumplayer/core/screens/ncm/" + name + ".class";
            assertNotNull(loader.getResource(resource), resource);
        }
        assertNotNull(loader.getResource("META-INF/muonium/ffmpeg/muonium-ffmpeg-audio.jar"));
        assertNotNull(loader.getResource("muonium/rhino/Context.class"));
        for (String name : new String[]{"net/minecraft/client/Minecraft.class", "net/fabricmc/api/ModInitializer.class",
                "net/neoforged/fml/ModList.class", "net/minecraftforge/fml/ModList.class",
                "com/muoniumplayer/live/PlayerAgentV2.class", "com/muoniumplayer/compat/mc/GameWindow.class",
                "com/muoniumplayer/core/screens/hudstudio/HudStudioScreen.class",
                "com/muoniumplayer/core/screens/onboarding/OnboardingScreen.class",
                "fabric.mod.json", "META-INF/neoforge.mods.toml", "META-INF/mods.toml"}) {
            assertNull(loader.getResource(name), name);
        }
        assertNotNull(loader.getResource("shaders/fluid/pixi_renderer.sksl"));
        assertNotNull(loader.getResource("muonium/textures/first-light.png"));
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
