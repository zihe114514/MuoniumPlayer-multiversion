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
        Entry worldEffectChoice = choice("动效风格", "心象、绘光和商籁需要开启现代化渲染",
                () -> worldEffectName(), () -> cycleWorldEffect(), WORLD_EFFECTS,
                HudSettingsModel::setWorldEffect,
                () -> HudConfig.worldLyricsEnabled,
                new String[] {"不加动画。",
                        "唱到的词弹一下。",
                        "整行分成几块，带呼吸感地进出。",
                        "换句时文字飞起来重新排好，可开启拖尾。",
                        "词块飞入，外加描边大字和镜头转场。",
                        "藤蔓随歌声生长，花朵逐字绽开。选择时会开启现代化渲染。"}).sample(MotionSample.WORLD);
        Entry sonnetDecorationsToggle = toggle("商籁文字装饰",
                "显示曲线、丝带和粒子，关闭后保留文字动画",
                () -> HudConfig.worldLyricsSonnetDecorations,
                () -> { HudConfig.worldLyricsSonnetDecorations = !HudConfig.worldLyricsSonnetDecorations; saveNow(); },
                () -> HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle
                        && HudConfig.worldLyricsSonnet);
        Entry sonnetGlyphEffectsToggle = toggle("商籁字形特效",
                "显示描边大字与镜头转场，关闭后保留入场动画",
                () -> HudConfig.worldLyricsSonnetGlyphEffects,
                () -> { HudConfig.worldLyricsSonnetGlyphEffects = !HudConfig.worldLyricsSonnetGlyphEffects; saveNow(); },
                () -> HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle
                        && HudConfig.worldLyricsSonnet);

        return new Category("3D 歌词", "世界中的歌词位置、动效与光晕", 0xFF7CC8FF, HudSettingsIcons.VISIBILITY,
                placement(worldEffectChoice, sonnetDecorationsToggle, sonnetGlyphEffectsToggle),
                text(),
                glow());
    }

    private static Group placement(Entry worldEffectChoice, Entry sonnetDecorationsToggle, Entry sonnetGlyphEffectsToggle) {
        return new Group("位置与形态", HudSettingsIcons.MOVE,
            toggle("3D 歌词", "让歌词悬浮在游戏世界中",
                    () -> HudConfig.worldLyricsEnabled, () -> {
                        HudConfig.worldLyricsEnabled = !HudConfig.worldLyricsEnabled;
                        saveNow();
                    }),
            // 动效风格紧跟总开关（换得最多）；各风格的子开关跟在后面。
            worldEffectChoice,
            toggle("绘光拖尾", "为换句时飞出的文字添加光迹，关闭后仍会逐字点亮",
                    () -> HudConfig.worldLyricsHuiguangTrails,
                    () -> { HudConfig.worldLyricsHuiguangTrails = !HudConfig.worldLyricsHuiguangTrails; saveNow(); },
                    () -> HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle
                            && HudConfig.worldLyricsHuiguang),
            toggle("花信飘瓣", "开花时落下花瓣，换句时随风散去",
                    () -> HudConfig.worldLyricsBlossomPetals,
                    () -> { HudConfig.worldLyricsBlossomPetals = !HudConfig.worldLyricsBlossomPetals; saveNow(); },
                    WorldLyricsHudSection::blossomActive),
            toggle("花信蝴蝶", "让蝴蝶沿花藤飞过",
                    () -> HudConfig.worldLyricsBlossomButterfly,
                    () -> { HudConfig.worldLyricsBlossomButterfly = !HudConfig.worldLyricsBlossomButterfly; saveNow(); },
                    WorldLyricsHudSection::blossomActive),
            toggle("极光天幕", "在天空绘制随节拍起伏的极光，需支持天幕渲染",
                    () -> HudConfig.worldLyricsAurora,
                    () -> { HudConfig.worldLyricsAurora = !HudConfig.worldLyricsAurora; saveNow(); }).sample(MotionSample.AURORA)
                    .lockedWhen(() -> !com.muoniumplayer.core.lyrics3d.AuroraSky.available(), "当前环境无法绘制天幕"),
            sonnetDecorationsToggle,
            sonnetGlyphEffectsToggle,
            // 3D 歌词关着时，下面的参数置灰保留（而不是收起）：先看得到能调什么，再决定开不开。
            // 出现位置：只决定「每句生成时落在画面的哪儿」，中心档就是原来的行为。
            choice("出现位置", "显示在视线中央、四角或随机位置",
                    () -> worldAnchorName(), () -> cycleWorldAnchor(), WORLD_ANCHORS,
                    v -> {
                        // 直写档位：空 setter 会吞掉所有下拉选择（上游遗留）。
                        setWorldAnchor(v);
                    },
                    WORLD_ANCHOR_HINTS)
                    .illustrate(Preview.ANCHOR)
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」"),
            slider(HudSetting.WORLD_LYRICS_DISTANCE, "歌词与你相距多少格")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」"),
            // 随机距离（issue #45）：开关 + 区间两端。关着时两个滑条置灰保留 ——
            // 先看得到能调什么，再决定开不开（与同页其余条目同一纪律）。
            toggle("随机距离", "每句在最近和最远距离之间随机出现",
                    () -> HudConfig.worldLyricsRandomDistance, () -> {
                        HudConfig.worldLyricsRandomDistance = !HudConfig.worldLyricsRandomDistance;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」"),
            slider(HudSetting.WORLD_LYRICS_DISTANCE_MIN, "随机位置离你的最小距离，单位为格")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsRandomDistance, "开启 3D 歌词和随机距离"),
            slider(HudSetting.WORLD_LYRICS_DISTANCE_MAX, "随机位置离你的最大距离，单位为格")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsRandomDistance, "开启 3D 歌词和随机距离"),
            // 单次最大步长：区间拉大时防止相邻两句忽远忽近（读起来像在跳）。
            // 0 = 不限＝每句独立随机；数值越大越自由。手感因人而异，交给玩家调。
            slider(HudSetting.WORLD_LYRICS_DISTANCE_STEP, "限制相邻两句的距离变化比例。设为 0 时每句独立随机")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsRandomDistance, "开启 3D 歌词和随机距离"),
            keepDistance(),
            facePlayer(),
            // 「距离保持」开着时歌词整体跟着玩家平移，自动避让不参与（WorldLyricsState 跟随距离的分支）。
            toggle("自动避让", "靠近歌词时，文字自动后退",
                    () -> HudConfig.worldLyricsKeepAway, () -> {
                        HudConfig.worldLyricsKeepAway = !HudConfig.worldLyricsKeepAway;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled || HudConfig.worldLyricsKeepDistance, "开启 3D 歌词并关闭距离保持"),
            slider(HudSetting.WORLD_LYRICS_SPREAD, "多行歌词展开的扇形角度")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」"),
            slider(HudSetting.WORLD_LYRICS_SCALE, "同步放大或缩小整行歌词")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」"));
    }

    private static boolean blossomActive() {
        return HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle && HudConfig.worldLyricsBlossom;
    }

    private static Group text() {
        return new Group("文字", HudSettingsIcons.SUBTITLES,
            toggle("回屏保持", "歌词移出视野时滑回眼前，保持原距离",
                    () -> HudConfig.worldLyricsStayOnScreen, () -> {
                        HudConfig.worldLyricsStayOnScreen = !HudConfig.worldLyricsStayOnScreen;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」"),
            toggle("不沉入地面", "避免歌词陷入地面或方块",
                    () -> HudConfig.worldLyricsAboveGround, () -> {
                        HudConfig.worldLyricsAboveGround = !HudConfig.worldLyricsAboveGround;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」"),
            translation(),
            coverColors(),
            toggle("封面渐变", "用封面代表色为文字添加从左到右的渐变",
                    () -> HudConfig.worldLyricsCoverGradient, () -> {
                        HudConfig.worldLyricsCoverGradient = !HudConfig.worldLyricsCoverGradient;
                        saveNow();
                    }, () -> HudConfig.worldLyricsEnabled
                            && HudConfig.worldLyricsCoverColorMode != 0),
            // 四个色板：「封面代表色」没选「手动」、或 3D 歌词关着时置灰。
            color("色板 1", "渐变起点", ColorTarget.WORLD_LYRICS_PALETTE_0)
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled
                            || HudConfig.worldLyricsCoverColorMode != 2, "开启 3D 歌词，封面代表色选「手动」"),
            color("色板 2", "第二个渐变色", ColorTarget.WORLD_LYRICS_PALETTE_1)
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled
                            || HudConfig.worldLyricsCoverColorMode != 2, "开启 3D 歌词，封面代表色选「手动」"),
            color("色板 3", "第三个渐变色", ColorTarget.WORLD_LYRICS_PALETTE_2)
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled
                            || HudConfig.worldLyricsCoverColorMode != 2, "开启 3D 歌词，封面代表色选「手动」"),
            color("色板 4", "渐变终点", ColorTarget.WORLD_LYRICS_PALETTE_3)
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled
                            || HudConfig.worldLyricsCoverColorMode != 2, "开启 3D 歌词，封面代表色选「手动」"),
            translationEffects(),
            adaptiveRendering(),
            toggle("现代化渲染", "提升文字清晰度，解锁心象、绘光和商籁",
                    () -> HudConfig.worldLyricsModernStyle, () -> {
                        HudConfig.worldLyricsModernStyle = !HudConfig.worldLyricsModernStyle;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」"),
            toggle("分割歌词行", "把挤在同一行的两句歌词分开",
                    () -> HudConfig.worldLyricsSplitLines, () -> {
                        HudConfig.worldLyricsSplitLines = !HudConfig.worldLyricsSplitLines;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」"),
            color("文字颜色", "自定义 3D 歌词的字色",
                    ColorTarget.WORLD_LYRICS),
            keywords(),
            choice("渲染画质", "档位越高文字越清晰，也更耗性能",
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
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsModernStyle, "开启 3D 歌词和现代化渲染"));
    }

    private static Group glow() {
        return new Group("发光", HudSettingsIcons.SPARKLE,
            toggle("发光", "为歌词添加一圈光晕",
                    () -> HudConfig.worldLyricsGlowEnabled, () -> {
                        HudConfig.worldLyricsGlowEnabled = !HudConfig.worldLyricsGlowEnabled;
                        saveNow();
                    }).lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」"),
            choice("发光形态", "经典沿字形发光，辉光照亮整行",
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
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled, "开启 3D 歌词和发光"),
            choice("发光质量", "档位越高，光晕越细腻，也更耗性能",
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
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled, "开启 3D 歌词和发光"),
            // 发光关着时，强度 / 扩散 / 颜色来源置灰保留。
            slider(HudSetting.WORLD_LYRICS_GLOW_STRENGTH, "调节文字周围的光晕亮度")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled, "开启 3D 歌词和发光"),
            slider(HudSetting.WORLD_LYRICS_GLOW_SPREAD, "调节光晕范围")
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled, "开启 3D 歌词和发光"),
            choice("发光颜色", "跟随文字颜色，或单独选色",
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
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled, "开启 3D 歌词和发光"),
            color("发光颜色", "自定义文字周围的光晕",
                    ColorTarget.WORLD_LYRICS_GLOW)
                    // 发光关着、或选了「跟随字色」时置灰：前者是子开关，后者是选项延伸，两种都该灰着可见。
                    .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled
                            || HudConfig.worldLyricsGlowColorMode != 1, "开启 3D 歌词发光，颜色选「自定义」"));
    }

    private static Entry keepDistance() {
        return toggle("距离保持", "移动时歌词与你保持固定距离，自动避让暂停",
                () -> HudConfig.worldLyricsKeepDistance, () -> {
                    HudConfig.worldLyricsKeepDistance = !HudConfig.worldLyricsKeepDistance;
                    saveNow();
                }).lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」");
    }

    private static Entry facePlayer() {
        return toggle("朝向玩家", "从侧面看时，文字也会正对你",
                () -> HudConfig.worldLyricsFacePlayer, () -> {
                    HudConfig.worldLyricsFacePlayer = !HudConfig.worldLyricsFacePlayer;
                    saveNow();
                }).lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」");
    }

    private static Entry translation() {
        return choice("显示翻译", "在原文下方显示译文或罗马音",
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
                .lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」");
    }

    private static Entry coverColors() {
        return choice("封面代表色", "从封面取色，或手动指定色板",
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
                .lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」");
    }

    private static Entry translationEffects() {
        return toggle("翻译副行特效", "逐字点亮时，译文也会发光并飞入。可能影响帧率",
                () -> HudConfig.worldLyricsTransEffects, () -> {
                    HudConfig.worldLyricsTransEffects = !HudConfig.worldLyricsTransEffects;
                    saveNow();
                }).lockedWhen(() -> !HudConfig.worldLyricsEnabled
                        || HudConfig.worldLyricsTranslation != 2, "开启 3D 歌词，显示翻译选「逐字点亮」");
    }

    private static Entry adaptiveRendering() {
        return toggle("更激进的适配", "光影下歌词缺失或发暗时开启，被界面遮挡时可关闭",
                () -> HudConfig.worldLyricsHudDraw, () -> {
                    HudConfig.worldLyricsHudDraw = !HudConfig.worldLyricsHudDraw;
                    saveNow();
                }).lockedWhen(() -> !HudConfig.worldLyricsEnabled, "先开启「3D 歌词」")
                .withToggleDefault(true);
    }

    private static Entry keywords() {
        return choice("关键字染色", "在「绘光」里为指定歌词单独上色",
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
