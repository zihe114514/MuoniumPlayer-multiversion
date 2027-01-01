package com.muoniumplayer.core.download;

import com.muoniumplayer.core.management.FontAssetDownload;
import com.muoniumplayer.core.audio.ffmpeg.FfmpegNativeAssets;
import com.muoniumplayer.core.audio.ffmpeg.FfmpegRuntime;
import com.muoniumplayer.core.ncm.lxsource.ClosureCompilerDownload;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.ncm.qishui.QishuiCompanionDownload;
import com.muoniumplayer.core.ncm.netease.ZstdNativeDownload;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.utils.network.HttpDownloadRace;
import com.muoniumplayer.render.skija.SkijaNatives;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Read-only inventory and user actions for managed runtime components. */
public final class DownloadCatalog {
    public enum Status {
        INSTALLED,
        DOWNLOADING,
        WAITING_NETWORK,
        INSTALLING,
        RESTART_REQUIRED,
        NOT_INSTALLED,
        FAILED,
        UNSUPPORTED
    }

    public enum Group {
        GRAPHICS,
        FONTS,
        AUDIO,
        AUTOMIX,
        TOOLS
    }

    public static final class Item {
        private final String id;
        private final String name;
        private final String detail;
        private final String location;
        private final Group group;
        private final Status status;
        private final int progress;
        private final String message;
        private final boolean optional;
        private final Runnable action;
        private final long footprint;
        private final boolean removable;
        private final String actionLabel;

        private Item(String id, String name, String detail, String location, Group group,
                     Status status, int progress, String message, boolean optional,
                     String actionLabel, Runnable action) {
            this.id = id;
            this.name = name;
            this.detail = detail;
            this.location = location;
            this.group = group;
            this.status = status;
            this.progress = progress;
            this.message = message == null ? "" : message;
            this.optional = optional;
            this.actionLabel = actionLabel == null ? "" : actionLabel;
            this.action = action;
            removable = status == Status.INSTALLED && ComponentRemoval.removable(id);
            footprint = status == Status.INSTALLED || status == Status.RESTART_REQUIRED
                    ? ComponentStorage.footprint(id, location) : 0;
        }

        public String id() { return id; }
        public String name() { return name; }
        public String detail() { return detail; }
        public String location() { return location; }
        public Group group() { return group; }
        public Status status() { return status; }
        public int progress() { return progress; }
        public String message() { return message; }
        public boolean optional() { return optional; }
        public boolean canStart() { return !ComponentRemoval.disabled(id) && action != null && !actionLabel.isEmpty(); }
        public boolean removable() { return removable; }
        public boolean disabled() { return ComponentRemoval.disabled(id); }
        public boolean pendingRemoval() { return ComponentRemoval.pending(id); }
        public void toggleRemoval() throws java.io.IOException { ComponentRemoval.toggle(id); }
        public String actionLabel() { return actionLabel; }
        public void start() { if (canStart()) action.run(); }

        public long footprint() { return footprint; }

        public boolean running() {
            return status == Status.DOWNLOADING || status == Status.INSTALLING || status == Status.WAITING_NETWORK;
        }

        public String scope() {
            if ("随 MOD 内置".equals(location)) return "随包";
            if (location == null || location.isBlank()) return "";
            return com.muoniumplayer.core.settings.UserStorage.componentScope(location);
        }
    }

    private static volatile boolean ready;
    private DownloadCatalog() {}

    public static void beginSession() { ready = false; ComponentRemoval.begin(); }
    public static void markStartupReady() {
        ready = true;
        com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil.runAsync(FoliaModelManager::importLegacyModels);
    }
    public static boolean shouldShowEntry() { return ready; }

    /** Inventory queries must never perform a download, process launch or network probe. */
    public static List<Item> snapshot() {
        List<Item> items = new ArrayList<Item>();
        for (var provider : ComponentManager.REGISTRY) provider.accept(items);
        return Collections.unmodifiableList(items);
    }

