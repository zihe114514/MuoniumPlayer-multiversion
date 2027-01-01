package com.muoniumplayer.settings;

import com.muoniumplayer.player.MusicSpin;
import com.muoniumplayer.player.TransparentMode;

/**
 * 描述一个已持久化的浮点 HUD 外观设置。
 *
 * <p>元数据、校验和字段访问都位于设置层，使 UI 表面不必
 * 复制基于 switch 到 {@link PlayerConfig} 的映射。</p>
 */
public enum PlayerSetting {
    CURRENT_LINE_SCALE("整行缩放", 0.95f, 1.16f),
    CURRENT_WORD_SCALE("逐字放大", 0.00f, 0.28f),
    CURRENT_GLOW("当前行发光", 0.00f, 1.00f),
    FULLSCREEN_GLOW("全屏逐字发光", 0.00f, 1.00f),
    /**
     * 光晕铺多远。所有歌词共用一个倍率而不是各留一个像素半径：sigma 按字号取比例，
     * 14px 的桌面歌词和 32.5px 的全屏歌词用同一个像素数只会一边糊一边看不见。
     */
    LYRIC_GLOW_SPREAD("发光扩散", 0.50f, 1.80f),
    // 桌面歌词的逐字效果四项。标签不带「OSD」前缀：它们归在歌词设置的「逐字效果」一节里，
    // 节标题已经交代了语境。其中「逐字鼓动」不叫「逐字放大」—— 那是下面全屏歌词页那个
    // CURRENT_WORD_SCALE 的名字（唱到的词弹一下的幅度），两个设置作用在不同界面上，不能重名。
    OSD_TRANSITION("逐字KTV动画", 4.00f, 32.00f),
    OSD_PULSE("逐字鼓动", 0.00f, 0.15f),
    OSD_SMOOTHNESS("逐字动画平滑", 0.00f, 1.00f),
    OSD_DUET_SPREAD("对唱分列", 0.00f, 1.00f),
    OSD_WIDTH("桌面歌词宽度", 225.0f, 900.0f),
    OSD_HEIGHT("桌面歌词高度", 60.0f, 480.0f),
    NORMAL_OPACITY("普通透明度", 0.15f, 1.00f),
    NORMAL_SCALE("普通缩放", 0.85f, 1.05f),
    NORMAL_GLOW("其它行发光", 0.00f, 0.65f),
    NORMAL_SPACING("歌词间距", 4.00f, 22.00f),
    EDGE_FADE("淡出高度", 10.00f, 80.00f),
    SCROLL_SMOOTHNESS("滚动柔和", 0.00f, 1.00f),
    SECONDARY_OPACITY("副歌词透明", 0.30f, 1.00f),
    DYNAMIC_ISLAND_SCALE("灵动岛大小", 0.60f, 1.35f),
    DYNAMIC_ISLAND_TEXT_SCALE("灵动岛字体", 0.82f, 1.18f),
    DYNAMIC_ISLAND_MAX_WIDTH("灵动岛基础宽度", 160.0f, 720.0f),
    DYNAMIC_ISLAND_PROGRESS_HEIGHT("进度条粗细", 0.75f, 4.00f),
    DYNAMIC_ISLAND_COMPLETION_HOLD("完成停留", 0.50f, 6.00f),
    DYNAMIC_ISLAND_QUEUE_INTERVAL("排队间隔", 0.50f, 6.00f),
    DYNAMIC_ISLAND_EXPAND_SPEED("弹出速度", 0.40f, 2.50f),
    DYNAMIC_ISLAND_COLLAPSE_SPEED("收起速度", 0.40f, 2.50f),
    DYNAMIC_ISLAND_CONTENT_SPEED("内容切换速度", 0.40f, 2.50f),
    DYNAMIC_ISLAND_ENTRANCE_DURATION("入场时长(ms)", 160.0f, 1200.0f),
    DYNAMIC_ISLAND_OVERSHOOT("入场回弹", 0.00f, 2.00f),
    DYNAMIC_ISLAND_SPINNER_SPEED("加载转速", 0.30f, 3.00f),
    DYNAMIC_ISLAND_AMBIENT_STATUS("常驻状态时长(s)", 2.00f, 30.00f),
    DYNAMIC_ISLAND_AMBIENT_NOW_PLAYING("常驻歌曲时长(s)", 2.00f, 30.00f),

