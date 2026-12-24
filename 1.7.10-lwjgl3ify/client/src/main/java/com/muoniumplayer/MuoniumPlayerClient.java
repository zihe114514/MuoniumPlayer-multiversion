package com.muoniumplayer;

import com.muoniumplayer.core.screens.onboarding.ShortcutBindings;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.api.events.EventRender2D;
import com.muoniumplayer.api.features.ExtensionModule;
import com.muoniumplayer.api.features.ExtensionWidget;
import com.muoniumplayer.api.impl.OpenAPIImpl;
import com.muoniumplayer.api.impl.WindowResolutionImpl;
import com.muoniumplayer.api.interfaces.EventHandler;
import com.muoniumplayer.automix.ui.AutomixTransitionAnimation;
import com.muoniumplayer.compat.lwjgl2.Display;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.mc.AmbientProbe;
import com.muoniumplayer.compat.mc.GuiScreen;
import com.muoniumplayer.compat.mc.HostGuiScreen;
import com.muoniumplayer.compat.mc.ListenerProbe;
import com.muoniumplayer.compat.mc.Lwjgl3ifyTextInput;
import com.muoniumplayer.compat.mc.MusicKeyPolling;
import com.muoniumplayer.compat.mc.SpeakerManager;
import com.muoniumplayer.compat.mc.WorldLyricsBridge;
import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.core.input.MusicKeybindDispatch;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.core.ncm.music.FocusVolumeDucker;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsRuntime;
import com.muoniumplayer.core.ncm.music.acoustics.SceneAcoustics;
import com.muoniumplayer.core.ncm.music.ambient.AmbientMusicController;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.screens.GuiAnnouncements;
import com.muoniumplayer.core.screens.GuiUpdateNotice;
import com.muoniumplayer.core.screens.RenderLayerNotice;
import com.muoniumplayer.core.screens.hudstudio.HudStudioScreen;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.update.AnnouncementChecker;
import com.muoniumplayer.core.update.UpdateChecker;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaNatives;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.MusicTicker;
import net.minecraft.client.settings.KeyBinding;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;

/**
 * 1.7.10 Forge（lwjgl3ify + Java 17+）客户端主体。
 */
public final class MuoniumPlayerClient {

    public static final String MOD_ID = "muonium";
    public static final String MOD_NAME = "MuoniumPlayer";
    public static final String MOD_VERSION = "3.0.0";
    public static final String MC_VERSION = "1.7.10";

    private static volatile String loaderId = "forge-lwjgl3ify";

    public static void setLoaderId(String id) {
        if (id != null && !id.trim().isEmpty()) {
            loaderId = id.trim();
        }
    }

    public static String loaderId() {
        return loaderId;
    }

    public static final String KEY_CATEGORY = "key.categories.muonium";

    public static KeyBinding keyOpenMusic;
    public static KeyBinding keyPreviousTrack;
    public static KeyBinding keyNextTrack;
    public static KeyBinding keyVolumeUp;
    public static KeyBinding keyVolumeDown;
    public static KeyBinding keyTogglePause;
    public static KeyBinding keyQuickSearch;
    public static KeyBinding keyAmbientNow;
    public static KeyBinding keySpeakerPlace;

    private static final MuoniumPlayerClient INSTANCE = new MuoniumPlayerClient();

    private OpenAPIImpl api;
    private boolean lastHudScreenOpen;
    private static boolean hudRenderDisabled;
    private static boolean screenRenderDisabled;
    private static boolean noticeRenderDisabled;

    // 原版 BGM 避让反射缓存（零 Mixin 方案）
    private static boolean musicTickerResolved;
    private static Field mcMusicTickerField;
    private static Field tickerCurrentMusicField;
    private static Field tickerTimeUntilNextField;

    private final ShortcutBindings<KeyBinding> shortcuts = new ShortcutBindings<>(
            KeyBinding::getKeyDescription, MusicKeyPolling::keyNameOf,
            key -> key.getKeyCode() == key.getKeyCodeDefault(),
            key -> net.minecraft.client.settings.GameSettings.getKeyDisplayString(key.getKeyCode()),
            (a, b) -> a.getKeyCode() == b.getKeyCode(), key -> key.setKeyCode(0));

    public void onShortcutPress(String name) {
        shortcuts.press(name);
    }

    public KeyBinding shortcutChat() { return shortcuts.chat(); }

