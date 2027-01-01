package com.muoniumplayer.core.screens.hud;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.switching.CrossSourceSwitcher;
import com.muoniumplayer.core.ncm.music.FocusVolumeDucker;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.ncm.music.VoicechatBroadcast;
import com.muoniumplayer.automix.ui.AutomixTransitionAnimation;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.HudSettingsIcons;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 播放设置分类的条目定义。 */
final class PlaybackHudSection {
    private PlaybackHudSection() {}

    static Category create() {
        return new Category("播放设置", "歌曲获取、衔接与音频输出", 0xFF5FD3E8, HudSettingsIcons.SPEED,
                sources(),
                automix(),
                transitions(),
                vocalModel(),
                focus(),
                broadcast().gameOnly(),
                output());
    }

    private static Group sources() {
        var platforms = CrossSourceSwitcher.switchPlatforms();
        String[] names = new String[platforms.size() + 1];
        names[0] = "自动匹配";
        for (int i = 0; i < platforms.size(); i++) names[i + 1] = platforms.get(i).getDisplayName();
        return new Group("歌曲获取", HudSettingsIcons.TUNE,
            choice("歌曲获取优先级", "跨平台换源时优先匹配，找不到合适版本就自动选择",
                    () -> {
                        MusicPlatform current = CrossSourceSwitcher.preferredPlatform();
                        return current == null ? names[0] : current.getDisplayName();
                    }, () -> {
                        MusicPlatform current = CrossSourceSwitcher.preferredPlatform();
                        int next = current == null ? 0 : platforms.indexOf(current) + 1;
                        CrossSourceSwitcher.preferPlatform(next == platforms.size() ? null : platforms.get(next));
                        saveNow();
                    }, names, label -> {
                        if (names[0].equals(label)) CrossSourceSwitcher.preferPlatform(null);
                        else for (MusicPlatform platform : platforms) {
                            if (platform.getDisplayName().equals(label)) CrossSourceSwitcher.preferPlatform(platform);
                        }
                    }));
    }

