package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.ncm.music.CloudMusic;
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
        return new Category("播放设置", "两首歌自动衔接不断片", 0xFF5FD3E8, HudSettingsIcons.SPEED,
                automix(),
                transitions(),
                vocalModel(),
                focus(),
                broadcast(),
                output());
    }

    private static Group automix() {
        return new Group("无缝切换", HudSettingsIcons.SPEED,
            toggle("无缝切换", "开着：一首还没放完，下一首就接上来，中间不断。关掉：切歌时会停一下，有静音。",
                    () -> AutomixSettings.isEnabled(), () -> AutomixSettings.setEnabled(!AutomixSettings.isEnabled())),
            // 「无缝切换」关着时，它的全部参数置灰保留。
            choice("处理方案", "用哪种方式把两首歌接起来。原版直接淡化；Folia 会先用模型分析节拍和结构，要装模型。",
                    new Supplier<String>() {
                        public String get() { return AutomixSettings.getEngineLabel(); }
                    }, new Runnable() {
                        public void run() { AutomixSettings.cycleEngine(); }
                    }, engineChoices(), HudSettingsModel::setEngineChoice,
                    new String[] {"前一首渐渐变小、后一首渐渐变大，接在一起。不用装任何东西。",
                            "先用模型分析节拍和结构，再挑地方交接。"})
                    .lockedWhen(() -> !AutomixSettings.isEnabled()),
            toggle("进阶模式", "解锁播放队列里的「一键排列」，并让快唱完的那首在人声处让路。",
                    new BooleanSupplier() {
                        public boolean getAsBoolean() { return AutomixSettings.isAdvancedModeEnabled(); }
                    }, new Runnable() {
                        public void run() { AutomixSettings.setAdvancedModeEnabled(!AutomixSettings.isAdvancedModeEnabled()); }
                    }).lockedWhen(() -> !AutomixSettings.isEnabled()),
            toggle("智能动态均衡", "交接时自动压低新歌里和旧歌打架的频段，听起来不打架。只在 Folia 方案下有效。",
                    new BooleanSupplier() {
                        public boolean getAsBoolean() { return AutomixSettings.isLearnedEqEnabled(); }
                    }, new Runnable() {
                        public void run() { AutomixSettings.setLearnedEqEnabled(!AutomixSettings.isLearnedEqEnabled()); }
                    }, AutomixSettings::isFoliaEngine)
                    // 只在 Folia 处理方案下才有意义（方案延伸，其它方案下收起）；方案对但总开关关着时置灰保留。
                    .lockedWhen(() -> !AutomixSettings.isEnabled()),
            toggle("过渡动画", "两首歌交接时显示一个动画提示。关掉不影响衔接效果。",
                    new BooleanSupplier() {
                        public boolean getAsBoolean() { return AutomixSettings.isTransitionAnimationEnabled(); }
                    }, () -> {
                        boolean enabled = !AutomixSettings.isTransitionAnimationEnabled();
                        AutomixSettings.setTransitionAnimationEnabled(enabled);
                        if (enabled) AutomixTransitionAnimation.preview();
                    }).lockedWhen(() -> !AutomixSettings.isEnabled()),
            // 「过渡动画」关着时动画样式置灰保留：调一个不显示的动画的样式没有意义。
            choice("动画样式", "交接动画长什么样。EQ 曲线要开着灵动岛才显示。",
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
                    }).lockedWhen(() -> !AutomixSettings.isEnabled()
                            || !AutomixSettings.isTransitionAnimationEnabled()),
            toggle("切点标记", "在进度条上标出两首歌从哪里开始交接、哪一段是叠在一起的。",
                    new BooleanSupplier() {
                        public boolean getAsBoolean() { return AutomixSettings.isCueMarkerEnabled(); }
                    }, new Runnable() {
                        public void run() { AutomixSettings.setCueMarkerEnabled(!AutomixSettings.isCueMarkerEnabled()); }
                    }).lockedWhen(() -> !AutomixSettings.isEnabled()),
            choice("原版重叠时长", "两首歌叠在一起的时间。只在「原版」方案下有效，Folia 会自己判断。",
                    () -> AutomixSettings.getOverlapLabel(), () -> AutomixSettings.cycleOverlapSeconds(), overlapChoices(), HudSettingsModel::setOverlapChoice, () -> !AutomixSettings.isFoliaEngine())
                    .lockedWhen(() -> !AutomixSettings.isEnabled()));
    }

    // 这一节全部只在「无缝切换」开着时参与交接（规划与交接入口都有 isEnabled 闸：
    // AudioPlayer、CloudMusic、RoomAutomix），所以总开关关着时整节置灰保留。
    private static Group transitions() {
        return new Group("衔接手法", HudSettingsIcons.SPARKLE,
            toggle("跳过前奏", "新歌跳过前奏、直接从主体接进来。关掉则从第 0 秒开始淡入。",
                    () -> AutomixSettings.isSkipIntroEnabled(), () -> AutomixSettings.setSkipIntroEnabled(!AutomixSettings.isSkipIntroEnabled())).lockedWhen(() -> !AutomixSettings.isEnabled()),
            toggle("小节对齐", "把交接点挪到最近的节拍线上，让两首歌的鼓点对得齐。",
                    () -> AutomixSettings.isBeatAlignEnabled(), () -> AutomixSettings.setBeatAlignEnabled(!AutomixSettings.isBeatAlignEnabled())).lockedWhen(() -> !AutomixSettings.isEnabled()),
            toggle("低频交换", "交接时压掉其中一首的鼓和贝斯，两首叠在一起不会闷成一团。",
                    () -> AutomixSettings.isBassSwapEnabled(), () -> AutomixSettings.setBassSwapEnabled(!AutomixSettings.isBassSwapEnabled())).lockedWhen(() -> !AutomixSettings.isEnabled()),
            toggle("去人声淡入", "新歌淡入时先只用伴奏进来，避免两首歌的人声同时唱。",
                    () -> AutomixSettings.isVocalDuckEnabled(), () -> AutomixSettings.setVocalDuckEnabled(!AutomixSettings.isVocalDuckEnabled())).lockedWhen(() -> !AutomixSettings.isEnabled()),
            toggle("节奏锁定", "两首歌速度接近时，微调旧歌的速度去对上新歌的节拍。只改速度，不改音高；差太多就不调。",
                    () -> AutomixSettings.isTempoLockEnabled(), () -> AutomixSettings.setTempoLockEnabled(!AutomixSettings.isTempoLockEnabled())).lockedWhen(() -> !AutomixSettings.isEnabled()),
            toggle("音高跳跃", "两首歌速度对不上时，把其中一首升降一个半音，让调性更合。只在「原版」方案下有效。",
                    () -> AutomixSettings.isPitchMatchEnabled(), () -> AutomixSettings.setPitchMatchEnabled(!AutomixSettings.isPitchMatchEnabled()), () -> !AutomixSettings.isFoliaEngine())
                    .lockedWhen(() -> !AutomixSettings.isEnabled()));
    }

    // 模型只在 Folia 处理方案下参与分析，但文件在磁盘上，与当前选的方案无关：
    // 所以安装 / 查找 / 改位置 / 删除始终可用（换了方案也可能要腾空间），
    // 只有「模型推理状态」这个开关跟方案走 —— 没选 Folia 时它没有意义，置灰保留而不是整组消失。
    private static Group vocalModel() {
        return new Group("人声分离模型", HudSettingsIcons.STORAGE,
            toggle("模型推理状态", "Folia 分析歌曲时，在灵动岛上显示进度和结果。",
                    new BooleanSupplier() {
                        public boolean getAsBoolean() { return AutomixSettings.isModelInferenceStatusEnabled(); }
                    }, new Runnable() {
                        public void run() { AutomixSettings.setModelInferenceStatusEnabled(!AutomixSettings.isModelInferenceStatusEnabled()); }
                    }).lockedWhen(() -> !AutomixSettings.isEnabled() || !AutomixSettings.isFoliaEngine()),
            action(() -> FoliaModelManager.statusLabel(FoliaModelManager.Kind.BEAT_THIS),
                    "节拍识别模型，Folia 用它找拍子。点一下安装。",
                    () -> installModel(FoliaModelManager.Kind.BEAT_THIS)),
            action(() -> FoliaModelManager.statusLabel(FoliaModelManager.stemKind()),
                    "把歌拆成人声、鼓、贝斯等音轨，Folia 用它判断哪里在唱。不装也能用 Folia。点一下安装。",
                    () -> installModel(FoliaModelManager.stemKind())),
            action(() -> FoliaModelManager.statusLabel(FoliaModelManager.runtimeKind()),
                    "运行上面两个模型需要的组件，要先装它。点一下安装。",
                    () -> installModel(FoliaModelManager.runtimeKind())),
            button("从本机查找模型", "电脑上已经有模型文件的话，从这里导入，不用重新下载。", HudSettingsModel::scanModels),
            button(FoliaModelManager::directoryLabel, "模型存在哪。点一下换一个位置，不影响歌曲缓存。", () -> {
                String detail = FoliaModelManager.chooseDirectory();
                DownloadDynamicIsland.showCacheSweep(detail, true);
            }),
            button("恢复默认模型位置", "把模型位置改回默认的 config/muonium/models。", () -> FoliaModelManager.resetDirectory()),
            button("删除所有模型", "删掉上面装的所有模型，腾出空间。歌曲缓存不会删。", HudSettingsModel::deleteModels));
    }

    private static Group focus() {
        return new Group("切出游戏时", HudSettingsIcons.TUNE,
            toggle("失焦压低音乐", "切到别的窗口时把音乐变小，回到游戏再恢复。不会改你设的音量。",
                    FocusVolumeDucker::isEnabled,
                    () -> FocusVolumeDucker.setEnabled(!FocusVolumeDucker.isEnabled())),
            choice("压低到", "切出去时音乐降到多小。选「静音」就完全听不到。",
                    FocusVolumeDucker::getLevelLabel,
                    FocusVolumeDucker::cycleLevel,
                    FocusVolumeDucker.levelLabels(),
                    FocusVolumeDucker::setLevelByLabel)
                    .lockedWhen(() -> !FocusVolumeDucker.isEnabled()));
    }

    private static Group broadcast() {
        return new Group("语音广播", HudSettingsIcons.TUNE,
            toggle("语音广播", "让你附近的玩家也听到你在放的歌。需要你和服务器都装了 Simple Voice Chat。",
                    VoicechatBroadcast::isEnabled,
                    () -> VoicechatBroadcast.setEnabled(!VoicechatBroadcast.isEnabled())));
    }

    private static Group output() {
        return new Group("音频输出", HudSettingsIcons.TUNE,
            action("重载音频输出",
                    "插拔耳机或切换系统默认音频设备后没有声音时，用当前默认设备重新打开输出并保持播放进度。",
                    CloudMusic::reloadAudioOutputAsync));
    }
}
