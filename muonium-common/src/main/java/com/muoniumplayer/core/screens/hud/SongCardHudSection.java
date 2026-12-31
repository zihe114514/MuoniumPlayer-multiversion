package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;
import com.muoniumplayer.core.settings.HudConfig;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 歌曲信息卡分类的条目定义。 */
final class SongCardHudSection {
    private SongCardHudSection() {}

    static Category create() {
        Entry infoCardBackdropChoice = choice("信息卡背景",
                "选择歌卡的底色和材质",
                () -> infoCardBackdropName(), () -> {
                    HudConfig.infoCardBackdrop =
                            (HudConfig.infoCardBackdrop + 1) % (HudConfig.INFO_CARD_BACKDROP_MAX + 1);
                    saveNow();
                }, infoCardBackdropChoices(), HudSettingsModel::setInfoCardBackdrop)
                    .illustrate(Preview.SONG_CARD)
                // 信息卡关着时置灰保留：底色是卡片的一部分，卡片不显示时改它没有效果。
                .lockedWhen(() -> !infoEnabled(), "先开启「歌曲信息栏」");

        return new Category("歌曲信息卡", "位置、封面与信息标签", 0xFFFFA971, HudSettingsIcons.ALBUM,
                // 只有「信息卡背景」跟着总开关置灰（底色是卡片的一部分，卡片不显示时改它没有效果）。
                display(infoCardBackdropChoice),
                artwork());
    }

    private static Group display(Entry infoCardBackdropChoice) {
        return new Group("显示与摆放", HudSettingsIcons.VISIBILITY,
            toggle("歌曲信息栏", "在左上角显示封面和歌名",
                    () -> infoEnabled(), () -> setInfoEnabled(!infoEnabled())),
            infoCardBackdropChoice,
            // 这个动作同时重置歌词的位置，所以不跟信息卡开关走：卡片关着、歌词开着时它照样有用。
            action("恢复默认位置与缩放",
                    "歌卡回到左上，歌词回到底部居中，缩放重设为 100%",
                    () -> resetHudPlacement()).caption("重置位置与大小"));
    }

    // 这两项不只作用于信息卡：动态封面由封面服务统一供给了歌卡与全屏页，标签语言管的是
    // 播放器各处的小标签。所以它们不跟信息卡开关走。
    private static Group artwork() {
        return new Group("封面与标签", HudSettingsIcons.ALBUM,
            toggle(() -> animatedCoverLabel(), "在歌卡和全屏页播放 MP4 或 GIF 封面",
                    () -> HudConfig.animatedCoverEnabled, () -> {
                        HudConfig.animatedCoverEnabled = !HudConfig.animatedCoverEnabled;
                        syncAnimatedCoverModuleValue();
                        saveNow();
                    }).sample(MotionSample.COVER),
            choice("标签语言",
                    "设置音源、音质和歌词标签的语言",
                    () -> NCMPlayerConfig.getNowPlayingTagLanguageLabel(), () -> NCMPlayerConfig.toggleNowPlayingTagsInEnglish(), tagLanguageChoices(), HudSettingsModel::setTagLanguage,
                    new String[] {"更直观。", "胶囊里更清楚。"}).sample(MotionSample.TAGS));
    }
}