    private MuoniumPlayerClient() {
    }

    public static MuoniumPlayerClient getInstance() {
        return INSTANCE;
    }

    public static List<KeyBinding> playbackKeyBindings() {
        List<KeyBinding> keys = new java.util.ArrayList<>(9);
        for (KeyBinding key : new KeyBinding[]{keyOpenMusic, keyPreviousTrack, keyNextTrack,
                keyVolumeUp, keyVolumeDown, keyTogglePause, keyQuickSearch,
                keyAmbientNow, keySpeakerPlace}) {
            if (key != null) {
                keys.add(key);
            }
        }
        return keys;
    }

    public static List<KeyBinding> createKeyBindings() {
        keyOpenMusic = new KeyBinding("key.muonium.open_music", Keyboard.KEY_RSHIFT, KEY_CATEGORY);
        keyPreviousTrack = new KeyBinding("key.muonium.previous_track", Keyboard.KEY_PRIOR, KEY_CATEGORY);
        keyNextTrack = new KeyBinding("key.muonium.next_track", Keyboard.KEY_NEXT, KEY_CATEGORY);
        keyVolumeUp = new KeyBinding("key.muonium.volume_up", Keyboard.KEY_ADD, KEY_CATEGORY);
        keyVolumeDown = new KeyBinding("key.muonium.volume_down", Keyboard.KEY_SUBTRACT, KEY_CATEGORY);
        keyTogglePause = new KeyBinding("key.muonium.toggle_pause", Keyboard.KEY_MULTIPLY, KEY_CATEGORY);
        keyQuickSearch = new KeyBinding("key.muonium.quick_search", Keyboard.KEY_F, KEY_CATEGORY);
        keyAmbientNow = new KeyBinding("key.muonium.ambient_now", Keyboard.KEY_NONE, KEY_CATEGORY);
        keySpeakerPlace = new KeyBinding("key.muonium.speaker_place", Keyboard.KEY_NONE, KEY_CATEGORY);

        MusicKeybindDispatch.reset();
        registerKey(MusicKeybindDispatch.Action.OPEN_PLAYER, keyOpenMusic, MusicKeybindDispatch.Scope.ANY);
        registerKey(MusicKeybindDispatch.Action.PREVIOUS, keyPreviousTrack, MusicKeybindDispatch.Scope.ANY);
        registerKey(MusicKeybindDispatch.Action.NEXT, keyNextTrack, MusicKeybindDispatch.Scope.ANY);
        registerKey(MusicKeybindDispatch.Action.VOLUME_UP, keyVolumeUp, MusicKeybindDispatch.Scope.ANY);
        registerKey(MusicKeybindDispatch.Action.VOLUME_DOWN, keyVolumeDown, MusicKeybindDispatch.Scope.ANY);
        registerKey(MusicKeybindDispatch.Action.TOGGLE_PAUSE, keyTogglePause, MusicKeybindDispatch.Scope.ANY);
        registerKey(MusicKeybindDispatch.Action.QUICK_SEARCH, keyQuickSearch, MusicKeybindDispatch.Scope.IN_WORLD_NO_SCREEN);
        registerKey(MusicKeybindDispatch.Action.AMBIENT_NOW, keyAmbientNow, MusicKeybindDispatch.Scope.IN_WORLD);
        registerKey(MusicKeybindDispatch.Action.SPEAKER_PLACE, keySpeakerPlace, MusicKeybindDispatch.Scope.IN_WORLD);

        return Arrays.asList(keyOpenMusic, keyPreviousTrack, keyNextTrack,
                keyVolumeUp, keyVolumeDown, keyTogglePause, keyQuickSearch,
                keyAmbientNow, keySpeakerPlace);
    }

    private static void registerKey(MusicKeybindDispatch.Action action, KeyBinding binding,
                                    MusicKeybindDispatch.Scope scope) {
        MusicKeybindDispatch.register(action,
                () -> MusicKeyPolling.keyNameOf(binding),
                () -> binding.getKeyCode() == binding.getKeyCodeDefault(),
                scope);
    }

    public void init() {
        logRuntimeEnvironment();
        this.api = new OpenAPIImpl();
        OpenAPI.setInstance(this.api);
        MuoniumPlayerExtension.getInstance().init(this.api);
        UpdateChecker.beginCheck(MOD_VERSION, MC_VERSION, loaderId);
        AnnouncementChecker.beginFetch(MOD_VERSION, MC_VERSION, loaderId);
        SpeakerManager.init();
        WorldLyricsBridge.install();
    }

