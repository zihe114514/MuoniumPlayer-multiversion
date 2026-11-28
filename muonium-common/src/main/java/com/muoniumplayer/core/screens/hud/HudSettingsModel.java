package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.core.ncm.music.FocusVolumeDucker;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.cine.CineSettings;
import com.muoniumplayer.core.ncm.music.MusicSpin;
import com.muoniumplayer.core.ncm.music.TransparentMode;
import com.muoniumplayer.core.ncm.music.VoicechatBroadcast;
import com.muoniumplayer.core.ncm.music.MusicAudioCache;
import com.muoniumplayer.automix.ui.AutomixTransitionAnimation;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsSettings;
import com.muoniumplayer.core.settings.DesktopLyricSetting;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;
import com.muoniumplayer.core.update.AnnouncementChecker;
import com.muoniumplayer.core.update.UpdateChecker;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.other.BrowserUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.core.widget.impl.BlossomLyricStyle;
import com.muoniumplayer.core.widget.impl.MusicLyricsWidget;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * HUD 设置界面的内容声明：分类 → 分组 → 条目。
 *
 * <p>为什么要单独一层：内置 HUD 设置界面（{@link GuiHudEditorPro}）与外部镜像
 * （OneConfig 桥）展示的必须是同一批设置项。如果各界面各自把条目硬编码一遍，
 * 加一个开关就得改两处，漏改的那一边会静默地少一项。把「有哪些项、每项怎么读怎么写、
 * 数值怎么格式化」集中到这里，界面只负责画和命中测试。</p>
 *
 * <p>条目的取值全部走 {@code Supplier} / {@code Runnable} 而不是快照：HUD 设置是实时预览的，
 * 声明必须每帧都反映最新状态。也因此这些声明是无状态的，可以安全地缓存成静态常量。</p>
 */
public final class HudSettingsModel {

    private HudSettingsModel() {
    }

    /** 条目类型。界面按这个决定右侧画什么控件、点击时做什么。 */
    public enum Kind {
        /** 连续数值，拖动轨道。 */
        SLIDER,
        /** 布尔开关。 */
        TOGGLE,
        /** 颜色，点击打开取色器。 */
        COLOR,
        /** 在若干预设之间循环，点击进下一个。 */
        CHOICE,
        /** 主题色卡网格，占一整行且高度由预设数量决定。 */
        THEME_GRID,
        /** 一次性动作按钮。 */
        ACTION
    }

    /** 颜色条目的身份。取色器要知道自己在编辑哪一个，才能把 HSB 写回正确的字段。 */
    public enum ColorTarget {
        NONE,
        /** 当前演唱行的颜色。 */
        CURRENT,
        /** 其余歌词行的颜色。 */
        NORMAL,
        /** 3D 世界歌词的文字颜色（存 HudConfig.worldLyricsColorRgb，无 OneConfig 值对象）。 */
        WORLD_LYRICS,
        /** 3D 世界歌词的发光颜色（存 HudConfig.worldLyricsGlowColorRgb，同上直写）。 */
        WORLD_LYRICS_GLOW,
        /** 3D 歌词手动色板 0..3（封面渐变端点，存 HudConfig.worldLyricsCoverPaletteRgbN）。 */
        WORLD_LYRICS_PALETTE_0,
        WORLD_LYRICS_PALETTE_1,
        WORLD_LYRICS_PALETTE_2,
        WORLD_LYRICS_PALETTE_3
    }

    public static final class Entry {
        public final Kind kind;
        private final Supplier<String> label;
        /** 一句话说明这项到底影响什么。现代设置界面里这行副标题比标签本身更有用。 */
        public final String description;
        /** SLIDER 专用。 */
        public final HudSetting setting;
        private final BooleanSupplier state;
        private final Runnable action;
        private final Supplier<String> value;
        /** CHOICE 的可选文案；供 OneConfig 这类外部 UI 生成下拉框。 */
        private final String[] choices;
        /** CHOICE 的直写入口；没有时退化为循环点击。 */
        private final Consumer<String> choiceSetter;
        public final ColorTarget colorTarget;
        /** 可选的运行时可见性钩子；旧版与 Folia 暴露不同的控件。 */
        private final BooleanSupplier visibleWhen;
        /**
         * ACTION 的两种形，语义区别不是像素而是「这行是什么」：
         * false = folia {@code StorageSettingsSection} 那种独立大行（自己就是一块，带图标底板
         * 与 ChevronRight）；true = 一组命令按钮里的一个，画成紧凑药丸与同伴并排换行
         * （{@code flex flex-wrap gap-2}，如「从本机查找 / 更改位置 / 删除所有模型」）。
         */
        public final boolean inlineButton;
        /** CHOICE 每个选项各自的一句话说明，与 {@link #choices} 同序；没有时为空数组。 */
        private final String[] choiceHints;
        private Boolean defaultToggleState;

        private Entry(Kind kind, Supplier<String> label, String description, HudSetting setting,
                      BooleanSupplier state, Runnable action, Supplier<String> value,
                      ColorTarget colorTarget) {
            this(kind, label, description, setting, state, action, value, colorTarget, null, null, null);
        }

        private Entry(Kind kind, Supplier<String> label, String description, HudSetting setting,
                      BooleanSupplier state, Runnable action, Supplier<String> value,
                      ColorTarget colorTarget, String[] choices, Consumer<String> choiceSetter) {
            this(kind, label, description, setting, state, action, value, colorTarget, choices,
                    choiceSetter, null);
        }

        private Entry(Kind kind, Supplier<String> label, String description, HudSetting setting,
                      BooleanSupplier state, Runnable action, Supplier<String> value,
                      ColorTarget colorTarget, String[] choices, Consumer<String> choiceSetter,
                      BooleanSupplier visibleWhen) {
            this(kind, label, description, setting, state, action, value, colorTarget, choices,
                    choiceSetter, visibleWhen, false, null);
        }

        private Entry(Kind kind, Supplier<String> label, String description, HudSetting setting,
                      BooleanSupplier state, Runnable action, Supplier<String> value,
                      ColorTarget colorTarget, String[] choices, Consumer<String> choiceSetter,
                      BooleanSupplier visibleWhen, boolean inlineButton, String[] choiceHints) {
            this.kind = kind;
            this.label = label;
            this.description = description;
            this.setting = setting;
            this.state = state;
            this.action = action;
            this.value = value;
            this.choices = choices;
            this.choiceSetter = choiceSetter;
            this.colorTarget = colorTarget;
            this.visibleWhen = visibleWhen;
            this.inlineButton = inlineButton;
            this.choiceHints = choiceHints;
        }

        public boolean isVisible() {
            if (visibleWhen == null) return true;
            try { return visibleWhen.getAsBoolean(); } catch (RuntimeException ignored) { return false; }
        }

        /**
         * 可选的「本行在当前环境锁死」钩子：命中时行为置灰、点击无效。
         *
         * <p>手机档（{@code GlassMobileTier}）把「真玻璃材质」整组锁死——玻璃主题在安卓
         * 上整体禁用后（见 {@code NCMTheme.isSelectable}），这些材质参数只是摆设，留着可点
         * 会让人以为改了有用。置灰画在渲染层，这里的 {@link #isLocked()} 是行为闸。</p>
         */
        private BooleanSupplier lockedWhen;

        /** 链式标记本行为条件锁死；返回自身便于构建处内联包裹。 */
        public Entry lockedWhen(BooleanSupplier when) {
            this.lockedWhen = when;
            return this;
        }

        /**
         * 再叠加一个锁死条件，与已有的取「或」；原先没有条件时等同于 {@link #lockedWhen}。
         *
         * <p>给「整组都要满足某个前提」的场合用：组里各条可能已经带着自己的条件
         * （比如四个模糊倍率各自跟着那一面的开关），整组加前提时不能把它们冲掉。</p>
         */
        public Entry alsoLockedWhen(BooleanSupplier when) {
            if (when == null) return this;
            BooleanSupplier own = this.lockedWhen;
            this.lockedWhen = own == null ? when : () -> safe(own) || safe(when);
            return this;
        }

        private static boolean safe(BooleanSupplier condition) {
            try {
                return condition.getAsBoolean();
            } catch (RuntimeException ignored) {
                return false;
            }
        }

        /** 标签是否由 {@link #label} 每次现算（而不是一个固定字符串）。 */
        private boolean labelIsDynamic;

        /**
         * 标签会不会随运行状态变（比如「立即清理 · 当前 12 MB」「有新版本 2.7.0」）。
         *
         * <p>恒为 false 的条目可以放心拿标签当身份；恒为 true 的要另找稳定的键（通常是说明）。
         * 由带 {@code Supplier<String>} 标签的构造工具统一标记，调用方不用自己记。</p>
         */
        public boolean hasDynamicLabel() {
            return labelIsDynamic;
        }

        /** 仅供带动态标签的构造工具调用。 */
        private Entry withDynamicLabel() {
            this.labelIsDynamic = true;
            return this;
        }

        /** 本行当前是否锁死：锁死行点击不生效，渲染层应把它画成灰的。 */
        public boolean isLocked() {
            if (lockedWhen == null) return false;
            try { return lockedWhen.getAsBoolean(); } catch (RuntimeException ignored) { return false; }
        }

        public String getLabel() {
            try {
                String text = label == null ? null : label.get();
                return text == null ? "" : text;
            } catch (RuntimeException ignored) {
                return "";
            }
        }

        /** TOGGLE 的当前状态；其它类型恒为 false。 */
        public boolean isOn() {
            if (state == null) return false;
            try {
                return state.getAsBoolean();
            } catch (RuntimeException ignored) {
                return false;
            }
        }

        public Entry withToggleDefault(boolean defaultState) {
            this.defaultToggleState = defaultState;
            return this;
        }

        public boolean getToggleDefaultState() {
            return defaultToggleState != null ? defaultToggleState : isOn();
        }

        /** CHOICE 右侧显示的当前取值；其它类型返回空串。 */
        public String getValueText() {
            if (value == null) return "";
            try {
                String text = value.get();
                return text == null ? "" : text;
            } catch (RuntimeException ignored) {
                return "";
            }
        }

        /** CHOICE 的可选文案；非 CHOICE 或旧条目返回空数组。 */
        public String[] getChoices() {
            return choices == null ? new String[0] : choices.clone();
        }

        /**
         * CHOICE 每个选项各自那句说明，与 {@link #getChoices()} 同序；没有配置时返回空数组。
         *
         * <p>长度可能短于选项数（只给前几项写了说明），取用时要按下标判界。</p>
         */
        public String[] getChoiceHints() {
            return choiceHints == null ? new String[0] : choiceHints.clone();
        }

        /** 有没有配逐项说明。渲染每帧都要问，别为它拷一遍数组。 */
        public boolean hasChoiceHints() {
            return choiceHints != null && choiceHints.length > 0;
        }

        /** 外部 UI 直写 CHOICE；没有直写实现时沿用循环动作。 */
        public void setChoice(String selected) {
            if (isLocked()) return;
            if (choiceSetter != null) {
                try {
                    choiceSetter.accept(selected);
                } catch (RuntimeException ignored) {
                }
                return;
            }
            activate();
        }

        /**
         * 触发这一项的默认动作：开关取反、选项进下一个、动作执行。
         *
         * <p>SLIDER 与 COLOR 没有默认动作（它们靠拖动），调用是空操作。任何异常都被吞掉：
         * 一次点击失败不该把设置界面整个带崩。</p>
         */
        public void activate() {
            if (isLocked() || action == null) return;
            try {
                action.run();
            } catch (RuntimeException ignored) {
            }
        }