    public static int activeTasks() {
        return HttpDownloadRace.networkState().activeTasks();
    }

    public static int waitingTasks() {
        return HttpDownloadRace.networkState().waitingTasks();
    }

    public static String lastNetworkFailure() {
        return HttpDownloadRace.networkState().lastFailure();
    }

    static void addSkija(List<Item> items) {
        SkijaNatives.Status nativeStatus = SkijaNatives.status();
        SkijaNatives.DownloadSnapshot state = SkijaNatives.companionDownloadSnapshot();
        Status status;
        String message = state.detail();
        if (nativeStatus.loaded()) status = Status.INSTALLED;
        else if (SkijaNatives.companionRestartPending()) status = Status.RESTART_REQUIRED;
        else if ("DOWNLOADING".equals(state.phase())) {
            status = HttpDownloadRace.networkState().waitingTasks() > 0 ? Status.WAITING_NETWORK : Status.DOWNLOADING;
        } else if ("INSTALLING".equals(state.phase())) status = Status.INSTALLING;
        else if ("FAILED".equals(state.phase())) status = Status.FAILED;
        else status = nativeStatus.nativeFound() ? Status.INSTALLED : Status.NOT_INSTALLED;
        items.add(item("skija", "渲染原生库", nativeStatus.expectedPackageName() + " · Skija "
                        + nativeStatus.pinnedVersion(), nativeStatus.expectedDirectory(), Group.GRAPHICS,
                status, state.percent(), message, false, "", null));
    }

    static void addFonts(List<Item> items) {
        boolean complete = FontAssetDownload.catalogVerified();
        boolean downloading = FontAssetDownload.isDownloading();
        Status status = complete ? Status.INSTALLED : downloading
                ? (HttpDownloadRace.networkState().waitingTasks() > 0 ? Status.WAITING_NETWORK : Status.DOWNLOADING)
                : FontAssetDownload.hasFailed() ? Status.FAILED : Status.NOT_INSTALLED;
        items.add(item("fonts", "韩文字体", "Noto Sans KR · 11.8 MB · 缺少韩文字形时补齐",
                FontAssetDownload.fontCacheDir().getAbsolutePath(), Group.FONTS, status,
                FontAssetDownload.catalogProgress(), FontAssetDownload.catalogFailure(), true, complete || downloading ? "" : "补齐",
                complete || downloading ? null : FontAssetDownload::ensureFonts));
    }

    static void addQishui(List<Item> items) {
        if (!QishuiCompanionDownload.supportedPlatform()) {
            items.add(item("qishui", "汽水签名后端", "Windows x64 专用", "", Group.AUDIO,
                    Status.UNSUPPORTED, -1, "当前平台不支持", true, "", null));
            return;
        }
        String phase = QishuiCompanionDownload.catalogPhase();
        Status status = "DOWNLOADING".equals(phase)
                ? (HttpDownloadRace.networkState().waitingTasks() > 0 ? Status.WAITING_NETWORK : Status.DOWNLOADING)
                : "INSTALLING".equals(phase) ? Status.INSTALLING
                : "STARTING".equals(phase) ? Status.INSTALLING
                : "FAILED".equals(phase) ? Status.FAILED
                : QishuiCompanionDownload.catalogIsInstalled() ? Status.INSTALLED : Status.NOT_INSTALLED;
        items.add(item("qishui", "汽水签名后端", "39.8 MB · 首次解析汽水歌曲时安装",
                QishuiCompanionDownload.installRoot().getAbsolutePath(), Group.AUDIO,
                status, QishuiCompanionDownload.catalogProgress(), QishuiCompanionDownload.catalogFailure(), true,
                status == Status.NOT_INSTALLED || status == Status.FAILED ? "安装" : "",
                status == Status.NOT_INSTALLED || status == Status.FAILED
                        ? QishuiCompanionDownload::requestInstall : null));
    }

