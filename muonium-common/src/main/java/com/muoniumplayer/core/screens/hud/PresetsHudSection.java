package com.muoniumplayer.core.screens.hud;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.ncm.music.MusicAudioCache;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.switching.NeteaseUnblockSettings;
import com.muoniumplayer.core.ncm.music.switching.SwitchSourceSettings;
import com.muoniumplayer.core.ncm.lxsource.LxSourceService;
import com.muoniumplayer.core.ncm.youtube.YouTubeProxySettings;
import com.muoniumplayer.core.screens.ncm.MusicSourceOverlay;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.ncm.music.MediaCache;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.settings.StoragePreferences;
import com.muoniumplayer.core.settings.ConfigPaths;
import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.settings.NCMPlayerConfig;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;
import com.muoniumplayer.core.settings.UserStorage;
import com.muoniumplayer.core.settings.UserStorage.Action;

/** presets分类的条目定义。 */
final class PresetsHudSection {
    private PresetsHudSection() {}

    // id "presets" 是稳定标识（模板宿主按它在各版本树里认同一个分类），标题改了它不变。
    static Category create() {
        if (!hasGameUi()) return new Category("cache", "缓存管理", "本地音乐、封面与歌词缓存",
                0xFFD8A657, HudSettingsIcons.STORAGE,
                new Group("存储概览", HudSettingsIcons.STORAGE, storageSummary(), diskSummary()), cache(), tracks());
        return new Category("presets", "模板与缓存", "模板、缓存和组件管理", 0xFFD8A657, HudSettingsIcons.STORAGE,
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
            storageRow(StoragePanel::diagnosis, "仅检查本地文件，不下载或删除", () -> "开始诊断", StoragePanel::inspect),
            storageRow(StoragePanel::components, "安装、修复、取消下载或撤销卸载", () -> "管理组件", () -> StoragePanel.show(false)),
            storageRow(() -> "账号与登录", "切换或退出音源账号", () -> "管理账号", () -> StoragePanel.show(true)),
            choice("存储模式", "重启生效，不复制账号。独立实例共用组件，便携模式使用游戏目录", StoragePreferences::modeLabel,
                    () -> {}, new String[]{"标准共享", "独立实例", "便携模式"}, StoragePreferences::selectMode),
            storageRow(StoragePreferences::status, "打开个人设置目录，HUD、主题和配置以明文保存", () -> "配置目录", () -> StoragePanel.open(ConfigPaths.HUD.toPath().getParent())),
            storageRow(() -> "个人备份", "复制备份路径。备份不含账号，恢复前请关闭其他实例", () -> "备份目录", () -> StoragePanel.open(UserStorage.backupDirectory())));
    }

    private static Group locations() {
        return new Group("组件位置 · 重启生效", HudSettingsIcons.STORAGE,
            storageRow(() -> StoragePreferences.folder(false), "选择可信的父目录，复用校验通过的组件并保留旧文件", () -> "更改位置", () -> StoragePreferences.browse(false)),
            storageRow(() -> StoragePreferences.folder(true), "仅更改默认目录，播放页指定的位置优先", () -> "更改位置", () -> StoragePreferences.browse(true)),
            storageRow(() -> "恢复运行组件位置", "恢复本实例的组件目录，保留文件", () -> CacheSettings.confirm("runtime", "恢复默认"), () -> CacheSettings.confirmAction("runtime", () -> StoragePreferences.reset(false))),
            storageRow(() -> "恢复模型存储位置", "模型改用组件目录，保留原文件", () -> CacheSettings.confirm("models", "恢复默认"), () -> CacheSettings.confirmAction("models", () -> StoragePreferences.reset(true))),
            storageRow(() -> "当前音乐缓存", "打开缓存文件夹并复制路径", () -> "打开目录", () -> StoragePanel.open(ConfigPaths.CACHE_DIR.toPath())));
    }

