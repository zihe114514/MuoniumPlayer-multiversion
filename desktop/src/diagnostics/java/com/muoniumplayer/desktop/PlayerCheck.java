package com.muoniumplayer.desktop;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.platform.input.TextInputFocus;
import com.muoniumplayer.ui.settings.SettingsModel;
import com.muoniumplayer.player.CloudMusic;
import com.muoniumplayer.library.MusicLibrary;
import com.muoniumplayer.ui.player.PlayerScreen;
import com.muoniumplayer.settings.ConfigPaths;
import com.muoniumplayer.settings.UserStorage;
import com.muoniumplayer.render.skija.SkijaHost;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.system.MemoryStack;

import javax.sound.sampled.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;
import static org.lwjgl.sdl.SDLScancode.*;

/** Opt-in diagnostics. Exercise the production screen and capture pixels before SDL swaps buffers. */
final class PlayerCheck {
    private final Path output;
    private final WindowButtonCheck buttons = "1".equals(System.getenv("MUONIUM_WINDOW_TEST")) ? new WindowButtonCheck() : null;

    boolean visibleWindow() { return buttons != null; }
    private final long started = System.nanoTime();
    private long changed = started;
    private enum Step {
        OPEN, HOME, NARROW, TINY, WIDE, FOLD, UNFOLD, BACK_TO_HOME, SEARCH_FOCUS,
        SEARCH_TEXT, GO_TO_LIBRARY, LIBRARY, CANCEL_DROP, RETRY_DROP, IMPORT,
        INDEX, PLAY, PAUSE, PAUSE_CLOCK, RESUME, LYRICS,
        OPEN_QUEUE, QUEUE, OPEN_THEME, THEME, OPEN_EFFECTS, EFFECTS,
        OPEN_ACCOUNTS, ACCOUNTS, GO_TO_SETTINGS, SETTINGS, RESIZE, RETURN,
        CLOSED
    }

    private static final Step[] ORDER = Step.values();
    private Step step = Step.OPEN;
    private long pausedAt;
    private long hoverTime;
    private final Path sample;
    private java.util.concurrent.CompletableFuture<Void> streaming;

    PlayerCheck(Path output) throws IOException {
        this.output = Files.createDirectories(output);
        sample = Path.of("verification", "本地静音测试.wav").toAbsolutePath();
        Files.createDirectories(sample.getParent());
        var format = new AudioFormat(44100, 16, 1, true, false);
        int frames = 44100 * 45;
        try (var silence = new AudioInputStream(new ByteArrayInputStream(new byte[frames * 2]), format, frames)) {
            AudioSystem.write(silence, AudioFileFormat.Type.WAVE, sample.toFile());
        }
        Files.writeString(sample.resolveSibling("本地静音测试.lrc"),
                "[00:00.00]本地静音测试\n[00:04.00]播放器时间轴\n[00:08.00]共享歌词界面\n[00:15.00]完成");
    }

    private static void expect(boolean value, String detail) {
        if (!value) throw new IllegalStateException(detail);
    }

