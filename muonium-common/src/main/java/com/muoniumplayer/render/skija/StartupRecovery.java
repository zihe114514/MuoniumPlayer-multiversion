package com.muoniumplayer.render.skija;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/** Startup decisions and vanilla drawing only. Never construct a Skija object on this path. */
public final class StartupRecovery {
    private static boolean legacyConfig;
    private static boolean dismissed;

    private StartupRecovery() {}

    public static void initialize(boolean legacy) {
        legacyConfig = legacy;
        if (legacy) System.out.println("[MuoniumPlayer] Detected muoniumconfigv1. Remove the obsolete MuoniumConfig mod.");
        SkijaNatives.ensureLoaded();
    }

    public static boolean required() {
        return required(SkijaNatives.status().loaded(), legacyConfig, dismissed);
    }

    static boolean required(boolean loaded, boolean legacy, boolean accepted) {
        return !loaded || (legacy && !accepted);
    }

    public static boolean proceed() {
        if (!SkijaNatives.status().loaded()) return false;
        dismissed = true;
        return true;
    }

    public static void tick() {
        if (SkijaCompanionDownload.state().phase() == SkijaCompanionDownload.Phase.FAILED
                && !SkijaNatives.status().loaded()) {
            SkijaCompanionDownload.onNoCandidates(SkijaNatives.status().mappedPlatform());
        }
    }

    public enum Action {
        WAIT(""), RETRY("重新下载"), CONTINUE("继续启动");
        public final String label;
        Action(String label) { this.label = label; }
    }

    public static Action action() {
        return action(SkijaNatives.status().loaded(), SkijaCompanionDownload.state().phase(),
                SkijaCompanionDownload.enabled() && SkijaCompanionDownload.packFor(SkijaNatives.status().mappedPlatform()) != null);
    }

    static Action action(boolean loaded, SkijaCompanionDownload.Phase phase, boolean supported) {
        if (loaded) return Action.CONTINUE;
        return supported && (phase == SkijaCompanionDownload.Phase.FAILED || phase == SkijaCompanionDownload.Phase.IDLE)
                ? Action.RETRY : Action.WAIT;
    }

    public static void retry() {
        if (action() == Action.RETRY) SkijaCompanionDownload.retryNow();
    }

    public static String repairInfo() {
        var status = SkijaNatives.status();
        return "MuoniumPlayer / Skija " + status.pinnedVersion() + " (" + status.mappedPlatform() + ")\n"
                + status.expectedPackageName() + "\n" + SkijaNatives.NATIVE_DOWNLOAD_PAGE + "\n"
                + status.expectedDirectory() + (com.muoniumplayer.core.update.GameRestart.isSessionOnly()
                ? "\n请在加载器中校验资源后重试。当前游戏将保持运行。"
                : "\n解压后，完全退出游戏并通过启动器重新进入。");
    }

    public static int buttonsY(int height) { return Math.min(height - 25, height / 2 + 62); }

    @FunctionalInterface public interface Fill { void rect(int x, int y, int right, int bottom, int color); }
    @FunctionalInterface public interface Text { void draw(String line, int x, int y, int color); }

    public static void draw(int width, int height, ToIntFunction<String> measure, Fill fill, Text text) {
        var status = SkijaNatives.status();
        var rescue = SkijaNatives.rescue();
        if (status.loaded()) {
            rescue = new SkijaNatives.Rescue("检测到旧版 MuoniumConfig", List.of(
                    "播放器已内置全局设置，旧版配置模组可能干扰快捷键。",
                    com.muoniumplayer.core.update.GameRestart.isSessionOnly()
                            ? "可以仅在本次使用播放器，也可以取消此次加载。"
                            : "请退出游戏，从 mods 文件夹移除 MuoniumConfig 的 JAR。",
                    "保留 MuoniumPlayer 和配置文件。也可以本次继续启动。"), false, 0, 0xFFFFCB82);
        } else if (rescue == null) {
            rescue = new SkijaNatives.Rescue("Skija 原生库加载失败", List.of(
                    "原生库未就绪，暂时无法进入世界。", status.expectedPackageName(),
                    status.expectedDirectory(), "请检查系统架构与文件权限，完全退出后重新启动。",
                    "若仍无法加载，请提供 latest.log。"), false, 0, 0xFFFF9789);
        }
        paint(width, height, measure, fill, text, rescue, legacyConfig && !status.loaded());
    }

    static void paint(int width, int height, ToIntFunction<String> measure, Fill fill, Text text,
                      SkijaNatives.Rescue rescue, boolean warn) {
        if (width < 40 || height < 60) return;
        int w = Math.min(410, width - 12);
        int x = (width - w) / 2;
        int bottom = buttonsY(height) - 7;
        int top = Math.max(3, bottom - 137);
        int color = rescue.color();
        fill.rect(x, top, x + w, bottom, 0xF0111723);
        fill.rect(x, top, x + w, top + 2, color);
        int left = x + 10, span = w - 20;
        int y = top + 10;
        List<String> lines = new ArrayList<>();
        wrap(lines, rescue.title(), span, measure);
        int titleLines = lines.size();
        if (warn) wrap(lines, "退出后请从 mods 移除旧版 MuoniumConfig。", span, measure);
        for (String line : rescue.lines()) wrap(lines, line, span, measure);
        int limit = bottom - (rescue.showBar() ? 23 : 13);
        for (int i = 0; i < lines.size() && y <= limit; i++, y += 11) {
            text.draw(lines.get(i), left, y, i < titleLines ? color : 0xFFE1E8F1);
        }
        if (!rescue.showBar()) return;
        fill.rect(left, bottom - 11, left + span, bottom - 7, 0xFF333D50);
        int progress = rescue.percent();
        int size = progress < 0 ? Math.max(1, span / 5) : span * Math.min(100, progress) / 100;
        int offset = progress < 0 ? (int) ((System.nanoTime() >>> 23) % Math.max(1, span - size)) : 0;
        fill.rect(left + offset, bottom - 11, left + offset + size, bottom - 7, color);
    }

    private static void wrap(List<String> out, String value, int span, ToIntFunction<String> measure) {
        if (measure.applyAsInt(value) <= span) {
            out.add(value);
            return;
        }
        int start = 0;
        while (start < value.length()) {
            int lo = 1, hi = value.codePointCount(start, value.length());
            while (lo < hi) {
                int mid = (lo + hi + 1) / 2;
                int cut = value.offsetByCodePoints(start, mid);
                if (measure.applyAsInt(value.substring(start, cut)) <= span) lo = mid;
                else hi = mid - 1;
            }
            int end = value.offsetByCodePoints(start, lo);
            out.add(value.substring(start, end));
            start = end;
        }
    }
}
