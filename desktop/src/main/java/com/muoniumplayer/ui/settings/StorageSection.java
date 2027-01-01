package com.muoniumplayer.ui.settings;


import com.muoniumplayer.player.MusicAudioCache;
import com.muoniumplayer.player.MusicPlatform;
import com.muoniumplayer.player.switching.NeteaseUnblockSettings;
import com.muoniumplayer.player.switching.SwitchSourceSettings;
import com.muoniumplayer.source.lxsource.LxSourceService;
import com.muoniumplayer.source.youtube.YouTubeProxySettings;
import com.muoniumplayer.ui.player.MusicSourceOverlay;
import com.muoniumplayer.ui.player.PlayerScreen;
import com.muoniumplayer.player.MediaCache;
import com.muoniumplayer.settings.MediaStorage;
import com.muoniumplayer.settings.ConfigPaths;
import com.muoniumplayer.render.SettingsIcons;
import com.muoniumplayer.settings.PlayerPreferences;

import static com.muoniumplayer.ui.settings.SettingsModel.*;
import com.muoniumplayer.settings.UserStorage;

/** presets分类的条目定义。 */
final class StorageSection {
    private StorageSection() {}

    // id "presets" 是稳定标识（模板宿主按它在各版本树里认同一个分类），标题改了它不变。
    static Category create() {
        return new Category("cache", "缓存管理", "本地音乐、封面与歌词缓存",
                0xFFD8A657, SettingsIcons.STORAGE,
                new Group("存储概览", SettingsIcons.STORAGE, storageSummary(), diskSummary()), cache(), tracks());
    }

    private static Group cache() {
        return new Group("分类清理", SettingsIcons.SWEEP,
            choice("缓存上限",
                    "所有媒体共用，自动清理会跳过近期使用和播放中的文件",
                    () -> PlayerPreferences.getMusicCacheLimitLabel(), () -> {
                        PlayerPreferences.cycleMusicCacheLimit();
                        MusicAudioCache.enforceLimitAsync();
                    }, cacheLimitChoices(), SettingsModel::setCacheLimit),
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
        return new Group("缓存明细", SettingsIcons.SWEEP,
            detailHeader(),
            storageRow(CacheSettings::order, "按大小或最近使用时间排序", () -> "切换排序", CacheSettings::sort),
            storageRow(CacheSettings::pages, "每页 4 项，末页后回到首页", () -> "下一页", CacheSettings::next),
            trackRow(0), trackRow(1), trackRow(2), trackRow(3));
    }

    static Category security() {
        Entry[] accounts = MusicSourceOverlay.OFFICIAL.stream().map(platform ->
                action(platform.getDisplayName(), "登录、管理账号或设为当前音源",
                        () -> PlayerScreen.getInstance().openAccountManager(platform))
                        .platform(platform).caption(() -> MusicSourceOverlay.accountAction(platform)))
                .toArray(Entry[]::new);
        return new Category("security", "账号与音源", "管理音乐平台账号，选择搜索和播放来源", 0xFF4BC6AE, SettingsIcons.VISIBILITY,
            new Group("音乐平台", SettingsIcons.VISIBILITY, accounts),
            new Group("更多音源", SettingsIcons.INFO,
                action("GD 音乐台", "选择子平台作为搜索来源", () -> PlayerScreen.getInstance().openGdSelector())
                        .platform(MusicPlatform.GD).caption("选择平台"),
                action("YouTube 网络代理", "设置 YouTube Music 的 HTTP 代理", () -> PlayerScreen.getInstance().openYoutubeProxy())
                        .caption(() -> YouTubeProxySettings.isEnabled() ? "已启用" : "设置代理")),
            new Group("播放解析", SettingsIcons.INFO,
                toggle("灰色歌曲解灰", "无可用音频时按歌名匹配", NeteaseUnblockSettings::isEnabled,
                        () -> NeteaseUnblockSettings.setEnabled(!NeteaseUnblockSettings.isEnabled())),
                toggle("跨平台自动换源", "解灰失败后尝试其他平台", SwitchSourceSettings::isEnabled,
                        () -> SwitchSourceSettings.setEnabled(!SwitchSourceSettings.isEnabled())),
                action("LX 自定义解析", "导入和管理 LX Music 音源脚本", () -> PlayerScreen.getInstance().openLxSources())
                        .caption(() -> LxSourceService.isEnabled() ? "已启用" : "管理脚本")),
            new Group("账号安全", SettingsIcons.VISIBILITY,
                info("账号与设置同步", "同一台电脑上的同一系统用户自动共享账号和音乐偏好", com.muoniumplayer.player.MusicServices::syncStatus),
                info("账号存储", "登录凭据按存储模式加密保存", () -> com.muoniumplayer.settings.ConfigPaths.accountLocation()),
                info("凭据加密", "账号和 Cookie 仅以密文保存", com.muoniumplayer.settings.AccountStorage::status),
                info("账号迁移", "优先保留共享账号和已退出状态", com.muoniumplayer.settings.AccountStorage::cleanupStatus)),
            new Group("隐私", SettingsIcons.INFO,
                info("备份范围", "账号不进入普通备份", () -> "仅备份已登记的设置与用户数据，排除凭据、代理和自定义音源脚本。")));
    }
}