    /** 播放器界面打开/关闭那层整屏淡入淡出的速度倍率。1.0 = 历史默认速度。 */
    PLAYER_FADE_SPEED("界面淡入淡出速度", 0.30f, 3.00f),

    /**
     * 播放器界面内部「栏目切换」类过渡的速度倍率：内容页淡入缩放与侧栏选中指示条的滑动。
     * 1.25 = 出厂默认（比历史速度略快一档），1.0 = 历史速度。
     */
    PLAYER_UI_SWITCH_SPEED("界面切换动画速度", 0.30f, 3.00f),

    /** 歌词搜索弹窗那一页的整体缩放倍率。 */
    LYRIC_SEARCH_UI_SCALE("弹窗界面缩放", 0.80f, 2.50f),

    // 各套「文字 PV」全屏歌词样式参数。区间取参考实现的可调范围。
    LYRIC_FONT_SCALE("歌词字号", 0.60f, 1.80f),
    LUMINOUS_WORD_SPACING("词距", 0.20f, 1.60f),
    LUMINOUS_FLOAT("浮动幅度", 0.00f, 2.00f),
    PARTITA_STAGGER_MIN("错落下限", 0.00f, 90.00f),
    PARTITA_STAGGER_MAX("错落上限", 20.00f, 220.00f),
    FUME_TEXT_HOLD("余韵留存", 0.40f, 2.50f),
    FUME_CAMERA_SPEED("镜头速度", 0.40f, 2.50f),
    FUME_HERO_SCALE("主行字号", 0.70f, 1.50f),
    CAPPELLA_BUBBLE_WIDTH("气泡宽度", 0.50f, 0.95f),
    CAPPELLA_EMOJI_CHANCE("表情频率", 0.00f, 0.45f),
    TILT_SPLIT("分段概率", 0.00f, 1.00f),
    TILT_STYLE("倾斜概率", 0.00f, 1.00f),
    DIORAMA_DEPTH("景深间隔", 0.40f, 2.00f),
    PENDOLO_ARC_RADIUS("弧半径", 0.25f, 0.70f),
    PENDOLO_ARC_ANGLE("弧张角", 60.00f, 160.00f),
    PENDOLO_ACTIVE_SCALE("当前行放大", 1.00f, 1.60f),

