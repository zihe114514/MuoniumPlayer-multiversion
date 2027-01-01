package com.muoniumplayer.ui.settings;


import com.muoniumplayer.render.SettingsIcons;
import com.muoniumplayer.ui.player.PlayerTheme;
import com.muoniumplayer.ui.player.ThemeColorSource;
import com.muoniumplayer.settings.PlayerSetting;


import static com.muoniumplayer.ui.settings.SettingsModel.*;

/** 外观设置分类的条目定义。 */
final class AppearanceSection {
    private AppearanceSection() {}

    static Category create() {
        Entry themeChoice = choice("播放器主题", "选择基础主题和玻璃效果",
                () -> PlayerTheme.getCurrentName(), () -> applyTheme(PlayerTheme.next()), themeChoices(), SettingsModel::setThemeChoice);

        return new Category("外观设置", "播放器主题与布局", 0xFFE59AC8, SettingsIcons.PALETTE,
                theme(themeChoice),
                layout());
    }

    private static Group theme(Entry themeChoice) {
        return new Group("主题与颜色", SettingsIcons.PALETTE,
            themeChoice,
            choice("全局配色", "跟随封面取色，切歌时自动更新",
                    () -> ThemeColorSource.current().getDisplayName(), ThemeColorSource::next,
                    ThemeColorSource.names(), ThemeColorSource::select).sample(MotionSample.COLOR),
            themeGrid());
    }

    private static Group layout() {
        return new Group("布局", SettingsIcons.RULER,
            slider(PlayerSetting.LYRIC_SEARCH_UI_SCALE,
                    "同时缩放选词窗口和文字，超过 1.5× 时窗口会变扁"));
    }
}
