package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;

import java.util.function.Supplier;

import static com.muoniumplayer.core.screens.hud.HudSettingsModel.*;

/** 3D 歌词分类的条目定义。 */
final class WorldLyricsHudSection {
    private WorldLyricsHudSection() {}

    static Category create() {
        Entry worldEffectChoice = choice("动效风格", "给歌词加动画。心象、绘光、商籁要先开「现代化渲染」。",
                () -> worldEffectName(), () -> cycleWorldEffect(), WORLD_EFFECTS,
                HudSettingsModel::setWorldEffect,
                () -> HudConfig.worldLyricsEnabled,
                new String[] {"不加动画。",
                        "唱到的词弹一下。",
                        "整行分成几块，带呼吸感地进出。",
                        "换句时文字飞起来重新排好，可开启拖尾。",
                        "词块飞入，外加描边大字和镜头转场。",
                        "藤蔓随歌声生长，花朵逐字绽开。选择时会开启现代化渲染。"});
        Entry sonnetDecorationsToggle = toggle("商籁文字装饰",
                "商籁风格里的曲线、丝带和粒子。关掉更省性能，文字动画还在。",
                () -> HudConfig.worldLyricsSonnetDecorations,
                () -> { HudConfig.worldLyricsSonnetDecorations = !HudConfig.worldLyricsSonnetDecorations; saveNow(); },
                () -> HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle
                        && HudConfig.worldLyricsSonnet);
        Entry sonnetGlyphEffectsToggle = toggle("商籁字形特效",
                "商籁风格里的描边大字和镜头转场。关掉更省性能，排版和入场动画还在。",
                () -> HudConfig.worldLyricsSonnetGlyphEffects,
                () -> { HudConfig.worldLyricsSonnetGlyphEffects = !HudConfig.worldLyricsSonnetGlyphEffects; saveNow(); },
                () -> HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle
                        && HudConfig.worldLyricsSonnet);

        return new Category("3D 歌词", "歌词挂进游戏世界，飘在玩家前方，转身跟着走", 0xFF7CC8FF, HudSettingsIcons.VISIBILITY,
                placement(worldEffectChoice, sonnetDecorationsToggle, sonnetGlyphEffectsToggle),
                text(),
                glow());
    }

