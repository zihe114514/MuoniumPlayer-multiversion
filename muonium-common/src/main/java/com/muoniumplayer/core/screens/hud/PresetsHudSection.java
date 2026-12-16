package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.ncm.music.MusicAudioCache;
import com.muoniumplayer.core.ncm.music.MediaCache;
import com.muoniumplayer.core.settings.MediaStorage;
import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** presets分类的条目定义。 */
final class PresetsHudSection {
    private PresetsHudSection() {}

    // id "presets" 是稳定标识（模板宿主按它在各版本树里认同一个分类），标题改了它不变。
    static Category create() {
        return new Category("presets", "模板与缓存", "存下与分享整套外观，管理音频缓存", 0xFFD8A657, HudSettingsIcons.STORAGE,
                manage(),
                restore(),
                cache(),
                tracks(),
                storage());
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
        return new Group("音频缓存", HudSettingsIcons.SWEEP,
            choice("缓存上限",
                    "缓存最多占多少硬盘空间。超了就从最久没听的歌开始删。",
                    () -> NCMPlayerConfig.getMusicCacheLimitLabel(), () -> {
                        NCMPlayerConfig.cycleMusicCacheLimit();
                        MusicAudioCache.enforceLimitAsync();
                    }, cacheLimitChoices(), HudSettingsModel::setCacheLimit),
            storageRow(CacheSettings::summary, "刷新各类媒体的磁盘占用。清理需在 5 秒内再次确认，保留使用中的文件。", () -> "刷新", CacheSettings::refresh),
            storageKind(MediaCache.Kind.AUDIO, "下载音频与解码副本，不含你的本地音乐原件。"),
            storageKind(MediaCache.Kind.ART, "静态歌曲封面与本地提取图。清理后按需重新获取。"),
            storageKind(MediaCache.Kind.LYRICS, "缓存的歌词文本，保留手动选词与歌词偏移。"),
            storageKind(MediaCache.Kind.ANALYSIS, "AUTOMIX 画像、节拍、响度与分轨素材。下次混音时重算。"),
            storageKind(MediaCache.Kind.TEMP, "未完成的下载与流式临时文件。仅清理超过 6 小时的残留。"));
    }

    private static Group tracks() {
        return new Group("歌曲明细", HudSettingsIcons.SWEEP,
            storageRow(CacheSettings::pages, "按歌曲合并所有音质和解码副本，旧缓存可能只显示歌曲编号。", () -> "下一页", CacheSettings::next),
            trackRow(0), trackRow(1), trackRow(2), trackRow(3));
    }

    private static Group storage() {
        return new Group("存储与在线播放", HudSettingsIcons.STORAGE,
            toggle("仅内存播放", "下次取流生效。按内存余量预加载并混音，部分音源需等整首准备完毕。长曲或内存不足时请关闭。歌词和封面仍可缓存。", MediaStorage::memoryOnly, CacheSettings::toggleMemory),
            storageRow(CacheSettings::location, "复制已有文件夹的绝对路径后粘贴并确认。将在里面新建 MuoniumPlayer-cache，重启生效。", CacheSettings::pathButton, CacheSettings::changeDirectory),
            storageRow(CacheSettings::storageStatus, "复制正在使用的缓存路径。清理媒体不会删除账号。", () -> "复制位置", CacheSettings::copy),
            storageRow(() -> "恢复默认位置", "重启后使用游戏目录下的默认缓存。切换位置不会搬移或删除旧缓存。", () -> "恢复默认", CacheSettings::restore));
    }
}