    void frame(DesktopWindow window, DesktopApplication app, DesktopEvents events) throws IOException {
        long now = System.nanoTime();
        if (buttons != null) {
            buttons.frame(window, app, events, output, sample);
            return;
        }
        if (now - started > 150_000_000_000L || now - changed > 30_000_000_000L) {
            save("timeout-" + step);
            throw new IllegalStateException("Player never settled at stage " + step);
        }
        long elapsed = (now - changed) / 1_000_000;
        var player = PlayerScreen.getInstance();
        switch (step) {
            case OPEN -> {
                expect(app.screen() == player && player.isHostOpen(), "The shared player is not the root view");
                var testUser = Path.of("").toRealPath().resolve("test-user/MuoniumPlayer");
                expect(UserStorage.usingSharedSettings() && ConfigPaths.sharedAccounts()
                        && ConfigPaths.MUSIC_AUTH.equals(testUser.resolve("auth/vault-v1/music_auth.json"))
                        && ConfigPaths.THEME.toPath().equals(testUser.resolve("config/theme.json"))
                        && ConfigPaths.LOCAL_PLAYLISTS.toPath().startsWith(testUser.resolve("userdata")),
                        "The player must use the temporary shared profile");
                if (streaming == null) streaming = com.muoniumplayer.player.StreamingCheck.start(sample);
                if (!player.isContentLayoutReady()) return;
                expect(!player.isModalOverlayActive(), "Desktop startup must open the home page directly");
            }
            case HOME -> {
                if (elapsed < 5000 || !streaming.isDone()) return;
                streaming.join();
                expect(!player.isModalOverlayActive(), "An overlay covered the home page");
                save("home");
                window.resize(1152, 648);
            }
            case NARROW -> {
                if (elapsed < 900 || !player.isContentLayoutReady()) return;
                expect(player.getPlaylistsPanel().isCompact(), "Narrow window did not fold the navigation");
                save("home-1152");
                player.queueSurface().setOpen(true);
                window.resize(720, 460);
            }
            case TINY -> {
                if (elapsed < 750) return;
                expect(player.getPlaylistsPanel().isCompact() && !player.queueSurface().isOpen(),
                        "Narrow layout must fold both the rail and an open queue");
                save("home-720");
                window.resize(1920, 1009);
            }
            case WIDE -> {
                if (elapsed < 900 || !player.isContentLayoutReady()) return;
                expect(!player.getPlaylistsPanel().isCompact(), "Widening did not restore navigation");
                save("home-1920");
                click(window, 36, 38);
            }
            case FOLD -> {
                if (elapsed < 650) return;
                expect(player.getPlaylistsPanel().isCompact(), "Manual collapse failed");
                save("home-folded");
                click(window, 36, 38);
            }
            case UNFOLD -> {
                if (elapsed < 650) return;
                expect(!player.getPlaylistsPanel().isCompact(), "Manual expand failed");
                window.resize(1440, 900);
            }
            case BACK_TO_HOME -> {
                if (elapsed < 900 || !player.isContentLayoutReady()) return;
                sendKey(SDL_SCANCODE_LCTRL, true);
                key(SDL_SCANCODE_F);
                sendKey(SDL_SCANCODE_LCTRL, false);
            }
            case SEARCH_FOCUS -> {
                if (elapsed < 650 || player.musicSearchOverlay == null) return;
                expect(TextInputFocus.isActive(), "Search did not receive focus");
                try (var stack = MemoryStack.stackPush()) {
                    var text = SDL_Event.calloc(stack);
                    text.text().type(SDL_EVENT_TEXT_INPUT).text(stack.UTF8("星光 Muonium"));
                    events.dispatch(text);
                }
            }
            case SEARCH_TEXT -> {
                if (elapsed < 650) return;
                save("search");
                key(SDL_SCANCODE_ESCAPE);
            }
            case GO_TO_LIBRARY -> {
                if (elapsed < 500 || player.isModalOverlayActive()) return;
                // Library entry at 1440 x 900. Use SDL button events, never OS-global input.
                click(window, 108, 158);
            }
            case LIBRARY -> {
                if (elapsed < 1200 || !MusicLibrary.instance().ready()) return;
                save("library");
                drop(events);
            }
            case CANCEL_DROP -> {
                if (elapsed < 650 || player.confirmationOverlay == null) return;
                save("drop");
                key(SDL_SCANCODE_ESCAPE);
            }
            case RETRY_DROP -> {
                if (elapsed < 400 || player.isModalOverlayActive()) return;
                expect(MusicLibrary.instance().snapshot().tracks().isEmpty(), "A cancelled drop was imported");
                drop(events);
            }
            case IMPORT -> {
                if (elapsed < 650 || player.confirmationOverlay == null || !hovered(window, 900, 540)) return;
                click(window, 900, 540);
            }
            case INDEX -> {
                var library = MusicLibrary.instance();
                if (elapsed < 900 || library.busy() || library.snapshot().tracks().isEmpty()) return;
                var track = library.snapshot().tracks().get(0);
                expect(track.path().equals(sample) && track.hasLyrics(), "Local media or sidecar was not indexed");
                save("indexed");
                CloudMusic.play(List.of(track.music()), 0);
            }
            case PLAY -> {
                var state = CloudMusic.getSnapshot();
                if (!state.playing || state.positionMs < 750 || state.player == null || !state.player.isPlaying()) return;
                expect(state.durationMs > 40000 && state.durationMs < 50000, "Unexpected sample duration");
                save("playing");
                key(SDL_SCANCODE_SPACE);
            }
            case PAUSE -> {
                var state = CloudMusic.getSnapshot();
                if (elapsed < 450 || state.playing) return;
                pausedAt = state.positionMs;
                save("paused");
            }
            case PAUSE_CLOCK -> {
                if (elapsed < 450) return;
                var state = CloudMusic.getSnapshot();
                expect(!state.playing && Math.abs(state.positionMs - pausedAt) < 120,
                        "Pause clock did not hold " + pausedAt + " -> " + state.positionMs);
                System.out.println("Paused at " + pausedAt + " ms, checked again at " + state.positionMs + " ms");
                key(SDL_SCANCODE_SPACE);
            }
            case RESUME -> {
                var state = CloudMusic.getSnapshot();
                if (!state.playing || state.positionMs <= pausedAt + 550) return;
                if (!hovered(window, 48, 852)) return;
                click(window, 48, 852);
            }
            case LYRICS -> {
                if (elapsed < 1400) return;
                if (player.musicLyricsPanel == null) {
                    save("missed-lyrics");
                    throw new IllegalStateException("Clicking the playing cover did not open lyrics");
                }
                expect(CloudMusic.lyricsMatchCurrentTrack() && !CloudMusic.lyrics.isEmpty(), "Missing local lyrics");
                save("lyrics");
                key(SDL_SCANCODE_ESCAPE);
            }
            case OPEN_QUEUE -> {
                if (elapsed < 950 || player.musicLyricsPanel != null) return;
                key(SDL_SCANCODE_SPACE);
                click(window, 1348, 852);
            }
            case QUEUE -> {
                if (elapsed < 800) return;
                save("queue");
                expect(player.queueSurface().isOpen(), "Queue button missed");
                key(SDL_SCANCODE_ESCAPE);
            }
            case OPEN_THEME -> {
                if (elapsed < 700 || player.queueSurface().isOpen()) return;
                player.openThemePalette();
            }
            case THEME -> {
                if (elapsed < 900 || player.themePaletteOverlay == null) return;
                save("theme");
                key(SDL_SCANCODE_ESCAPE);
            }
            case OPEN_EFFECTS -> {
                if (elapsed < 600 || player.isModalOverlayActive()) return;
                player.openViperEffects();
            }
            case EFFECTS -> {
                if (elapsed < 950 || player.viperOverlay == null) return;
                save("effects");
                key(SDL_SCANCODE_ESCAPE);
            }
            case OPEN_ACCOUNTS -> {
                if (elapsed < 600 || player.isModalOverlayActive()) return;
                player.openMusicSourceManager();
            }
            case ACCOUNTS -> {
                if (elapsed < 950 || player.settingsSheet == null) return;
                save("sources");
                key(SDL_SCANCODE_ESCAPE);
            }
            case GO_TO_SETTINGS -> {
                if (elapsed < 700 || player.isModalOverlayActive()) return;
                player.openSettings();
            }
            case SETTINGS -> {
                if (elapsed < 1200 || player.settingsSheet == null || !player.isModalOverlayActive()) return;
                checkMusicSettings();
                save("settings");
                window.resize(1080, 680);
            }
            case RESIZE -> {
                if (elapsed < 950) return;
                expect(window.pixelWidth() == SkijaHost.guiWidth() && window.pixelHeight() == SkijaHost.guiHeight()
                        && window.pixelWidth() == 1080, "Stale framebuffer after resize");
                save("resize");
                key(SDL_SCANCODE_ESCAPE);
            }
            case RETURN -> {
                if (elapsed < 650 || player.isModalOverlayActive()) return;
                save("return");
                key(SDL_SCANCODE_ESCAPE);
            }
            case CLOSED -> {
                if (elapsed < 180) return;
                expect(app.running() && app.screen() == player, "Escape must not quit a desktop app");
                app.requestClose();
                return;
            }
        }
        changed = now;
        step = ORDER[step.ordinal() + 1];
    }