    private static Group manage() {
        return new Group("模板管理", HudSettingsIcons.PALETTE,
            action("管理模板预设", "预览、套用、分享或删除模板", PresetSettingsActions::manage).caption("管理模板"),
            action("保存当前为模板", "为这套外观和音效命名并保存", PresetSettingsActions::save).caption("保存模板"));
    }

    private static Group restore() {
        return new Group("导入与恢复", HudSettingsIcons.RESTORE,
            action("撤销上次套用", "恢复到套用模板前的状态", PresetSettingsActions::undo).caption("撤销"),
            action("导入模板", "粘贴分享码或打开模板文件，确认后套用", PresetSettingsActions::importPreset).caption("导入"));
    }

    private static Group cache() {
        return new Group("分类清理", HudSettingsIcons.SWEEP,
            choice("缓存上限",
                    "所有媒体共用，自动清理会跳过近期使用和播放中的文件",
                    () -> NCMPlayerConfig.getMusicCacheLimitLabel(), () -> {
                        NCMPlayerConfig.cycleMusicCacheLimit();
                        MusicAudioCache.enforceLimitAsync();
                    }, cacheLimitChoices(), HudSettingsModel::setCacheLimit),
            storageRow(() -> "清理 7 天未用的缓存", "按上次使用时间或文件时间清理，跳过播放中的歌曲", () -> CacheSettings.confirm("week", "清理"), () -> CacheSettings.confirmAction("week", () -> MediaCache.clearOld(7))),
            storageRow(() -> "清理 30 天未用的缓存", "保留近 30 天用过的文件，再次点击确认", () -> CacheSettings.confirm("month", "清理"), () -> CacheSettings.confirmAction("month", () -> MediaCache.clearOld(30))),
            toggle("仅内存播放", "下次取流起，音频只存内存。部分音源需等整曲加载，长曲或内存不足时建议关闭。封面和歌词仍可缓存", MediaStorage::memoryOnly, CacheSettings::toggleMemory),
            storageRow(() -> "合并旧多开分区", "只回收内容相同的旧副本，保留冲突和使用中的文件", () -> CacheSettings.confirm("sessions", "合并"), () -> CacheSettings.confirmAction("sessions", () -> MediaCache.migrate(true))),
            storageRow(() -> "解码副本 · " + MediaCache.size(MediaCache.snapshot() == null ? 0 : MediaCache.snapshot().decodedBytes()),
                    "只清除可重建的 WAV，保留原曲。限额为缓存上限的 1/4，最多 1 GB",
                    () -> CacheSettings.confirm("pcm", "清副本"), () -> CacheSettings.confirmAction("pcm", MediaCache::clearDecoded)),
            storageKind(MediaCache.Kind.AUDIO, "清除下载和解码副本，保留本地原曲"),
            storageKind(MediaCache.Kind.ART, "清除封面和提取图，需要时重新获取"),
            storageKind(MediaCache.Kind.LYRICS, "清除歌词文本，保留手动选词与偏移"),
            storageKind(MediaCache.Kind.ANALYSIS, "清除节拍、响度与分轨分析，下次混音时重算"),
            storageKind(MediaCache.Kind.TEMP, "只清理超过 6 小时的未完成下载和临时文件"));
    }

    private static Group tracks() {
        return new Group("缓存明细", HudSettingsIcons.SWEEP,
            detailHeader(),
            storageRow(CacheSettings::order, "按大小或最近使用时间排序", () -> "切换排序", CacheSettings::sort),
            storageRow(CacheSettings::pages, "每页 4 项，末页后回到首页", () -> "下一页", CacheSettings::next),
            trackRow(0), trackRow(1), trackRow(2), trackRow(3));
    }