    // ---- 桌面歌词 Blossom 样式 ----
    BLOSSOM_LINES("可见行数", 1.00f, 5.00f),
    BLOSSOM_BLUR("面板模糊", 0.00f, 1.00f),
    BLOSSOM_OPACITY("面板底色", 0.00f, 1.00f),
    BLOSSOM_BORDER("踩点描边", 0.00f, 1.00f),
    // 真玻璃材质三项。区间与 PlayerConfig 读档时的钳位一致，改一边要改另一边。
    /** 背后画面糊多狠，单位 GUI 像素的 sigma；0 就是不糊，只压暗。 */
    GLASS_BLUR("玻璃模糊", 0.00f, 32.00f),
    /** 玻璃自身颜色多浓：0 完全透出背景，1 基本看不见背景。 */
    GLASS_TINT("玻璃浓度", 0.00f, 1.00f),
    /** 边缘那圈光的强度。 */
    GLASS_EDGE_GLOW("玻璃边缘光", 0.00f, 1.50f),
    // 四处界面各自的模糊倍率：乘在 GLASS_BLUR 那一档之上，1 = 与全局同档。
    /** 播放器主面板的模糊倍率。 */
    GLASS_BLUR_PLAYER("面板模糊倍率", 0.25f, 2.00f),
    /** 灵动岛的模糊倍率。岛小，默认比面板轻。 */
    GLASS_BLUR_ISLAND("灵动岛模糊倍率", 0.25f, 2.00f),
    /** 桌面歌词卡片的模糊倍率。 */
    GLASS_BLUR_LYRIC("歌词卡模糊倍率", 0.25f, 2.00f),
    /** 三套 HUD 编辑器的模糊倍率。 */
    GLASS_BLUR_EDITORS("编辑器模糊倍率", 0.25f, 2.00f),
    /** 亮部溢出：玻璃后面那团亮的东西往面内晕开多少。0 = 整条链路一格都不画。 */
    GLASS_BLOOM("玻璃亮部溢出", 0.00f, 1.00f),
    /**
     * 相邻玻璃的融合半径，画布局部像素。0 = 每块各画各的边。
     *
     * <p>接在枚举<em>末尾</em>。现在的存档与设置中心都按<b>名字</b>认条目（{@code PlayerConfig.save()} 写的是
     * 字段名，设置中心的滑条 id 是 {@code setting/<枚举名>}），枚举顺序不影响已保存的值；
     * 仍然追加在末尾，是为了让 diff 里一眼看得出「只加没动」，也免得哪天有按序号的旧存档回潮。</p>
     */
    GLASS_FUSION("玻璃融合半径", 0.00f, 32.00f),
    SPECTRUM_OPACITY("频谱透明度", 0.15f, 0.85f),
    SPECTRUM_HEIGHT("频谱高度", 0.50f, 1.50f),
    SPECTRUM_BAR_COUNT_CUSTOM("自定义频谱柱数", 48.0f, 256.0f),
    // ---- 3D 世界歌词 ----
    WORLD_LYRICS_DISTANCE("3D歌词 距离", 3.0f, 48.0f),
    WORLD_LYRICS_SPREAD("3D歌词 散开角", 0.0f, 60.0f),
    WORLD_LYRICS_SCALE("3D歌词 缩放", 0.4f, 6.0f),
    WORLD_LYRICS_GLOW_STRENGTH("3D歌词 发光强度", 0.00f, 1.00f),
    WORLD_LYRICS_GLOW_SPREAD("3D歌词 发光扩散", 0.00f, 3.00f),
    /** 岛顶部相对默认位置的偏移。 */
    DYNAMIC_ISLAND_Y("灵动岛位置", -20.0f, 400.0f),
    // ---- 通透模式 ----
    /** 节拍最大压扁幅度：百分比，0 关闭压缩。开关与落盘在 TransparentMode，这里只出滑条。 */
    TRANSPARENT_COMPRESSION("通透模式 压缩幅度", 0.0f, 90.0f),
    /** 节拍最大变宽幅度：最大压缩时额外涨出的横向宽度百分比。 */
    TRANSPARENT_WIDTH("通透模式 变宽幅度", 0.0f, 200.0f),
    // ---- 灵动岛音乐卡 ----
    ISLAND_MINI_CARD_SCALE("音乐卡缩放", 0.50f, 2.00f),
    // ---- 陀螺模式 ----
    /** 每个拍点步进的转角（度）：90 就是一圈四拍。开关与档位存共享层 MusicSpin，这里只出滑条。 */
    SPIN_STEP("陀螺模式 每拍转角", 30.0f, 360.0f),
    /** 不按节拍时的基础恒速（度/秒）：0 退回纯拍点步进，节拍间完全停住。 */
    SPIN_BASE_SPEED("陀螺模式 过渡转速", 0.0f, 360.0f),
    // ---- 音乐胶囊 ----
    ISLAND_MUSIC_CAPSULE_MAX_WIDTH("音乐胶囊最大长度", 160.0f, 720.0f),
    // ---- 3D 歌词随机距离区间（issue #45）：同样接在枚举末尾，理由见 GLASS_FUSION ----
    WORLD_LYRICS_DISTANCE_MIN("3D歌词 最近距离", 3.0f, 48.0f),
    WORLD_LYRICS_DISTANCE_MAX("3D歌词 最远距离", 3.0f, 48.0f),
    /** 相邻两句距离的单次最大变化量（上一句的百分比）；0 = 不限。 */
    WORLD_LYRICS_DISTANCE_STEP("3D歌词 距离步长", 0.0f, 100.0f);