    private static void checkMusicSettings() {
        expect(OpenAPI.getInstance() instanceof DesktopApplication desktop && desktop.playerControls() == desktop,
                "Desktop controls must be owned by the SDL application");
        var categories = SettingsModel.categories();
        var expected = List.of("常规设置", "播放设置", "歌词设置", "外观设置", "缓存管理", "账号与音源", "关于");
        expect(java.util.Arrays.stream(categories).map(category -> category.title).toList().equals(expected),
                "Unexpected desktop settings catalog");
        for (var category : categories) {
            for (var group : category.groups) {
                for (var entry : group.entries) {
                    if (!entry.isVisible()) continue;
                    String text = group.title + " " + entry.getLabel() + " " + entry.description;
                    for (String unsupported : List.of("HUD", "游戏", "Minecraft", "3D 歌词", "灵动岛", "语音广播",
                            "场景声学", "模组", "MC 目录")) {
                        expect(!text.contains(unsupported), "Unexpected game control " + unsupported + " in " + category.title);
                    }
                }
            }
        }
    }

    private void drop(DesktopEvents events) throws IOException {
        try (var stack = MemoryStack.stackPush()) {
            var event = SDL_Event.calloc(stack);
            events.dispatch(event.type(SDL_EVENT_DROP_BEGIN));
            event.drop().type(SDL_EVENT_DROP_FILE).data(stack.UTF8(sample.toString()));
            events.dispatch(event);
            events.dispatch(event.type(SDL_EVENT_DROP_COMPLETE));
        }
    }

