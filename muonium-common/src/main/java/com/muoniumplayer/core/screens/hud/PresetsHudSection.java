package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.ncm.music.MusicAudioCache;
import com.muoniumplayer.core.ncm.music.MediaCache;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.settings.StoragePreferences;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;
import com.muoniumplayer.core.settings.UserStorage;
import com.muoniumplayer.core.settings.UserStorage.Action;

/** presets分类的条目定义。 */
final class PresetsHudSection {
    private PresetsHudSection() {}

    // id "presets" 是稳定标识（模板宿主按它在各版本树里认同一个分类），标题改了它不变。
    static Category create() {
        return new Category("presets", "模板与缓存", "存下与分享整套外观，管理音频缓存", 0xFFD8A657, HudSettingsIcons.STORAGE,
                new Group("存储概览", HudSettingsIcons.STORAGE, storageSummary(), diskSummary()),
                management(),
                locations(),
                storage(),
                cache(),
                tracks(),
                data(),
                manage(),
                restore());
    }

    private static Group management() {
        return new Group("存储与组件管理", HudSettingsIcons.STORAGE,
            storageRow(StoragePanel::diagnosis, "只检查本地文件，不下载或删除。缓存异常见下方分类统计。", () -> "开始诊断", StoragePanel::inspect),
            storageRow(StoragePanel::components, "安装、修复、取消下载或撤销待卸载的组件。", () -> "管理组件", () -> StoragePanel.show(false)),
            storageRow(() -> "账号与登录", "查看音源账号、切换登录或退出当前账号。", () -> "管理账号", () -> StoragePanel.show(true)),
            choice("存储模式", "重启生效。独立实例共用组件，便携模式使用游戏目录。切换模式不会复制账号。", StoragePreferences::modeLabel,
                    () -> {}, new String[]{"标准共享", "独立实例", "便携模式"}, StoragePreferences::selectMode),
            storageRow(StoragePreferences::status, "打开当前个人设置目录。HUD、主题及个人配置保留明文。", () -> "配置目录", () -> StoragePanel.open(ConfigPaths.HUD.toPath().getParent())),
            storageRow(() -> "个人备份", "复制备份目录路径。备份文件不含账号，恢复前请关闭其他实例。", () -> "备份目录", () -> StoragePanel.open(UserStorage.backupDirectory())));
    }

    private static Group locations() {
        return new Group("组件位置 · 重启生效", HudSettingsIcons.STORAGE,
            storageRow(() -> StoragePreferences.folder(false), "选择可信的父目录。保留旧文件，优先复用可校验的组件。", () -> "更改位置", () -> StoragePreferences.browse(false)),
            storageRow(() -> StoragePreferences.folder(true), "只调整默认模型目录。播放设置中的手动模型位置优先。", () -> "更改位置", () -> StoragePreferences.browse(true)),
            storageRow(() -> "恢复运行组件位置", "移除本实例的组件目录偏好，保留磁盘文件。", () -> CacheSettings.confirm("runtime", "恢复默认"), () -> CacheSettings.confirmAction("runtime", () -> StoragePreferences.reset(false))),
            storageRow(() -> "恢复模型存储位置", "默认模型位置重新跟随运行组件目录，保留磁盘文件。", () -> CacheSettings.confirm("models", "恢复默认"), () -> CacheSettings.confirmAction("models", () -> StoragePreferences.reset(true))),
            storageRow(() -> "当前音乐缓存", "打开当前生效的缓存目录，并复制路径。", () -> "打开目录", () -> StoragePanel.open(ConfigPaths.CACHE_DIR.toPath())));
    }

    private static Group manage() {
        return new Group("模板管理", HudSettingsIcons.PALETTE,
            action("管理模板预设", "打开模板页面，可以套用、分享或删除模板。", PresetSettingsActions::manage),
            action("保存当前为模板", "把当前的外观和音效设置存成一个模板，起个名字。", PresetSettingsActions::save));
    }

    private static Group restore() {
        return new Group("导入与恢复", HudSettingsIcons.RESTORE,
            action("撤销上次套用", "撤销上一次套用的模板，恢复到套用前的样子。", PresetSettingsActions::undo),
            action("导入模板", "用别人分享的模板码，或打开模板文件。确认后才会套用。", PresetSettingsActions::importPreset));
    }