    public boolean isReady() {
        return this.api != null;
    }

    private static volatile java.util.function.Predicate<net.minecraft.client.gui.GuiScreen> externalChatScreenMatcher;

    public static void setExternalChatScreenMatcher(
            java.util.function.Predicate<net.minecraft.client.gui.GuiScreen> matcher) {
        externalChatScreenMatcher = matcher;
    }

    public static boolean isExternalChatScreen(net.minecraft.client.gui.GuiScreen screen) {
        if (screen == null) {
            return false;
        }
        java.util.function.Predicate<net.minecraft.client.gui.GuiScreen> matcher = externalChatScreenMatcher;
        return matcher != null && matcher.test(screen);
    }

    public void onClientTick(Minecraft mc) {
        if (this.api == null || mc == null) {
            return;
        }
        if (!(mc.currentScreen instanceof HostGuiScreen) && !isExternalChatScreen(mc.currentScreen)) {
            Lwjgl3ifyTextInput.release();
        }

        com.muoniumplayer.compat.mc.CineProbe.tick(mc);

        // 播放快捷键（主菜单/暂停菜单/游戏内全局生效，零 Mixin 硬件轮询）
        shortcuts.tick(mc.thePlayer != null && mc.theWorld != null && mc.currentScreen == null && Display.isActive(),
                keyOpenMusic, mc.gameSettings.keyBindings, () -> {
                    KeyBinding.resetKeyBindingArrayAndHash();
                    mc.gameSettings.saveOptions();
                });
        MusicKeyPolling.poll(mc);
        MusicKeybindDispatch.drain();
        // 消费原版 KeyBinding 计数，避免其它逻辑读到残留点击
        for (KeyBinding key : playbackKeyBindings()) {
            while (key.isPressed()) {
            }
        }

        for (EventHandler handler : this.api.getEventHandlers()) {
            handler.onLoop();
        }
        for (ExtensionModule module : this.api.getModules()) {
            EventHandler moduleHandler = module.getEventHandler();
            if (moduleHandler != null) {
                moduleHandler.onLoop();
            }
            if (module.isEnabled()) {
                module.onTick();
            }
        }

        ExternalPlayback.onClientTick();
        FocusVolumeDucker.onClientTick(Display.isActive());
        duckVanillaMusicIfPlaying(mc);
        GuiUpdateNotice.tickAutoShow(mc);
        GuiAnnouncements.tickAutoShow(mc);

        // ---- 场景声学 + 世界声源 ----
        SpeakerManager.tick();
        AcousticsRuntime.onClientTick(ListenerProbe.of(mc));
        if (mc.thePlayer != null) {
            float lpYaw = mc.thePlayer.rotationYaw * ((float) Math.PI / 180f);
            float lpPitch = mc.thePlayer.rotationPitch * ((float) Math.PI / 180f);
            double eyeY = mc.thePlayer.boundingBox != null
                    ? mc.thePlayer.boundingBox.minY + mc.thePlayer.getEyeHeight()
                    : mc.thePlayer.posY;
            SceneAcoustics.setListenerPose(
                    mc.thePlayer.posX, eyeY, mc.thePlayer.posZ,
                    (float) (-Math.sin(lpYaw) * Math.cos(lpPitch)),
                    (float) (-Math.sin(lpPitch)),
                    (float) (Math.cos(lpYaw) * Math.cos(lpPitch)),
                    (float) (-Math.sin(lpYaw) * Math.sin(lpPitch)),
                    (float) Math.cos(lpPitch),
                    (float) (Math.cos(lpYaw) * Math.sin(lpPitch)));
        }

        // ---- 环境选曲 ----
        AmbientMusicController.onClientTick(AmbientProbe.captureOrNull(mc));

        // ---- 伴生包安装完成自动重启倒计时（仅主菜单）----
        com.muoniumplayer.core.update.GameRestart.tick(mc::shutdown, mc.theWorld == null);
    }