        /**
         * COLOR 专用：当前颜色。取不到时给一个中性灰，避免界面出现 null。
         *
         * <p>只有当前行 / 普通行两种颜色存在歌词控件里；3D 歌词那几种直接读 {@code HudConfig}，
         * 不依赖歌词控件在不在。所以「控件取不到」只挡前两种 —— 以前挡在分目标之前，
         * 控件不在时 3D 歌词的颜色项永远显示成兜底灰，改了色色块也不动（写得进、读不出）。</p>
         */
        public Color getColor() {
            try {
                if (colorTarget == ColorTarget.WORLD_LYRICS) return new Color(HudConfig.worldLyricsColorRgb);
                if (colorTarget == ColorTarget.WORLD_LYRICS_GLOW) return new Color(HudConfig.worldLyricsGlowColorRgb);
                if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_0) return new Color(HudConfig.worldLyricsCoverPaletteRgb0);
                if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_1) return new Color(HudConfig.worldLyricsCoverPaletteRgb1);
                if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_2) return new Color(HudConfig.worldLyricsCoverPaletteRgb2);
                if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_3) return new Color(HudConfig.worldLyricsCoverPaletteRgb3);
                MusicLyricsWidget lyrics = lyrics();
                if (lyrics == null) return new Color(0x9AA6B8);
                if (colorTarget == ColorTarget.CURRENT) return lyrics.currentLyricColor.getValue();
                if (colorTarget == ColorTarget.NORMAL) return lyrics.lyricColor.getValue();
            } catch (RuntimeException ignored) {
            }
            return new Color(0x9AA6B8);
        }

        /**
         * COLOR 专用：写入颜色。
         *
         * <p>刻意只改内存不落盘：取色器是拖着改的，每帧写一次 JSON 会明显卡顿。界面在鼠标松开时
         * 统一 {@code HudConfig.save()}。</p>
         */
        public void setColor(Color selected) {
            if (selected == null) return;
            if (colorTarget == ColorTarget.WORLD_LYRICS) {
                // 3D 歌词没有 OneConfig 值对象，直写 HudConfig（alpha 位剥掉，存 RGB 低 24 位）。
                // 「改过色」必须单独记旗：0xFFFFFF 本身是合法的自定义色（纯白），
                // 拿值当旗标会让「选白色」被回落逻辑替换成暖白肉色。
                HudConfig.worldLyricsColorRgb = selected.getRGB() & 0xFFFFFF;
                HudConfig.worldLyricsColorCustom = true;
                return;
            }
            if (colorTarget == ColorTarget.WORLD_LYRICS_GLOW) {
                HudConfig.worldLyricsGlowColorRgb = selected.getRGB() & 0xFFFFFF;
                return;
            }
            if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_0) {
                HudConfig.worldLyricsCoverPaletteRgb0 = selected.getRGB() & 0xFFFFFF;
                return;
            }
            if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_1) {
                HudConfig.worldLyricsCoverPaletteRgb1 = selected.getRGB() & 0xFFFFFF;
                return;
            }
            if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_2) {
                HudConfig.worldLyricsCoverPaletteRgb2 = selected.getRGB() & 0xFFFFFF;
                return;
            }
            if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_3) {
                HudConfig.worldLyricsCoverPaletteRgb3 = selected.getRGB() & 0xFFFFFF;
                return;
            }
            MusicLyricsWidget lyrics = lyrics();
            if (lyrics == null) return;
            try {
                if (colorTarget == ColorTarget.CURRENT) {
                    lyrics.currentLyricColor.setValue(selected);
                    HudConfig.currentLyricColorRgb = selected.getRGB();
                } else if (colorTarget == ColorTarget.NORMAL) {
                    lyrics.lyricColor.setValue(selected);
                    HudConfig.lyricColorRgb = selected.getRGB();
                }
            } catch (RuntimeException ignored) {
            }
        }

        /** 条目是否命中搜索关键字。标签与说明都参与匹配。 */
        public boolean matches(String lowerQuery) {
            if (!isVisible()) return false;
            if (lowerQuery == null || lowerQuery.isEmpty()) return true;
            if (getLabel().toLowerCase().contains(lowerQuery)) return true;
            if (description != null && description.toLowerCase().contains(lowerQuery)) return true;
            return setting != null && setting.name().toLowerCase().contains(lowerQuery);
        }
    }

    public static final class Group {
        public final String title;
        /** 分组标题左侧的图标码位，取 {@link HudSettingsIcons} 的常量。 */
        public final String icon;
        public final Entry[] entries;

        private Group(String title, String icon, Entry... entries) {
            this.title = title;
            this.icon = icon;
            this.entries = entries;
        }
    }

    public static final class Category {
        /** Stable optional host identifier; preset hosts use the same id on every version tree. */
        public final String id;
        public final String title;
        public final String subtitle;
        /** 分类的标识色。侧边栏色点、分组标题与选中态都用它。 */
        public final int accent;
        /** 侧边栏与标题上代表这一分类的图标码位，取 {@link HudSettingsIcons} 的常量。 */
        public final String icon;
        public final Group[] groups;

        private Category(String title, String subtitle, int accent, String icon,
                         Group... groups) {
            this("", title, subtitle, accent, icon, groups);
        }

        private Category(String id, String title, String subtitle, int accent, String icon,
                         Group... groups) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
            this.accent = accent;
            this.icon = icon;
            this.groups = groups;
        }

        public int entryCount() {
            int total = 0;
            for (Group group : groups) for (Entry entry : group.entries) if (entry.isVisible()) total++;
            return total;
        }
    }

    // ==================== 构造工具 ====================

    private static Entry slider(HudSetting setting, String description) {
        final HudSetting target = setting;
        return new Entry(Kind.SLIDER, new Supplier<String>() {
            public String get() {
                return target.getLabel();
            }
        }, description, setting, null, null, null, ColorTarget.NONE);
    }

    private static Entry slider(HudSetting setting, String description, BooleanSupplier visibleWhen) {
        final HudSetting target = setting;
        return new Entry(Kind.SLIDER, new Supplier<String>() {
            public String get() { return target.getLabel(); }
        }, description, setting, null, null, null, ColorTarget.NONE, null, null, visibleWhen);
    }

    private static Entry toggle(final String label, String description,
                                BooleanSupplier state, Runnable action) {
        return new Entry(Kind.TOGGLE, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, state, action, null, ColorTarget.NONE);
    }

    /** 标签由 Supplier 现算的条目打上标记：见 {@link Entry#hasDynamicLabel()}。 */
    private static Entry dynamic(Entry entry) {
        return entry.withDynamicLabel();
    }

    private static Entry toggle(Supplier<String> label, String description,
                                BooleanSupplier state, Runnable action) {
        return dynamic(new Entry(Kind.TOGGLE, label, description, null, state, action, null, ColorTarget.NONE));
    }
    private static Entry toggle(final String label, String description,
                                BooleanSupplier state, Runnable action, BooleanSupplier visibleWhen) {
        return new Entry(Kind.TOGGLE, new Supplier<String>() {
            public String get() { return label; }
        }, description, null, state, action, null, ColorTarget.NONE, null, null, visibleWhen);
    }


    // ---- 绘光关键字着色预置方案（关键字染色的 MC 化：choice 循环方案） ----
    private static final String KW_PRESET_OFF = "关闭";
    private static final String KW_PRESET_SAKURA = "樱红";
    private static final String KW_PRESET_AZURE = "苍蓝";
    private static final String KW_PRESET_VERDANT = "翠绿";
    private static final String KW_PRESET_AMBER = "琥珀";

    private static String[] keywordPresetChoices() {
        return new String[] {KW_PRESET_OFF, KW_PRESET_SAKURA, KW_PRESET_AZURE,
                KW_PRESET_VERDANT, KW_PRESET_AMBER};
    }

    // ==================== 3D 歌词渲染画质档（烘焙超采样） ====================

    private static final String[] QUALITY_CHOICES = {"自动", "流畅", "标准", "高清", "极致"};

    /** 当前档名（0=自动按帧缓冲高度分档，4~7=手动烘焙倍率）。 */
    private static String qualityTierLabel() {
        return QUALITY_CHOICES[qualityChoiceIndex(HudConfig.worldLyricsQualityTier)];
    }

    private static int qualityChoiceIndex(int tier) {
        return switch (tier) {
            case 4 -> 1;
            case 5 -> 2;
            case 6 -> 3;
            case 7 -> 4;
            default -> 0;
        };
    }

    private static void cycleQualityTier() {
        int idx = (qualityChoiceIndex(HudConfig.worldLyricsQualityTier) + 1) % QUALITY_CHOICES.length;
        setQualityTier(idx);
    }

    /** Consumer&lt;String&gt; 口径（choice 的 setter 契约）：按当前档名反查下标再切。 */
    private static void setQualityTier(String selected) {
        for (int i = 0; i < QUALITY_CHOICES.length; i++) {
            if (QUALITY_CHOICES[i].equals(selected)) {
                setQualityTier(i);
                return;
            }
        }
    }

    private static void setQualityTier(int choiceIdx) {
        // choice 循环切换：0=自动（按帧缓冲高度一次性定档，改分辨率/窗口后下次
        // 进设置重估）；4~7 = 手动强制对应烘焙倍率。切档经 setBakeScale 全图集重建。
        int tier = switch (choiceIdx) {
            case 1 -> 4;
            case 2 -> 5;
            case 3 -> 6;
            case 4 -> 7;
            default -> 0;
        };
        HudConfig.worldLyricsQualityTier = tier;
        applyQualityTierNow(tier);
        saveNow();
    }

    /** 解析设置档（0=自动按帧缓冲高度）并落到图集。 */
    private static void applyQualityTierNow(int tier) {
        int scale = tier >= 4 ? tier : autoBakeScale();
        com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas.setBakeScale(scale);
    }

    /** 启动/字体初始化后的档位同步：把存档里的画质档解析落到图集（幂等）。 */
    public static void syncWorldLyricsQuality() {
        applyQualityTierNow(HudConfig.worldLyricsQualityTier);
    }

    /** 自动档解析（≤1080p→标准 5、1440p→高清 6、≥2160p→极致 7）。 */
    private static int autoBakeScale() {
        try {
            int h = com.muoniumplayer.compat.mc.SettingsHostAccess.windowPixelHeight();
            if (h >= 2000) return 7;
            if (h >= 1300) return 6;
            return 5;
        } catch (Throwable t) {
            return 5;
        }
    }

    private static String[] engineChoices() {
        AutomixSettings.Engine[] engines = AutomixSettings.Engine.values();
        String[] labels = new String[engines.length];
        for (int i = 0; i < engines.length; i++) labels[i] = engines[i].getLabel();
        return labels;
    }

    private static void setEngineChoice(String value) {
        AutomixSettings.setEngine(AutomixSettings.Engine.fromStored(value));
    }
    private static String keywordPresetLabel() {
        return keywordPresetOf(HudConfig.worldLyricsKeywordColors);
    }

    private static void cycleKeywordPreset() {
        setKeywordPreset(keywordPresetLabel());
    }

    private static void setKeywordPreset(String selected) {
        HudConfig.worldLyricsKeywordColors = keywordTableOf(selected);
        saveNow();
    }

    private static String keywordPresetOf(String table) {
        if (table == null || table.isEmpty()) return KW_PRESET_OFF;
        // 表里存的是裸 hex（与 keywordTableOf 写入口径一致；R5 审查 P1-3：
        // 原来用 "0xFF5A8A" 反推永不命中，界面恒显「关闭」）
        if (table.contains("FF5A8A")) return KW_PRESET_SAKURA;
        if (table.contains("6FB9FF")) return KW_PRESET_AZURE;
        if (table.contains("7FE0A0")) return KW_PRESET_VERDANT;
        if (table.contains("FFC45A")) return KW_PRESET_AMBER;
        return KW_PRESET_OFF;
    }

    private static String keywordTableOf(String preset) {
        if (KW_PRESET_SAKURA.equals(preset)) return "花火:FF5A8A,星:FF5A8A,月:FF5A8A,夜:FF5A8A,梦:FF5A8A";
        if (KW_PRESET_AZURE.equals(preset)) return "光:6FB9FF,闪:6FB9FF,雷:6FB9FF,风:6FB9FF,翼:6FB9FF";
        if (KW_PRESET_VERDANT.equals(preset)) return "草:7FE0A0,风:7FE0A0,森:7FE0A0,叶:7FE0A0,夏:7FE0A0";
        if (KW_PRESET_AMBER.equals(preset)) return "日:FFC45A,炎:FFC45A,夏:FFC45A,阳:FFC45A,梦:FFC45A";
        return "";
    }

    private static Entry color(final String label, String description, ColorTarget target) {
        return new Entry(Kind.COLOR, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, null, null, null, target);
    }

    private static final String[] SPECTRUM_BAR_COUNT_CHOICES = {
            "64 根", "96 根", "128 根", "160 根", "192 根", "自定义"
    };

    private static String spectrumBarCountPresetLabel() {
        int preset = HudConfig.spectrumBarCountPreset;
        return preset >= 0 && preset < SPECTRUM_BAR_COUNT_CHOICES.length
                ? SPECTRUM_BAR_COUNT_CHOICES[preset] : SPECTRUM_BAR_COUNT_CHOICES[0];
    }

    private static void setSpectrumBarCountPreset(String selected) {
        for (int i = 0; i < SPECTRUM_BAR_COUNT_CHOICES.length; i++) {
            if (SPECTRUM_BAR_COUNT_CHOICES[i].equals(selected)) {
                HudConfig.spectrumBarCountPreset = i;
                saveNow();
                return;
            }
        }
    }

    private static Entry choice(final String label, String description,
                                Supplier<String> value, Runnable next) {
        return choice(label, description, value, next, null, null);
    }

    private static Entry choice(final String label, String description,
                                Supplier<String> value, Runnable next,
                                String[] choices, Consumer<String> setter) {
        return new Entry(Kind.CHOICE, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, null, next, value, ColorTarget.NONE, choices, setter);
    }
    private static Entry choice(final String label, String description,
                                Supplier<String> value, Runnable next,
                                String[] choices, Consumer<String> setter,
                                BooleanSupplier visibleWhen) {
        return new Entry(Kind.CHOICE, new Supplier<String>() {
            public String get() { return label; }
        }, description, null, null, next, value, ColorTarget.NONE, choices, setter, visibleWhen);
    }

    /** 带逐项说明的那档瓦片：见 {@link Entry#getChoiceHints()}。 */
    private static Entry choice(final String label, String description,
                                Supplier<String> value, Runnable next,
                                String[] choices, Consumer<String> setter, String[] hints) {
        return new Entry(Kind.CHOICE, new Supplier<String>() {
            public String get() { return label; }
        }, description, null, null, next, value, ColorTarget.NONE, choices, setter, null,
                false, hints);
    }

    /** 带可见性条件 + 逐项说明的 choice（3D 渲染画质档：只在现代化渲染开启时可见）。 */
    private static Entry choice(final String label, String description,
                                Supplier<String> value, Runnable next,
                                String[] choices, Consumer<String> setter,
                                BooleanSupplier visibleWhen, String[] hints) {
        return new Entry(Kind.CHOICE, new Supplier<String>() {
            public String get() { return label; }
        }, description, null, null, next, value, ColorTarget.NONE, choices, setter, visibleWhen,
                false, hints);
    }

    private static Entry themeGrid() {
        return new Entry(Kind.THEME_GRID, new Supplier<String>() {
            public String get() {
                return "配色预设";
            }
        }, "点击色卡立即切换；左上角是页面底色，中间是强调色。", null, null, null, null, ColorTarget.NONE);
    }

    private static Entry action(final String label, String description, Runnable run) {
        return new Entry(Kind.ACTION, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, null, run, null, ColorTarget.NONE);
    }

    private static Entry action(Supplier<String> label, String description, Runnable run) {
        return dynamic(new Entry(Kind.ACTION, label, description, null, null, run, null, ColorTarget.NONE));
    }
    private static Entry action(Supplier<String> label, String description, Runnable run,
                                BooleanSupplier visibleWhen) {
        return dynamic(new Entry(Kind.ACTION, label, description, null, null, run, null, ColorTarget.NONE,
                null, null, visibleWhen));
    }

    private static Entry action(final String label, String description, Runnable run,
                                BooleanSupplier visibleWhen) {
        return new Entry(Kind.ACTION, new Supplier<String>() {
            public String get() { return label; }
        }, description, null, null, run, null, ColorTarget.NONE, null, null, visibleWhen);
    }

    /**
     * 一组命令按钮里的一个：紧凑药丸，与同伴并排换行。
     *
     * <p>与 {@link #action} 的分别不是像素而是语义 —— {@code action} 是「这一行自己做一件事」
     * （独立大行，图标底板 + ChevronRight），{@code button} 是「一组按钮里的一个」，
     * 像 folia 分析模型下面那排「从本机查找 / 更改位置 / 删除所有模型」。</p>
     */
    private static Entry button(final String label, String description, Runnable run) {
        return new Entry(Kind.ACTION, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, null, run, null, ColorTarget.NONE, null, null, null, true, null);
    }

    private static Entry button(final String label, String description, Runnable run,
                                BooleanSupplier visibleWhen) {
        return new Entry(Kind.ACTION, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, null, run, null, ColorTarget.NONE, null, null, visibleWhen,
                true, null);
    }

    private static Entry button(Supplier<String> label, String description, Runnable run) {
        return dynamic(new Entry(Kind.ACTION, label, description, null, null, run, null,
                ColorTarget.NONE, null, null, null, true, null));
    }

    private static Entry button(Supplier<String> label, String description, Runnable run,
                                BooleanSupplier visibleWhen) {
        return dynamic(new Entry(Kind.ACTION, label, description, null, null, run, null,
                ColorTarget.NONE, null, null, visibleWhen, true, null));
    }

    private static MusicLyricsWidget lyrics() {
        try {
            return MuoniumPlayerExtension.getInstance().musicLyrics;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 开关改完立刻落盘：开关是离散动作，不像拖动那样每帧都在变。 */
    private static void saveNow() {
        try {
            HudConfig.save();
        } catch (Throwable ignored) {
        }
    }

    /** 动态封面开关的显示名称。 */
    public static String animatedCoverLabel() {
        return "动态封面";
    }

    /** 让旧版模块包装器的尺寸值与持久化视口保持一致。 */
    public static void syncLyricViewportModuleValues() {
        try {
            MusicLyricsWidget lyrics = MuoniumPlayerExtension.getInstance().musicLyrics;
            lyrics.width.setValue((double) HudConfig.lyricWidth);
            lyrics.height.setValue((double) HudConfig.lyricHeight);
        } catch (Throwable ignored) {
            // 渲染不需要该组件；HudConfig 仍是权威。
        }
    }

    /** 模块面板里的 {@code Animated Cover} 只是同一状态的另一处显示，改完要立刻跟上。 */
    public static void syncAnimatedCoverModuleValue() {
        try {
            MuoniumPlayerExtension.getInstance().musicInfo.animatedCover
                    .setValue(HudConfig.animatedCoverEnabled);
        } catch (Throwable ignored) {
            // 值存储还没准备好时无所谓：HudConfig 才是真实来源。
        }
    }

    /** 把两块 HUD 放回出厂位置与缩放。 */
    public static void resetHudPlacement() {
        HudConfig.infoX = 0.02f;
        HudConfig.infoY = 0.02f;
        HudConfig.infoScale = 1.0f;
        HudConfig.lyricX = 0.5f;
        HudConfig.lyricY = 0.85f;
        HudConfig.lyricScale = 1.0f;
        HudConfig.lyricWidth = 450.0f;
        HudConfig.lyricHeight = 120.0f;
        syncLyricViewportModuleValues();
        saveNow();
    }

    // ==================== 声明 ====================

    private static final String[] ISLAND_EXPAND_TRIGGER_CHOICES = {
            "打开聊天栏自动展开", "聊天栏点击灵动岛展开"
    };

    private static String islandExpandTriggerName() {
        return ISLAND_EXPAND_TRIGGER_CHOICES[HudConfig.clampInt(HudConfig.islandExpandTrigger,
                0, HudConfig.ISLAND_EXPAND_TRIGGER_MAX)];
    }

    /** String CHOICE 直写只改内存；各 UI 宿主在 setChoice 后统一保存，循环动作自行保存。 */
    private static void setIslandExpandTrigger(String selected) {
        for (int i = 0; i < ISLAND_EXPAND_TRIGGER_CHOICES.length; i++) {
            if (ISLAND_EXPAND_TRIGGER_CHOICES[i].equals(selected)) {
                HudConfig.islandExpandTrigger = i;
                return;
            }
        }
    }

    private static Category[] cache;

    /**
     * 全部分类。结果被缓存：条目本身无状态（取值都走 Supplier），重复构造只是浪费。
     */
    public static Category[] categories() {
        if (cache == null) {
            cache = build();
            lockGlassGroup(cache);
        }
        return cache;
    }

    /**
     * 「真玻璃材质」整组的两个前提，命中时条目置灰、点击无效。
     *
     * <p><b>手机档硬禁用</b>（{@code hardDisabled}，只有翻译层渲染器的 DISABLED 档）：玻璃主题本身已在
     * {@code NCMTheme} 挡住（真玻璃预设不可选），这里锁的是那些只剩摆设意义的材质参数，整组都锁。
     * Mesa 实验档与桌面档 {@code hardDisabled} 为 false，不走这一条 —— 用户要能点到实验开关。</p>
     *
     * <p><b>当前主题不是玻璃类</b>：{@code GlassLook.amount} 是「各面开关 × 主题真玻璃强度」，
     * 主题强度为 0 时四个面一个都不画，背景采集也整条不启动（它读 {@code NCMTheme.isTrueGlass}）。
     * 这种情况下整节的材质参数都不参与绘制，置灰保留 —— 先看得到玻璃能调什么，再去换主题。
     * 判据用布尔 {@code isTrueGlass()} 而不是过渡中的强度值，切主题的 0.95 秒里设置项不会闪灰。</p>
     *
     * <p>两个前提都是<b>叠加</b>到各条已有的条件上（{@link Entry#alsoLockedWhen}），不冲掉
     * 四个模糊倍率各自「这一面开着才生效」的条件。</p>
     */
    private static void lockGlassGroup(Category[] categories) {
        final boolean mobileHardDisabled =
                com.muoniumplayer.core.rendering.GlassMobileTier.hardDisabled();
        for (Category category : categories) {
            for (Group group : category.groups) {
                if (!"真玻璃材质".equals(group.title)) continue;
                for (Entry entry : group.entries) {
                    if (mobileHardDisabled) {
                        entry.alsoLockedWhen(new BooleanSupplier() {
                            public boolean getAsBoolean() {
                                return true;
                            }
                        });
                    } else {
                        // 手机档硬禁用时主题条件没有意义（玻璃在那儿整体不可用），只留上面那一条。
                        entry.alsoLockedWhen(() -> !NCMTheme.isTrueGlass());
                    }
                }
            }
        }
    }

    private static Category[] build() {
        // 几个「样式选择器」声明成局部变量再放进各自的分类：它们带逐项说明（choiceHints），
        // 写成一条声明比塞在分类里的一长串参数好读。每个只在下面被引用一次。
        Entry osdStyleChoice = choice("桌面歌词样式", "经典 = 逐行描边；Blossom = 毛玻璃卡片，逐字扫光。",
                new Supplier<String>() {
                    public String get() {
                        return BlossomLyricStyle.currentStyleName();
                    }
                }, new Runnable() {
                    public void run() {
                        BlossomLyricStyle.cycleStyle();
                        saveNow();
                    }
                }, blossomStyleChoices(), HudSettingsModel::setBlossomStyle,
                new String[] {"旧版逐行描边歌词。",
                        "毛玻璃卡片，逐字扫光。"});
        Entry worldEffectChoice = choice("动效风格", "歌词文字 PV 表现：无 / 逐词弹出 / 心象 / 绘光 / 商籁。后三种需要「现代化渲染」。",
                new Supplier<String>() {
                    public String get() {
                        return worldEffectName();
                    }
                }, new Runnable() {
                    public void run() {
                        cycleWorldEffect();
                    }
                }, new String[] {"无", "逐词弹出", "心象", "绘光", "商籁"},
                HudSettingsModel::setWorldEffect,
                () -> HudConfig.worldLyricsEnabled,
                new String[] {"静态歌词，不加动效。",
                        "Word Pop：词被唱到的瞬间弹一下。",
                        "Cadenza：整行分块，每块随机出入场动画 + 呼吸 + 提亮脉冲。",
                        "Huiguang：换句逐字飞行重排 + 发光径迹 + 卡拉OK点亮。",
                        "Sonnet：主词排版、词块飞入、描边装饰字/回声、色散、边缘曲线与包边；不加背景，两类装饰可分别关闭。"});
        Entry sonnetDecorationsToggle = toggle("商籁文字装饰",
                "引导曲线、绕字丝带、几何粒子、矩形扫线、开放包边和贴字几何。关闭可减少装饰绘制，文字动画仍保留。",
                () -> HudConfig.worldLyricsSonnetDecorations,
                () -> { HudConfig.worldLyricsSonnetDecorations = !HudConfig.worldLyricsSonnetDecorations; saveNow(); },
                () -> HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle
                        && HudConfig.worldLyricsSonnet);
        Entry sonnetGlyphEffectsToggle = toggle("商籁字形特效",
                "巨型描边字、副主词空心回声、入场色散与镜头转场。关闭可减少额外绘制，排版和文字入场仍保留。",
                () -> HudConfig.worldLyricsSonnetGlyphEffects,
                () -> { HudConfig.worldLyricsSonnetGlyphEffects = !HudConfig.worldLyricsSonnetGlyphEffects; saveNow(); },
                () -> HudConfig.worldLyricsEnabled && HudConfig.worldLyricsModernStyle
                        && HudConfig.worldLyricsSonnet);
        Entry islandStyleChoice = choice("灵动岛样式", "胶囊长什么样，六种风格任选。",
                new Supplier<String>() {
                    public String get() {
                        return DownloadDynamicIsland.getStyleName();
                    }
                }, new Runnable() {
                    public void run() {
                        DownloadDynamicIsland.cycleStyle();
                    }
                }, islandStyleChoices(), HudSettingsModel::setIslandStyle)
                // 灵动岛关着时样式选择置灰保留：先看得到有哪些样式，再决定开不开。
                .lockedWhen(() -> !HudConfig.dynamicIslandEnabled);
        Entry infoCardBackdropChoice = choice("信息卡背景",
                "歌卡的底：默认封面糊底 / 液态玻璃 / 完全透明。",
                new Supplier<String>() {
                    public String get() {
                        return infoCardBackdropName();
                    }
                }, new Runnable() {
                    public void run() {
                        HudConfig.infoCardBackdrop =
                                (HudConfig.infoCardBackdrop + 1) % (HudConfig.INFO_CARD_BACKDROP_MAX + 1);
                        saveNow();
                    }
                }, infoCardBackdropChoices(), HudSettingsModel::setInfoCardBackdrop)
                // 信息卡关着时置灰保留：底色是卡片的一部分，卡片不显示时改它没有效果。
                .lockedWhen(() -> !infoEnabled());
        Entry themeChoice = choice("播放器主题", "一键换整套配色。",
                new Supplier<String>() {
                    public String get() {
                        return NCMTheme.getCurrentName();
                    }
                }, new Runnable() {
                    public void run() {
                        applyTheme(NCMTheme.next());
                    }
                }, themeChoices(), HudSettingsModel::setThemeChoice);
        Entry spectrumColorChoice = choice("频谱配色", "跟随主题，还是跟着专辑封面变色。",
                () -> HudConfig.spectrumColorSource == 1 ? "封面取色" : "跟随主题",
                () -> { HudConfig.spectrumColorSource = 1 - HudConfig.spectrumColorSource; saveNow(); },
                new String[]{"跟随主题", "封面取色"},
                value -> { HudConfig.spectrumColorSource = "封面取色".equals(value) ? 1 : 0; saveNow(); })
                // 频谱关着时置灰保留（配色是频谱的一部分）。
                .lockedWhen(() -> !HudConfig.spectrumEnabled);

        return inPreferredOrder(new Category[] {
                new Category("常规设置", "窗口、界面动画与外部播放器", 0xFF6FA8FF, HudSettingsIcons.VISIBILITY,
                        new Group("窗口与缩放", HudSettingsIcons.RULER,
                                toggle("窗口自适应缩放",
                                        "播放器按真实窗口大小显示，不受游戏 GUI 缩放档位影响。",
                                        NCMPlayerConfig::isWindowAdaptiveScaleEnabled,
                                        NCMPlayerConfig::toggleWindowAdaptiveScale)),
                        new Group("过渡与动画", HudSettingsIcons.SPEED,
                                slider(HudSetting.PLAYER_FADE_SPEED,
                                        "播放器界面打开与关闭那一下整屏淡入淡出的快慢，1.0 是默认速度。"
                                        + "只影响这层淡入淡出，界面内部各元素的动画节奏保持原样。"),
                                slider(HudSetting.PLAYER_UI_SWITCH_SPEED,
                                        "左侧导航换栏目时内容页的淡入缩放与选中指示条滑动的快慢。"
                                        + "1.25 是出厂默认（比早期版本略快），1.0 是历史速度，越大越快。")),
                        new Group("外部播放器", HudSettingsIcons.NOTE,
                                choice("播放态来源", "内置＝只播本模组自己队列里的歌（默认）。"
                                        + "系统镜像＝不发声，改由系统里正在播的外部播放器供态：曲名、进度、播放状态取自 Windows 的系统媒体控制，"
                                        + "歌词与封面则按曲名歌手回本模组的曲库匹配，匹配上就与平常听歌完全一样（含全屏歌词页与逐字）。"
                                        + "镜像开着时本模组队列不会起播。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return playbackFeedLabel();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                cyclePlaybackFeed();
                                            }
                                        }, new String[] {"内置播放器", "系统播放器镜像"},
                                                HudSettingsModel::setPlaybackFeedChoice,
                                                new String[] {"只播本模组自己队列里的歌。",
                                                        "跟随 Windows 正在播的外部播放器，需要 Windows 10/11 与一个支持系统媒体控制的播放器。"}),
                                action(new Supplier<String>() {
                                            public String get() {
                                                return "系统媒体状态";
                                            }
                                        },
                                        "当前镜像取数链路的状态；异常时这里会写明原因（缺编译器 / 播放器没注册会话 / 助手反复退出）。",
                                        HudSettingsModel::probeExternalMedia,
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return ExternalPlayback.supportsPlatform();
                                            }
                                        })),
                        // 这三件事全部走预设系统，不另造一套导出：备份就是一份「我的模板」，
                        // 恢复默认就是内置「默认」模板的套用页（有预览、套用前自动备份、可撤销）。
                        // 备份里只有外观与音效设置，不含账号、歌单、缓存这类本地数据，也不含登录凭据。
                        new Group("备份与重置", HudSettingsIcons.RESTORE,
                                action("备份当前设置",
                                        "把当前全部外观与音效设置存成一个带时间的模板，不用命名。位置与画质这类跟机器有关的设置不算在内。"
                                        + "存下的模板在「模板与缓存」里可以套用、导出或删除。",
                                        HudSettingsModel::backupCurrentSettings),
                                action("从备份恢复",
                                        "打开模板管理页：那里列着内置模板、你存的模板和每一次备份，点一张卡片就能预览并套用。",
                                        PresetSettingsActions::manage),
                                action("恢复默认设置",
                                        "打开内置「默认」模板的套用页：歌词、背景、灵动岛、主题、字体、动效、运镜、音效回到初始值，"
                                        + "位置与画质默认不动。先预览会改哪些，套用后还能撤销。",
                                        PresetSettingsActions::restoreDefaults))
                ),
                new Category("播放设置", "两首歌自动衔接不断片", 0xFF5FD3E8, HudSettingsIcons.SPEED,
                        new Group("无缝切换", HudSettingsIcons.SPEED,
                                toggle("无缝切换", "打开后提前解码下一首并交叉淡化；关掉则切歌时先停下再重新下载解码，中间有静音间隙。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setEnabled(!AutomixSettings.isEnabled());
                                            }
                                        }),
                                // 「无缝切换」关着时，它的全部参数置灰保留。
                                choice("处理方案", "原版＝等功率淡化与低架处理；Folia＝本地模型分析结构、节奏与调性后选切拍与交接方式。效果发生在队列自动切歌的交接瞬间。",
                                        new Supplier<String>() {
                                            public String get() { return AutomixSettings.getEngineLabel(); }
                                        }, new Runnable() {
                                            public void run() { AutomixSettings.cycleEngine(); }
                                        }, engineChoices(), HudSettingsModel::setEngineChoice,
                                        new String[] {"保留现有等功率淡化与低架处理。",
                                                "普通 Folia 会联合搜索整曲接缝；Beat This 与分轨证据可进一步改善节拍和交接。"})
                                        .lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("进阶模式", "开启队列「排列」和额外的出场侧人声让路。普通 Folia 的整曲配对选点默认启用，不受此开关影响；额外人声处理需要可用的整曲证据。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() { return AutomixSettings.isAdvancedModeEnabled(); }
                                        }, new Runnable() {
                                            public void run() { AutomixSettings.setAdvancedModeEnabled(!AutomixSettings.isAdvancedModeEnabled()); }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("智能动态均衡", "使用 qplayer-next 风格的模型，根据两首歌交叠窗口的低、中、高频冲突动态压低进场曲；只在 Folia 有整曲证据时生效，结束后自动恢复。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() { return AutomixSettings.isLearnedEqEnabled(); }
                                        }, new Runnable() {
                                            public void run() { AutomixSettings.setLearnedEqEnabled(!AutomixSettings.isLearnedEqEnabled()); }
                                        }, AutomixSettings::isFoliaEngine)
                                        // 只在 Folia 处理方案下才有意义（方案延伸，其它方案下收起）；方案对但总开关关着时置灰保留。
                                        .lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("过渡动画", "圆环保留中央交接提示；EQ 曲线在半透明灵动岛内滚动，衔接时小幅展开、结束后收回。曲线样式需要开启灵动岛；关闭动画不影响音频处理。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() { return AutomixSettings.isTransitionAnimationEnabled(); }
                                        }, new Runnable() {
                                            public void run() {
                                                boolean enabled = !AutomixSettings.isTransitionAnimationEnabled();
                                                AutomixSettings.setTransitionAnimationEnabled(enabled);
                                                if (enabled) AutomixTransitionAnimation.preview();
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                // 「过渡动画」关着时动画样式置灰保留：调一个不显示的动画的样式没有意义。
                                choice("动画样式", "圆环保留原样；EQ 曲线收进灵动岛，以两条半透明滚动包络和轻量低频伴线展示真实交接，不再弹出大面板。",
                                        new Supplier<String>() {
                                            public String get() { return AutomixSettings.getTransitionAnimationStyleLabel(); }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.cycleTransitionAnimationStyle();
                                                if (AutomixSettings.isTransitionAnimationEnabled()) AutomixTransitionAnimation.preview();
                                            }
                                        }, new String[] {"圆环", "EQ 曲线"}, selected -> {
                                            AutomixSettings.setTransitionAnimationStyle(
                                                    "EQ 曲线".equals(selected) ? AutomixSettings.TransitionAnimationStyle.CURVE
                                                            : AutomixSettings.TransitionAnimationStyle.RING);
                                            if (AutomixSettings.isTransitionAnimationEnabled()) AutomixTransitionAnimation.preview();
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()
                                                || !AutomixSettings.isTransitionAnimationEnabled()),
                                toggle("切点标记", "在游戏内歌曲信息条、播放页与歌词页的进度条上画出这次交接的位置：竖线是「从哪里开始切」，半透明带子是「这一段两首歌叠在一起」。只在系统真的排出了交接时才显示——还没预备好、或者一起听那一份计划还没到，就什么都不画，不猜一个位置。接缝本身照常发生，关掉只是看不见。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() { return AutomixSettings.isCueMarkerEnabled(); }
                                        }, new Runnable() {
                                            public void run() { AutomixSettings.setCueMarkerEnabled(!AutomixSettings.isCueMarkerEnabled()); }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                choice("原版重叠时长", "仅原版处理使用；Folia 会按拍数、结构与人声尾音动态决定重叠长度。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return AutomixSettings.getOverlapLabel();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.cycleOverlapSeconds();
                                            }
                                        }, overlapChoices(), HudSettingsModel::setOverlapChoice, () -> !AutomixSettings.isFoliaEngine())
                                        .lockedWhen(() -> !AutomixSettings.isEnabled())),
                        // 这一节全部只在「无缝切换」开着时参与交接（规划与交接入口都有 isEnabled 闸：
                        // AudioPlayer、CloudMusic、RoomAutomix），所以总开关关着时整节置灰保留。
                        new Group("衔接手法", HudSettingsIcons.SPARKLE,
                                toggle("跳过前奏", "打开后新歌从主体进来，跳掉没内容的前奏；关掉则一律从第 0 秒淡入，也就是旧版的平滑切换。前奏位置照样会被分析，关掉不影响对拍。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isSkipIntroEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setSkipIntroEnabled(!AutomixSettings.isSkipIntroEnabled());
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("小节对齐", "把交接点挪到最近的小节线上，让两首歌的鼓点落在一起而不是互相错开。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isBeatAlignEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setBeatAlignEnabled(!AutomixSettings.isBeatAlignEnabled());
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("低频交换", "重叠期间压掉一首的低频，两条鼓与贝斯叠在一起才不会糊成一团。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isBassSwapEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setBassSwapEnabled(!AutomixSettings.isBassSwapEnabled());
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("去人声淡入", "新歌淡入的前半段压掉中置人声只留伴奏，避免两首歌的人声同时在唱。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isVocalDuckEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setVocalDuckEnabled(!AutomixSettings.isVocalDuckEnabled());
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("节奏锁定", "用 WSOLA 微调旧歌速度去追上新歌的 BPM，只改变速度、不改变音高；误差过大时保持原速。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isTempoLockEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setTempoLockEnabled(!AutomixSettings.isTempoLockEnabled());
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("音高跳跃", "仅原版处理使用的半音吸附；Folia 不会对整首歌做移调。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isPitchMatchEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setPitchMatchEnabled(!AutomixSettings.isPitchMatchEnabled());
                                            }
                                        }, () -> !AutomixSettings.isFoliaEngine())
                                        .lockedWhen(() -> !AutomixSettings.isEnabled())),
                        // 模型只在 Folia 处理方案下参与分析，但文件在磁盘上，与当前选的方案无关：
                        // 所以安装 / 查找 / 改位置 / 删除始终可用（换了方案也可能要腾空间），
                        // 只有「模型推理状态」这个开关跟方案走 —— 没选 Folia 时它没有意义，置灰保留而不是整组消失。
                        new Group("人声分离模型", HudSettingsIcons.STORAGE,
                                toggle("模型推理状态", "Folia 调用 Beat This! 或 HTDemucs 时，在动态岛显示推理中；成功后显示完成耗时，失败则提示已回退传统分析。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() { return AutomixSettings.isModelInferenceStatusEnabled(); }
                                        }, new Runnable() {
                                            public void run() { AutomixSettings.setModelInferenceStatusEnabled(!AutomixSettings.isModelInferenceStatusEnabled()); }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled() || !AutomixSettings.isFoliaEngine()),
                                action(() -> FoliaModelManager.statusLabel(FoliaModelManager.Kind.BEAT_THIS),
                                        "Beat This! 拍点/小节模型。Folia 模式会在已安装时优先使用它，未安装则回退传统分析。",
                                        () -> installModel(FoliaModelManager.Kind.BEAT_THIS)),
                                action(() -> FoliaModelManager.statusLabel(FoliaModelManager.Kind.HTDEMUCS),
                                        "HTDemucs 四轨分离模型。仅在开启表现模式时分析首尾窗口；关闭时不会推理，缺失时继续使用频段与增益处理。",
                                        () -> installModel(FoliaModelManager.Kind.HTDEMUCS)),
                                action(() -> FoliaModelManager.statusLabel(FoliaModelManager.runtimeKind()),
                                        "模型所需的运行组件（桌面是 Python，安卓是 ONNX 运行时）。安装 Beat This! 或 HTDemucs 前需要它。",
                                        () -> installModel(FoliaModelManager.runtimeKind())),
                                button("从本机查找模型", "扫描下载目录、桌面和游戏目录，校验文件名与 SHA-256 后导入。", HudSettingsModel::scanModels),
                                button(FoliaModelManager::directoryLabel, "当前模型与运行时位置；点击选择新目录，不改变已经下载的音频缓存。", () -> {
                                    String detail = FoliaModelManager.chooseDirectory();
                                    DownloadDynamicIsland.showCacheSweep(detail, true);
                                }),
                                button("恢复默认模型位置", "恢复为 config/muonium/models。", () -> FoliaModelManager.resetDirectory()),
                                button("删除所有模型", "删除 Beat This!、HTDemucs 和运行组件，不会删除歌曲缓存。", HudSettingsModel::deleteModels)),
                        new Group("切出游戏时", HudSettingsIcons.TUNE,
                                toggle("失焦压低音乐", "切屏、最小化或点到别的窗口时，音乐在一秒多里渐渐变小；回到游戏再渐渐恢复。不改你设的音量，也不碰系统播放器镜像。",
                                        FocusVolumeDucker::isEnabled,
                                        () -> FocusVolumeDucker.setEnabled(!FocusVolumeDucker.isEnabled())),
                                choice("压低到", "失焦时音量降到原来的多少。选「静音」就是切出去听不到。",
                                        FocusVolumeDucker::getLevelLabel,
                                        FocusVolumeDucker::cycleLevel,
                                        FocusVolumeDucker.levelLabels(),
                                        FocusVolumeDucker::setLevelByLabel)
                                        .lockedWhen(() -> !FocusVolumeDucker.isEnabled())),
                        new Group("语音广播", HudSettingsIcons.TUNE,
                                toggle("语音广播", "开着放歌时，附近玩家会在你所在位置听到正在放的音乐（走 Simple Voice Chat 的语音通道，你还能同时正常说话）。需要你和服务器都装 Simple Voice Chat；没插麦克风时广播不出声；电台/直播流不广播。关闭只停广播，不影响你本地听歌。",
                                        VoicechatBroadcast::isEnabled,
                                        () -> VoicechatBroadcast.setEnabled(!VoicechatBroadcast.isEnabled())))
                ),
                new Category("歌词设置", "屏幕下方的桌面歌词：样式、颜色、发光与逐字效果", 0xFF8C7CFF, HudSettingsIcons.MIC,
                        new Group("样式与大小", HudSettingsIcons.RULER,
                                toggle("桌面歌词", "屏幕下方的逐字歌词。关掉后不再绘制，也不占采样。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return lyricsEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                setLyricsEnabled(!lyricsEnabled());
                                            }
                                        }),
                                // 样式选择是这一页最高频的操作，紧跟总开关。
                                osdStyleChoice,
                                slider(HudSetting.OSD_WIDTH, "桌面歌词占多宽，太长自动换行。"),
                                slider(HudSetting.OSD_HEIGHT, "桌面歌词的显示高度，放不下时优先保原文。"),
                                osdAlignChoice()),
                        new Group("当前行", HudSettingsIcons.MIC,
                                // 「取色跟随封面」只在经典样式下生效（Blossom 自带取色，不经过 followCoverColor）：
                                // Blossom 下置灰保留。开着它时，两个取色器的值在经典样式下被封面取色覆盖，
                                // 也置灰保留 —— 调色板没就绪时它们仍是兜底色。Blossom 下取色器照常生效
                                // （MusicLyricsWidget 把两个颜色一并传给 Blossom 渲染），不受这个开关影响。
                                toggle("桌面歌词取色跟随封面",
                                        "桌面歌词的颜色自动跟着专辑封面走。只对经典样式生效；开着时，当前行与普通行两个取色器暂时不起作用。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.osdLyricColorFollowCover;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.osdLyricColorFollowCover = !HudConfig.osdLyricColorFollowCover;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> HudConfig.osdLyricStyle == 1),
                                color("当前歌词颜色", "当前唱到的字的颜色。", ColorTarget.CURRENT)
                                        .lockedWhen(() -> HudConfig.osdLyricStyle != 1 && HudConfig.osdLyricColorFollowCover),
                                toggle("当前歌词特效", "唱到的字放大、发光。关掉就只剩换色。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.currentLyricEffectsEnabled;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.currentLyricEffectsEnabled = !HudConfig.currentLyricEffectsEnabled;
                                                saveNow();
                                            }
                                        }),
                                toggle("OSD 逐字强调", "桌面歌词跟着演唱进度逐字变大变亮。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.osdKaraokeEmphasisEnabled;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.osdKaraokeEmphasisEnabled = !HudConfig.osdKaraokeEmphasisEnabled;
                                                saveNow();
                                            }
                                        }),
                                slider(HudSetting.CURRENT_LINE_SCALE, "当前行比其它行大多少。桌面歌词和全屏歌词共用。")),
                        new Group("其它行", HudSettingsIcons.SUBTITLES,
                                color("普通歌词颜色", "没唱到的字的颜色。", ColorTarget.NORMAL)
                                        .lockedWhen(() -> HudConfig.osdLyricStyle != 1 && HudConfig.osdLyricColorFollowCover),
                                toggle("普通歌词特效", "没唱到的行也发一点光，方便看清位置。关掉就是纯文字。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.normalLyricEffectsEnabled;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.normalLyricEffectsEnabled = !HudConfig.normalLyricEffectsEnabled;
                                                saveNow();
                                            }
                                        }),
                                slider(HudSetting.NORMAL_OPACITY, "其它行的显眼程度，越低越不抢戏。"),
                                slider(HudSetting.NORMAL_SCALE, "其它行的字号。"),
                                slider(HudSetting.NORMAL_GLOW, "其它行的光晕强度。")
                                        // 「普通歌词特效」关着时这条链路恒为 0（MusicLyricsWidget：开关 ? 强度 : 0），数值随之置灰。
                                        .lockedWhen(() -> !HudConfig.normalLyricEffectsEnabled)),
                        new Group("发光", HudSettingsIcons.SPARKLE,
                                slider(HudSetting.CURRENT_GLOW, "正在唱的字的光晕强度。")
                                        // 「当前歌词特效」关着时这条链路恒为 0（MusicLyricsWidget：开关 ? 强度 : 0），数值随之置灰。
                                        .lockedWhen(() -> !HudConfig.currentLyricEffectsEnabled),
                                slider(HudSetting.FULLSCREEN_GLOW, "全屏歌词的发光强度。"),
                                // 「发光扩散」同时被当前行、普通行与全屏页几条链路读取，不只跟某一个开关，所以不置灰。
                                slider(HudSetting.LYRIC_GLOW_SPREAD, "光晕散开的范围。")),
                        new Group("逐字效果", HudSettingsIcons.CAPTION,
                                slider(HudSetting.OSD_TRANSITION, "已唱和未唱之间过渡多柔和。"),
                                // 「逐字强调」关着时放大倍数置灰保留（开关 + 数值成对出现）。
                                slider(HudSetting.OSD_PULSE, "正在唱的字放大多少。要先把「逐字强调」打开。")
                                        .lockedWhen(() -> !HudConfig.osdKaraokeEmphasisEnabled),
                                slider(HudSetting.OSD_SMOOTHNESS, "逐字动画跟手的柔和程度。"),
                                slider(HudSetting.OSD_DUET_SPREAD, "对唱歌词左右分开的距离，0 = 居中。")),
                        new Group("排版与滚动", HudSettingsIcons.RULER,
                                slider(HudSetting.NORMAL_SPACING, "上下两行隔多远。"),
                                slider(HudSetting.SCROLL_SMOOTHNESS, "歌词往上滚的柔和程度。"),
                                slider(HudSetting.SECONDARY_OPACITY, "翻译和罗马音的显眼程度。"),
                                toggle("边缘淡出", "太靠近上下边缘的歌词自动变淡消失。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.lyricEdgeFadeEnabled;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.lyricEdgeFadeEnabled = !HudConfig.lyricEdgeFadeEnabled;
                                                saveNow();
                                            }
                                        }),
                                slider(HudSetting.EDGE_FADE, "边缘淡出区有多大。")),
                        // 这五项只在 Blossom 卡片样式下参与绘制（读取方只有 BlossomLyricStyle），
                        // 所以「桌面歌词样式 = 经典」时整节置灰保留：先看得到卡片能调什么，再决定换不换样式。
                        // （样式选择器本身在页首「样式与大小」里，这里不再重复一份。）
                        new Group("Blossom 卡片", HudSettingsIcons.PALETTE,
                                slider(HudSetting.BLOSSOM_LINES, "卡片里同时显示几行歌词。")
                                        .lockedWhen(() -> HudConfig.osdLyricStyle != 1),
                                slider(HudSetting.BLOSSOM_BLUR, "卡片背景糊不糊。")
                                        .lockedWhen(() -> HudConfig.osdLyricStyle != 1),
                                slider(HudSetting.BLOSSOM_OPACITY, "卡片底色深不深。")
                                        .lockedWhen(() -> HudConfig.osdLyricStyle != 1),
                                toggle("踩点描边", "边框跟着鼓点亮一下。节拍直接从播放信号上测，不用先开「逐字强调」。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.blossomRhythmBorder;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.blossomRhythmBorder = !HudConfig.blossomRhythmBorder;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> HudConfig.osdLyricStyle != 1),
                                // 「踩点描边」关着时它的强度置灰保留：调一个不显示的描边没有意义。
                                slider(HudSetting.BLOSSOM_BORDER, "边框闪多明显。")
                                        .lockedWhen(() -> HudConfig.osdLyricStyle != 1 || !HudConfig.blossomRhythmBorder))
                ),
                new Category("3D 歌词", "歌词挂进游戏世界，飘在玩家前方，转身跟着走", 0xFF7CC8FF, HudSettingsIcons.VISIBILITY,
                        new Group("位置与形态", HudSettingsIcons.MOVE,
                                toggle("3D 歌词", "把歌词挂进游戏世界里，而不是画在屏幕上。下面所有参数都要先开它。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsEnabled;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsEnabled = !HudConfig.worldLyricsEnabled;
                                                saveNow();
                                            }
                                        }),
                                // 动效风格紧跟总开关（换得最多）；两个商籁子开关跟着它。
                                worldEffectChoice,
                                sonnetDecorationsToggle,
                                sonnetGlyphEffectsToggle,
                                // 3D 歌词关着时，下面的参数置灰保留（而不是收起）：先看得到能调什么，再决定开不开。
                                slider(HudSetting.WORLD_LYRICS_DISTANCE, "歌词飘在眼前多远（格）。")
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                toggle("距离保持", "走动时歌词跟着你，始终保持那么远。关掉就钉在原地；开着它，「自动避让」不生效。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsKeepDistance;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsKeepDistance = !HudConfig.worldLyricsKeepDistance;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                toggle("朝向玩家", "歌词永远正对你。关掉后转到侧面看是扁的。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsFacePlayer;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsFacePlayer = !HudConfig.worldLyricsFacePlayer;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                // 「距离保持」开着时歌词整体跟着玩家平移，自动避让不参与（WorldLyricsState 跟随距离的分支）。
                                toggle("自动避让", "快撞上歌词时它自动后退。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsKeepAway;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsKeepAway = !HudConfig.worldLyricsKeepAway;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled || HudConfig.worldLyricsKeepDistance),
                                slider(HudSetting.WORLD_LYRICS_SPREAD, "多行歌词铺开的扇形角度。")
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                slider(HudSetting.WORLD_LYRICS_SCALE, "歌词整体大小。")
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled)),
                        new Group("文字", HudSettingsIcons.SUBTITLES,
                                toggle("回屏保持", "歌词跑出视野时自动滑回你面前，距离不变。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsStayOnScreen;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsStayOnScreen = !HudConfig.worldLyricsStayOnScreen;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                toggle("不沉入地面", "歌词不会沉进地面和方块里。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsAboveGround;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsAboveGround = !HudConfig.worldLyricsAboveGround;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                choice("显示翻译", "在歌词下方显示翻译/罗马音小字，可整行淡入或逐字点亮。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return HudConfig.worldLyricsTranslation == 2 ? "逐字点亮"
                                                        : HudConfig.worldLyricsTranslation == 1 ? "整行淡入" : "关";
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsTranslation = (HudConfig.worldLyricsTranslation + 1) % 3;
                                                saveNow();
                                            }
                                        }, new String[] {"关", "整行淡入", "逐字点亮"},
                                        v -> {
                                            // 直写档位：空 setter 会吞掉所有下拉选择（上游遗留）。
                                            HudConfig.worldLyricsTranslation =
                                                    "逐字点亮".equals(v) ? 2 : ("关".equals(v) ? 0 : 1);
                                            saveNow();
                                        },
                                        new String[] {"不显示翻译副行。",
                                                "副行整行随主句进度淡入，亮度到主行一致。",
                                                "副行扫光按主行演唱进度同步逐字点亮，唱到的字弹一下。"})
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                choice("封面代表色", "歌词配色来源：自动从当前封面提取最多四种彼此色相拉开的代表色，或手动设置四种颜色。提取在后台完成，换封面自动跟上。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return HudConfig.worldLyricsCoverColorMode == 2 ? "手动"
                                                        : HudConfig.worldLyricsCoverColorMode == 1 ? "自动提取" : "关";
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsCoverColorMode = (HudConfig.worldLyricsCoverColorMode + 1) % 3;
                                                saveNow();
                                            }
                                        }, new String[] {"关", "自动提取", "手动"},
                                        v -> {
                                            HudConfig.worldLyricsCoverColorMode =
                                                    "手动".equals(v) ? 2 : ("自动提取".equals(v) ? 1 : 0);
                                            saveNow();
                                        },
                                        new String[] {"用文字颜色设置里的颜色。",
                                                "后台提取封面代表色（过滤零散杂色与暗部弱偏色），主色作整句色。",
                                                "用下面的手动色板（四个取色器逐色设置）。"})
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                toggle("封面渐变", "歌词与翻译行从左到右按代表色序列渐变：每个字的颜色由它在整句里的排版位置决定，弹出/微动/飞行不改变同一字的颜色。需要「封面代表色」非关。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsCoverGradient;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsCoverGradient = !HudConfig.worldLyricsCoverGradient;
                                                saveNow();
                                            }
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
                                toggle("翻译副行特效", "「逐字点亮」档下，副行跟着扫光加光晕和飞入动画。最吃性能的一档，低帧率可关。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsTransEffects;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsTransEffects = !HudConfig.worldLyricsTransEffects;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled
                                                || HudConfig.worldLyricsTranslation != 2),
                                toggle("更激进的适配", "开光影时换一种画法保住歌词：绕开光影管线，观感与无光影一致，代价是歌词画在 HUD 之下。正常不用开。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsHudDraw;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsHudDraw = !HudConfig.worldLyricsHudDraw;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                toggle("现代化渲染", "新一代矢量字体渲染，更精致。「心象」「绘光」两种动效要先开它。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsModernStyle;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsModernStyle = !HudConfig.worldLyricsModernStyle;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                toggle("分割歌词行", "把「两句挤在一行」的歌词拆成两行分别显示。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsSplitLines;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsSplitLines = !HudConfig.worldLyricsSplitLines;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                color("文字颜色", "歌词的颜色。",
                                        ColorTarget.WORLD_LYRICS),
                                choice("关键字染色", "绘光动效里给关键词换色：预置几组「词→颜色」组合。关闭时整句同色。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return keywordPresetLabel();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                cycleKeywordPreset();
                                                saveNow();
                                            }
                                        }, keywordPresetChoices(), HudSettingsModel::setKeywordPreset,
                                        new String[] {"整句同色，不染色。",
                                                "花火/星/月/夜/梦 染樱红。",
                                                "光/闪/雷/风/翼 染苍蓝。",
                                                "草/风/森/叶/夏 染翠绿。",
                                                "日/炎/夏/阳/梦 染琥珀。"}),
                                choice("渲染画质", "字形清晰度：越高，靠近看、4K 或望远镜下毛边越少。默认按分辨率自动；切换会重建字形图集。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return qualityTierLabel();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                cycleQualityTier();
                                                saveNow();
                                            }
                                        }, new String[] {"自动", "流畅", "标准", "高清", "极致"},
                                        HudSettingsModel::setQualityTier,
                                        new String[] {"按渲染分辨率自动：1080p 标准、2K 高清、4K 极致。",
                                                "4× 烘焙：低配省显存省 CPU，近看略糙。",
                                                "5× 烘焙：默认档。",
                                                "6× 烘焙：2K 屏推荐，烘焙成本 +44%。",
                                                "7× 烘焙：4K/望远镜党，烘焙成本 +96%，显存占用略增。"})
                                        // 画质只作用于「现代化渲染」的字形烘焙；关掉现代化渲染后这一项置灰。
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsModernStyle)),
                        new Group("发光", HudSettingsIcons.SPARKLE,
                                toggle("发光", "歌词带光晕。晕与字分离渲染：光晕加色混合真正照亮背景，字保持锐利。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsGlowEnabled;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsGlowEnabled = !HudConfig.worldLyricsGlowEnabled;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                choice("发光形态", "两种并列的观感，二选一。经典：晕与字分离，逐字有贴边的亮环，字始终锐利。辉光：整行一团大范围柔光，字芯过曝发白、外圈保留字色 —— 光晕明显更大更「亮」，逐字亮环不再出现。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return HudConfig.worldLyricsGlowMode == 1 ? "辉光" : "经典";
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsGlowMode = (HudConfig.worldLyricsGlowMode + 1) % 2;
                                                saveNow();
                                            }
                                        }, new String[] {"经典", "辉光"},
                                        v -> {
                                            HudConfig.worldLyricsGlowMode = "辉光".equals(v) ? 1 : 0;
                                            saveNow();
                                        },
                                        new String[] {"逐字晕格 + 贴字亮环，字保持锐利。",
                                                "行级金字塔大光晕，字芯白热。"})
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
                                choice("发光质量", "辉光的分层管线：Standard 单层宽晕最省；High 默认 —— 柔晕+背景融合+贴字亮环（光从字里长出来，与字色自然过渡）；Ultra 加多尺度 Bloom 与白芯提亮，最华丽，烘焙开销约 1.5 倍。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return HudConfig.worldLyricsGlowTier == 2 ? "Ultra"
                                                        : HudConfig.worldLyricsGlowTier == 0 ? "Standard" : "High";
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsGlowTier = (HudConfig.worldLyricsGlowTier + 1) % 3;
                                                saveNow();
                                            }
                                        }, new String[] {"Standard", "High", "Ultra"},
                                        v -> {
                                            HudConfig.worldLyricsGlowTier =
                                                    "Ultra".equals(v) ? 2 : ("Standard".equals(v) ? 0 : 1);
                                            saveNow();
                                        },
                                        new String[] {"单层宽晕，最省。",
                                                "柔晕 + 背景融合 + 贴字亮环，最平衡（推荐）。",
                                                "多尺度 Bloom + 白芯，最华丽。"})
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
                                // 发光关着时，强度 / 扩散 / 颜色来源置灰保留。
                                slider(HudSetting.WORLD_LYRICS_GLOW_STRENGTH, "发光强度。")
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
                                slider(HudSetting.WORLD_LYRICS_GLOW_SPREAD, "光晕铺多远。")
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
                                choice("发光颜色", "光晕的颜色来源：跟随字色（光从字里长出来，联动文字色/封面渐变/关键字染色），或独立色板。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return HudConfig.worldLyricsGlowColorMode == 0 ? "跟随字色" : "自定义";
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsGlowColorMode =
                                                        HudConfig.worldLyricsGlowColorMode == 0 ? 1 : 0;
                                                saveNow();
                                            }
                                        }, new String[] {"跟随字色", "自定义"},
                                        v -> {
                                            HudConfig.worldLyricsGlowColorMode =
                                                    "跟随字色".equals(v) ? 0 : 1;
                                            saveNow();
                                        },
                                        new String[] {"晕随每个字的颜色变：白字白晕、蓝字蓝晕，封面渐变下晕跟着渐变走。",
                                                "用下面的发光颜色取色器。"})
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
                                color("发光颜色", "光晕的颜色。",
                                        ColorTarget.WORLD_LYRICS_GLOW)
                                        // 发光关着、或选了「跟随字色」时置灰：前者是子开关，后者是选项延伸，两种都该灰着可见。
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled
                                                || HudConfig.worldLyricsGlowColorMode != 1))
                ),
                new Category("灵动岛", "顶部胶囊的外观、常驻内容和动画速度", 0xFF65A9FF, HudSettingsIcons.ISLAND,
                        new Group("外观与尺寸", HudSettingsIcons.TUNE,
                                toggle("灵动岛", "顶部那颗胶囊的总开关。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.dynamicIslandEnabled;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.dynamicIslandEnabled = !HudConfig.dynamicIslandEnabled;
                                                saveNow();
                                            }
                                        }),
                                islandStyleChoice,
                                // 总开关关着时，下面的参数置灰保留（而不是收起）：先看得到能调什么，再决定开不开。
                                slider(HudSetting.DYNAMIC_ISLAND_SCALE, "胶囊整体大小。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                slider(HudSetting.DYNAMIC_ISLAND_Y, "胶囊挂多高，越大越往下。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                slider(HudSetting.DYNAMIC_ISLAND_TEXT_SCALE, "胶囊里的文字大小。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                // 紧凑状态样式的宽度是写死的，这条滑条只对其它几款胶囊生效。
                                slider(HudSetting.DYNAMIC_ISLAND_MAX_WIDTH, "胶囊平时多宽，内容长了自己撑开。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                                                || HudConfig.dynamicIslandStyle == 2),
                                // 「音乐胶囊」样式的专属参数：换了别的样式就没有这一项，收起。
                                slider(HudSetting.ISLAND_MUSIC_CAPSULE_MAX_WIDTH, "短歌词按内容自然伸展，长歌词到最大长度后滚动。",
                                        () -> HudConfig.dynamicIslandEnabled && HudConfig.dynamicIslandStyle == 8),
                                slider(HudSetting.DYNAMIC_ISLAND_PROGRESS_HEIGHT, "下载进度条的粗细。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                // 音乐卡五款样式都有（展开交互不分样式），所以只在总开关关着时置灰。
                                slider(HudSetting.ISLAND_MINI_CARD_SCALE, "五款灵动岛展开音乐卡的整体大小。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                toggle("音乐卡 · 显示歌词", "灵动岛歌曲行与音乐卡主文本显示当前歌词；关闭后显示歌名 - 歌手。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.islandMusicShowsLyric;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.islandMusicShowsLyric = !HudConfig.islandMusicShowsLyric;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                toggle("可交互展开", "打开聊天栏时可展开音乐卡，操作播放与收藏；关闭后保持收起。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.islandHoverExpand;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.islandHoverExpand = !HudConfig.islandHoverExpand;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                choice("展开方式", "选择聊天栏中音乐卡的展开方式。",
                                        HudSettingsModel::islandExpandTriggerName,
                                        () -> {
                                            HudConfig.islandExpandTrigger = HudConfig.islandExpandTrigger == 0 ? 1 : 0;
                                            saveNow();
                                        }, ISLAND_EXPAND_TRIGGER_CHOICES, HudSettingsModel::setIslandExpandTrigger)
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled || !HudConfig.islandHoverExpand)),
                        // 岛内搜索不跟灵动岛总开关走：热键唤出的入口（IslandSearchOverlay.toggle）只看这一个开关，
                        // 灵动岛关着时照样能用。锁住它会让人以为 Ctrl+F 不能用了。
                        new Group("岛内搜索", HudSettingsIcons.SEARCH,
                                toggle("岛内搜索", "游戏里按 Ctrl+F 直接搜歌，按键可以在键位设置里改。灵动岛关着也能用。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.islandSearchEnabled;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.islandSearchEnabled = !HudConfig.islandSearchEnabled;
                                                saveNow();
                                            }
                                        })),
                        new Group("通知", HudSettingsIcons.NOTE,
                                toggle("辅助通知", "显示听歌上报、自动状态等辅助通知；下载进度等主要通知不受影响。",
                                        () -> HudConfig.islandAuxiliaryNotices,
                                        () -> {
                                            HudConfig.islandAuxiliaryNotices = !HudConfig.islandAuxiliaryNotices;
                                            saveNow();
                                        }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled).withToggleDefault(false)),
                        new Group("常驻内容", HudSettingsIcons.TIMER,
                                toggle("常驻灵动岛", "没下载也没通知时胶囊也一直挂着。下面几项要先开它。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.dynamicIslandAlwaysOn;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.dynamicIslandAlwaysOn = !HudConfig.dynamicIslandAlwaysOn;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                toggle("常驻 · 帧率", "状态页显示当前帧率。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.dynamicIslandAmbientFps;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.dynamicIslandAmbientFps = !HudConfig.dynamicIslandAmbientFps;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                                                || !HudConfig.dynamicIslandAlwaysOn),
                                toggle("常驻 · 延迟", "状态页显示服务器延迟。单机或未进服时显示两个短横。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.dynamicIslandAmbientPing;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.dynamicIslandAmbientPing = !HudConfig.dynamicIslandAmbientPing;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                                                || !HudConfig.dynamicIslandAlwaysOn),
                                toggle("常驻 · 时间", "状态页显示系统时间（时:分）。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.dynamicIslandAmbientClock;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.dynamicIslandAmbientClock = !HudConfig.dynamicIslandAmbientClock;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                                                || !HudConfig.dynamicIslandAlwaysOn),
                                toggle("常驻 · 正在播放", "把当前歌曲作为一页参与轮换：左侧换成封面，右侧显示歌名与歌手。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.dynamicIslandAmbientNowPlaying;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.dynamicIslandAmbientNowPlaying = !HudConfig.dynamicIslandAmbientNowPlaying;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                                                || !HudConfig.dynamicIslandAlwaysOn),
                                toggle("常驻 · 轮换显示", "关掉之后固定停在状态页；状态三项全关时才固定显示正在播放页。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.dynamicIslandAmbientRotate;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.dynamicIslandAmbientRotate = !HudConfig.dynamicIslandAmbientRotate;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.dynamicIslandEnabled
                                                || !HudConfig.dynamicIslandAlwaysOn),
                                slider(HudSetting.DYNAMIC_ISLAND_AMBIENT_STATUS,
                                        "状态页（帧率/延迟/时间）每次停留多久。三个数字扫一眼就够，可以短一些。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled || !HudConfig.dynamicIslandAlwaysOn
                                                || !HudConfig.dynamicIslandAmbientRotate),
                                slider(HudSetting.DYNAMIC_ISLAND_AMBIENT_NOW_PLAYING,
                                        "正在播放页每次停留多久。要读完歌名与歌手，通常需要比状态页更久。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled || !HudConfig.dynamicIslandAlwaysOn
                                                || !HudConfig.dynamicIslandAmbientRotate)),
                        new Group("动画速度", HudSettingsIcons.SPEED,
                                slider(HudSetting.DYNAMIC_ISLAND_COMPLETION_HOLD, "下载完成后结果停留多久再收起。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                slider(HudSetting.DYNAMIC_ISLAND_QUEUE_INTERVAL, "排队的两条通知之间至少间隔多久。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                choice("动画速度", "弹出 / 收起 / 内容切换三条动画共用一档速度；要各调各的就选自定义，下面才出现三条倍率。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return islandSpeedName();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                cycleIslandSpeed();
                                            }
                                        }, new String[] {"慢", "标准", "快", "自定义"}, HudSettingsModel::setIslandSpeed,
                                        new String[] {"更从容的出入场，适合常盯着岛看。",
                                                "出厂节奏。",
                                                "更干脆的出入场。",
                                                "分别微调弹出 / 收起 / 内容切换三条倍率。"}),
                                slider(HudSetting.DYNAMIC_ISLAND_EXPAND_SPEED, "展开的速度倍率。",
                                        HudSettingsModel::islandSpeedCustom),
                                slider(HudSetting.DYNAMIC_ISLAND_COLLAPSE_SPEED, "收起的速度倍率。",
                                        HudSettingsModel::islandSpeedCustom),
                                slider(HudSetting.DYNAMIC_ISLAND_CONTENT_SPEED, "岛内内容交叉淡入的速度倍率。",
                                        HudSettingsModel::islandSpeedCustom),
                                slider(HudSetting.DYNAMIC_ISLAND_ENTRANCE_DURATION, "入场动画的时长。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                slider(HudSetting.DYNAMIC_ISLAND_OVERSHOOT, "入场结束时的回弹幅度，0 为不回弹。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                slider(HudSetting.DYNAMIC_ISLAND_SPINNER_SPEED, "加载转子的转速倍率。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled))
                ),
                new Category("歌曲信息卡", "左上角那张歌卡的显示、摆放，以及封面与标签", 0xFFFFA971, HudSettingsIcons.ALBUM,
                        // 只有「信息卡背景」跟着总开关置灰（底色是卡片的一部分，卡片不显示时改它没有效果）。
                        new Group("显示与摆放", HudSettingsIcons.VISIBILITY,
                                toggle("歌曲信息栏", "左上角那张歌卡（封面 + 歌名）的开关。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return infoEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                setInfoEnabled(!infoEnabled());
                                            }
                                        }),
                                infoCardBackdropChoice,
                                // 这个动作同时重置歌词的位置，所以不跟信息卡开关走：卡片关着、歌词开着时它照样有用。
                                action("恢复默认位置与缩放",
                                        "把信息栏放回左上、歌词放回底部中间，缩放都回到 100%。在界面外的空白处直接拖动也可以调整位置，滚轮调缩放。",
                                        new Runnable() {
                                            public void run() {
                                                resetHudPlacement();
                                            }
                                        })),
                        // 这两项不只作用于信息卡：动态封面由封面服务统一供给了歌卡与全屏页，标签语言管的是
                        // 播放器各处的小标签。所以它们不跟信息卡开关走。
                        new Group("封面与标签", HudSettingsIcons.ALBUM,
                                toggle(new Supplier<String>() {
                                    public String get() {
                                        return animatedCoverLabel();
                                    }
                                }, "歌卡和全屏页用会动的封面（MP4 / GIF）。关闭后使用静图。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.animatedCoverEnabled;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.animatedCoverEnabled = !HudConfig.animatedCoverEnabled;
                                                syncAnimatedCoverModuleValue();
                                                saveNow();
                                            }
                                        }),
                                choice("标签语言",
                                        "音源 / 音质 / 歌词类型那排小标签用中文还是英文。"
                                        + "英文在小胶囊里更清楚，中文更直观。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return NCMPlayerConfig.getNowPlayingTagLanguageLabel();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                NCMPlayerConfig.toggleNowPlayingTagsInEnglish();
                                            }
                                        }, tagLanguageChoices(), HudSettingsModel::setTagLanguage,
                                        new String[] {"更直观。", "胶囊里更清楚。"}))
                ),
                new Category("音乐频谱", "跟着音乐跳动的柱状频谱", 0xFFB58CFF, HudSettingsIcons.NOTE,
                        new Group("显示", HudSettingsIcons.NOTE,
                                toggle("音乐频谱", "频谱总开关；隐藏时停止采样，不影响播放。",
                                        () -> HudConfig.spectrumEnabled,
                                        () -> { HudConfig.spectrumEnabled = !HudConfig.spectrumEnabled; saveNow(); }),
                                toggle("游戏内显示", "游戏画面底部显示频谱。",
                                        () -> HudConfig.spectrumInHud,
                                        () -> { HudConfig.spectrumInHud = !HudConfig.spectrumInHud; saveNow(); })
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled),
                                toggle("播放器内显示", "在控制栏和全屏歌词播放器底部显示频谱，随界面进出场，并跟随当前主题或封面配色。",
                                        () -> HudConfig.spectrumInPlayer,
                                        () -> { HudConfig.spectrumInPlayer = !HudConfig.spectrumInPlayer; saveNow(); })
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled)),
                        new Group("游戏内样式", HudSettingsIcons.NOTE,
                                choice("频谱风格", "底部全宽：半透明渐变柱合并为一次路径绘制；两侧留空：保留快捷栏中央空间。",
                                        () -> HudConfig.spectrumHudStyle == 1 ? "两侧留空" : "底部全宽",
                                        () -> { HudConfig.spectrumHudStyle = HudConfig.spectrumHudStyle == 1 ? 0 : 1; saveNow(); },
                                        new String[]{"底部全宽", "两侧留空"},
                                        value -> { HudConfig.spectrumHudStyle = "两侧留空".equals(value) ? 1 : 0; saveNow(); })
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInHud),
                                // 柱数只被「底部全宽」样式读取（MusicSpectrumRenderer 只在 fullWidth 分支里取 barLimit）；
                                // 「两侧留空」是固定两翼，这一项对它没有作用，所以该样式下置灰。
                                choice("全宽频谱柱数", "底部全宽样式支持 64–192 根常用档；选择「自定义」后可用滑块在 48–256 根间细调。高密度仍合并为单个路径批次，低分辨率下会自动限制密度以保留清晰间距。",
                                        () -> spectrumBarCountPresetLabel(),
                                        () -> { HudConfig.spectrumBarCountPreset = (HudConfig.spectrumBarCountPreset + 1) % SPECTRUM_BAR_COUNT_CHOICES.length; saveNow(); },
                                        SPECTRUM_BAR_COUNT_CHOICES, HudSettingsModel::setSpectrumBarCountPreset)
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInHud
                                                || HudConfig.spectrumHudStyle == 1),
                                // 自定义柱数是「全宽频谱柱数 = 自定义」这一档的延伸：没选到那一档时收起。
                                slider(HudSetting.SPECTRUM_BAR_COUNT_CUSTOM, "自定义柱数；在上方选择「自定义」时显示，拖动后立即预览、松开后保存。",
                                        () -> HudConfig.spectrumEnabled && HudConfig.spectrumInHud
                                                && HudConfig.spectrumBarCountPreset == 5)),
                        new Group("播放器样式", HudSettingsIcons.NOTE,
                                choice("全屏播放器频谱", "底部全宽：铺满播放器底边并使用更多频谱线；两侧铺开：沿用双侧线条，但在全屏页自适应铺满，不留快捷栏式空隙。",
                                        () -> HudConfig.spectrumFullscreenStyle == 1 ? "两侧铺开" : "底部全宽",
                                        () -> { HudConfig.spectrumFullscreenStyle = HudConfig.spectrumFullscreenStyle == 1 ? 0 : 1; saveNow(); },
                                        new String[]{"底部全宽", "两侧铺开"},
                                        value -> { HudConfig.spectrumFullscreenStyle = "两侧铺开".equals(value) ? 1 : 0; saveNow(); })
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInPlayer)),
                        // 下面三项游戏内与播放器内两条路径共用（MusicSpectrumRenderer 的 opacity / heightScale / 配色），
                        // 所以只跟频谱总开关走，不跟某一侧。
                        new Group("配色与外观", HudSettingsIcons.PALETTE,
                                spectrumColorChoice,
                                slider(HudSetting.SPECTRUM_OPACITY, "控制频谱透明度；低值适合游戏内常驻。")
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled),
                                slider(HudSetting.SPECTRUM_HEIGHT, "仅调整频谱高度，不改变播放器或通知的尺寸。")
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled))
                ),
                new Category("外观设置", "播放器主题、真玻璃材质、布局与设置界面", 0xFFE59AC8, HudSettingsIcons.PALETTE,
                        new Group("主题与颜色", HudSettingsIcons.PALETTE,
                                themeChoice,
                                themeGrid()),
                        new Group("布局", HudSettingsIcons.RULER,
                                slider(HudSetting.LYRIC_SEARCH_UI_SCALE,
                                        "手动选词那页弹窗的整体大小。它照抄的是网页的 CSS 像素，1.00× 就是「一个像素一个像素」地画，"
                                        + "正文只有 14 像素、比播放器其它界面小一半；放大这一倍率，弹窗、文字、卡片、间距一起等比走，"
                                        + "内部排版比例不变。注意超过约 1.5× 之后弹窗宽度会先撞上「面板的 85%」那一档，形状会更扁一些，"
                                        + "换来的是正文从 14 像素长到 21 像素。改完立刻生效，不用重开。")),
                        // 这一节以「主题是真玻璃类（液态玻璃 / 琉璃）」为前提：别的主题下整节置灰，见 lockGlassGroup。
                        new Group("真玻璃材质", HudSettingsIcons.SPARKLE,
                                toggle("播放器面板用真玻璃", "实时采集游戏画面做折射，还原液态玻璃质感。"
                                        + "要先把上面的播放器主题换成「液态玻璃」或「琉璃」才生效；关掉退回渐变高光，手机档整组不生效。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.glassSurfacePlayer;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.glassSurfacePlayer = !HudConfig.glassSurfacePlayer;
                                                saveNow();
                                            }
                                        }),
                                // 这四个开关说的是「哪一面用真玻璃」，不是各功能自己的总开关：标签带上「用真玻璃」，
                                // 免得在这里看到「灵动岛」以为是在关掉灵动岛本身。
                                toggle("灵动岛用真玻璃", "顶部那颗岛也用真背景，八款样式里有七款吃这一档"
                                        + "（回弹胶囊是纯色平面，保持原样）。岛面积小，折射读不出来，"
                                        + "吃到的是背景透色与边缘光。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.glassSurfaceIsland;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.glassSurfaceIsland = !HudConfig.glassSurfaceIsland;
                                                saveNow();
                                            }
                                        }),
                                toggle("桌面歌词用真玻璃", "屏幕下方那张歌词卡片改用真背景。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.glassSurfaceDesktopLyric;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.glassSurfaceDesktopLyric = !HudConfig.glassSurfaceDesktopLyric;
                                                saveNow();
                                            }
                                        }),
                                toggle("设置界面用真玻璃", "设置界面自己的面板也改成真玻璃。"
                                        + "它平时是不透明的，这一项同时决定它压不压薄。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.glassSurfaceEditors;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.glassSurfaceEditors = !HudConfig.glassSurfaceEditors;
                                                saveNow();
                                            }
                                        }),
                                toggle("真玻璃（实验·Mesa 渲染器）", "只在手机上用 Mesa 真驱动渲染器"
                                        + "（Zink / VirGL / Freedreno / Panfrost）时出现。"
                                        + "这些渲染器不是 GL 翻译层，真玻璃的采集与折射在语义上与桌面同族，"
                                        + "但性能未经真机标定，默认关闭——卡了就关。"
                                        + "MobileGlues / MobileGL 等翻译层渲染器上这一项无效。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.glassMobileExperimental;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.glassMobileExperimental = !HudConfig.glassMobileExperimental;
                                                com.muoniumplayer.core.rendering.GlassMobileTier
                                                        .setUserOptIn(HudConfig.glassMobileExperimental);
                                                saveNow();
                                            }
                                        }),
                                toggle("实时背景采集", "每一帧都重新采一次游戏画面，玻璃背后那一层就跟着画面一起走"
                                        + "——走位、转视角、水波与树叶都是连续的，而不是默认那样最多 30Hz 更新、"
                                        + "动起来偶尔跳一帧。<b>这是给好电脑的</b>：采集本身只花一毫秒上下，"
                                        + "贵的是它逼着背后那张图每帧重糊一遍全屏。低配机开着会觉得整体掉帧，"
                                        + "关掉即可，玻璃其它参数不受影响。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.glassRealtimeCapture;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.glassRealtimeCapture = !HudConfig.glassRealtimeCapture;
                                                saveNow();
                                            }
                                        }),
                                choice("背景采集分辨率", "每帧从游戏画面拷下来那张底按多大比例采。"
                                        + "越小越省，但放大回面板本身就带糊——低配机往小了调，"
                                        + "比把下面的模糊拉低更划算。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return glassScaleName(HudConfig.glassBackdropScale);
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                setGlassScale(glassScaleName(HudConfig.glassBackdropScale == 1
                                                        ? 2 : (HudConfig.glassBackdropScale == 2 ? 4 : 1)));
                                            }
                                        }, GLASS_SCALE_CHOICES, new Consumer<String>() {
                                            public void accept(String value) {
                                                setGlassScale(value);
                                            }
                                        }),
                                slider(HudSetting.GLASS_BLUR, "折射背景的柔化强度，默认 0.75；0 为清晰透镜，不是关闭折射。"),
                                slider(HudSetting.GLASS_TINT, "玻璃自身颜色多浓。往 0 拖是干净透明，"
                                        + "往 1 拖背景基本看不见，字最好读。"),
                                slider(HudSetting.GLASS_EDGE_GLOW, "透镜边缘的方向性亮暗强度；推到 0 仍保留真实折射，不叠加白框。"),
                                // 四个模糊倍率各自只对「开着的那一面」生效：那一面关掉时置灰保留。
                                slider(HudSetting.GLASS_BLUR_PLAYER, "播放器面板这一面的模糊倍率，乘在上面"
                                        + "「玻璃模糊」之上。1 就是与全局同档；这一面通常是最大的那块玻璃，"
                                        + "所以拿它当基准。只在这一面开着时生效。")
                                        .lockedWhen(() -> !HudConfig.glassSurfacePlayer),
                                slider(HudSetting.GLASS_BLUR_ISLAND, "灵动岛的模糊倍率。岛只有几十像素高，"
                                        + "糊到与面板同档会把轮廓一起吃掉（边缘光与折射都读不出来），"
                                        + "所以默认比面板轻一档。只在这一面开着时生效。")
                                        .lockedWhen(() -> !HudConfig.glassSurfaceIsland),
                                slider(HudSetting.GLASS_BLUR_LYRIC, "桌面歌词卡片的模糊倍率。卡片背后通常是"
                                        + "亮天空与树叶，糊得重一点字才立得住。只在这一面开着时生效。")
                                        .lockedWhen(() -> !HudConfig.glassSurfaceDesktopLyric),
                                slider(HudSetting.GLASS_BLUR_EDITORS, "HUD 编辑器面板的模糊倍率。"
                                        + "编辑器里要看的是控件本身，往低了调会更清楚。只在这一面开着时生效。")
                                        .lockedWhen(() -> !HudConfig.glassSurfaceEditors)),
                        new Group("设置界面", HudSettingsIcons.MODERN_UI,
                                choice("设置界面由谁渲染",
                                        "内置 Skija 设置中心随 MuoniumPlayer 提供，无需安装额外配置模组。"
                                        + "也可选择已安装且本车道支持的 ModernUI；不可用时回退内置 Skija。"
                                        + "切换在下次打开设置时生效。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return uiLayerLabel();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                cycleUiLayer();
                                            }
                                        }, new String[] {"内置 Skija", "ModernUI"},
                                                HudSettingsModel::setUiLayerChoice,
                                                new String[] {"随主模组提供的内置 Skija 设置中心（默认）。",
                                                        "玩家自己装的 ModernUI，需本 Minecraft 版本有对应构件。"})
                                        // ModernUI 不可用（没装，或装了但本构建没有对应面板）且当前就是内置 Skija 时置灰：
                                        // 没有可换的另一方。已经选了 ModernUI 的不锁 —— 卸载后玩家得能切回内置。
                                        .lockedWhen(() -> !ModernUiHudBridge.isAvailable()
                                                && !ModernUiHudBridge.isSelected()))),
                new Category("娱乐", "整活特效：跟着节拍压扁、转圈、甩头与自动运镜", 0xFFB58CFF, HudSettingsIcons.SPEED,
                        new Group("通透模式", HudSettingsIcons.SPEED,
                                toggle("通透模式", "整活特效：跟着正在放的音乐节拍，把视野里的生物和玩家（含自己）像果冻一样压扁再回弹。节拍是实时从播放信号上测的，任何歌都自动卡点；只在本机画面生效，不改变碰撞箱。",
                                        TransparentMode::isEnabled,
                                        () -> TransparentMode.setEnabled(!TransparentMode.isEnabled())),
                                // 通透模式关着时，它的三个参数置灰保留。
                                toggle("镜头跟随压扁", "开：自己的镜头眼高跟着压扁一起下沉（老口径，第一人称会上下颠）；关：镜头纹丝不动，压扁动画只在第三人称/别人身上可见。默认关。",
                                        TransparentMode::cameraFollows,
                                        () -> TransparentMode.setCameraFollows(!TransparentMode.cameraFollows()))
                                        .lockedWhen(() -> !TransparentMode.isEnabled()),
                                slider(HudSetting.TRANSPARENT_COMPRESSION,
                                        "鼓点最响那一刻压多扁：50% 就是压到一半高。0 等于不压，只看别人变宽。")
                                        .lockedWhen(() -> !TransparentMode.isEnabled()),
                                slider(HudSetting.TRANSPARENT_WIDTH,
                                        "压扁的同时往两边涨多少：50% 就是模型横向胖一半。深度不变。")
                                        .lockedWhen(() -> !TransparentMode.isEnabled())),
                        // 陀螺模式与通透模式是两个互不相干的特效（各自一份配置文件，实现里互不读取），
                        // 只是共用同一套弹簧积分器参数。它的总开关不带任何前置条件。
                        new Group("陀螺模式", HudSettingsIcons.SPEED,
                                toggle("陀螺模式", "整活特效：跟着正在放的音乐节拍，让人物模型每拍甩动一步（默认 90°，一圈四拍）。拍点是实时从播放信号上测的，任何歌都自动卡点；暂停时定格在当前角度。",
                                        MusicSpin::isEnabled,
                                        () -> MusicSpin.setEnabled(!MusicSpin.isEnabled())),
                                // 陀螺模式关着时，它的参数与头部加戏置灰保留。
                                choice("转给谁看", "「只本机画面」只改你屏幕上的模型，服务器和其他玩家看不到；两个发包档会把旋转写进朝向数据让所有人看到——那在服务器上等价于 spinbot，可能被反作弊盯上，风险自担。",
                                        MusicSpin::modeLabel,
                                        MusicSpin::cycleMode,
                                        MusicSpin.modeLabels(),
                                        MusicSpin::setModeByLabel)
                                        .lockedWhen(() -> !MusicSpin.isEnabled()),
                                choice("转谁", "本机画面里谁跟着音乐转。发包档永远转你自己（那是「你」在网络上转），这一档只管你眼前看到的范围。",
                                        MusicSpin::rangeLabel,
                                        MusicSpin::cycleRange,
                                        MusicSpin.rangeLabels(),
                                        MusicSpin::setRangeByLabel)
                                        .lockedWhen(() -> !MusicSpin.isEnabled()),
                                slider(HudSetting.SPIN_STEP,
                                        "每个拍点甩多少度：90° 就是一圈四拍，180° 一圈两拍。转速自动跟 BPM 走，歌越快甩越急。")
                                        .lockedWhen(() -> !MusicSpin.isEnabled()),
                                slider(HudSetting.SPIN_BASE_SPEED,
                                        "不按节拍时的基础转速（度/秒）：拍与拍之间也匀速前进，不再停顿；0 退回纯拍点步进。节拍来时弹簧照样加速甩一步。")
                                        .lockedWhen(() -> !MusicSpin.isEnabled()),
                                toggle("头乱晃", "在陀螺模式之上再给头部加戏：左右乱晃 / 低头旋转 / 360°转头三档可选。纯本机画面效果，别人看不到；暂停时头部缓缓回正。",
                                        MusicSpin::isHeadShakeEnabled,
                                        () -> MusicSpin.setHeadShakeEnabled(!MusicSpin.isHeadShakeEnabled()))
                                        .lockedWhen(() -> !MusicSpin.isEnabled()),
                                choice("头部动作", "乱晃：两个不合拍的频率叠出来左右摇加点头；低头旋转：头压低 65° 看地面身体继续转；360°转头：头相对身体匀速整圈，一圈四拍跟 BPM 走。",
                                        MusicSpin::headStyleLabel,
                                        MusicSpin::cycleHeadStyle,
                                        MusicSpin.headStyleLabels(),
                                        MusicSpin::setHeadStyleByLabel)
                                        .lockedWhen(() -> !MusicSpin.isEnabled() || !MusicSpin.isHeadShakeEnabled()),
                                choice("头部给谁看", "「只本机画面」别人看不到；「发包·真实朝向」把头部动作叠进真实朝向包，其他人看到你整个人（身体+头）跟着甩——协议里头部朝向由朝向包推导，头身分离没法单独发。会被反作弊盯上，风险自担。",
                                        MusicSpin::headPacketLabel,
                                        MusicSpin::cycleHeadPacket,
                                        MusicSpin.headPacketLabels(),
                                        MusicSpin::setHeadPacketByLabel)
                                        .lockedWhen(() -> !MusicSpin.isEnabled() || !MusicSpin.isHeadShakeEnabled())),
                        new Group("卡点运镜", HudSettingsIcons.SPEED,
                                toggle("卡点运镜", "电影化自动运镜：播放中挂机一阵后，镜头按音乐节拍在「环绕玩家 / 风景 / 移动生物」之间切换，切点压在拍点上；任何输入后镜头平滑归还你的视角。开关与全部参数存在 cine.json。",
                                        CineSettings::isEnabled,
                                        () -> CineSettings.setEnabled(!CineSettings.isEnabled())),
                                choice("挂机多久启动", "播放中持续无输入多少秒后进入运镜。越长越接近屏保，越短越容易在你操作间隙突然接管。",
                                        () -> {
                                            int s = CineSettings.idleSeconds();
                                            return s + " 秒";
                                        },
                                        () -> {
                                            int s = CineSettings.idleSeconds();
                                            int[] steps = {10, 30, 60, 120, 300, 600};
                                            int idx = 0;
                                            for (int i = 0; i < steps.length; i++) if (s >= steps[i]) idx = i;
                                            idx = (idx + 1) % steps.length;
                                            CineSettings.setIdleSeconds(steps[idx]);
                                        },
                                        new String[]{"10 秒", "30 秒", "60 秒", "2 分钟", "5 分钟", "10 分钟"},
                                        v -> {
                                            int minutes = v.endsWith("分钟") ? Integer.parseInt(v.replace(" 分钟", "").replace("分钟", "").trim()) : 0;
                                            CineSettings.setIdleSeconds(minutes > 0 ? minutes * 60 : 10);
                                        })
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                choice("切换频率", "每个镜头多久切一次。拍数越少切换越密（MV 快切感），越多越舒缓；实际时长受歌曲快慢与能量影响，但不会短于下面的「最短镜头」。仅参考节拍的会话生效。",
                                        () -> CineSettings.shotBeats() + " 拍",
                                        () -> CineSettings.setShotBeats(
                                                CineSettings.shotBeats() >= 16 ? 2 : CineSettings.shotBeats() * 2),
                                        new String[]{"2 拍", "4 拍", "8 拍", "16 拍"},
                                        v -> CineSettings.setShotBeats(Integer.parseInt(v.replace(" 拍", "").trim())))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                choice("最短镜头", "再快的歌，单个镜头也不短于这个秒数：防快歌闪切看晕。默认 3 秒；调到 1 秒就是极限快切。",
                                        () -> {
                                            float f = CineSettings.minShotSeconds();
                                            return f == (int) f ? (int) f + " 秒" : f + " 秒";
                                        },
                                        () -> CineSettings.setMinShotSeconds(
                                                CineSettings.minShotSeconds() >= 12f ? 1f
                                                        : Math.round((CineSettings.minShotSeconds() + 1f) * 10f) / 10f),
                                        new String[]{"1 秒", "2 秒", "3 秒", "5 秒", "8 秒", "12 秒"},
                                        v -> CineSettings.setMinShotSeconds(Float.parseFloat(v.replace(" 秒", "").trim())))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                choice("运镜速度", "镜头内环绕/推拉的速度乘数。0 = 机位冻结（只剩切镜），2 以上相当激进。",
                                        () -> {
                                            float f = CineSettings.speedMultiplier();
                                            return f == (int) f ? (int) f + "×" : f + "×";
                                        },
                                        () -> CineSettings.setSpeedMultiplier(Math.round(CineSettings.speedMultiplier() * 10f) >= 40f
                                                ? 0f : Math.round((CineSettings.speedMultiplier() + 0.1f) * 10f) / 10f),
                                        new String[]{"0×", "0.5×", "0.7×", "1×", "1.5×", "2×", "3×", "4×"},
                                        v -> CineSettings.setSpeedMultiplier(
                                                Float.parseFloat(v.replace("×", "").trim())))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                choice("追踪柔度", "镜头跟随生物与机位转换的响应速度；数值越大越柔和。",
                                        () -> String.format(java.util.Locale.ROOT, "%.1f 秒", CineSettings.trackingSoftness()),
                                        () -> CineSettings.setTrackingSoftness(
                                                CineSettings.nextTrackingSoftness(CineSettings.trackingSoftness())),
                                        new String[]{"0.3 秒", "0.5 秒", "0.8 秒", "1.2 秒", "2 秒"},
                                        v -> CineSettings.setTrackingSoftness(Float.parseFloat(v.replace(" 秒", ""))))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                choice("环境镜头比例", "自动切镜时分配给风景、天空、洞穴与昼夜构图的比例；不适合当前维度/群系的镜头会跳过，默认 50%。",
                                        () -> CineSettings.environmentShotPercent() + "%",
                                        () -> CineSettings.setEnvironmentShotPercent(
                                                switch (CineSettings.environmentShotPercent()) {
                                                    case 0 -> 25;
                                                    case 25 -> 50;
                                                    case 50 -> 75;
                                                    case 75 -> 100;
                                                    default -> 0;
                                                }),
                                        new String[]{"0%", "25%", "50%", "75%", "100%"},
                                        v -> CineSettings.setEnvironmentShotPercent(Integer.parseInt(v.replace("%", ""))))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                toggle("隐藏 HUD", "运镜时隐藏全部 HUD（退出时恢复原状）。注意：隐藏时转场遮罩与黑边仍会显示。",
                                        CineSettings::hideHud,
                                        () -> CineSettings.setHideHud(!CineSettings.hideHud()))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                toggle("电影黑边", "画面顶部与底部各加一条黑边（宽银幕造型）。每侧高度 13% ≈ 2.39:1。",
                                        CineSettings::showCinematicBars,
                                        () -> CineSettings.setShowCinematicBars(!CineSettings.showCinematicBars()))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                toggle("追踪生物", "允许镜头专门切给附近正在移动的生物；敌对生物与蝙蝠默认排除。",
                                        CineSettings::enableMobFocus,
                                        () -> CineSettings.setEnableMobFocus(!CineSettings.enableMobFocus()))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                choice("转场效果", "切镜瞬间的全屏遮罩样式：黑淡 / 白淡 / 横擦 / 竖擦 / 光圈。循环选择；要混用多种去改 cine.json 的 transitionMask 位掩码。",
                                        () -> {
                                            int m = CineSettings.transitionMask();
                                            if (m == 0) return "硬切";
                                            if (m == 0b00001) return "黑淡";
                                            if (m == 0b00010) return "白淡";
                                            if (m == 0b00100) return "横擦";
                                            if (m == 0b01000) return "竖擦";
                                            if (m == 0b10000) return "光圈";
                                            if (m == CineSettings.TRANSITION_MASK_ALL) return "全部随机";
                                            return "自定义 " + Integer.bitCount(m) + " 种";
                                        },
                                        () -> {
                                            // 单选循环:黑淡→白淡→横擦→竖擦→光圈→硬切→黑淡;全开/自定义归位到黑淡
                                            int m = CineSettings.transitionMask();
                                            int next = switch (m) {
                                                case 0b00001 -> 0b00010;
                                                case 0b00010 -> 0b00100;
                                                case 0b00100 -> 0b01000;
                                                case 0b01000 -> 0b10000;
                                                case 0b10000 -> 0b00001;
                                                default -> 0b00001;
                                            };
                                            CineSettings.setTransitionMask(next);
                                        },
                                        new String[]{"硬切", "黑淡", "白淡", "横擦", "竖擦", "光圈", "全部随机", "自定义"},
                                        v -> CineSettings.setTransitionMask(switch (v) {
                                            case "硬切" -> 0;
                                            case "黑淡" -> 0b00001;
                                            case "白淡" -> 0b00010;
                                            case "横擦" -> 0b00100;
                                            case "竖擦" -> 0b01000;
                                            case "光圈" -> 0b10000;
                                            default -> CineSettings.TRANSITION_MASK_ALL;
                                        }))
                                        .lockedWhen(() -> !CineSettings.isEnabled()))
                ),
                new Category("场景声学", "按听者所处的环境实时修饰播放输出", 0xFF65C18C, HudSettingsIcons.SPEED,
                        // 总开关自己不该带条件：原先挂的是 worldLyricsEnabled（3D 歌词的开关），
                        // 两个功能并不相干，结果 3D 歌词关着时整个场景声学都看不到。
                        new Group("总开关与强度", HudSettingsIcons.SPEED,
                                toggle("场景声学", "按听者所处声学环境实时修饰播放输出；关闭后输出直通，不付任何 DSP 成本。",
                                        AcousticsSettings::isEnabled,
                                        () -> AcousticsSettings.setEnabled(!AcousticsSettings.isEnabled())),
                                choice("声场强度", "声场修饰的整体力度，四档百分比。",
                                        () -> Math.round(AcousticsSettings.strengthPercent() / 25f) * 25 + "%",
                                        () -> AcousticsSettings.setStrengthPercent(
                                                AcousticsSettings.strengthPercent() >= 100 ? 25
                                                        : AcousticsSettings.strengthPercent() / 25 * 25 + 25),
                                        new String[] {"25%", "50%", "75%", "100%"}, v -> { })
                                        .lockedWhen(() -> !AcousticsSettings.isEnabled())),
                        // 三种环境是各自的触发条件；总开关关着时它们全部置灰保留。
                        new Group("环境效果", HudSettingsIcons.SPEED,
                                toggle("水面之下", "耳朵没进水里才算数；湿透的输出会在半秒内闷下来。",
                                        AcousticsSettings::isSubmersion,
                                        () -> AcousticsSettings.setSubmersion(!AcousticsSettings.isSubmersion()))
                                        .lockedWhen(() -> !AcousticsSettings.isEnabled()),
                                toggle("封闭空间", "头顶有遮挡添房间反射，四壁合围加重成洞窟回响。",
                                        AcousticsSettings::isEnclosure,
                                        () -> AcousticsSettings.setEnclosure(!AcousticsSettings.isEnclosure()))
                                        .lockedWhen(() -> !AcousticsSettings.isEnabled()),
                                toggle("降水天气", "雨雪雷暴时输出整体让路，给游戏的环境声腾位置。",
                                        AcousticsSettings::isRainfall,
                                        () -> AcousticsSettings.setRainfall(!AcousticsSettings.isRainfall()))
                                        .lockedWhen(() -> !AcousticsSettings.isEnabled()))
                ),
                // id "presets" 是稳定标识（模板宿主按它在各版本树里认同一个分类），标题改了它不变。
                new Category("presets", "模板与缓存", "存下与分享整套外观，管理音频缓存", 0xFFD8A657, HudSettingsIcons.STORAGE,
                        new Group("模板管理", HudSettingsIcons.PALETTE,
                                action("管理模板预设", "打开独立预设页：内置风格、我的模板与分享删除。", PresetSettingsActions::manage),
                                action("保存当前为模板", "选择外观与音效分面，命名后保存当前设置。", PresetSettingsActions::save)),
                        new Group("导入与恢复", HudSettingsIcons.RESTORE,
                                action("撤销上次套用", "回到上一次套用前的本地备份，结果显示在预设页。", PresetSettingsActions::undo),
                                action("导入模板", "从剪贴板分享码或 .mpreset.json 文件导入，确认后再套用。", PresetSettingsActions::importPreset)),
                        new Group("音频缓存", HudSettingsIcons.SWEEP,
                                choice("缓存上限",
                                        "缓存最多占多少磁盘，超了从最久没听的开始删（正在播与预备播的不动）。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return NCMPlayerConfig.getMusicCacheLimitLabel();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                NCMPlayerConfig.cycleMusicCacheLimit();
                                                MusicAudioCache.enforceLimitAsync();
                                            }
                                        }, cacheLimitChoices(), HudSettingsModel::setCacheLimit),
                                action(new Supplier<String>() {
                                    public String get() {
                                        return cacheSweepLabel();
                                    }
                                }, "现在就按上限清一次，同时删掉中断的下载与转码残片。上限为「不限制」时只清残片。",
                                        new Runnable() {
                                            public void run() {
                                                sweepAudioCache();
                                            }
                                        }))),
                // 关于：版本、更新、公告。数据都来自 UpdateChecker —— 它由各版本树的入口用那棵树自己的
                // MOD_VERSION / MC_VERSION 启动，所以这里不用再各树写一遍常量。
                new Category("about", "关于", "版本、更新与公告", 0xFF9AA6B8, HudSettingsIcons.INFO,
                        new Group("版本与更新", HudSettingsIcons.INFO,
                                action(HudSettingsModel::versionLabel,
                                        "当前安装的版本与它对应的 Minecraft 版本。点一下打开官方下载页；打不开浏览器就把地址复制到剪贴板。",
                                        HudSettingsModel::openDownloadPage),
                                action(HudSettingsModel::updateStateLabel,
                                        "启动时会自动检查一次（只发一个匿名请求，结果缓存 30 分钟）。有新版本时点一下去下载页，否则现在重新检查。",
                                        HudSettingsModel::onUpdateAction)),
                        new Group("公告", HudSettingsIcons.INFO,
                                action(AnnouncementChecker::unreadLabel,
                                        "没读过的公告会在主菜单弹一次，看过之后就只能从这个入口进去回看。"
                                                + "公告与更新检查读同一份远端清单，最多 30 分钟问一次。",
                                        HudSettingsModel::openAnnouncements)))
        });
    }

    /** 「版本」那一行的标签：{@code MuoniumPlayer 2.6.1 · Minecraft 26.3-fabric}。 */
    private static String versionLabel() {
        String mod = UpdateChecker.currentVersion();
        String channel = UpdateChecker.channel();
        StringBuilder label = new StringBuilder("MuoniumPlayer");
        if (mod != null && !mod.isEmpty()) label.append(' ').append(mod);
        if (channel != null && !channel.isEmpty()) label.append(" · Minecraft ").append(channel);
        return label.toString();
    }

    /** 「更新」那一行的标签，跟着 UpdateChecker 的状态走。 */
    private static String updateStateLabel() {
        switch (UpdateChecker.state()) {
            case UpdateChecker.STATE_UP_TO_DATE:
                return "已是最新版本 · 点一下重新检查";
            case UpdateChecker.STATE_OUTDATED: {
                String latest = UpdateChecker.latestVersion();
                return (latest == null || latest.isEmpty() ? "有新版本" : "有新版本 " + latest) + " · 点一下打开下载页";
            }
            case UpdateChecker.STATE_CHECK_FAILED:
                return "连不上更新服务器 · 点一下重试";
            default:
                return "正在检查更新…";
        }
    }

    /** 「更新」那一行的动作：有新版本就去下载页，否则（含正在检查时）发起一次重新检查。 */
    private static void onUpdateAction() {
        if (UpdateChecker.state() == UpdateChecker.STATE_OUTDATED) {
            openDownloadPage();
            return;
        }
        if (!UpdateChecker.retryCheck()) showNotice("上一次检查还在跑，稍等一下再试");
    }

    /** 下载页地址由 UpdateChecker 保证是 https 且域名在白名单里。 */
    private static void openDownloadPage() {
        String page = UpdateChecker.downloadPage();
        if (BrowserUtils.open(page)) {
            showNotice("已在浏览器打开下载页");
        } else {
            KeyboardUtils.setClipboardString(page);
            showNotice("打不开浏览器，下载页地址已复制到剪贴板：" + page);
        }
    }

    /** 设置页里的动作没有自己的状态栏，结果用灵动岛回报（与清缓存、探测媒体助手同一个口径）。 */
    private static void showNotice(String detail) {
        try {
            DownloadDynamicIsland.showCacheSweep(detail, true);
        } catch (Throwable ignored) {
            // 灵动岛没就绪时无处可报；动作本身已经做了。
        }
    }

    /** 「备份当前设置」：存成一份带时间的模板，结果（成或败）都告诉用户。 */
    private static void backupCurrentSettings() {
        try {
            com.muoniumplayer.core.preset.model.StylePreset saved = PresetSettingsActions.backupCurrent();
            showNotice("已备份为模板「" + saved.meta().name() + "」");
        } catch (RuntimeException failure) {
            showNotice(failure.getMessage() == null ? "备份没有写成" : failure.getMessage());
        }
    }

    /**
     * 标签栏的分类顺序。
     *
     * <p>只写在这里一张表上，不靠挪动 {@code build()} 里那几百行代码块的位置：
     * 声明顺序按「怎么实现顺手」排，展示顺序按「玩家怎么找」排，两件事分开。</p>
     *
     * <p>排序规则：表里有的按表排前面；表里没有的（以后新加的分类）按原声明顺序跟在后头，
     * 不会因为漏登记而消失。</p>
     */
    private static final String[] CATEGORY_ORDER = {
            "常规设置",
            "播放设置",
            "歌词设置",
            "3D 歌词",      // 歌词的世界内形态，紧跟歌词设置
            "灵动岛",
            "歌曲信息卡",
            "音乐频谱",
            "外观设置",
            "娱乐",          // 整活特效集中页
            "场景声学",
            "模板与缓存",
            "关于",
    };

    private static Category[] inPreferredOrder(Category[] categories) {
        List<Category> ordered = new ArrayList<>(categories.length);
        for (String title : CATEGORY_ORDER) {
            for (Category category : categories) {
                if (category.title.equals(title)) {
                    ordered.add(category);
                    break;
                }
            }
        }
        for (Category category : categories) {
            if (!ordered.contains(category)) ordered.add(category);
        }
        return ordered.toArray(new Category[0]);
    }

    /**
     * 打开公告中心。
     *
     * <p>三套设置界面（Classic / Pro / Folia）与 OneConfig 都读同一份模型，所以这一行只在模型里
     * 写一次就三处都有。公告窗是一个独立 Screen 而不是浮层：设置界面自己就是 {@code Screen}，
     * 关掉时按 {@code parent} 回到打开它的那一屏。</p>
     */
    public static void openPresetSettings(PresetSettingsActions.Mode mode) {
        com.muoniumplayer.compat.mc.SettingsHostAccess.openPresetSettings(mode);
    }

    private static void openAnnouncements() {
        com.muoniumplayer.compat.mc.SettingsHostAccess.openAnnouncements();
    }

    /** 「立即清理」那一行的标签，顺带把当前占用显示出来。 */
    public static String cacheSweepLabel() {
        try {
            return "立即清理 · 当前 " + MusicAudioCache.formatBytes(MusicAudioCache.cachedTotalBytes());
        } catch (Throwable ignored) {
            return "立即清理";
        }
    }

    /** 手动清理走后台线程：扫目录加删文件不能压在渲染线程上。结果用灵动岛回报。 */
    public static void sweepAudioCache() {
        MultiThreadingUtil.runAsync(new Runnable() {
            public void run() {
                try {
                    MusicAudioCache.Sweep result = MusicAudioCache.enforceLimit();
                    String detail = result.freedBytes <= 0L
                            ? "没有可回收的缓存 · 占用 " + MusicAudioCache.formatBytes(result.remainingBytes)
                            : "回收 " + MusicAudioCache.formatBytes(result.freedBytes)
                                    + " · 剩余 " + MusicAudioCache.formatBytes(result.remainingBytes);
                    DownloadDynamicIsland.showCacheSweep(detail, true);
                } catch (Throwable failure) {
                    DownloadDynamicIsland.showCacheSweep("无法访问缓存目录", false);
                }
            }
        });
    }

    private static String[] blossomStyleChoices() {
        return new String[] {"经典", "Blossom"};
    }

    private static void setBlossomStyle(String value) {
        int style = "Blossom".equalsIgnoreCase(value) ? 1 : 0;
        if (HudConfig.osdLyricStyle == style) return;
        HudConfig.osdLyricStyle = style;
        saveNow();
    }

    /**
     * 桌面歌词对齐：左靠 / 居中 / 右靠。
     *
     * <p>只影响「经典」样式里每行文字的落点；Blossom 卡片是按卡片排版的不走这条路径，
     * 对唱行也永远按左右分列（那是语义，不是对齐偏好）。权威值在共享层的
     * {@link DesktopLyricSetting}——放 HudConfig 里要改七份（见 {@code ConfigPaths} 的注释）。</p>
     */
    private static Entry osdAlignChoice() {
        return choice("桌面歌词对齐",
                "每行歌词在歌词框里靠哪边。经典与 Blossom 卡片都适用；对唱行仍按左右分列。",
                new Supplier<String>() {
                    public String get() {
                        return DesktopLyricSetting.label();
                    }
                }, new Runnable() {
                    public void run() {
                        cycleOsdAlign();
                    }
                }, DesktopLyricSetting.labels(), HudSettingsModel::setOsdAlign,
                new String[] {"每行贴内容区左边缘。",
                        "每行居中（默认，与加这个设置之前一致）。",
                        "每行贴内容区右边缘。"});
    }

    /** 点一下换下一档：左靠 → 居中 → 右靠 → 左靠。 */
    private static void cycleOsdAlign() {
        String[] labels = DesktopLyricSetting.labels();
        String current = DesktopLyricSetting.label();
        int index = 0;
        for (int i = 0; i < labels.length; i++) {
            if (labels[i].equals(current)) {
                index = i;
                break;
            }
        }
        setOsdAlign(labels[(index + 1) % labels.length]);
    }

    /** 写入共享配置（{@link DesktopLyricSetting#setLabel} 内部即落盘），再刷新旧编辑器面板的镜像值。 */
    private static void setOsdAlign(String label) {
        DesktopLyricSetting.setLabel(label);
        try {
            MuoniumPlayerExtension.getInstance().musicLyrics.loadHudEditorSettings();
        } catch (Throwable ignored) {
            // 歌词组件还没就绪无所谓：配置已经是新值，渲染下一帧就会按它对齐。
        }
    }

    /** 背景采集倍率的三档显示名，顺序就是 {@code 1 / 2 / 4}。 */
    private static final String[] GLASS_SCALE_CHOICES = {"原始", "一半", "四分之一"};

    private static String glassScaleName(int scale) {
        if (scale <= 1) return GLASS_SCALE_CHOICES[0];
        return scale <= 2 ? GLASS_SCALE_CHOICES[1] : GLASS_SCALE_CHOICES[2];
    }

    /** 按显示名写回倍率；认不出的名字退回 2（出厂默认），不抛。 */
    private static void setGlassScale(String value) {
        int scale = GLASS_SCALE_CHOICES[0].equals(value) ? 1
                : (GLASS_SCALE_CHOICES[1].equals(value) ? 2
                : (GLASS_SCALE_CHOICES[2].equals(value) ? 4 : 2));
        if (HudConfig.glassBackdropScale == scale) return;
        HudConfig.glassBackdropScale = scale;
        saveNow();
    }

    private static String[] islandStyleChoices() {
        DownloadDynamicIsland.DynamicIslandStyle[] styles = DownloadDynamicIsland.DynamicIslandStyle.values();
        // 手机档剔除「液态玻璃」款：真玻璃在安卓上整体禁用，这个名字留在下拉里只会误导
        // （判据与渲染兜底见 DownloadDynamicIsland.isStyleSelectable / getStyle）。
        java.util.ArrayList<String> names = new java.util.ArrayList<String>(styles.length);
        for (int i = 0; i < styles.length; i++) {
            if (DownloadDynamicIsland.isStyleSelectable(styles[i])) {
                names.add(styles[i].getDisplayName());
            }
        }
        return names.toArray(new String[0]);
    }

    private static void setIslandStyle(String value) {
        for (DownloadDynamicIsland.DynamicIslandStyle style : DownloadDynamicIsland.DynamicIslandStyle.values()) {
            if (style.getDisplayName().equals(value)) {
                // 手机档：直设「液态玻璃」款一律拒绝（下拉里已不出现，这里挡 OneConfig 一类直写口）。
                if (!DownloadDynamicIsland.isStyleSelectable(style)) return;
                if (HudConfig.dynamicIslandStyle == style.getId()) return;
                HudConfig.dynamicIslandStyle = style.getId();
                saveNow();
                return;
            }
        }
    }

    private static final String[] INFO_CARD_BACKDROP_NAMES = {"默认", "液态玻璃", "完全透明"};

    private static String infoCardBackdropName() {
        int value = Math.max(0, Math.min(HudConfig.INFO_CARD_BACKDROP_MAX, HudConfig.infoCardBackdrop));
        return INFO_CARD_BACKDROP_NAMES[value];
    }

    private static String[] infoCardBackdropChoices() {
        return INFO_CARD_BACKDROP_NAMES.clone();
    }

    private static void setInfoCardBackdrop(String value) {
        for (int i = 0; i < INFO_CARD_BACKDROP_NAMES.length; i++) {
            if (INFO_CARD_BACKDROP_NAMES[i].equals(value)) {
                if (HudConfig.infoCardBackdrop == i) return;
                HudConfig.infoCardBackdrop = i;
                saveNow();
                return;
            }
        }
    }

    private static void installModel(FoliaModelManager.Kind kind) {
        FoliaModelManager.downloadAsync(kind, (ok, detail) ->
                DownloadDynamicIsland.showModelOperationResult(ok ? "模型安装完成" : "模型安装失败", detail, ok));
    }

    private static void scanModels() {
        MultiThreadingUtil.runAsync(() -> {
            String detail = FoliaModelManager.scanKnownFolders();
            boolean found = !detail.startsWith("没有找到");
            DownloadDynamicIsland.showModelOperationResult(found ? "模型扫描完成" : "模型扫描未找到", detail, found);
        });
    }

    private static void deleteModels() {
        MultiThreadingUtil.runAsync(() -> {
            FoliaModelManager.deleteAll();
            DownloadDynamicIsland.showModelOperationResult("模型已删除", "Folia 模型与运行组件已删除", true);
        });
    }


    private static String[] overlapChoices() {
        return new String[] {"1.5 秒", "2 秒", "3 秒", "4 秒", "6 秒", "8 秒", "10 秒"};
    }

    private static void setOverlapChoice(String value) {
        if (value == null) return;
        String normalized = value.replace("秒", "").trim();
        try {
            AutomixSettings.setOverlapSeconds(Float.parseFloat(normalized));
        } catch (RuntimeException ignored) {
        }
    }

    private static String[] tagLanguageChoices() {
        return new String[] {"中文", "English"};
    }

    private static void setTagLanguage(String value) {
        NCMPlayerConfig.setNowPlayingTagsInEnglish("English".equalsIgnoreCase(value));
    }

    private static String[] cacheLimitChoices() {
        int[] options = NCMPlayerConfig.MUSIC_CACHE_LIMIT_OPTIONS;
        String[] labels = new String[options.length];
        for (int i = 0; i < options.length; i++) {
            labels[i] = options[i] <= 0 ? "不限制" : options[i] + " GB";
        }
        return labels;
    }

    private static void setCacheLimit(String value) {
        if (value == null) return;
        if (value.startsWith("不限制")) {
            NCMPlayerConfig.setMusicCacheLimitGigabytes(0);
            return;
        }
        try {
            NCMPlayerConfig.setMusicCacheLimitGigabytes(
                    Integer.parseInt(value.replace("GB", "").trim()));
        } catch (RuntimeException ignored) {
        }
    }

    // ==================== HUD 设置界面样式 ====================

    // ---------- 3D 歌词动效风格（五档单选） ----------

    private static final String[] WORLD_EFFECTS = { "无", "逐词弹出", "心象", "绘光", "商籁" };

    /** 老配置异常多开时按商籁 > 绘光 > 心象 > 逐词弹出读取；新界面写入时保持互斥。 */
    static String worldEffectName() {
        if (HudConfig.worldLyricsSonnet) return WORLD_EFFECTS[4];
        if (HudConfig.worldLyricsHuiguang) return WORLD_EFFECTS[3];
        if (HudConfig.worldLyricsCadenza) return WORLD_EFFECTS[2];
        if (HudConfig.worldLyricsWordPop) return WORLD_EFFECTS[1];
        return WORLD_EFFECTS[0];
    }

    private static void cycleWorldEffect() {
        for (int i = 0; i < WORLD_EFFECTS.length; i++) {
            if (WORLD_EFFECTS[i].equals(worldEffectName())) {
                setWorldEffect(WORLD_EFFECTS[(i + 1) % WORLD_EFFECTS.length]);
                return;
            }
        }
        setWorldEffect(WORLD_EFFECTS[0]);
    }

    /** 单选写入：先清三个布尔再点亮选中的那档 —— 互斥由这里保证，不再依赖用户自己记得「别同时开」。 */
    static void setWorldEffect(String value) {
        HudConfig.worldLyricsWordPop = WORLD_EFFECTS[1].equals(value);
        HudConfig.worldLyricsCadenza = WORLD_EFFECTS[2].equals(value);
        HudConfig.worldLyricsHuiguang = WORLD_EFFECTS[3].equals(value);
        HudConfig.worldLyricsSonnet = WORLD_EFFECTS[4].equals(value);
        saveNow();
    }

    // ---------- 灵动岛动画速度档位（弹出/收起/内容切换三条共用） ----------

    /** 三档预设对应的共用倍率；自定义 = 三条各是各的（或都改过但不成档）。 */
    private static final float[] ISLAND_SPEED_PRESETS = { 0.7f, 1.0f, 1.4f };
    private static final String[] ISLAND_SPEED_NAMES = { "慢", "标准", "快", "自定义" };

    static boolean islandSpeedCustom() {
        return islandSpeedPresetIndex() < 0;
    }

    private static int islandSpeedPresetIndex() {
        float expand = HudConfig.dynamicIslandExpandSpeed;
        float collapse = HudConfig.dynamicIslandCollapseSpeed;
        float content = HudConfig.dynamicIslandContentSpeed;
        for (int i = 0; i < ISLAND_SPEED_PRESETS.length; i++) {
            float preset = ISLAND_SPEED_PRESETS[i];
            if (Math.abs(expand - preset) < 0.02f
                    && Math.abs(collapse - preset) < 0.02f
                    && Math.abs(content - preset) < 0.02f) {
                return i;
            }
        }
        return -1;
    }

    static String islandSpeedName() {
        int preset = islandSpeedPresetIndex();
        return preset >= 0 ? ISLAND_SPEED_NAMES[preset] : ISLAND_SPEED_NAMES[3];
    }

    private static void cycleIslandSpeed() {
        int preset = islandSpeedPresetIndex();
        int next = preset >= 0 ? (preset + 1) % 3 : 0;
        setIslandSpeed(ISLAND_SPEED_NAMES[next]);
    }

    /** 选预设就把三条一起写；选「自定义」不动数值（用户接着自己调），只负责让三条滑条现出来。 */
    static void setIslandSpeed(String value) {
        for (int i = 0; i < ISLAND_SPEED_PRESETS.length; i++) {
            if (ISLAND_SPEED_NAMES[i].equals(value)) {
                HudConfig.dynamicIslandExpandSpeed = ISLAND_SPEED_PRESETS[i];
                HudConfig.dynamicIslandCollapseSpeed = ISLAND_SPEED_PRESETS[i];
                HudConfig.dynamicIslandContentSpeed = ISLAND_SPEED_PRESETS[i];
                saveNow();
                return;
            }
        }
        saveNow();
    }

    /**
     * 播放态来源的当前取值。
     *
     * <p>选了镜像时把取数状态一并写在值上，理由与 {@link #uiLayerLabel()} 一样：
     * 「开了却没效果」是最难自查的坏状态，而原因有三种完全不同的处理办法 ——
     * 系统里没有正在播放的媒体、播放器压根不注册系统媒体控制、缺编译器。</p>
     */
    public static String playbackFeedLabel() {
        if (!HudConfig.HUD_PLAYBACK_FEED_MIRROR.equals(HudConfig.playbackFeed)) return "内置播放器";
        if (!ExternalPlayback.supportsPlatform()) return "系统镜像（仅 Windows）";
        return "系统镜像 · " + ExternalPlayback.statusLabel();
    }

    /** 内置 ↔ 系统镜像。两档循环，没有第三种取值。 */
    private static void cyclePlaybackFeed() {
        setPlaybackFeedChoice(HudConfig.HUD_PLAYBACK_FEED_MIRROR.equals(HudConfig.playbackFeed)
                ? HudConfig.HUD_PLAYBACK_FEED_INTERNAL : HudConfig.HUD_PLAYBACK_FEED_MIRROR);
    }

    /**
     * 直写播放态来源，并立刻让镜像链路跟上。
     *
     * <p>认中文标签也认存储值：外部 UI（OneConfig / ModernUI 的下拉）递回来的是标签文案，
     * 而 {@code cyclePlaybackFeed()} 递回来的是常量。两种都要能用，否则外部那两层
     * 界面上选了没反应。</p>
     */
    private static void setPlaybackFeedChoice(String value) {
        if (value == null) return;
        boolean mirror = HudConfig.HUD_PLAYBACK_FEED_MIRROR.equalsIgnoreCase(value)
                || value.contains("镜像");
        HudConfig.playbackFeed = mirror
                ? HudConfig.HUD_PLAYBACK_FEED_MIRROR : HudConfig.HUD_PLAYBACK_FEED_INTERNAL;
        saveNow();
        ExternalPlayback.syncFromSettings();
        try {
            DownloadDynamicIsland.showExternalMedia(mirror
                    ? "已交给系统里正在播的外部播放器" : "已切回内置播放器", true);
        } catch (Throwable ignored) {
        }
    }

    /** 设置页那一行的动作：丢掉缓存的失败结论，重新探一遍系统媒体助手。 */
    private static void probeExternalMedia() {
        ExternalPlayback.retryProbe();
        try {
            DownloadDynamicIsland.showExternalMedia("正在重新探测系统媒体助手", true);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 当前由哪一层渲染 HUD 设置界面。选中的外部层不可用时把原因跟着写在值上：
     * 玩家看到「按了 H 界面没换」时，得能自己分清是「没装」还是「装了但这棵版本树没有对应构件」，
     * 这两种情况的处理办法完全不同。
     */
    public static String uiLayerLabel() {
        if (HudConfig.HUD_EDITOR_UI_MODERNUI.equals(HudConfig.hudEditorUi)) {
            String status = ModernUiHudBridge.statusLabel();
            return "可用".equals(status) ? "ModernUI" : "ModernUI（" + status + "·回退内置 Skija）";
        }
        return "内置 Skija";
    }

    /** 内置 Skija 与 ModernUI 循环；旧界面值按内置档处理。 */
    private static void cycleUiLayer() {
        HudConfig.hudEditorUi = HudConfig.HUD_EDITOR_UI_MODERNUI.equals(HudConfig.hudEditorUi)
                ? HudConfig.HUD_EDITOR_UI_BUILTIN : HudConfig.HUD_EDITOR_UI_MODERNUI;
        saveNow();
    }

    private static void setUiLayerChoice(String value) {
        if (value == null) return;
        HudConfig.hudEditorUi = "ModernUI".equalsIgnoreCase(value)
                ? HudConfig.HUD_EDITOR_UI_MODERNUI : HudConfig.HUD_EDITOR_UI_BUILTIN;
        saveNow();
    }

    private static String[] themeChoices() {
        NCMTheme.ThemePreset[] presets = NCMTheme.ThemePreset.values();
        // 手机档跳过真玻璃主题（液态玻璃/琉璃）：下拉里根本不出现，选不到。
        java.util.ArrayList<String> names = new java.util.ArrayList<String>(presets.length);
        for (int i = 0; i < presets.length; i++) {
            if (NCMTheme.isSelectable(presets[i])) names.add(presets[i].getDisplayName());
        }
        return names.toArray(new String[0]);
    }

    private static void setThemeChoice(String value) {
        for (NCMTheme.ThemePreset preset : NCMTheme.ThemePreset.values()) {
            if (preset.getDisplayName().equals(value)) {
                if (!NCMTheme.isSelectable(preset)) return;
                NCMTheme.setCurrent(preset);
                applyTheme(preset);
                return;
            }
        }
    }

    private static void applyTheme(NCMTheme.ThemePreset preset) {
        DownloadDynamicIsland.showTheme(preset == null ? NCMTheme.getCurrentName() : preset.getDisplayName());
    }

    private static boolean infoEnabled() {
        try {
            return MuoniumPlayerExtension.getInstance().musicInfo.isEnabled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void setInfoEnabled(boolean enabled) {
        try {
            MuoniumPlayerExtension.getInstance().musicInfo.setEnabled(enabled);
            HudConfig.musicInfoEnabled = enabled;
            saveNow();
        } catch (Throwable ignored) {
        }
    }

    private static boolean lyricsEnabled() {
        try {
            return MuoniumPlayerExtension.getInstance().musicLyrics.isEnabled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void setLyricsEnabled(boolean enabled) {
        try {
            MuoniumPlayerExtension.getInstance().musicLyrics.setEnabled(enabled);
            HudConfig.musicLyricsEnabled = enabled;
            saveNow();
        } catch (Throwable ignored) {
        }
    }

    // ==================== 数值格式化 ====================

    /**
     * 滑块右侧显示的数值文本。
     *
     * <p>放在模型里而不是各界面里：两个界面显示同一个值时必须写法一致，否则同一项在新旧界面
     * 会读出不同的单位。</p>
     */
    public static String formatValue(HudSetting setting, float value) {
        switch (setting) {
            case CURRENT_LINE_SCALE:
            case NORMAL_SCALE:
            case DYNAMIC_ISLAND_SCALE:
            case DYNAMIC_ISLAND_TEXT_SCALE:
            case CURRENT_WORD_SCALE:
            case CURRENT_GLOW:
            case FULLSCREEN_GLOW:
            case OSD_PULSE:
            case OSD_SMOOTHNESS:
            case OSD_DUET_SPREAD:
            case NORMAL_OPACITY:
            case NORMAL_GLOW:
            case SCROLL_SMOOTHNESS:
            case SECONDARY_OPACITY:
            case BLOSSOM_BLUR:
            case BLOSSOM_OPACITY:
            case BLOSSOM_BORDER:
                return Math.round(value * 100.0f) + "%";
            case DYNAMIC_ISLAND_MAX_WIDTH:
            case ISLAND_MUSIC_CAPSULE_MAX_WIDTH:
            case DYNAMIC_ISLAND_PROGRESS_HEIGHT:
            case DYNAMIC_ISLAND_Y:
                return String.format("%.1f px", value);
            case DYNAMIC_ISLAND_COMPLETION_HOLD:
            case DYNAMIC_ISLAND_QUEUE_INTERVAL:
            case DYNAMIC_ISLAND_AMBIENT_STATUS:
            case DYNAMIC_ISLAND_AMBIENT_NOW_PLAYING:
                return String.format("%.1f s", value);
            case DYNAMIC_ISLAND_ENTRANCE_DURATION:
                return Math.round(value) + " ms";
            case PLAYER_FADE_SPEED:
            case DYNAMIC_ISLAND_EXPAND_SPEED:
            case DYNAMIC_ISLAND_COLLAPSE_SPEED:
            case DYNAMIC_ISLAND_CONTENT_SPEED:
            case DYNAMIC_ISLAND_SPINNER_SPEED:
            case DYNAMIC_ISLAND_OVERSHOOT:
            case LYRIC_SEARCH_UI_SCALE:
                case LYRIC_GLOW_SPREAD:
                return String.format("%.2f×", value);
            case OSD_TRANSITION:
            case NORMAL_SPACING:
            case EDGE_FADE:
                return Math.round(value) + " px";
            case BLOSSOM_LINES:
                return Math.round(value) + " 行";
            case SPECTRUM_BAR_COUNT_CUSTOM:
                return Math.round(value) + " 根";
            default:
                return String.format("%.2f", value);
        }
    }

    /** 声明里出现过的全部 {@link HudSetting}。探针用它断言没有滑块被漏掉。 */
    public static List<HudSetting> declaredSettings() {
        List<HudSetting> found = new ArrayList<HudSetting>();
        for (Category category : categories()) {
            for (Group group : category.groups) {
                for (Entry entry : group.entries) {
                    if (entry.setting != null) found.add(entry.setting);
                }
            }
        }
        return found;
    }
}