    private final String label;
    private final float min;
    private final float max;

    PlayerSetting(String label, float min, float max) {
        this.label = label;
        this.min = min;
        this.max = max;
    }

    public String getLabel() {
        return label;
    }

    public float getMin() {
        return min;
    }

    public float getMax() {
        return max;
    }

    public float getValue() {
        switch (this) {
            case CURRENT_LINE_SCALE: return PlayerConfig.currentLineScale;
            case CURRENT_WORD_SCALE: return PlayerConfig.currentWordScale;
            case CURRENT_GLOW: return PlayerConfig.currentGlowStrength;
            case FULLSCREEN_GLOW: return PlayerConfig.fullscreenGlowStrength;
            case LYRIC_GLOW_SPREAD: return PlayerConfig.lyricGlowSpread;
            case OSD_TRANSITION: return PlayerConfig.osdKaraokeTransitionWidth;
            case OSD_PULSE: return PlayerConfig.osdKaraokePulseStrength;
            case OSD_SMOOTHNESS: return PlayerConfig.osdKaraokeSmoothing;
            case OSD_DUET_SPREAD: return PlayerConfig.osdDuetSpread;
            case OSD_WIDTH: return PlayerConfig.lyricWidth;
            case OSD_HEIGHT: return PlayerConfig.lyricHeight;
            case NORMAL_OPACITY: return PlayerConfig.normalOpacity;
            case NORMAL_SCALE: return PlayerConfig.normalScale;
            case NORMAL_GLOW: return PlayerConfig.normalGlowStrength;
            case NORMAL_SPACING: return PlayerConfig.normalLineSpacing;
            case EDGE_FADE: return PlayerConfig.edgeFadeSize;
            case SCROLL_SMOOTHNESS: return PlayerConfig.scrollSmoothness;
            case SECONDARY_OPACITY: return PlayerConfig.secondaryOpacity;
            case DYNAMIC_ISLAND_SCALE: return PlayerConfig.dynamicIslandScale;
            case DYNAMIC_ISLAND_Y: return PlayerConfig.dynamicIslandY;
            case DYNAMIC_ISLAND_TEXT_SCALE: return PlayerConfig.dynamicIslandTextScale;
            case DYNAMIC_ISLAND_MAX_WIDTH: return PlayerConfig.dynamicIslandMaxWidth;
            case DYNAMIC_ISLAND_PROGRESS_HEIGHT: return PlayerConfig.dynamicIslandProgressHeight;
            case DYNAMIC_ISLAND_COMPLETION_HOLD: return PlayerConfig.dynamicIslandCompletionHoldSeconds;
            case DYNAMIC_ISLAND_QUEUE_INTERVAL: return PlayerConfig.dynamicIslandQueueIntervalSeconds;
            case DYNAMIC_ISLAND_EXPAND_SPEED: return PlayerConfig.dynamicIslandExpandSpeed;
            case DYNAMIC_ISLAND_COLLAPSE_SPEED: return PlayerConfig.dynamicIslandCollapseSpeed;
            case DYNAMIC_ISLAND_CONTENT_SPEED: return PlayerConfig.dynamicIslandContentSpeed;
            case DYNAMIC_ISLAND_ENTRANCE_DURATION: return PlayerConfig.dynamicIslandEntranceDuration;
            case DYNAMIC_ISLAND_OVERSHOOT: return PlayerConfig.dynamicIslandOvershoot;
            case DYNAMIC_ISLAND_SPINNER_SPEED: return PlayerConfig.dynamicIslandSpinnerSpeed;
            case DYNAMIC_ISLAND_AMBIENT_STATUS: return PlayerConfig.dynamicIslandAmbientStatusSeconds;
            case DYNAMIC_ISLAND_AMBIENT_NOW_PLAYING: return PlayerConfig.dynamicIslandAmbientNowPlayingSeconds;
            case PLAYER_FADE_SPEED: return PlayerConfig.playerFadeSpeed;
            case PLAYER_UI_SWITCH_SPEED: return PlayerConfig.playerUiSwitchSpeed;
            case LYRIC_SEARCH_UI_SCALE: return PlayerConfig.lyricSearchUiScale;
            case LYRIC_FONT_SCALE: return PlayerConfig.lyricFontScale;
            case LUMINOUS_WORD_SPACING: return PlayerConfig.luminousWordSpacing;
            case LUMINOUS_FLOAT: return PlayerConfig.luminousFloatAmount;
            case PARTITA_STAGGER_MIN: return PlayerConfig.partitaStaggerMin;
            case PARTITA_STAGGER_MAX: return PlayerConfig.partitaStaggerMax;
            case FUME_TEXT_HOLD: return PlayerConfig.fumeTextHoldRatio;
            case FUME_CAMERA_SPEED: return PlayerConfig.fumeCameraSpeed;
            case FUME_HERO_SCALE: return PlayerConfig.fumeHeroScale;
            case CAPPELLA_BUBBLE_WIDTH: return PlayerConfig.cappellaBubbleWidth;
            case CAPPELLA_EMOJI_CHANCE: return PlayerConfig.cappellaEmojiChance;
            case TILT_SPLIT: return PlayerConfig.tiltSplitProbability;
            case TILT_STYLE: return PlayerConfig.tiltStyleProbability;
            case DIORAMA_DEPTH: return PlayerConfig.dioramaDepthSpread;
            case PENDOLO_ARC_RADIUS: return PlayerConfig.pendoloArcRadius;
            case PENDOLO_ARC_ANGLE: return PlayerConfig.pendoloArcAngle;
            case PENDOLO_ACTIVE_SCALE: return PlayerConfig.pendoloActiveScale;
            case BLOSSOM_LINES: return PlayerConfig.blossomVisibleLines;
            case BLOSSOM_BLUR: return PlayerConfig.blossomBackdropBlur;
            case BLOSSOM_OPACITY: return PlayerConfig.blossomPanelOpacity;
            case BLOSSOM_BORDER: return PlayerConfig.blossomBorderStrength;
            case GLASS_BLUR: return PlayerConfig.glassBlurSigma;
            case GLASS_TINT: return PlayerConfig.glassTintStrength;
            case GLASS_EDGE_GLOW: return PlayerConfig.glassEdgeGlow;
            case GLASS_BLUR_PLAYER: return PlayerConfig.glassBlurPlayer;
            case GLASS_BLUR_ISLAND: return PlayerConfig.glassBlurIsland;
            case GLASS_BLUR_LYRIC: return PlayerConfig.glassBlurDesktopLyric;
            case GLASS_BLUR_EDITORS: return PlayerConfig.glassBlurEditors;
            case GLASS_BLOOM: return PlayerConfig.glassBloom;
            case GLASS_FUSION: return PlayerConfig.glassFusion;
            case SPECTRUM_OPACITY: return PlayerConfig.spectrumOpacity;
            case SPECTRUM_HEIGHT: return PlayerConfig.spectrumHeight;
            case SPECTRUM_BAR_COUNT_CUSTOM: return PlayerConfig.spectrumCustomBarCount;
            case WORLD_LYRICS_DISTANCE: return PlayerConfig.worldLyricsDistance;
            case WORLD_LYRICS_SPREAD: return PlayerConfig.worldLyricsSpreadDeg;
            case WORLD_LYRICS_SCALE: return PlayerConfig.worldLyricsScale;
            case WORLD_LYRICS_GLOW_STRENGTH: return PlayerConfig.worldLyricsGlowStrength;
            case WORLD_LYRICS_GLOW_SPREAD: return PlayerConfig.worldLyricsGlowSpread;
            case TRANSPARENT_COMPRESSION: return TransparentMode.compressionPercent();
            case TRANSPARENT_WIDTH: return TransparentMode.widthPercent();
            case ISLAND_MINI_CARD_SCALE: return PlayerConfig.islandMiniCardScale;
            case ISLAND_MUSIC_CAPSULE_MAX_WIDTH: return PlayerConfig.islandMusicCapsuleMaxWidth;
            case WORLD_LYRICS_DISTANCE_MIN: return PlayerConfig.worldLyricsDistanceMin;
            case WORLD_LYRICS_DISTANCE_MAX: return PlayerConfig.worldLyricsDistanceMax;
            case WORLD_LYRICS_DISTANCE_STEP: return PlayerConfig.worldLyricsDistanceStepPercent;
            case SPIN_STEP: return MusicSpin.stepDegrees();
            case SPIN_BASE_SPEED: return MusicSpin.baseSpeed();
            default: throw new IllegalStateException("Unknown HUD setting: " + this);
        }
    }