    static void addZstd(List<Item> items) {
        String phase = ZstdNativeDownload.catalogPhase();
        Status status = ZstdNativeDownload.catalogVerified() ? Status.INSTALLED
                : "DOWNLOADING".equals(phase)
                ? (HttpDownloadRace.networkState().waitingTasks() > 0 ? Status.WAITING_NETWORK : Status.DOWNLOADING)
                : "FAILED".equals(phase) ? Status.FAILED : Status.NOT_INSTALLED;
        items.add(item("zstd", "网易云打卡压缩组件", "1.9 MB · 网易云登录或上报时安装",
                ZstdNativeDownload.cachedFile().getAbsolutePath(), Group.AUDIO, status,
                ZstdNativeDownload.catalogProgress(), ZstdNativeDownload.catalogFailure(), true,
                status == Status.NOT_INSTALLED || status == Status.FAILED ? "安装" : "",
                status == Status.NOT_INSTALLED || status == Status.FAILED ? ZstdNativeDownload::ensureJar : null));
    }

    static void addClosure(List<Item> items) {
        String phase = ClosureCompilerDownload.catalogPhase();
        Status status = ClosureCompilerDownload.catalogVerified() ? Status.INSTALLED
                : "DOWNLOADING".equals(phase)
                ? (HttpDownloadRace.networkState().waitingTasks() > 0 ? Status.WAITING_NETWORK : Status.DOWNLOADING)
                : "FAILED".equals(phase) ? Status.FAILED : Status.NOT_INSTALLED;
        String failure = ClosureCompilerDownload.catalogFailure();
        items.add(item("closure", "LX 脚本转译器", "13.1 MB · 启动时自动补齐",
                ClosureCompilerDownload.cachedFile().getAbsolutePath(), Group.TOOLS, status,
                ClosureCompilerDownload.catalogProgress(), failure, false,
                status == Status.NOT_INSTALLED || status == Status.FAILED ? "安装" : "",
                status == Status.NOT_INSTALLED || status == Status.FAILED
                        ? ClosureCompilerDownload::ensureDownload : null));
    }

    static void addFfmpegNative(List<Item> items) {
        FfmpegNativeAssets.Snapshot state = FfmpegNativeAssets.snapshot();
        Status status;
        boolean embedded = FfmpegRuntime.hasEmbeddedNative();
        // An embedded Android archive still has to be installed into a launcher-private directory.
        boolean installable = FfmpegRuntime.embeddedNativeNeedsInstall();
        if (FfmpegRuntime.linkageFailure() != null) status = Status.FAILED;
        else if ((embedded && !installable) || FfmpegRuntime.isLoaded() || state.phase() == FfmpegNativeAssets.Phase.READY) status = Status.INSTALLED;
        else status = switch (state.phase()) {
            case DOWNLOADING -> HttpDownloadRace.networkState().waitingTasks() > 0 ? Status.WAITING_NETWORK : Status.DOWNLOADING;
            case INSTALLING -> Status.INSTALLING;
            case FAILED -> Status.FAILED;
            case UNSUPPORTED -> Status.UNSUPPORTED;
            default -> Status.NOT_INSTALLED;
        };
        boolean canPrepare = (!embedded || installable) && FfmpegRuntime.linkageFailure() == null
                && (status == Status.NOT_INSTALLED || status == Status.FAILED);
        String message = FfmpegRuntime.linkageFailure() == null ? state.detail() : "原生音频初始化失败，修复依赖后请重启游戏";
        String location = ConfigPaths.FFMPEG_NATIVE_ROOT.getAbsolutePath();
        String source = installable ? "精简版 · 内置，首次使用解压"
                : embedded ? "Windows 随包内置" : "首次使用按需下载";
        items.add(item("ffmpeg-native", "音频解码引擎", "FFmpeg 8.1.2 · JavaCPP · " + source, location, Group.AUDIO,
                status, state.percent(), message, false, canPrepare ? "解压/修复" : "",
                canPrepare ? FfmpegNativeAssets::retryAsync : null));
    }