    private static Group automix() {
        return new Group("无缝切换", HudSettingsIcons.SPEED,
            toggle("无缝切换", "在上一首结束前淡入下一首，消除切歌空隙",
                    () -> AutomixSettings.isEnabled(), () -> AutomixSettings.setEnabled(!AutomixSettings.isEnabled())).sample(MotionSample.MIX),
            // 「无缝切换」关着时，它的全部参数置灰保留。
            choice("处理方案", "原版直接淡入淡出，智能混音需安装 Folia 模型",
                    new Supplier<String>() {
                        public String get() { return AutomixSettings.getEngineLabel(); }
                    }, new Runnable() {
                        public void run() { AutomixSettings.cycleEngine(); }
                    }, engineChoices(), HudSettingsModel::setEngineChoice,
                    new String[] {"前一首渐渐变小、后一首渐渐变大，接在一起。不用装任何东西。",
                            "先用模型分析节拍和结构，再挑地方交接。"})
                    .lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"),
            toggle("进阶模式", "解锁队列「一键排列」，交接时为人声让位",
                    new BooleanSupplier() {
                        public boolean getAsBoolean() { return AutomixSettings.isAdvancedModeEnabled(); }
                    }, new Runnable() {
                        public void run() { AutomixSettings.setAdvancedModeEnabled(!AutomixSettings.isAdvancedModeEnabled()); }
                    }).lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"),
            toggle("智能动态均衡", "Folia 交接时自动压低两首歌重叠的频段",
                    new BooleanSupplier() {
                        public boolean getAsBoolean() { return AutomixSettings.isLearnedEqEnabled(); }
                    }, new Runnable() {
                        public void run() { AutomixSettings.setLearnedEqEnabled(!AutomixSettings.isLearnedEqEnabled()); }
                    }, AutomixSettings::isFoliaEngine)
                    // 只在 Folia 处理方案下才有意义（方案延伸，其它方案下收起）；方案对但总开关关着时置灰保留。
                    .lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"),
            toggle("过渡动画", "显示切歌提示，关闭不影响混音",
                    new BooleanSupplier() {
                        public boolean getAsBoolean() { return AutomixSettings.isTransitionAnimationEnabled(); }
                    }, () -> {
                        boolean enabled = !AutomixSettings.isTransitionAnimationEnabled();
                        AutomixSettings.setTransitionAnimationEnabled(enabled);
                        if (enabled) AutomixTransitionAnimation.preview();
                    }).lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"),
            // 「过渡动画」关着时动画样式置灰保留：调一个不显示的动画的样式没有意义。
            choice("动画样式", "使用 EQ 曲线时需开启灵动岛",
                    new Supplier<String>() {
                        public String get() { return AutomixSettings.getTransitionAnimationStyleLabel(); }
                    }, () -> {
                        AutomixSettings.cycleTransitionAnimationStyle();
                        if (AutomixSettings.isTransitionAnimationEnabled()) AutomixTransitionAnimation.preview();
                    }, new String[] {"圆环", "EQ 曲线"}, selected -> {
                        AutomixSettings.setTransitionAnimationStyle(
                                "EQ 曲线".equals(selected) ? AutomixSettings.TransitionAnimationStyle.CURVE
                                        : AutomixSettings.TransitionAnimationStyle.RING);
                        if (AutomixSettings.isTransitionAnimationEnabled()) AutomixTransitionAnimation.preview();
                    }).sample(MotionSample.TRANSITION).gameOnly().lockedWhen(() -> !AutomixSettings.isEnabled()
                            || !AutomixSettings.isTransitionAnimationEnabled(), "开启无缝切换和过渡动画"),
            toggle("切点标记", "在进度条上标出交接点与重叠区间",
                    new BooleanSupplier() {
                        public boolean getAsBoolean() { return AutomixSettings.isCueMarkerEnabled(); }
                    }, new Runnable() {
                        public void run() { AutomixSettings.setCueMarkerEnabled(!AutomixSettings.isCueMarkerEnabled()); }
                    }).sample(MotionSample.CUE).lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"),
            choice("原版重叠时长", "两首歌同时播放的时间，Folia 会自动调整",
                    () -> AutomixSettings.getOverlapLabel(), () -> AutomixSettings.cycleOverlapSeconds(), overlapChoices(), HudSettingsModel::setOverlapChoice, () -> !AutomixSettings.isFoliaEngine())
                    .lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"));
    }

    // 这一节全部只在「无缝切换」开着时参与交接（规划与交接入口都有 isEnabled 闸：
    // AudioPlayer、CloudMusic、RoomAutomix），所以总开关关着时整节置灰保留。
    private static Group transitions() {
        return new Group("衔接手法", HudSettingsIcons.SPARKLE,
            toggle("跳过前奏", "从新歌主体切入，关闭后从头淡入",
                    () -> AutomixSettings.isSkipIntroEnabled(), () -> AutomixSettings.setSkipIntroEnabled(!AutomixSettings.isSkipIntroEnabled())).lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"),
            toggle("小节对齐", "让两首歌在交接处对齐鼓点",
                    () -> AutomixSettings.isBeatAlignEnabled(), () -> AutomixSettings.setBeatAlignEnabled(!AutomixSettings.isBeatAlignEnabled())).lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"),
            toggle("低频交换", "切歌时压低一首歌的鼓和贝斯，避免低频堆叠",
                    () -> AutomixSettings.isBassSwapEnabled(), () -> AutomixSettings.setBassSwapEnabled(!AutomixSettings.isBassSwapEnabled())).lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"),
            toggle("去人声淡入", "新歌先淡入伴奏，避免两首歌的人声重叠",
                    () -> AutomixSettings.isVocalDuckEnabled(), () -> AutomixSettings.setVocalDuckEnabled(!AutomixSettings.isVocalDuckEnabled())).lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"),
            toggle("节奏锁定", "节奏接近时微调上一首的速度来对拍，保持音高",
                    () -> AutomixSettings.isTempoLockEnabled(), () -> AutomixSettings.setTempoLockEnabled(!AutomixSettings.isTempoLockEnabled())).lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"),
            toggle("音高跳跃", "原版方案下，两首歌速度不匹配时可升降半音来协调调性",
                    () -> AutomixSettings.isPitchMatchEnabled(), () -> AutomixSettings.setPitchMatchEnabled(!AutomixSettings.isPitchMatchEnabled()), () -> !AutomixSettings.isFoliaEngine())
                    .lockedWhen(() -> !AutomixSettings.isEnabled(), "先开启「无缝切换」"));
    }

    // 模型只在 Folia 处理方案下参与分析，但文件在磁盘上，与当前选的方案无关：
    // 所以安装 / 查找 / 改位置 / 删除始终可用（换了方案也可能要腾空间），
    // 只有「模型推理状态」这个开关跟方案走 —— 没选 Folia 时它没有意义，置灰保留而不是整组消失。
    private static Group vocalModel() {
        return new Group("人声分离模型", HudSettingsIcons.STORAGE,
            toggle("模型推理状态", "在灵动岛显示 Folia 的分析进度和结果",
                    new BooleanSupplier() {
                        public boolean getAsBoolean() { return AutomixSettings.isModelInferenceStatusEnabled(); }
                    }, new Runnable() {
                        public void run() { AutomixSettings.setModelInferenceStatusEnabled(!AutomixSettings.isModelInferenceStatusEnabled()); }
                    }).gameOnly().lockedWhen(() -> !AutomixSettings.isEnabled() || !AutomixSettings.isFoliaEngine(), "开启无缝切换并选择智能混音"),
            action(() -> FoliaModelManager.statusLabel(FoliaModelManager.Kind.BEAT_THIS),
                    "供 Folia 识别节拍",
                    () -> installModel(FoliaModelManager.Kind.BEAT_THIS)).caption("安装"),
            action(() -> FoliaModelManager.statusLabel(FoliaModelManager.stemKind()),
                    "可选。分离人声与伴奏，帮助 Folia 避开演唱段",
                    () -> installModel(FoliaModelManager.stemKind())).caption("安装"),
            action(() -> FoliaModelManager.statusLabel(FoliaModelManager.runtimeKind()),
                    "请先安装，两个模型都需要它",
                    () -> installModel(FoliaModelManager.runtimeKind())).caption("安装"),
            button("从本机查找模型", "导入已有模型，无需重新下载", HudSettingsModel::scanModels).caption("查找"),
            button(FoliaModelManager::directoryLabel, "更换模型目录，不影响歌曲缓存", () -> {
                String detail = FoliaModelManager.chooseDirectory();
                DownloadDynamicIsland.showCacheSweep(detail, true);
            }).caption("更改目录"),
            button("恢复默认模型位置", "使用当前存储模式的默认目录", () -> FoliaModelManager.resetDirectory()).caption("恢复默认"),
            button("删除所有模型", "5 秒内再次确认，退出所有实例并重启后卸载。保留自定义目录和歌曲缓存", HudSettingsModel::deleteModels).caption(HudSettingsModel::deleteModelsCaption));
    }

    private static Group focus() {
        return new Group(hasGameUi() ? "切出游戏时" : "窗口失焦时", HudSettingsIcons.TUNE,
            toggle("失焦压低音乐", hasGameUi() ? "切出游戏时临时降低音量，返回后恢复" : "切换到其他窗口时降低音量，返回后恢复",
                    FocusVolumeDucker::isEnabled,
                    () -> FocusVolumeDucker.setEnabled(!FocusVolumeDucker.isEnabled())),
            choice("压低到", hasGameUi() ? "切出游戏后的音量，可设为静音" : "窗口失焦时的音量，可设为静音",
                    FocusVolumeDucker::getLevelLabel,
                    FocusVolumeDucker::cycleLevel,
                    FocusVolumeDucker.levelLabels(),
                    FocusVolumeDucker::setLevelByLabel).sample(MotionSample.DUCK)
                    .lockedWhen(() -> !FocusVolumeDucker.isEnabled(), "先开启「失焦压低音乐」"));
    }

    private static Group broadcast() {
        return new Group("语音广播", HudSettingsIcons.TUNE,
            toggle("语音广播", "向附近玩家播放音乐。你和服务器都需安装 Simple Voice Chat",
                    VoicechatBroadcast::isEnabled,
                    () -> VoicechatBroadcast.setEnabled(!VoicechatBroadcast.isEnabled())));
    }

    private static Group output() {
        return new Group("音频输出", HudSettingsIcons.TUNE,
            action("重载音频输出",
                    "切换设备后没声音时，重新连接默认输出并保留进度",
                    CloudMusic::reloadAudioOutputAsync).caption("重新连接"));
    }
}