    public void setValue(float value) {
        float clamped = Math.max(min, Math.min(max, value));
        switch (this) {
            case CURRENT_LINE_SCALE: PlayerConfig.currentLineScale = clamped; break;
            case CURRENT_WORD_SCALE: PlayerConfig.currentWordScale = clamped; break;
            case CURRENT_GLOW: PlayerConfig.currentGlowStrength = clamped; break;
            case FULLSCREEN_GLOW: PlayerConfig.fullscreenGlowStrength = clamped; break;
            case LYRIC_GLOW_SPREAD: PlayerConfig.lyricGlowSpread = clamped; break;
            case OSD_TRANSITION: PlayerConfig.osdKaraokeTransitionWidth = clamped; break;
            case OSD_PULSE: PlayerConfig.osdKaraokePulseStrength = clamped; break;
            case OSD_SMOOTHNESS: PlayerConfig.osdKaraokeSmoothing = clamped; break;
            case OSD_DUET_SPREAD: PlayerConfig.osdDuetSpread = clamped; break;
            case OSD_WIDTH: PlayerConfig.lyricWidth = clamped; break;
            case OSD_HEIGHT: PlayerConfig.lyricHeight = clamped; break;
            case NORMAL_OPACITY: PlayerConfig.normalOpacity = clamped; break;
            case NORMAL_SCALE: PlayerConfig.normalScale = clamped; break;
            case NORMAL_GLOW: PlayerConfig.normalGlowStrength = clamped; break;
            case NORMAL_SPACING: PlayerConfig.normalLineSpacing = clamped; break;
            case EDGE_FADE: PlayerConfig.edgeFadeSize = clamped; break;
            case SCROLL_SMOOTHNESS: PlayerConfig.scrollSmoothness = clamped; break;
            case SECONDARY_OPACITY: PlayerConfig.secondaryOpacity = clamped; break;
            case DYNAMIC_ISLAND_SCALE: PlayerConfig.dynamicIslandScale = clamped; break;
            case DYNAMIC_ISLAND_Y: PlayerConfig.dynamicIslandY = clamped; break;
            case DYNAMIC_ISLAND_TEXT_SCALE: PlayerConfig.dynamicIslandTextScale = clamped; break;
            case DYNAMIC_ISLAND_MAX_WIDTH: PlayerConfig.dynamicIslandMaxWidth = clamped; break;
            case DYNAMIC_ISLAND_PROGRESS_HEIGHT: PlayerConfig.dynamicIslandProgressHeight = clamped; break;
            case DYNAMIC_ISLAND_COMPLETION_HOLD: PlayerConfig.dynamicIslandCompletionHoldSeconds = clamped; break;
            case DYNAMIC_ISLAND_QUEUE_INTERVAL: PlayerConfig.dynamicIslandQueueIntervalSeconds = clamped; break;
            case DYNAMIC_ISLAND_EXPAND_SPEED: PlayerConfig.dynamicIslandExpandSpeed = clamped; break;
            case DYNAMIC_ISLAND_COLLAPSE_SPEED: PlayerConfig.dynamicIslandCollapseSpeed = clamped; break;
            case DYNAMIC_ISLAND_CONTENT_SPEED: PlayerConfig.dynamicIslandContentSpeed = clamped; break;
            case DYNAMIC_ISLAND_ENTRANCE_DURATION: PlayerConfig.dynamicIslandEntranceDuration = clamped; break;
            case DYNAMIC_ISLAND_OVERSHOOT: PlayerConfig.dynamicIslandOvershoot = clamped; break;
            case DYNAMIC_ISLAND_SPINNER_SPEED: PlayerConfig.dynamicIslandSpinnerSpeed = clamped; break;
            case DYNAMIC_ISLAND_AMBIENT_STATUS: PlayerConfig.dynamicIslandAmbientStatusSeconds = clamped; break;
            case DYNAMIC_ISLAND_AMBIENT_NOW_PLAYING: PlayerConfig.dynamicIslandAmbientNowPlayingSeconds = clamped; break;
            case PLAYER_FADE_SPEED: PlayerConfig.playerFadeSpeed = clamped; break;
            case PLAYER_UI_SWITCH_SPEED: PlayerConfig.playerUiSwitchSpeed = clamped; break;
            case LYRIC_SEARCH_UI_SCALE: PlayerConfig.lyricSearchUiScale = clamped; break;
            case LYRIC_FONT_SCALE: PlayerConfig.lyricFontScale = clamped; break;
            case LUMINOUS_WORD_SPACING: PlayerConfig.luminousWordSpacing = clamped; break;
            case LUMINOUS_FLOAT: PlayerConfig.luminousFloatAmount = clamped; break;
            // 上下限互不越过：拖上限低于下限会让「区间随机」退化成常量，看起来像随机失效。
            case PARTITA_STAGGER_MIN: PlayerConfig.partitaStaggerMin = Math.min(clamped, PlayerConfig.partitaStaggerMax); break;
            case PARTITA_STAGGER_MAX: PlayerConfig.partitaStaggerMax = Math.max(clamped, PlayerConfig.partitaStaggerMin); break;
            case FUME_TEXT_HOLD: PlayerConfig.fumeTextHoldRatio = clamped; break;
            case FUME_CAMERA_SPEED: PlayerConfig.fumeCameraSpeed = clamped; break;
            case FUME_HERO_SCALE: PlayerConfig.fumeHeroScale = clamped; break;
            case CAPPELLA_BUBBLE_WIDTH: PlayerConfig.cappellaBubbleWidth = clamped; break;
            case CAPPELLA_EMOJI_CHANCE: PlayerConfig.cappellaEmojiChance = clamped; break;
            case TILT_SPLIT: PlayerConfig.tiltSplitProbability = clamped; break;
            case TILT_STYLE: PlayerConfig.tiltStyleProbability = clamped; break;
            case DIORAMA_DEPTH: PlayerConfig.dioramaDepthSpread = clamped; break;
            case PENDOLO_ARC_RADIUS: PlayerConfig.pendoloArcRadius = clamped; break;
            case PENDOLO_ARC_ANGLE: PlayerConfig.pendoloArcAngle = clamped; break;
            case PENDOLO_ACTIVE_SCALE: PlayerConfig.pendoloActiveScale = clamped; break;
            // 行数是整数：滑块给的是浮点，四舍五入而不是截断，拖到 2.9 时读数与效果才一致。
            case BLOSSOM_LINES: PlayerConfig.blossomVisibleLines = Math.round(clamped); break;
            case BLOSSOM_BLUR: PlayerConfig.blossomBackdropBlur = clamped; break;
            case BLOSSOM_OPACITY: PlayerConfig.blossomPanelOpacity = clamped; break;
            case BLOSSOM_BORDER: PlayerConfig.blossomBorderStrength = clamped; break;
            case GLASS_BLUR: PlayerConfig.glassBlurSigma = clamped; break;
            case GLASS_TINT: PlayerConfig.glassTintStrength = clamped; break;
            case GLASS_EDGE_GLOW: PlayerConfig.glassEdgeGlow = clamped; break;
            case GLASS_BLUR_PLAYER: PlayerConfig.glassBlurPlayer = clamped; break;
            case GLASS_BLUR_ISLAND: PlayerConfig.glassBlurIsland = clamped; break;
            case GLASS_BLUR_LYRIC: PlayerConfig.glassBlurDesktopLyric = clamped; break;
            case GLASS_BLUR_EDITORS: PlayerConfig.glassBlurEditors = clamped; break;
            case GLASS_BLOOM: PlayerConfig.glassBloom = clamped; break;
            case GLASS_FUSION: PlayerConfig.glassFusion = clamped; break;
            case SPECTRUM_OPACITY: PlayerConfig.spectrumOpacity = clamped; break;
            case SPECTRUM_HEIGHT: PlayerConfig.spectrumHeight = clamped; break;
            case SPECTRUM_BAR_COUNT_CUSTOM:
                PlayerConfig.spectrumCustomBarCount = Math.max(48, Math.min(256, Math.round(clamped)));
                break;
            case WORLD_LYRICS_DISTANCE: PlayerConfig.worldLyricsDistance = clamped; break;
            case WORLD_LYRICS_SPREAD: PlayerConfig.worldLyricsSpreadDeg = clamped; break;
            case WORLD_LYRICS_SCALE: PlayerConfig.worldLyricsScale = clamped; break;
            case WORLD_LYRICS_GLOW_STRENGTH: PlayerConfig.worldLyricsGlowStrength = clamped; break;
            case WORLD_LYRICS_GLOW_SPREAD: PlayerConfig.worldLyricsGlowSpread = clamped; break;
            case TRANSPARENT_COMPRESSION: TransparentMode.setCompressionPercent(clamped); break;
            case TRANSPARENT_WIDTH: TransparentMode.setWidthPercent(clamped); break;
            case ISLAND_MINI_CARD_SCALE: PlayerConfig.islandMiniCardScale = clamped; break;
            case ISLAND_MUSIC_CAPSULE_MAX_WIDTH:
                if (Float.isFinite(value)) PlayerConfig.islandMusicCapsuleMaxWidth = clamped;
                break;
            // 随机距离的上下限互不越过：拖「最近」超过「最远」会让区间退化成一点，
            // 看起来像随机失效（与 PARTITA_STAGGER 同一条纪律）。
            case WORLD_LYRICS_DISTANCE_MIN:
                PlayerConfig.worldLyricsDistanceMin = Math.min(clamped, PlayerConfig.worldLyricsDistanceMax);
                break;
            case WORLD_LYRICS_DISTANCE_MAX:
                PlayerConfig.worldLyricsDistanceMax = Math.max(clamped, PlayerConfig.worldLyricsDistanceMin);
                break;
            case WORLD_LYRICS_DISTANCE_STEP: PlayerConfig.worldLyricsDistanceStepPercent = clamped; break;
            case SPIN_STEP: MusicSpin.setStepDegrees(clamped); break;
            case SPIN_BASE_SPEED: MusicSpin.setBaseSpeed(clamped); break;
            default: throw new IllegalStateException("Unknown HUD setting: " + this);
        }
    }
}