    private static Group cache() {
        return new Group("分类清理", HudSettingsIcons.SWEEP,
            choice("缓存上限",
                    "所有媒体共用此额度。自动回收会保留近期使用及播放中的文件。",
                    () -> NCMPlayerConfig.getMusicCacheLimitLabel(), () -> {
                        NCMPlayerConfig.cycleMusicCacheLimit();
                        MusicAudioCache.enforceLimitAsync();
                    }, cacheLimitChoices(), HudSettingsModel::setCacheLimit),
            storageRow(() -> "清理 7 天未用的缓存", "按最近使用或文件时间判断。不会清理正在播放的歌曲。", () -> CacheSettings.confirm("week", "清理"), () -> CacheSettings.confirmAction("week", () -> MediaCache.clearOld(7))),
            storageRow(() -> "清理 30 天未用的缓存", "保留近一个月使用的文件。再次点击确认。", () -> CacheSettings.confirm("month", "清理"), () -> CacheSettings.confirmAction("month", () -> MediaCache.clearOld(30))),
            toggle("仅内存播放", "下次取流生效。按内存余量预加载并混音，部分音源需等整首准备完毕。长曲或内存不足时请关闭。歌词和封面仍可缓存。", MediaStorage::memoryOnly, CacheSettings::toggleMemory),
            storageRow(() -> "合并旧多开分区", "仅回收与主目录逐字节一致的旧分区文件，保留冲突和使用中的文件。", () -> CacheSettings.confirm("sessions", "合并"), () -> CacheSettings.confirmAction("sessions", () -> MediaCache.migrate(true))),
            storageRow(() -> "解码副本 · " + MediaCache.size(MediaCache.snapshot() == null ? 0 : MediaCache.snapshot().decodedBytes()),
                    "只清理可重建的 WAV，保留下载原曲。限额开启时副本目标为总额四分之一，最多 1 GB。",
                    () -> CacheSettings.confirm("pcm", "清副本"), () -> CacheSettings.confirmAction("pcm", MediaCache::clearDecoded)),
            storageKind(MediaCache.Kind.AUDIO, "下载音频与解码副本，不含你的本地音乐原件。"),
            storageKind(MediaCache.Kind.ART, "静态歌曲封面与本地提取图。清理后按需重新获取。"),
            storageKind(MediaCache.Kind.LYRICS, "缓存的歌词文本，保留手动选词与歌词偏移。"),
            storageKind(MediaCache.Kind.ANALYSIS, "AUTOMIX 画像、节拍、响度与分轨素材。下次混音时重算。"),
            storageKind(MediaCache.Kind.TEMP, "未完成的下载与流式临时文件。仅清理超过 6 小时的残留。"));
    }

    private static Group tracks() {
        return new Group("缓存明细", HudSettingsIcons.SWEEP,
            detailHeader(),
            storageRow(CacheSettings::order, "按占用大小或最近使用时间排列，新的在前。", () -> "切换排序", CacheSettings::sort),
            storageRow(CacheSettings::pages, "每页四项，最后一页后返回首页。", () -> "下一页", CacheSettings::next),
            trackRow(0), trackRow(1), trackRow(2), trackRow(3));
    }

    static Category security() {
        return new Category("security", "账号安全", "登录保护、退出同步与自动清理", 0xFF4BC6AE, HudSettingsIcons.VISIBILITY,
            new Group("账号与会话", HudSettingsIcons.VISIBILITY,
                info("跨实例退出", "当前登录状态同步方式", com.muoniumplayer.core.ncm.music.MusicServices::syncStatus),
                info("账号存储", "登录凭据按存储模式加密保存", () -> com.muoniumplayer.core.settings.ConfigPaths.accountLocation()),
                info("凭据加密", "账号和 Cookie 仅以密文保存", com.muoniumplayer.core.settings.AccountStorage::status),
                info("旧凭据清理", "启动时自动清除旧凭据及历史副本", com.muoniumplayer.core.settings.AccountStorage::cleanupStatus)),
            new Group("隐私", HudSettingsIcons.INFO,
                info("备份范围", "账号不进入普通备份", () -> "仅备份已登记的设置与用户数据，排除凭据、代理和自定义音源脚本。")));
    }

    private static Group data() {
        return new Group("配置与用户数据 · 操作需再次确认", HudSettingsIcons.RESTORE,
            storageRow(UserStorage::managementStatus, "覆盖上次手动备份，包含当前模式的 JSON 设置、歌单和历史，不包含账号和媒体。", () -> CacheSettings.confirmLabel(Action.BACKUP, "备份"), () -> CacheSettings.manage(Action.BACKUP)),
            storageRow(() -> "恢复手动备份", "下次启动覆盖备份中对应的文件。操作前请关闭其他实例。", () -> CacheSettings.confirmLabel(Action.RESTORE, "恢复"), () -> CacheSettings.manage(Action.RESTORE)),
            storageRow(() -> "使用此实例的旧数据", "下次启动用旧设置、歌单和历史覆盖同名共享数据。建议先备份并关闭其他实例。", () -> CacheSettings.confirmLabel(Action.IMPORT, "导入"), () -> CacheSettings.manage(Action.IMPORT)),
            storageRow(() -> "重置当前设置", "下次启动重置当前模式的 JSON 设置，保留歌单、历史、账号和媒体。", () -> CacheSettings.confirmLabel(Action.RESET, "重置"), () -> CacheSettings.manage(Action.RESET)));
    }

    private static Group storage() {
        return new Group("缓存位置", HudSettingsIcons.STORAGE,
            choice("保存到", "重启后自动迁移。自定义与默认共享目录适用于所有游戏实例。",
                    MediaStorage::choice, MediaStorage::browse,
                    new String[]{"MC 目录", "自定义", "默认共享目录"}, CacheSettings::locationChoice),
            storageRow(CacheSettings::storageStatus, "MC 目录按实例保存。自定义会打开系统文件夹选择器。", () -> "复制路径", CacheSettings::copy));
    }
}
