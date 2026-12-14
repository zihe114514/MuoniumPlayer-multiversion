package com.muoniumplayer.core.screens.hud;

import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.core.ncm.music.FocusVolumeDucker;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.cine.CineSettings;
import com.muoniumplayer.core.ncm.music.MusicSpin;
import com.muoniumplayer.core.ncm.music.TransparentMode;
import com.muoniumplayer.core.ncm.music.VoicechatBroadcast;
import com.muoniumplayer.core.ncm.music.MusicAudioCache;
import com.muoniumplayer.core.ncm.music.MediaCache;
import com.muoniumplayer.core.settings.MediaStorage;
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
 * <p>为什么要单独一层：全局设置弹层、设置搜索与预设域读的必须是同一批设置项。
 * 如果各处各自把条目硬编码一遍，加一个开关就得改几处，漏改的那一边会静默地少一项。
 * 把「有哪些项、每项怎么读怎么写、数值怎么格式化」集中到这里，界面只负责画和命中测试。</p>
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
        private MediaCache.Kind cacheKind;

        public double storageFraction() {
            return cacheKind == null ? -1 : CacheSettings.fraction(cacheKind);
        }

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
        Entry osdStyleChoice = choice("桌面歌词样式", "经典是描边文字，Blossom 是毛玻璃卡片。",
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
                new String[] {"描边文字，经典样式。",
                        "毛玻璃卡片，字会逐个点亮。"});
        Entry worldEffectChoice = choice("动效风格", "给歌词加动画。心象、绘光、商籁要先开「现代化渲染」。",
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
                new String[] {"不加动画。",
                        "唱到的词弹一下。",
                        "整行分成几块，带呼吸感地进出。",
                        "换句时文字飞起来重新排好，带光迹。",
                        "词块飞入，外加描边大字和镜头转场。"});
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
        Entry islandStyleChoice = choice("灵动岛样式", "胶囊长什么样，多种风格可选。",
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
                "歌卡用什么样的底。",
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
        Entry spectrumColorChoice = choice("频谱配色", "用主题色，还是跟着专辑封面变色。",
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
                                        "按窗口实际大小显示播放器，不受游戏「界面大小」设置影响。",
                                        NCMPlayerConfig::isWindowAdaptiveScaleEnabled,
                                        NCMPlayerConfig::toggleWindowAdaptiveScale)),
                        new Group("过渡与动画", HudSettingsIcons.SPEED,
                                slider(HudSetting.PLAYER_FADE_SPEED,
                                        "播放器打开、关闭时淡入淡出的快慢。数值越大越快，1.0× 是默认。"),
                                slider(HudSetting.PLAYER_UI_SWITCH_SPEED,
                                        "切换左侧栏目时页面切换动画的快慢。数值越大越快，1.25× 是默认。")),
                        new Group("外部播放器", HudSettingsIcons.NOTE,
                                choice("播放态来源", "由谁来放歌。选「系统播放器镜像」后，这里只跟着显示系统里正在播的歌，自己不出声。",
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
                                                new String[] {"用本模组自己放歌（默认）。",
                                                        "跟着 Windows 里别的播放器显示歌名、进度和歌词。需要 Windows 10/11，且那个播放器支持系统媒体控制。"}),
                                action(new Supplier<String>() {
                                            public String get() {
                                                return "系统媒体状态";
                                            }
                                        },
                                        "镜像没跟上时，点这里看是哪一步出了问题。",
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
                                        "把当前的外观和音效设置存成一份备份，不用命名。可以在「模板与缓存」里套用或删除。",
                                        HudSettingsModel::backupCurrentSettings),
                                action("从备份恢复",
                                        "打开备份列表，选一份套用。套用前可以先预览。",
                                        PresetSettingsActions::manage),
                                action("恢复默认设置",
                                        "把外观和音效设置恢复成初始值。位置和画质不会动，套用后可以撤销。",
                                        PresetSettingsActions::restoreDefaults))
                ),
                new Category("播放设置", "两首歌自动衔接不断片", 0xFF5FD3E8, HudSettingsIcons.SPEED,
                        new Group("无缝切换", HudSettingsIcons.SPEED,
                                toggle("无缝切换", "开着：一首还没放完，下一首就接上来，中间不断。关掉：切歌时会停一下，有静音。",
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
                                        }, new Runnable() {
                                            public void run() {
                                                boolean enabled = !AutomixSettings.isTransitionAnimationEnabled();
                                                AutomixSettings.setTransitionAnimationEnabled(enabled);
                                                if (enabled) AutomixTransitionAnimation.preview();
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                // 「过渡动画」关着时动画样式置灰保留：调一个不显示的动画的样式没有意义。
                                choice("动画样式", "交接动画长什么样。EQ 曲线要开着灵动岛才显示。",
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
                                toggle("切点标记", "在进度条上标出两首歌从哪里开始交接、哪一段是叠在一起的。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() { return AutomixSettings.isCueMarkerEnabled(); }
                                        }, new Runnable() {
                                            public void run() { AutomixSettings.setCueMarkerEnabled(!AutomixSettings.isCueMarkerEnabled()); }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                choice("原版重叠时长", "两首歌叠在一起的时间。只在「原版」方案下有效，Folia 会自己判断。",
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
                                toggle("跳过前奏", "新歌跳过前奏、直接从主体接进来。关掉则从第 0 秒开始淡入。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isSkipIntroEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setSkipIntroEnabled(!AutomixSettings.isSkipIntroEnabled());
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("小节对齐", "把交接点挪到最近的节拍线上，让两首歌的鼓点对得齐。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isBeatAlignEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setBeatAlignEnabled(!AutomixSettings.isBeatAlignEnabled());
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("低频交换", "交接时压掉其中一首的鼓和贝斯，两首叠在一起不会闷成一团。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isBassSwapEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setBassSwapEnabled(!AutomixSettings.isBassSwapEnabled());
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("去人声淡入", "新歌淡入时先只用伴奏进来，避免两首歌的人声同时唱。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isVocalDuckEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setVocalDuckEnabled(!AutomixSettings.isVocalDuckEnabled());
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("节奏锁定", "两首歌速度接近时，微调旧歌的速度去对上新歌的节拍。只改速度，不改音高；差太多就不调。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return AutomixSettings.isTempoLockEnabled();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                AutomixSettings.setTempoLockEnabled(!AutomixSettings.isTempoLockEnabled());
                                            }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled()),
                                toggle("音高跳跃", "两首歌速度对不上时，把其中一首升降一个半音，让调性更合。只在「原版」方案下有效。",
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
                                toggle("模型推理状态", "Folia 分析歌曲时，在灵动岛上显示进度和结果。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() { return AutomixSettings.isModelInferenceStatusEnabled(); }
                                        }, new Runnable() {
                                            public void run() { AutomixSettings.setModelInferenceStatusEnabled(!AutomixSettings.isModelInferenceStatusEnabled()); }
                                        }).lockedWhen(() -> !AutomixSettings.isEnabled() || !AutomixSettings.isFoliaEngine()),
                                action(() -> FoliaModelManager.statusLabel(FoliaModelManager.Kind.BEAT_THIS),
                                        "节拍识别模型，Folia 用它找拍子。点一下安装。",
                                        () -> installModel(FoliaModelManager.Kind.BEAT_THIS)),
                                action(() -> FoliaModelManager.statusLabel(FoliaModelManager.Kind.HTDEMUCS),
                                        "把歌拆成人声、鼓、贝斯等音轨，Folia 用它判断哪里在唱。不装也能用 Folia。点一下安装。",
                                        () -> installModel(FoliaModelManager.Kind.HTDEMUCS)),
                                action(() -> FoliaModelManager.statusLabel(FoliaModelManager.runtimeKind()),
                                        "运行上面两个模型需要的组件，要先装它。点一下安装。",
                                        () -> installModel(FoliaModelManager.runtimeKind())),
                                button("从本机查找模型", "电脑上已经有模型文件的话，从这里导入，不用重新下载。", HudSettingsModel::scanModels),
                                button(FoliaModelManager::directoryLabel, "模型存在哪。点一下换一个位置，不影响歌曲缓存。", () -> {
                                    String detail = FoliaModelManager.chooseDirectory();
                                    DownloadDynamicIsland.showCacheSweep(detail, true);
                                }),
                                button("恢复默认模型位置", "把模型位置改回默认的 config/muonium/models。", () -> FoliaModelManager.resetDirectory()),
                                button("删除所有模型", "删掉上面装的所有模型，腾出空间。歌曲缓存不会删。", HudSettingsModel::deleteModels)),
                        new Group("切出游戏时", HudSettingsIcons.TUNE,
                                toggle("失焦压低音乐", "切到别的窗口时把音乐变小，回到游戏再恢复。不会改你设的音量。",
                                        FocusVolumeDucker::isEnabled,
                                        () -> FocusVolumeDucker.setEnabled(!FocusVolumeDucker.isEnabled())),
                                choice("压低到", "切出去时音乐降到多小。选「静音」就完全听不到。",
                                        FocusVolumeDucker::getLevelLabel,
                                        FocusVolumeDucker::cycleLevel,
                                        FocusVolumeDucker.levelLabels(),
                                        FocusVolumeDucker::setLevelByLabel)
                                        .lockedWhen(() -> !FocusVolumeDucker.isEnabled())),
                        new Group("语音广播", HudSettingsIcons.TUNE,
                                toggle("语音广播", "让你附近的玩家也听到你在放的歌。需要你和服务器都装了 Simple Voice Chat。",
                                        VoicechatBroadcast::isEnabled,
                                        () -> VoicechatBroadcast.setEnabled(!VoicechatBroadcast.isEnabled()))),
                        new Group("音频输出", HudSettingsIcons.TUNE,
                                action("重载音频输出",
                                        "插拔耳机或切换系统默认音频设备后没有声音时，用当前默认设备重新打开输出并保持播放进度。",
                                        CloudMusic::reloadAudioOutputAsync))
                ),
                new Category("歌词设置", "屏幕下方的桌面歌词：样式、颜色、发光与逐字效果", 0xFF8C7CFF, HudSettingsIcons.MIC,
                        new Group("样式与大小", HudSettingsIcons.RULER,
                                toggle("桌面歌词", "在屏幕下方显示歌词。关掉后不显示，也不耗性能。",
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
                                        "歌词颜色自动跟着专辑封面走。只在经典样式下有效；开着时下面两个颜色设置不起作用。",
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
                                slider(HudSetting.NORMAL_OPACITY, "其它行有多显眼，越低越不抢戏。"),
                                slider(HudSetting.NORMAL_SCALE, "其它行的字号。"),
                                slider(HudSetting.NORMAL_GLOW, "其它行的发光强度。")
                                        // 「普通歌词特效」关着时这条链路恒为 0（MusicLyricsWidget：开关 ? 强度 : 0），数值随之置灰。
                                        .lockedWhen(() -> !HudConfig.normalLyricEffectsEnabled)),
                        new Group("发光", HudSettingsIcons.SPARKLE,
                                slider(HudSetting.CURRENT_GLOW, "正在唱的字的发光强度。")
                                        // 「当前歌词特效」关着时这条链路恒为 0（MusicLyricsWidget：开关 ? 强度 : 0），数值随之置灰。
                                        .lockedWhen(() -> !HudConfig.currentLyricEffectsEnabled),
                                slider(HudSetting.FULLSCREEN_GLOW, "全屏歌词的发光强度。"),
                                // 「发光扩散」同时被当前行、普通行与全屏页几条链路读取，不只跟某一个开关，所以不置灰。
                                slider(HudSetting.LYRIC_GLOW_SPREAD, "光散开的范围。")),
                        new Group("逐字效果", HudSettingsIcons.CAPTION,
                                slider(HudSetting.OSD_TRANSITION, "唱过的字和没唱的字之间，过渡有多柔和。"),
                                // 「逐字强调」关着时放大倍数置灰保留（开关 + 数值成对出现）。
                                slider(HudSetting.OSD_PULSE, "正在唱的字放大多少。要先把上面的「OSD 逐字强调」打开。")
                                        .lockedWhen(() -> !HudConfig.osdKaraokeEmphasisEnabled),
                                slider(HudSetting.OSD_SMOOTHNESS, "逐字动画有多柔和。"),
                                slider(HudSetting.OSD_DUET_SPREAD, "对唱时两行歌词左右分开多远。0 是不分开。")),
                        new Group("排版与滚动", HudSettingsIcons.RULER,
                                slider(HudSetting.NORMAL_SPACING, "上下两行歌词隔多远。"),
                                slider(HudSetting.SCROLL_SMOOTHNESS, "歌词往上滚动有多柔和。"),
                                slider(HudSetting.SECONDARY_OPACITY, "翻译和罗马音有多显眼。"),
                                toggle("边缘淡出", "靠近上下边缘的歌词会渐渐变淡。",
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
                                slider(HudSetting.EDGE_FADE, "离边缘多近开始变淡。")),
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
                                toggle("3D 歌词", "把歌词放进游戏世界里，飘在你面前。下面的设置都要先开它。",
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
                                // 出现位置：只决定「每句生成时落在画面的哪儿」，中心档就是原来的行为。
                                choice("出现位置", "歌词出现在屏幕的哪个位置。默认在视线正前方；选四个角就贴着那一角出现。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return worldAnchorName();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                cycleWorldAnchor();
                                            }
                                        }, WORLD_ANCHORS,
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
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsRandomDistance;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsRandomDistance = !HudConfig.worldLyricsRandomDistance;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                slider(HudSetting.WORLD_LYRICS_DISTANCE_MIN, "随机取距离时，离你最近多少格。")
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsRandomDistance),
                                slider(HudSetting.WORLD_LYRICS_DISTANCE_MAX, "随机取距离时，离你最远多少格。")
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsRandomDistance),
                                // 单次最大步长：区间拉大时防止相邻两句忽远忽近（读起来像在跳）。
                                // 0 = 不限＝每句独立随机；数值越大越自由。手感因人而异，交给玩家调。
                                slider(HudSetting.WORLD_LYRICS_DISTANCE_STEP, "相邻两句最多变化上一句距离的这个比例。0 是不限制，每句独立随机；调小就变得平缓。")
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsRandomDistance),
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
                                slider(HudSetting.WORLD_LYRICS_SPREAD, "多行歌词铺成扇形的角度。")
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
                                choice("显示翻译", "在歌词下方显示翻译或罗马音。",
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
                                        new String[] {"不显示。",
                                                "整行一起出现。",
                                                "跟着演唱进度一个字一个字点亮。"})
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                choice("封面代表色", "歌词的颜色从哪来。",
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
                                        new String[] {"用下面的「文字颜色」。",
                                                "自动从专辑封面里取四种颜色，换歌自动跟着变。",
                                                "用下面的色板 1 到 4，自己选颜色。"})
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled),
                                toggle("封面渐变", "每个字从左到右在封面代表色之间渐变。要先打开上面的「封面代表色」。",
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
                                toggle("翻译副行特效", "「逐字点亮」时，翻译行也带发光和飞入动画。比较吃性能，卡的话可以关。",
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
                                toggle("更激进的适配", "光影下歌词不显示、发暗或花屏时保持开启；歌词被其它界面挡住时可关掉。",
                                        new BooleanSupplier() {
                                            public boolean getAsBoolean() {
                                                return HudConfig.worldLyricsHudDraw;
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                HudConfig.worldLyricsHudDraw = !HudConfig.worldLyricsHudDraw;
                                                saveNow();
                                            }
                                        }).lockedWhen(() -> !HudConfig.worldLyricsEnabled)
                                        .withToggleDefault(true),
                                toggle("现代化渲染", "字体更清晰、更好看。「心象」「绘光」「商籁」这三种动效要先开它。",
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
                                toggle("分割歌词行", "一句歌词里挤着两句时，拆成两行显示。",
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
                                choice("关键字染色", "在「绘光」动效里，把歌词里某些特定的字染成别的颜色。关掉则整句一个颜色。",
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
                                        new String[] {"整句一个颜色。",
                                                "花火、星、月、夜、梦 这几个字染成樱红。",
                                                "光、闪、雷、风、翼 这几个字染成苍蓝。",
                                                "草、风、森、叶、夏 这几个字染成翠绿。",
                                                "日、炎、夏、阳、梦 这几个字染成琥珀。"}),
                                choice("渲染画质", "越高字越清晰，也越吃性能。拿不准就用「自动」。",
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
                                        new String[] {"按屏幕分辨率自动选，拿不准就用这个。",
                                                "最省，近看字边略粗糙。",
                                                "默认档。",
                                                "2K 屏推荐，更吃性能一些。",
                                                "4K 屏推荐，最吃性能。"})
                                        // 画质只作用于「现代化渲染」的字形烘焙；关掉现代化渲染后这一项置灰。
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsModernStyle)),
                        new Group("发光", HudSettingsIcons.SPARKLE,
                                toggle("发光", "歌词周围带一圈光。",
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
                                choice("发光形态", "发光的样子。经典是每个字带一圈亮边，字很清楚；辉光是整行一大团柔光，更亮更梦幻。",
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
                                        new String[] {"每个字带一圈亮边，字很清楚。",
                                                "整行一大团柔光，更亮。"})
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
                                choice("发光质量", "发光的精细程度。越高越好看，也越吃性能。High 是默认档，够用了。",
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
                                        new String[] {"光的颜色跟着字变：白字白光，蓝字蓝光。",
                                                "用下面的「发光颜色」自己选。"})
                                        .lockedWhen(() -> !HudConfig.worldLyricsEnabled || !HudConfig.worldLyricsGlowEnabled),
                                color("发光颜色", "发光的颜色。",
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
                                slider(HudSetting.ISLAND_MUSIC_CAPSULE_MAX_WIDTH, "短歌词伸展时胶囊跟着变宽，最大长度到这里为止，超出就滚动显示。",
                                        () -> HudConfig.dynamicIslandEnabled && HudConfig.dynamicIslandStyle == 8),
                                slider(HudSetting.DYNAMIC_ISLAND_PROGRESS_HEIGHT, "下载进度条的粗细。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                // 音乐卡五款样式都有（展开交互不分样式），所以只在总开关关着时置灰。
                                slider(HudSetting.ISLAND_MINI_CARD_SCALE, "五款灵动岛展开音乐卡的整体大小。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                toggle("音乐卡 · 显示歌词", "灵动岛上显示正在唱的歌词。关掉则显示歌名和歌手。",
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
                                toggle("辅助通知", "显示一些不太重要的通知。下载进度这类重要通知不受影响。",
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
                                choice("动画速度", "灵动岛弹出、收起、切换内容时的动画快慢。想分开调就选「自定义」。",
                                        new Supplier<String>() {
                                            public String get() {
                                                return islandSpeedName();
                                            }
                                        }, new Runnable() {
                                            public void run() {
                                                cycleIslandSpeed();
                                            }
                                        }, new String[] {"慢", "标准", "快", "自定义"}, HudSettingsModel::setIslandSpeed,
                                        new String[] {"动画慢一些，更柔和。",
                                                "默认速度。",
                                                "动画快一些，更利落。",
                                                "下面的三个滑块分别调弹出、收起和切换内容。"}),
                                slider(HudSetting.DYNAMIC_ISLAND_EXPAND_SPEED, "弹出得多快。数值越大越快。",
                                        HudSettingsModel::islandSpeedCustom),
                                slider(HudSetting.DYNAMIC_ISLAND_COLLAPSE_SPEED, "收起得多快。数值越大越快。",
                                        HudSettingsModel::islandSpeedCustom),
                                slider(HudSetting.DYNAMIC_ISLAND_CONTENT_SPEED, "灵动岛里内容切换的快慢。",
                                        HudSettingsModel::islandSpeedCustom),
                                slider(HudSetting.DYNAMIC_ISLAND_ENTRANCE_DURATION, "入场动画的时长。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                slider(HudSetting.DYNAMIC_ISLAND_OVERSHOOT, "入场结束时的回弹幅度，0 为不回弹。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled),
                                slider(HudSetting.DYNAMIC_ISLAND_SPINNER_SPEED, "加载图标转多快。")
                                        .lockedWhen(() -> !HudConfig.dynamicIslandEnabled))
                ),
                new Category("歌曲信息卡", "左上角那张歌卡的显示、摆放，以及封面与标签", 0xFFFFA971, HudSettingsIcons.ALBUM,
                        // 只有「信息卡背景」跟着总开关置灰（底色是卡片的一部分，卡片不显示时改它没有效果）。
                        new Group("显示与摆放", HudSettingsIcons.VISIBILITY,
                                toggle("歌曲信息栏", "在屏幕左上角显示一张歌卡，带封面和歌名。",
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
                                        "把歌卡放回左上角、歌词放回底部中间，大小都恢复成 100%。",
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
                                }, "歌卡和全屏页用会动的封面（MP4、GIF）。关掉则用静态图片。",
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
                                        "音源、音质、歌词类型那排小标签用中文还是英文。"
                                        + "中文更直观，英文在小标签里更清楚。",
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
                                toggle("音乐频谱", "在屏幕上显示跟着音乐跳动的柱子。关掉不影响播放。",
                                        () -> HudConfig.spectrumEnabled,
                                        () -> { HudConfig.spectrumEnabled = !HudConfig.spectrumEnabled; saveNow(); }),
                                toggle("游戏内显示", "游戏画面底部显示频谱。",
                                        () -> HudConfig.spectrumInHud,
                                        () -> { HudConfig.spectrumInHud = !HudConfig.spectrumInHud; saveNow(); })
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled),
                                toggle("播放器内显示", "在播放器底部和全屏歌词页显示频谱。颜色跟随主题或封面。",
                                        () -> HudConfig.spectrumInPlayer,
                                        () -> { HudConfig.spectrumInPlayer = !HudConfig.spectrumInPlayer; saveNow(); })
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled)),
                        new Group("游戏内样式", HudSettingsIcons.NOTE,
                                choice("频谱风格", "频谱铺满底部，还是分成左右两块、把中间留给快捷栏。",
                                        () -> HudConfig.spectrumHudStyle == 1 ? "两侧留空" : "底部全宽",
                                        () -> { HudConfig.spectrumHudStyle = HudConfig.spectrumHudStyle == 1 ? 0 : 1; saveNow(); },
                                        new String[]{"底部全宽", "两侧留空"},
                                        value -> { HudConfig.spectrumHudStyle = "两侧留空".equals(value) ? 1 : 0; saveNow(); })
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInHud),
                                // 柱数只被「底部全宽」样式读取（MusicSpectrumRenderer 只在 fullWidth 分支里取 barLimit）；
                                // 「两侧留空」是固定两翼，这一项对它没有作用，所以该样式下置灰。
                                choice("全宽频谱柱数", "柱子有多少根，越多越细密。选「自定义」可以用下面的滑块随便调。",
                                        () -> spectrumBarCountPresetLabel(),
                                        () -> { HudConfig.spectrumBarCountPreset = (HudConfig.spectrumBarCountPreset + 1) % SPECTRUM_BAR_COUNT_CHOICES.length; saveNow(); },
                                        SPECTRUM_BAR_COUNT_CHOICES, HudSettingsModel::setSpectrumBarCountPreset)
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInHud
                                                || HudConfig.spectrumHudStyle == 1),
                                // 自定义柱数是「全宽频谱柱数 = 自定义」这一档的延伸：没选到那一档时收起。
                                slider(HudSetting.SPECTRUM_BAR_COUNT_CUSTOM, "自己定柱子有几根。",
                                        () -> HudConfig.spectrumEnabled && HudConfig.spectrumInHud
                                                && HudConfig.spectrumBarCountPreset == 5)),
                        new Group("播放器样式", HudSettingsIcons.NOTE,
                                choice("全屏播放器频谱", "铺满播放器底部，还是分成左右两块。",
                                        () -> HudConfig.spectrumFullscreenStyle == 1 ? "两侧铺开" : "底部全宽",
                                        () -> { HudConfig.spectrumFullscreenStyle = HudConfig.spectrumFullscreenStyle == 1 ? 0 : 1; saveNow(); },
                                        new String[]{"底部全宽", "两侧铺开"},
                                        value -> { HudConfig.spectrumFullscreenStyle = "两侧铺开".equals(value) ? 1 : 0; saveNow(); })
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled || !HudConfig.spectrumInPlayer)),
                        // 下面三项游戏内与播放器内两条路径共用（MusicSpectrumRenderer 的 opacity / heightScale / 配色），
                        // 所以只跟频谱总开关走，不跟某一侧。
                        new Group("配色与外观", HudSettingsIcons.PALETTE,
                                spectrumColorChoice,
                                slider(HudSetting.SPECTRUM_OPACITY, "频谱有多透明。一直开着的话，调低一点不那么挡视线。")
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled),
                                slider(HudSetting.SPECTRUM_HEIGHT, "频谱有多高。")
                                        .lockedWhen(() -> !HudConfig.spectrumEnabled))
                ),
                new Category("外观设置", "播放器主题、真玻璃材质与布局", 0xFFE59AC8, HudSettingsIcons.PALETTE,
                        new Group("主题与颜色", HudSettingsIcons.PALETTE,
                                themeChoice,
                                themeGrid()),
                        new Group("布局", HudSettingsIcons.RULER,
                                slider(HudSetting.LYRIC_SEARCH_UI_SCALE,
                                        "手动选词那个弹窗的整体大小，文字和间距一起放大。默认偏小，觉得字太小就调大。"
                                        + "超过 1.5× 以后弹窗会变得偏扁。改完立刻生效。")),
                        // 这一节以「主题是真玻璃类（液态玻璃 / 琉璃）」为前提：别的主题下整节置灰，见 lockGlassGroup。
                        new Group("真玻璃材质", HudSettingsIcons.SPARKLE,
                                toggle("播放器面板用真玻璃", "让播放器面板像真正的玻璃，能透出后面的游戏画面。"
                                        + "要先把「播放器主题」换成「液态玻璃」或「琉璃」才有效。手机上不能用。",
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
                                toggle("灵动岛用真玻璃", "让顶部的灵动岛也用真玻璃。"
                                        + "「回弹胶囊」样式不支持。",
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
                                toggle("桌面歌词用真玻璃", "让屏幕下方的歌词卡片也用真玻璃。",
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
                                toggle("设置界面用真玻璃", "让 HUD 编辑界面也用真玻璃。",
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
                                toggle("真玻璃（实验·Mesa 渲染器）", "实验功能，只在部分手机上出现。"
                                        + "开了真玻璃可能会卡，卡了就关掉。"
                                        + "用 MobileGlues 或 MobileGL 时这一项无效。",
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
                                toggle("实时背景采集", "让玻璃后面的画面每一帧都跟着游戏动，更流畅。"
                                        + "默认是每秒更新 30 次。"
                                        + "这个功能比较吃性能，电脑配置好再开，"
                                        + "配置一般开着会掉帧。"
                                        + "关掉不影响真玻璃的其它效果。",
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
                                choice("背景采集分辨率", "玻璃后面的画面用多清晰的图像。"
                                        + "调小更省性能，但画面会略糊。电脑卡的话，调小这里比调低「玻璃模糊」更有效。",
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
                                slider(HudSetting.GLASS_BLUR, "玻璃后面的画面有多模糊。0 是完全清晰（玻璃效果还在）。"),
                                slider(HudSetting.GLASS_TINT, "玻璃自己的颜色有多浓。0 是完全透明，"
                                        + "1 是几乎看不见后面，字最清楚。"),
                                slider(HudSetting.GLASS_EDGE_GLOW, "玻璃边缘的亮光有多强。0 是没有亮光（玻璃效果还在）。"),
                                // 四个模糊倍率各自只对「开着的那一面」生效：那一面关掉时置灰保留。
                                slider(HudSetting.GLASS_BLUR_PLAYER, "单独调播放器面板这一面的模糊程度，是在上面「玻璃模糊」的基础上再乘的倍数。"
                                        + "1 是和全局一样。只在「播放器面板用真玻璃」打开时有效。")
                                        .lockedWhen(() -> !HudConfig.glassSurfacePlayer),
                                slider(HudSetting.GLASS_BLUR_ISLAND, "单独调灵动岛的模糊倍数。灵动岛很小，"
                                        + "太糊会看不清轮廓，所以默认比面板轻一些。只在「灵动岛用真玻璃」打开时有效。")
                                        .lockedWhen(() -> !HudConfig.glassSurfaceIsland),
                                slider(HudSetting.GLASS_BLUR_LYRIC, "单独调歌词卡片的模糊倍数。歌词卡片后面通常是"
                                        + "亮的天空和树叶，糊一点字才看得清。只在「桌面歌词用真玻璃」打开时有效。")
                                        .lockedWhen(() -> !HudConfig.glassSurfaceDesktopLyric),
                                slider(HudSetting.GLASS_BLUR_EDITORS, "单独调 HUD 编辑界面的模糊倍数。"
                                        + "编辑时要看清控件，调低一点会更清楚。只在「设置界面用真玻璃」打开时有效。")
                                        .lockedWhen(() -> !HudConfig.glassSurfaceEditors))),
                new Category("娱乐", "整活特效：跟着节拍压扁、转圈、甩头与自动运镜", 0xFFB58CFF, HudSettingsIcons.SPEED,
                        new Group("通透模式", HudSettingsIcons.SPEED,
                                toggle("通透模式", "整活特效：跟着音乐节拍，把附近的生物和玩家像果冻一样压扁再弹回来。只有你自己看得到。",
                                        TransparentMode::isEnabled,
                                        () -> TransparentMode.setEnabled(!TransparentMode.isEnabled())),
                                // 通透模式关着时，它的三个参数置灰保留。
                                toggle("镜头跟随压扁", "开了以后自己的视角也跟着上下晃，第一人称会颠。关掉则视角不动。",
                                        TransparentMode::cameraFollows,
                                        () -> TransparentMode.setCameraFollows(!TransparentMode.cameraFollows()))
                                        .lockedWhen(() -> !TransparentMode.isEnabled()),
                                slider(HudSetting.TRANSPARENT_COMPRESSION,
                                        "鼓点最响的时候压多扁。50% 就是压到一半高。")
                                        .lockedWhen(() -> !TransparentMode.isEnabled()),
                                slider(HudSetting.TRANSPARENT_WIDTH,
                                        "压扁的同时往两边胖多少。50% 就是胖一半。")
                                        .lockedWhen(() -> !TransparentMode.isEnabled())),
                        // 陀螺模式与通透模式是两个互不相干的特效（各自一份配置文件，实现里互不读取），
                        // 只是共用同一套弹簧积分器参数。它的总开关不带任何前置条件。
                        new Group("陀螺模式", HudSettingsIcons.SPEED,
                                toggle("陀螺模式", "整活特效：跟着音乐节拍，让人物每一拍转一下，默认四拍一圈。什么歌都能自动卡上拍。",
                                        MusicSpin::isEnabled,
                                        () -> MusicSpin.setEnabled(!MusicSpin.isEnabled())),
                                // 陀螺模式关着时，它的参数与头部加戏置灰保留。
                                choice("转给谁看", "「只本机画面」只有你自己看得到。另外两档别人也看得到，但在服务器上像作弊软件，可能被封号，风险自负。",
                                        MusicSpin::modeLabel,
                                        MusicSpin::cycleMode,
                                        MusicSpin.modeLabels(),
                                        MusicSpin::setModeByLabel)
                                        .lockedWhen(() -> !MusicSpin.isEnabled()),
                                choice("转谁", "你自己屏幕上，谁跟着音乐转。选了会让别人也看到的档位时，转的永远是你自己。",
                                        MusicSpin::rangeLabel,
                                        MusicSpin::cycleRange,
                                        MusicSpin.rangeLabels(),
                                        MusicSpin::setRangeByLabel)
                                        .lockedWhen(() -> !MusicSpin.isEnabled()),
                                slider(HudSetting.SPIN_STEP,
                                        "每一拍转多少度。90° 是四拍一圈，180° 是两拍一圈。歌越快转得越快。")
                                        .lockedWhen(() -> !MusicSpin.isEnabled()),
                                slider(HudSetting.SPIN_BASE_SPEED,
                                        "两拍之间也慢慢转，而不是停住等下一拍。0 是只在拍点上转。数值越大转得越快。")
                                        .lockedWhen(() -> !MusicSpin.isEnabled()),
                                toggle("头乱晃", "让头部也跟着动，有左右乱晃、低头旋转、360°转头三种。暂停时头会慢慢转回来。",
                                        MusicSpin::isHeadShakeEnabled,
                                        () -> MusicSpin.setHeadShakeEnabled(!MusicSpin.isHeadShakeEnabled()))
                                        .lockedWhen(() -> !MusicSpin.isEnabled()),
                                choice("头部动作", "乱晃是左右摇加点头；低头旋转是头低着看地面；360°转头是头匀速转圈，四拍一圈。",
                                        MusicSpin::headStyleLabel,
                                        MusicSpin::cycleHeadStyle,
                                        MusicSpin.headStyleLabels(),
                                        MusicSpin::setHeadStyleByLabel)
                                        .lockedWhen(() -> !MusicSpin.isEnabled() || !MusicSpin.isHeadShakeEnabled()),
                                choice("头部给谁看", "「只本机画面」只有你自己看得到。选另一个，别人会看到你整个人跟着甩，可能被封号，风险自负。",
                                        MusicSpin::headPacketLabel,
                                        MusicSpin::cycleHeadPacket,
                                        MusicSpin.headPacketLabels(),
                                        MusicSpin::setHeadPacketByLabel)
                                        .lockedWhen(() -> !MusicSpin.isEnabled() || !MusicSpin.isHeadShakeEnabled())),
                        new Group("卡点运镜", HudSettingsIcons.SPEED,
                                toggle("卡点运镜", "放着不动一段时间后，镜头自动跟着音乐节拍切换，像电影一样。你一动就还给你控制。",
                                        CineSettings::isEnabled,
                                        () -> CineSettings.setEnabled(!CineSettings.isEnabled())),
                                choice("挂机多久启动", "放着不动多少秒后开始运镜。太短的话，你刚停下来一会儿镜头就自己动了。",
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
                                choice("切换频率", "每个镜头多久切一次。拍数越少切得越快，像 MV 快切。副歌部分会自动切得更快一些。",
                                        () -> CineSettings.shotBeats() + " 拍",
                                        () -> CineSettings.setShotBeats(
                                                CineSettings.shotBeats() >= 16 ? 2 : CineSettings.shotBeats() * 2),
                                        new String[]{"2 拍", "4 拍", "8 拍", "16 拍"},
                                        v -> CineSettings.setShotBeats(Integer.parseInt(v.replace(" 拍", "").trim())))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                choice("最短镜头", "每个镜头至少停多久。防止快歌切得太快看晕。默认 3 秒。",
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
                                choice("运镜速度", "镜头自己移动有多快。0 是不移动，只切换镜头。2 以上会晃得比较厉害。",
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
                                choice("追踪柔度", "镜头跟得有多柔和。数值越大越柔。",
                                        () -> String.format(java.util.Locale.ROOT, "%.1f 秒", CineSettings.trackingSoftness()),
                                        () -> CineSettings.setTrackingSoftness(
                                                CineSettings.nextTrackingSoftness(CineSettings.trackingSoftness())),
                                        new String[]{"0.3 秒", "0.5 秒", "0.8 秒", "1.2 秒", "2 秒"},
                                        v -> CineSettings.setTrackingSoftness(Float.parseFloat(v.replace(" 秒", ""))))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                choice("环境镜头比例", "有多少镜头拍风景（而不是拍玩家和生物）。不合适的镜头会自动跳过。默认 50%。",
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
                                toggle("隐藏 HUD", "运镜时隐藏屏幕上的所有界面，退出后恢复。转场效果和黑边仍会显示。",
                                        CineSettings::hideHud,
                                        () -> CineSettings.setHideHud(!CineSettings.hideHud()))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                toggle("电影黑边", "屏幕上下各加一条黑边，像宽银幕电影。",
                                        CineSettings::showCinematicBars,
                                        () -> CineSettings.setShowCinematicBars(!CineSettings.showCinematicBars()))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                toggle("追踪生物", "允许镜头去拍附近正在走动的生物。敌对生物和蝙蝠不拍。",
                                        CineSettings::enableMobFocus,
                                        () -> CineSettings.setEnableMobFocus(!CineSettings.enableMobFocus()))
                                        .lockedWhen(() -> !CineSettings.isEnabled()),
                                choice("转场效果", "切换镜头时用什么过渡效果。选「全部随机」会每种都用。",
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
                                toggle("场景声学", "让你听到的音乐跟着所在环境变。关掉后音乐保持原样，也不耗性能。",
                                        AcousticsSettings::isEnabled,
                                        () -> AcousticsSettings.setEnabled(!AcousticsSettings.isEnabled())),
                                choice("声场强度", "环境效果有多明显。",
                                        () -> Math.round(AcousticsSettings.strengthPercent() / 25f) * 25 + "%",
                                        () -> AcousticsSettings.setStrengthPercent(
                                                AcousticsSettings.strengthPercent() >= 100 ? 25
                                                        : AcousticsSettings.strengthPercent() / 25 * 25 + 25),
                                        new String[] {"25%", "50%", "75%", "100%"}, v -> { })
                                        .lockedWhen(() -> !AcousticsSettings.isEnabled())),
                        // 三种环境是各自的触发条件；总开关关着时它们全部置灰保留。
                        new Group("环境效果", HudSettingsIcons.SPEED,
                                toggle("水面之下", "潜到水下时，音乐听起来是闷闷的。",
                                        AcousticsSettings::isSubmersion,
                                        () -> AcousticsSettings.setSubmersion(!AcousticsSettings.isSubmersion()))
                                        .lockedWhen(() -> !AcousticsSettings.isEnabled()),
                                toggle("封闭空间", "在洞里或封闭的房间里时，音乐带回声。",
                                        AcousticsSettings::isEnclosure,
                                        () -> AcousticsSettings.setEnclosure(!AcousticsSettings.isEnclosure()))
                                        .lockedWhen(() -> !AcousticsSettings.isEnabled()),
                                toggle("降水天气", "下雨、下雪、打雷时，把音乐调小一点，让雨声更清楚。",
                                        AcousticsSettings::isRainfall,
                                        () -> AcousticsSettings.setRainfall(!AcousticsSettings.isRainfall()))
                                        .lockedWhen(() -> !AcousticsSettings.isEnabled()))
                ),
                // id "presets" 是稳定标识（模板宿主按它在各版本树里认同一个分类），标题改了它不变。
                new Category("presets", "模板与缓存", "存下与分享整套外观，管理音频缓存", 0xFFD8A657, HudSettingsIcons.STORAGE,
                        new Group("模板管理", HudSettingsIcons.PALETTE,
                                action("管理模板预设", "打开模板页面，可以套用、分享或删除模板。", PresetSettingsActions::manage),
                                action("保存当前为模板", "把当前的外观和音效设置存成一个模板，起个名字。", PresetSettingsActions::save)),
                        new Group("导入与恢复", HudSettingsIcons.RESTORE,
                                action("撤销上次套用", "撤销上一次套用的模板，恢复到套用前的样子。", PresetSettingsActions::undo),
                                action("导入模板", "用别人分享的模板码，或打开模板文件。确认后才会套用。", PresetSettingsActions::importPreset)),
                        new Group("音频缓存", HudSettingsIcons.SWEEP,
                                choice("缓存上限",
                                        "缓存最多占多少硬盘空间。超了就从最久没听的歌开始删。",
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
                                storageRow(CacheSettings::summary, "刷新各类媒体的磁盘占用。清理需在 5 秒内再次确认，保留使用中的文件。", () -> "刷新", CacheSettings::refresh),
                                storageKind(MediaCache.Kind.AUDIO, "下载音频与解码副本，不含你的本地音乐原件。"),
                                storageKind(MediaCache.Kind.ART, "静态歌曲封面与本地提取图。清理后按需重新获取。"),
                                storageKind(MediaCache.Kind.LYRICS, "缓存的歌词文本，保留手动选词与歌词偏移。"),
                                storageKind(MediaCache.Kind.ANALYSIS, "AUTOMIX 画像、节拍、响度与分轨素材。下次混音时重算。"),
                                storageKind(MediaCache.Kind.TEMP, "未完成的下载与流式临时文件。仅清理超过 6 小时的残留。")),
                        new Group("歌曲明细", HudSettingsIcons.SWEEP,
                                storageRow(CacheSettings::pages, "按歌曲合并所有音质和解码副本，旧缓存可能只显示歌曲编号。", () -> "下一页", CacheSettings::next),
                                trackRow(0), trackRow(1), trackRow(2), trackRow(3)),
                        new Group("存储与在线播放", HudSettingsIcons.STORAGE,
                                toggle("仅内存播放", "下次取流生效。按内存余量预加载并混音，部分音源需等整首准备完毕。长曲或内存不足时请关闭。歌词和封面仍可缓存。", MediaStorage::memoryOnly, CacheSettings::toggleMemory),
                                storageRow(CacheSettings::location, "复制已有文件夹的绝对路径后粘贴并确认。将在里面新建 MuoniumPlayer-cache，重启生效。", CacheSettings::pathButton, CacheSettings::changeDirectory),
                                storageRow(CacheSettings::storageStatus, "复制正在使用的缓存路径。清理媒体不会删除账号。", () -> "复制位置", CacheSettings::copy),
                                storageRow(() -> "恢复默认位置", "重启后使用游戏目录下的默认缓存。切换位置不会搬移或删除旧缓存。", () -> "恢复默认", CacheSettings::restore))),
                // 关于：版本、更新、公告。数据都来自 UpdateChecker —— 它由各版本树的入口用那棵树自己的
                // MOD_VERSION / MC_VERSION 启动，所以这里不用再各树写一遍常量。
                new Category("about", "关于", "版本、更新与公告", 0xFF9AA6B8, HudSettingsIcons.INFO,
                        new Group("版本与更新", HudSettingsIcons.INFO,
                                action(HudSettingsModel::versionLabel,
                                        "现在装的是什么版本。点一下打开官方下载页。",
                                        HudSettingsModel::openDownloadPage),
                                action(HudSettingsModel::updateStateLabel,
                                        "有新版本时点一下去下载页，没有的话就现在重新检查一次。",
                                        HudSettingsModel::onUpdateAction)),
                        new Group("公告", HudSettingsIcons.INFO,
                                action(AnnouncementChecker::unreadLabel,
                                        "有没读过的公告时，主菜单会弹出来。看过以后可以从这里再看。",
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

    private static Entry storageRow(Supplier<String> label, String description, Supplier<String> caption, Runnable action) {
        return dynamic(new Entry(Kind.ACTION, label, description, null, null, action, caption, ColorTarget.NONE));
    }

    private static Entry storageKind(MediaCache.Kind kind, String description) {
        Entry entry = storageRow(() -> CacheSettings.category(kind), description,
                () -> CacheSettings.button(kind, -1), () -> CacheSettings.clear(kind, -1));
        entry.cacheKind = kind;
        return entry;
    }

    private static Entry trackRow(int row) {
        return storageRow(() -> CacheSettings.song(row), "本页第 " + (row + 1) + " 首 · 只清理这首歌的音频缓存。",
                () -> CacheSettings.button(MediaCache.Kind.AUDIO, row),
                () -> CacheSettings.clear(MediaCache.Kind.AUDIO, row)).lockedWhen(() -> CacheSettings.empty(row));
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

    // ---------- 3D 歌词出现位置（中心 + 四角 + 随机单选） ----------

    /**
     * 出现位置档位名，下标即 {@code HudConfig.worldLyricsScreenAnchor} 的取值
     * （{@code WorldLyricsState.ANCHOR_*}）：0 中心 / 1 左上 / 2 右上 / 3 左下 / 4 右下 / 5 随机。
     */
    private static final String[] WORLD_ANCHORS = {"屏幕中心", "左上", "右上", "左下", "右下", "随机"};

    private static final String[] WORLD_ANCHOR_HINTS = {
            "每句都从视线正前方出现，和现在一样。",
            "每句都贴着屏幕左上角出现。",
            "每句都贴着屏幕右上角出现。",
            "每句都贴着屏幕左下角出现。开着「不沉入地面」时会被地面限制拉回中线。",
            "每句都贴着屏幕右下角出现。开着「不沉入地面」时会被地面限制拉回中线。",
            "每句在画面里随机挑个位置出现。"};

    /** 当前出现位置的名字（越界按中心读，老配置不会读出空串）。 */
    static String worldAnchorName() {
        int anchor = HudConfig.worldLyricsScreenAnchor;
        return anchor >= 0 && anchor < WORLD_ANCHORS.length
                ? WORLD_ANCHORS[anchor] : WORLD_ANCHORS[0];
    }

    private static void cycleWorldAnchor() {
        HudConfig.worldLyricsScreenAnchor =
                (Math.max(0, HudConfig.worldLyricsScreenAnchor) + 1) % WORLD_ANCHORS.length;
        saveNow();
    }

    /** 单选写入：名字 → 档位下标，未知名字回落中心。 */
    static void setWorldAnchor(String value) {
        for (int i = 0; i < WORLD_ANCHORS.length; i++) {
            if (WORLD_ANCHORS[i].equals(value)) {
                HudConfig.worldLyricsScreenAnchor = i;
                saveNow();
                return;
            }
        }
        HudConfig.worldLyricsScreenAnchor = 0;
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
     * <p>选了镜像时把取数状态一并写在值上：「开了却没效果」是最难自查的坏状态，
     * 而原因有三种完全不同的处理办法 ——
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
            // 这一项的取值本身就是 0..100 的百分数（不是 0..1 的系数），不能让上面那条
            // 「×100 加 %」的分支接住 —— 否则 25 会显示成 2500%。0 表示不限制。
            case WORLD_LYRICS_DISTANCE_STEP:
                return value <= 0.5f ? "不限" : Math.round(value) + "%";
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