    static void addFolia(List<Item> items) {
        for (FoliaModelManager.Kind kind : FoliaModelManager.Kind.values()) {
            boolean six = kind == FoliaModelManager.Kind.HTDEMUCS_6S;
            if (six && !com.muoniumplayer.automix.inference.PortablePlatform.SUPPORTED) continue;
            if (kind == FoliaModelManager.Kind.RUNTIME && FoliaModelManager.isAndroidPlatform()) continue;
            if (kind == FoliaModelManager.Kind.ONNX_RUNTIME && !FoliaModelManager.isAndroidPlatform()) continue;
            boolean installed = FoliaModelManager.catalogVerified(kind);
            if (kind == FoliaModelManager.Kind.HTDEMUCS && !installed && !ComponentRemoval.disabled(ComponentRemoval.modelId(kind))
                    && com.muoniumplayer.automix.inference.PortablePlatform.SUPPORTED) continue;
            boolean downloading = FoliaModelManager.isDownloading(kind);
            boolean installing = FoliaModelManager.isInstalling(kind);
            Status status = installed ? Status.INSTALLED : downloading
                    ? (HttpDownloadRace.networkState().waitingTasks() > 0 ? Status.WAITING_NETWORK : Status.DOWNLOADING)
                    : installing ? Status.INSTALLING : Status.NOT_INSTALLED;
            String title = kind == FoliaModelManager.Kind.BEAT_THIS ? "Beat This!"
                    : kind == FoliaModelManager.Kind.HTDEMUCS ? "HTDemucs" : FoliaModelManager.kindLabel(kind);
            items.add(item("folia-" + kind.name().toLowerCase(java.util.Locale.ROOT),
                    "Folia · " + title, six ? "130.1 MB · AUTOMIX 与六轨共用" : switch (kind) {
                        case BEAT_THIS -> "79.2 MB · 节拍与速度分析";
                        case HTDEMUCS -> "103.6 MB · 人声与伴奏分离";
                        case RUNTIME -> "桌面端模型推理环境";
                        default -> "安卓端模型推理环境";
                    },
                    FoliaModelManager.path(kind).getAbsolutePath(), Group.AUTOMIX, status,
                    FoliaModelManager.progressPercent(kind), "", true,
                    installed || downloading || installing ? "" : "安装",
                    installed || downloading || installing
                            ? null : () -> FoliaModelManager.downloadAsync(kind, null)));
        }
    }

    static void addEmbedded(List<Item> items) {
        if (!System.getProperty("os.name", "").startsWith("Windows")) return;
        var dx = com.muoniumplayer.core.settings.UserStorage.component("runtime/dx12",
                ComponentStorage.state("native/dx12"));
        embedded(items, "dx12", "Direct3D 12", Group.GRAPHICS, dx, "muonium_d3d12.dll");
        embedded(items, "smtc", "系统媒体控制", Group.AUDIO, ConfigPaths.SMTC_DIR, "MuoniumMedia-*.dll");
    }

    private static void embedded(List<Item> items, String id, String title, Group group,
                                 java.io.File folder, String glob) {
        var root = folder.toPath();
        if (!java.nio.file.Files.isDirectory(root, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        var matcher = root.getFileSystem().getPathMatcher("glob:" + glob);
        try (var files = java.nio.file.Files.walk(root, 2)) {
            var dll = files.filter(p -> matcher.matches(p.getFileName())
                    && java.nio.file.Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)).findFirst();
            dll.ifPresent(p -> items.add(item(id, title, "内置组件 · 宿主加载时校验",
                    p.toAbsolutePath().toString(), group, Status.INSTALLED, 100, "", false, "", null)));
        } catch (java.io.IOException | java.io.UncheckedIOException unavailable) {
            items.add(item(id, title, "无法读取本地组件", "", group, Status.FAILED, 0, "", false, "", null));
        }
    }

    private static Item item(String id, String name, String detail, String location, Group group,
                             Status status, int progress, String message, boolean optional,
                             String actionLabel, Runnable action) {
        return new Item(id, name, detail, location, group, status, progress, message,
                optional, actionLabel, action);
    }
}