    private boolean hovered(DesktopWindow window, int x, int y) {
        long now = System.nanoTime();
        if (hoverTime == 0) {
            try (var stack = MemoryStack.stackPush()) {
                var motion = SDL_Event.calloc(stack);
                motion.type(SDL_EVENT_MOUSE_MOTION);
                motion.motion().x(window.logicalX(x)).y(window.logicalY(y));
                DesktopWindow.require(SDL_PushEvent(motion));
            }
            hoverTime = now;
            return false;
        }
        if (now - hoverTime < 180_000_000L) return false;
        hoverTime = 0;
        return true;
    }

    private static void key(int code) {
        sendKey(code, true);
        sendKey(code, false);
    }

    private static void sendKey(int scan, boolean down) {
        try (var stack = MemoryStack.stackPush()) {
            var key = SDL_Event.calloc(stack);
            key.key().type(down ? SDL_EVENT_KEY_DOWN : SDL_EVENT_KEY_UP).scancode(scan);
            DesktopWindow.require(SDL_PushEvent(key));
        }
    }

    private static void click(DesktopWindow window, int x, int y) {
        try (var stack = MemoryStack.stackPush()) {
            for (int type : new int[]{SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP}) {
                var event = SDL_Event.calloc(stack);
                event.button().type(type).button((byte) SDL_BUTTON_LEFT).x(window.logicalX(x)).y(window.logicalY(y));
                DesktopWindow.require(SDL_PushEvent(event));
            }
        }
    }

    void complete() {
        if (buttons != null) {
            buttons.complete();
            return;
        }
        if (step != Step.CLOSED) throw new IllegalStateException("Verification ended early at " + step);
        System.out.println("PlayerScreen rendered in an isolated SDL window");
    }

    private void save(String name) throws IOException {
        byte[] bytes = SkijaHost.readPng();
        Files.write(output.resolve(name + ".png"), bytes);
        System.out.println("Captured " + name + " " + SkijaHost.guiWidth() + "x" + SkijaHost.guiHeight());
    }
}