    private static void duckVanillaMusicIfPlaying(Minecraft mc) {
        try {
            boolean muoniumPlaying = CloudMusic.player != null && !CloudMusic.player.isPausing();
            if (!muoniumPlaying) {
                return;
            }
            if (!musicTickerResolved) {
                musicTickerResolved = true;
                mcMusicTickerField = findField(Minecraft.class, "mcMusicTicker", "field_147126_aw");
                tickerCurrentMusicField = findField(MusicTicker.class, "currentMusic", "field_147678_c");
                tickerTimeUntilNextField = findField(MusicTicker.class, "timeUntilNextMusic", "field_147676_d");
            }
            if (mcMusicTickerField == null) {
                return;
            }
            MusicTicker ticker = (MusicTicker) mcMusicTickerField.get(mc);
            if (ticker == null) {
                return;
            }
            if (tickerTimeUntilNextField != null) {
                tickerTimeUntilNextField.setInt(ticker, 200);
            }
            if (tickerCurrentMusicField != null) {
                ISound current = (ISound) tickerCurrentMusicField.get(ticker);
                if (current != null) {
                    mc.getSoundHandler().stopSound(current);
                    tickerCurrentMusicField.set(ticker, null);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static Field findField(Class<?> owner, String... names) {
        for (String name : names) {
            try {
                Field f = owner.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static void logRuntimeEnvironment() {
        System.out.println("[MuoniumPlayer/runtime-1.7.10] os.name=" + System.getProperty("os.name", "")
                + " | os.arch=" + System.getProperty("os.arch", "")
                + " | java=" + System.getProperty("java.version", "")
                + " | vm=" + System.getProperty("java.vm.name", "")
                + " | 判定平台=" + SkijaNatives.mappedPlatform()
                + " | 伴生包目录=" + SkijaNatives.nativeRoot().getAbsolutePath());
    }

    public void onRenderLayerNotice(boolean onScreen) {
        if (noticeRenderDisabled) {
            return;
        }
        try {
            RenderLayerNotice.draw(onScreen);
        } catch (Throwable t) {
            noticeRenderDisabled = true;
            System.err.println("[MuoniumPlayer] 停用提示渲染已关闭：" + t);
        }
    }

    private static void reportRenderFailure(String where, Throwable t) {
        System.err.println("[MuoniumPlayer] " + where + " 渲染已关闭：" + t);
        t.printStackTrace();
    }

    private void inSkijaFrame(Runnable draw) {
        if (SkijaHost.beginFrame() == null) {
            return;
        }
        try {
            draw.run();
        } finally {
            SkijaHost.endFrame();
        }
    }

    public void onCineOverlay() {
        Runnable overlay = com.muoniumplayer.core.cine.CineDirector.cineOverlayRunnable();
        if (overlay != null) inSkijaFrame(overlay);
    }

    public void onHudRender() {
        if (this.api == null || hudRenderDisabled) {
            return;
        }
        try {
            Minecraft mc = Minecraft.getMinecraft();
            net.minecraft.client.gui.GuiScreen rawOpen = mc == null ? null : mc.currentScreen;
            GuiScreen open = HostGuiScreen.unwrap(rawOpen);
            if (rawOpen != null
                    && !(open instanceof NCMScreen)
                    && !(open instanceof HudStudioScreen)
                    && !DownloadDynamicIsland.isDownloadActive()
                    && !DownloadDynamicIsland.needsTrackNoticeOverlay()) {
                return;
            }
            boolean noScreen = rawOpen == null;
            boolean screenOpenNow = !noScreen;
            if (screenOpenNow != lastHudScreenOpen) {
                lastHudScreenOpen = screenOpenNow;
                com.muoniumplayer.render.skija.SkijaHudCache.markDirty();
            }
            boolean deferIsland = noScreen && DownloadDynamicIsland.needsLivePostCompositeBackdrop();
            boolean bypassThrottle = !noScreen;
            boolean hudIdle = noScreen && !shortcuts.visible()
                    && !DownloadDynamicIsland.isDownloadActive()
                    && !DownloadDynamicIsland.needsTrackNoticeOverlay()
                    && !CloudMusic.hasLiveTrack();
            double currentDelta = RenderSystem.getFrameDeltaTime();
            DownloadDynamicIsland.setHudOverlayDeferred(deferIsland);
            try {
                SkijaHost.renderCachedHud(bypassThrottle, hudIdle, this::onHudRenderUnguarded,
                        currentDelta, RenderSystem::setFrameDeltaTime);
            } finally {
                DownloadDynamicIsland.setHudOverlayDeferred(false);
            }
            if (deferIsland) {
                inSkijaFrame(() -> {
                    DownloadDynamicIsland.maintainMusicCardContext();
                    RenderSystem.refreshResolution();
                    Interpolations.calcFrameDelta();
                    SkijaHost.captureTopmostBackdrop();
                    boolean prevTopmost = com.muoniumplayer.render.skija.GlassBackdrop.pushTopmost();
                    try {
                        DownloadDynamicIsland.renderPostCompositeHudIsland();
                    } finally {
                        com.muoniumplayer.render.skija.GlassBackdrop.popTopmost(prevTopmost);
                    }
                });
            }
        } catch (Throwable t) {
            hudRenderDisabled = true;
            reportRenderFailure("HUD", t);
        }
    }

    private static GuiScreen currentCompatScreen() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc == null ? null : HostGuiScreen.unwrap(mc.currentScreen);
    }

    private void onHudRenderUnguarded() {
        Minecraft mc = Minecraft.getMinecraft();
        net.minecraft.client.gui.GuiScreen rawOpen = mc == null ? null : mc.currentScreen;
        GuiScreen open = HostGuiScreen.unwrap(rawOpen);
        if (rawOpen != null
                && !(open instanceof NCMScreen)
                && !(open instanceof HudStudioScreen)
                && !DownloadDynamicIsland.isDownloadActive()
                && !DownloadDynamicIsland.needsTrackNoticeOverlay()) {
            return;
        }
        api.getGLStateManager().pushAttrib();
        api.getGLStateManager().pushMatrix();
        try {
            EventRender2D renderEvent = new EventRender2D(new WindowResolutionImpl());
            for (EventHandler handler : this.api.getEventHandlers()) {
                handler.onRender2D(renderEvent);
            }
            for (ExtensionModule module : this.api.getModules()) {
                EventHandler moduleHandler = module.getEventHandler();
                if (moduleHandler != null) {
                    moduleHandler.onRender2D(renderEvent);
                }
            }
            for (ExtensionWidget widget : this.api.getWidgets()) {
                if (widget.renderPredicate()) {
                    widget.render();
                }
            }
            if (rawOpen == null) shortcuts.draw();
        } finally {
            try {
                api.getGLStateManager().popMatrix();
            } catch (Throwable ignored) {
            }
            try {
                api.getGLStateManager().popAttrib();
            } catch (Throwable ignored) {
            }
        }
    }

    public void onScreenRendered(net.minecraft.client.gui.GuiScreen rawScreen) {
        if (this.api == null || screenRenderDisabled) {
            return;
        }
        try {
            DownloadDynamicIsland.maintainMusicCardContext();
            GuiScreen compat = HostGuiScreen.unwrap(rawScreen);
            boolean isNcm = compat instanceof NCMScreen;
            boolean editorOrOtherUi = rawScreen != null && !isNcm;
            if (editorOrOtherUi && !DownloadDynamicIsland.isDownloadActive()
                    && !DownloadDynamicIsland.needsChatOverlay()
                    && !DownloadDynamicIsland.needsTrackNoticeOverlay()) {
                return;
            }
            if (isNcm && !DownloadDynamicIsland.needsScreenOverlay()
                    && !AutomixTransitionAnimation.hasStandaloneOverlay()) {
                return;
            }
            inSkijaFrame(() -> onScreenRenderedUnguarded(editorOrOtherUi));
        } catch (Throwable t) {
            screenRenderDisabled = true;
            reportRenderFailure("GuiScreen 覆盖层", t);
        }
    }

    private void onScreenRenderedUnguarded(boolean editorOrOtherUi) {
        RenderSystem.refreshResolution();
        Interpolations.calcFrameDelta();
        SkijaHost.captureTopmostBackdrop();
        boolean prevTopmost = com.muoniumplayer.render.skija.GlassBackdrop.pushTopmost();
        try {
            if (DownloadDynamicIsland.isDownloadActive() || !editorOrOtherUi
                    || DownloadDynamicIsland.needsChatOverlay()
                    || DownloadDynamicIsland.needsTrackNoticeOverlay()) {
                DownloadDynamicIsland.render();
            }
            if (!editorOrOtherUi) {
                AutomixTransitionAnimation.render();
            }
        } finally {
            com.muoniumplayer.render.skija.GlassBackdrop.popTopmost(prevTopmost);
        }
    }
}