    private static Group placement(Entry worldEffectChoice, Entry sonnetDecorationsToggle, Entry sonnetGlyphEffectsToggle) {
        return new Group("位置与形态", HudSettingsIcons.MOVE,
            toggle("3D 歌词", "把歌词放进游戏世界里，飘在你面前。下面的设置都要先开它。",
                    () -> HudConfig.worldLyricsEnabled, () -> {
                        HudConfig.worldLyricsEnabled = !HudConfig.worldLyricsEnabled;
                        saveNow();
                    }),
            // 动效风格紧跟总开关（换得最多）；各风格的子开关跟在后面。
            worldEffectChoice,
            toggle("绘光拖尾", "换句时，飞动的文字会留下光迹。关闭后仍保留飞行和逐字点亮。",
                    () -> HudConfig.worldLyricsHuiguangTrails,
                    () -> { HudConfig.worldLyricsHuiguangTrails = !HudConfig.worldLyricsHuiguangTrails; saveNow(); },
                    () -> HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle
                            && HudConfig.worldLyricsHuiguang),
            toggle("花信飘瓣", "花开时洒落花瓣，换句时随风散去。",
                    () -> HudConfig.worldLyricsBlossomPetals,
                    () -> { HudConfig.worldLyricsBlossomPetals = !HudConfig.worldLyricsBlossomPetals; saveNow(); },
                    WorldLyricsHudSection::blossomActive),
            toggle("花信蝴蝶", "让蝴蝶沿着花藤飞过。",
                    () -> HudConfig.worldLyricsBlossomButterfly,
                    () -> { HudConfig.worldLyricsBlossomButterfly = !HudConfig.worldLyricsBlossomButterfly; saveNow(); },
                    WorldLyricsHudSection::blossomActive),
            toggle("极光天幕", "播放音乐时在天空绘制随节拍起伏的极光。独立于歌词开关，需宿主支持天幕。",
                    () -> HudConfig.worldLyricsAurora,
                    () -> { HudConfig.worldLyricsAurora = !HudConfig.worldLyricsAurora; saveNow(); })
                    .lockedWhen(() -> !com.muoniumplayer.core.lyrics3d.AuroraSky.available()),
            sonnetDecorationsToggle,
            sonnetGlyphEffectsToggle,
            // 3D 歌词关着时，下面的参数置灰保留（而不是收起）：先看得到能调什么，再决定开不开。
            // 出现位置：只决定「每句生成时落在画面的哪儿」，中心档就是原来的行为。
            choice("出现位置", "歌词出现在屏幕的哪个位置。默认在视线正前方；选四个角就贴着那一角出现。",
                    () -> worldAnchorName(), () -> cycleWorldAnchor(), WORLD_ANCHORS,
                    v -> {
                        // 直写档位：空 setter 会吞掉所有下拉选择（上游遗留）。
                        setWorldAnchor(v);
                    },
                    WORLD_ANCHOR_HINTS)
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled),
            slider(HudSetting.WORLD_LYRICS_DISTANCE, "歌词飘在眼前多远（格）。")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled),
            // 随机距离（issue #45）：开关 + 区间两端。关着时两个滑条置灰保留 ——
            // 先看得到能调什么，再决定开不开（与同页其余条目同一纪律）。
            toggle("随机距离", "每一句在「最近」「最远」之间随机取一个距离，有远有近更有层次。关掉则始终用上面的固定距离。",
                    () -> HudConfig.worldLyricsRandomDistance, () -> {
                        HudConfig.worldLyricsRandomDistance = !HudConfig.worldLyricsRandomDistance;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
            slider(HudSetting.WORLD_LYRICS_DISTANCE_MIN, "随机取距离时，离你最近多少格。")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsRandomDistance),
            slider(HudSetting.WORLD_LYRICS_DISTANCE_MAX, "随机取距离时，离你最远多少格。")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsRandomDistance),
            // 单次最大步长：区间拉大时防止相邻两句忽远忽近（读起来像在跳）。
            // 0 = 不限＝每句独立随机；数值越大越自由。手感因人而异，交给玩家调。
            slider(HudSetting.WORLD_LYRICS_DISTANCE_STEP, "相邻两句最多变化上一句距离的这个比例。0 是不限制，每句独立随机；调小就变得平缓。")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsRandomDistance),
            keepDistance(),
            facePlayer(),
            // 「距离保持」开着时歌词整体跟着玩家平移，自动避让不参与（WorldLyricsState 跟随距离的分支）。
            toggle("自动避让", "快撞上歌词时它自动后退。",
                    () -> HudConfig.worldLyricsKeepAway, () -> {
                        HudConfig.worldLyricsKeepAway = !HudConfig.worldLyricsKeepAway;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled || HudConfig.worldLyricsKeepDistance),
            slider(HudSetting.WORLD_LYRICS_SPREAD, "多行歌词铺成扇形的角度。")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled),
            slider(HudSetting.WORLD_LYRICS_SCALE, "歌词整体大小。")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled));
    }

    private static boolean blossomActive() {
        return HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle && HudConfig.worldLyricsBlossom;
    }

    private static Group text() {
        return new Group("文字", HudSettingsIcons.SUBTITLES,
            toggle("回屏保持", "歌词跑出视野时自动滑回你面前，距离不变。",
                    () -> HudConfig.worldLyricsStayOnScreen, () -> {
                        HudConfig.worldLyricsStayOnScreen = !HudConfig.worldLyricsStayOnScreen;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
            toggle("不沉入地面", "歌词不会沉进地面和方块里。",
                    () -> HudConfig.worldLyricsAboveGround, () -> {
                        HudConfig.worldLyricsAboveGround = !HudConfig.worldLyricsAboveGround;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
            translation(),
            coverColors(),
            toggle("封面渐变", "每个字从左到右在封面代表色之间渐变。要先打开上面的「封面代表色」。",
                    () -> HudConfig.worldLyricsCoverGradient, () -> {
                        HudConfig.worldLyricsCoverGradient = !HudConfig.worldLyricsCoverGradient;
                        saveNow();
                    }, () -> HudConfig.worldLyricsEnabled
                            && HudConfig.worldLyricsCoverColorMode != 0),
            // 四个色板：「封面代表色」没选「手动」、或 3D 歌词关着时置灰。
            color("色板 1", "渐变起点色。", ColorTarget.WORLD_LYRICS_PALETTE_0)
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled
                            || HudConfig.worldLyricsCoverColorMode != 2),
            color("色板 2", "渐变第二色。", ColorTarget.WORLD_LYRICS_PALETTE_1)
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled
                            || HudConfig.worldLyricsCoverColorMode != 2),
            color("色板 3", "渐变第三色。", ColorTarget.WORLD_LYRICS_PALETTE_2)
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled
                            || HudConfig.worldLyricsCoverColorMode != 2),
            color("色板 4", "渐变终点色。", ColorTarget.WORLD_LYRICS_PALETTE_3)
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled
                            || HudConfig.worldLyricsCoverColorMode != 2),
            translationEffects(),
            adaptiveRendering(),
            toggle("现代化渲染", "字体更清晰、更好看。「心象」「绘光」「商籁」这三种动效要先开它。",
                    () -> HudConfig.worldLyricsModernStyle, () -> {
                        HudConfig.worldLyricsModernStyle = !HudConfig.worldLyricsModernStyle;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
            toggle("分割歌词行", "一句歌词里挤着两句时，拆成两行显示。",
                    () -> HudConfig.worldLyricsSplitLines, () -> {
                        HudConfig.worldLyricsSplitLines = !HudConfig.worldLyricsSplitLines;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
            color("文字颜色", "歌词的颜色。",
                    ColorTarget.WORLD_LYRICS),
            keywords(),
            choice("渲染画质", "越高字越清晰，也越吃性能。拿不准就用「自动」。",
                    () -> qualityTierLabel(), () -> {
                        cycleQualityTier();
                        saveNow();
                    }, new String[] {"自动", "流畅", "标准", "高清", "极致"},
                    HudSettingsModel::setQualityTier,
                    new String[] {"按屏幕分辨率自动选，拿不准就用这个。",
                            "最省，近看字边略粗糙。",
                            "默认档。",
                            "2K 屏推荐，更吃性能一些。",
                            "4K 屏推荐，最吃性能。"})
                    // 画质只作用于「现代化渲染」的字形烘焙；关掉现代化渲染后这一项置灰。
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsModernStyle));
    }

    private static Group glow() {
        return new Group("发光", HudSettingsIcons.SPARKLE,
            toggle("发光", "歌词周围带一圈光。",
                    () -> HudConfig.worldLyricsGlowEnabled, () -> {
                        HudConfig.worldLyricsGlowEnabled = !HudConfig.worldLyricsGlowEnabled;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
            choice("发光形态", "发光的样子。经典是每个字带一圈亮边，字很清楚；辉光是整行一大团柔光，更亮更梦幻。",
                    () -> HudConfig.worldLyricsGlowMode == 1 ? "辉光" : "经典", () -> {
                        HudConfig.worldLyricsGlowMode = (HudConfig.worldLyricsGlowMode + 1) % 2;
                        saveNow();
                    }, new String[] {"经典", "辉光"},
                    v -> {
                        HudConfig.worldLyricsGlowMode = "辉光".equals(v) ? 1 : 0;
                        saveNow();
                    },
                    new String[] {"每个字带一圈亮边，字很清楚。",
                            "整行一大团柔光，更亮。"})
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
            choice("发光质量", "发光的精细程度。越高越好看，也越吃性能。High 是默认档，够用了。",
                    new Supplier<String>() {
                        public String get() {
                            return HudConfig.worldLyricsGlowTier == 2 ? "Ultra"
                                    : HudConfig.worldLyricsGlowTier == 0 ? "Standard" : "High";
                        }
                    }, () -> {
                        HudConfig.worldLyricsGlowTier = (HudConfig.worldLyricsGlowTier + 1) % 3;
                        saveNow();
                    }, new String[] {"Standard", "High", "Ultra"},
                    v -> {
                        HudConfig.worldLyricsGlowTier =
                                "Ultra".equals(v) ? 2 : ("Standard".equals(v) ? 0 : 1);
                        saveNow();
                    },
                    new String[] {"最省性能。",
                            "默认档，效果和性能都均衡（推荐）。",
                            "最好看，性能开销大约是默认档的 1.5 倍。"})
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
            // 发光关着时，强度 / 扩散 / 颜色来源置灰保留。
            slider(HudSetting.WORLD_LYRICS_GLOW_STRENGTH, "发光强度。")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
            slider(HudSetting.WORLD_LYRICS_GLOW_SPREAD, "光散开多远。")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
            choice("发光颜色", "发光的颜色。可以和字的颜色一样，也可以单独选。",
                    () -> HudConfig.worldLyricsGlowColorMode == 0 ? "跟随字色" : "自定义", () -> {
                        HudConfig.worldLyricsGlowColorMode =
                                HudConfig.worldLyricsGlowColorMode == 0 ? 1 : 0;
                        saveNow();
                    }, new String[] {"跟随字色", "自定义"},
                    v -> {
                        HudConfig.worldLyricsGlowColorMode =
                                "跟随字色".equals(v) ? 0 : 1;
                        saveNow();
                    },
                    new String[] {"光的颜色跟着字变：白字白光，蓝字蓝光。",
                            "用下面的「发光颜色」自己选。"})
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
            color("发光颜色", "发光的颜色。",
                    ColorTarget.WORLD_LYRICS_GLOW)
                    // 发光关着、或选了「跟随字色」时置灰：前者是子开关，后者是选项延伸，两种都该灰着可见。
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled
                            || HudConfig.worldLyricsGlowColorMode != 1));
    }

    private static Entry keepDistance() {
        return toggle("距离保持", "走动时歌词跟着你，始终保持那么远。关掉就钉在原地；开着它，「自动避让」不生效。",
                () -> HudConfig.worldLyricsKeepDistance, () -> {
                    HudConfig.worldLyricsKeepDistance = !HudConfig.worldLyricsKeepDistance;
                    saveNow();
                }).lockedWhen(() -> !HudConfig.worldLyricsEnabled);
    }

    private static Entry facePlayer() {
        return toggle("朝向玩家", "歌词永远正对你。关掉后转到侧面看是扁的。",
                () -> HudConfig.worldLyricsFacePlayer, () -> {
                    HudConfig.worldLyricsFacePlayer = !HudConfig.worldLyricsFacePlayer;
                    saveNow();
                }).lockedWhen(() -> !HudConfig.worldLyricsEnabled);
    }

    private static Entry translation() {
        return choice("显示翻译", "在歌词下方显示翻译或罗马音。",
                new Supplier<String>() {
                    public String get() {
                        return HudConfig.worldLyricsTranslation == 2 ? "逐字点亮"
                                : HudConfig.worldLyricsTranslation == 1 ? "整行淡入" : "关";
                    }
                }, () -> {
                    HudConfig.worldLyricsTranslation = (HudConfig.worldLyricsTranslation + 1) % 3;
                    saveNow();
                }, new String[] {"关", "整行淡入", "逐字点亮"},
                v -> {
                    // 直写档位：空 setter 会吞掉所有下拉选择（上游遗留）。
                    HudConfig.worldLyricsTranslation =
                            "逐字点亮".equals(v) ? 2 : ("关".equals(v) ? 0 : 1);
                    saveNow();
                },
                new String[] {"不显示。",
                        "整行一起出现。",
                        "跟着演唱进度一个字一个字点亮。"})
                .lockedWhen(() -> !HudConfig.worldLyricsEnabled);
    }

    private static Entry coverColors() {
        return choice("封面代表色", "歌词的颜色从哪来。",
                new Supplier<String>() {
                    public String get() {
                        return HudConfig.worldLyricsCoverColorMode == 2 ? "手动"
                                : HudConfig.worldLyricsCoverColorMode == 1 ? "自动提取" : "关";
                    }
                }, () -> {
                    HudConfig.worldLyricsCoverColorMode = (HudConfig.worldLyricsCoverColorMode + 1) % 3;
                    saveNow();
                }, new String[] {"关", "自动提取", "手动"},
                v -> {
                    HudConfig.worldLyricsCoverColorMode =
                            "手动".equals(v) ? 2 : ("自动提取".equals(v) ? 1 : 0);
                    saveNow();
                },
                new String[] {"用下面的「文字颜色」。",
                        "自动从专辑封面里取四种颜色，换歌自动跟着变。",
                        "用下面的色板 1 到 4，自己选颜色。"})
                .lockedWhen(() -> !HudConfig.worldLyricsEnabled);
    }

    private static Entry translationEffects() {
        return toggle("翻译副行特效", "「逐字点亮」时，翻译行也带发光和飞入动画。比较吃性能，卡的话可以关。",
                () -> HudConfig.worldLyricsTransEffects, () -> {
                    HudConfig.worldLyricsTransEffects = !HudConfig.worldLyricsTransEffects;
                    saveNow();
                }).lockedWhen(() -> !HudConfig.worldLyricsEnabled
                        || HudConfig.worldLyricsTranslation != 2);
    }

    private static Entry adaptiveRendering() {
        return toggle("更激进的适配", "光影下歌词不显示、发暗或花屏时保持开启；歌词被其它界面挡住时可关掉。",
                () -> HudConfig.worldLyricsHudDraw, () -> {
                    HudConfig.worldLyricsHudDraw = !HudConfig.worldLyricsHudDraw;
                    saveNow();
                }).lockedWhen(() -> !HudConfig.worldLyricsEnabled)
                .withToggleDefault(true);
    }

    private static Entry keywords() {
        return choice("关键字染色", "在「绘光」动效里，把歌词里某些特定的字染成别的颜色。关掉则整句一个颜色。",
                () -> keywordPresetLabel(), () -> {
                    cycleKeywordPreset();
                    saveNow();
                }, keywordPresetChoices(), HudSettingsModel::setKeywordPreset,
                new String[] {"整句一个颜色。",
                        "花火、星、月、夜、梦 这几个字染成樱红。",
                        "光、闪、雷、风、翼 这几个字染成苍蓝。",
                        "草、风、森、叶、夏 这几个字染成翠绿。",
                        "日、炎、夏、阳、梦 这几个字染成琥珀。"});
    }
}