    static Category security() {
        Entry[] accounts = MusicSourceOverlay.OFFICIAL.stream().map(platform ->
                action(platform.getDisplayName(), "登录、管理账号或设为当前音源",
                        () -> NCMScreen.getInstance().openAccountManager(platform))
                        .platform(platform).caption(() -> MusicSourceOverlay.accountAction(platform)))
                .toArray(Entry[]::new);
        return new Category("security", "账号与音源", "管理音乐平台账号，选择搜索和播放来源", 0xFF4BC6AE, HudSettingsIcons.VISIBILITY,
            new Group("音乐平台", HudSettingsIcons.VISIBILITY, accounts),
            new Group("更多音源", HudSettingsIcons.INFO,
                action("GD 音乐台", "选择子平台作为搜索来源", () -> NCMScreen.getInstance().openGdSelector())
                        .platform(MusicPlatform.GD).caption("选择平台"),
                action("YouTube 网络代理", "设置 YouTube Music 的 HTTP 代理", () -> NCMScreen.getInstance().openYoutubeProxy())
                        .caption(() -> YouTubeProxySettings.isEnabled() ? "已启用" : "设置代理")),
            new Group("播放解析", HudSettingsIcons.INFO,
                toggle("灰色歌曲解灰", "无可用音频时按歌名匹配", NeteaseUnblockSettings::isEnabled,
                        () -> NeteaseUnblockSettings.setEnabled(!NeteaseUnblockSettings.isEnabled())),
                toggle("跨平台自动换源", "解灰失败后尝试其他平台", SwitchSourceSettings::isEnabled,
                        () -> SwitchSourceSettings.setEnabled(!SwitchSourceSettings.isEnabled())),
                action("LX 自定义解析", "导入和管理 LX Music 音源脚本", () -> NCMScreen.getInstance().openLxSources())
                        .caption(() -> LxSourceService.isEnabled() ? "已启用" : "管理脚本")),
            new Group("账号安全", HudSettingsIcons.VISIBILITY,
                info("跨实例退出", "当前登录状态同步方式", com.muoniumplayer.core.ncm.music.MusicServices::syncStatus),
                info("账号存储", "登录凭据按存储模式加密保存", () -> com.muoniumplayer.core.settings.ConfigPaths.accountLocation()),
                info("凭据加密", "账号和 Cookie 仅以密文保存", com.muoniumplayer.core.settings.AccountStorage::status),
                info("旧凭据清理", "启动时自动清除旧凭据及历史副本", com.muoniumplayer.core.settings.AccountStorage::cleanupStatus)),
            new Group("隐私", HudSettingsIcons.INFO,
                info("备份范围", "账号不进入普通备份", () -> "仅备份已登记的设置与用户数据，排除凭据、代理和自定义音源脚本。")));
    }

    private static Group data() {
        return new Group("配置与用户数据 · 操作需再次确认", HudSettingsIcons.RESTORE,
            storageRow(UserStorage::managementStatus, "覆盖上次备份。保存当前设置、歌单和历史，不含账号和媒体", () -> CacheSettings.confirmLabel(Action.BACKUP, "备份"), () -> CacheSettings.manage(Action.BACKUP)),
            storageRow(() -> "恢复手动备份", "下次启动用备份覆盖对应文件。请先关闭其他实例", () -> CacheSettings.confirmLabel(Action.RESTORE, "恢复"), () -> CacheSettings.manage(Action.RESTORE)),
            storageRow(() -> "使用此实例的旧数据", "下次启动用旧设置、歌单和历史覆盖同名共享数据。请先备份并关闭其他实例", () -> CacheSettings.confirmLabel(Action.IMPORT, "导入"), () -> CacheSettings.manage(Action.IMPORT)),
            storageRow(() -> "重置当前设置", "下次启动只重置当前模式的设置，保留歌单、历史、账号和媒体", () -> CacheSettings.confirmLabel(Action.RESET, "重置"), () -> CacheSettings.manage(Action.RESET)));
    }

    private static Group storage() {
        return new Group("缓存位置", HudSettingsIcons.STORAGE,
            choice("保存到", "重启后迁移。自定义与默认共享目录适用于所有实例",
                    MediaStorage::choice, MediaStorage::browse,
                    new String[]{"MC 目录", "自定义", "默认共享目录"}, CacheSettings::locationChoice),
            storageRow(CacheSettings::storageStatus, "MC 目录按实例保存，自定义时可选择文件夹", () -> "复制路径", CacheSettings::copy));
    }
}
