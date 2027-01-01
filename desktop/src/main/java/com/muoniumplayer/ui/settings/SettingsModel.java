package com.muoniumplayer.ui.settings;


import com.muoniumplayer.lyrics.providers.LyricPriority;
import com.muoniumplayer.player.MusicPlatform;

import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.player.ExternalPlayback;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.player.MediaCache;
import com.muoniumplayer.render.DownloadDynamicIsland;
import com.muoniumplayer.render.SettingsIcons;
import com.muoniumplayer.settings.PlayerPreferences;
import com.muoniumplayer.ui.player.PlayerTheme;
import com.muoniumplayer.settings.PlayerConfig;
import com.muoniumplayer.settings.PlayerSetting;
import com.muoniumplayer.util.other.multithreading.MultiThreadingUtil;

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
public final class SettingsModel {

    private SettingsModel() {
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
        ACTION,
        /** 运行时信息。只读，内容可随设备状态变化。 */
        INFO
    }

    /** 需要用示意图解释选项的控件。选择和值仍走 CHOICE 原有契约。 */
    public enum Preview { ISLAND, ANCHOR, SPECTRUM, LYRICS, SONG_CARD }

    /** 示意图只消费条目当前值。播放小样不触发设置写入、播放或游戏动作。 */
    public enum MotionSample {
        PLAYER, PAGE, WINDOW, FEED, MIX, TRANSITION, CUE, DUCK,
        LYRICS, WORDS, FULLSCREEN, BACKGROUND, WORLD, AURORA,
        ISLAND, EXPAND, SPINNER, COVER, TAGS, SPECTRUM, COLOR, GLASS,
        SQUASH, SPIN, HEAD, CINEMA, BARS, ROOM, WATER, ECHO, RAIN;

        static MotionSample forSlider(PlayerSetting setting) {
            return switch (setting) {
                case OSD_WIDTH, OSD_HEIGHT, CURRENT_LINE_SCALE, NORMAL_OPACITY, NORMAL_SCALE,
                        NORMAL_SPACING, SCROLL_SMOOTHNESS, EDGE_FADE, SECONDARY_OPACITY,
                        BLOSSOM_LINES, OSD_DUET_SPREAD -> LYRICS;
                case CURRENT_WORD_SCALE, CURRENT_GLOW, FULLSCREEN_GLOW, NORMAL_GLOW, LYRIC_GLOW_SPREAD,
                        LYRIC_FONT_SCALE, OSD_TRANSITION, OSD_PULSE, OSD_SMOOTHNESS -> WORDS;
                case WORLD_LYRICS_DISTANCE, WORLD_LYRICS_DISTANCE_MIN, WORLD_LYRICS_DISTANCE_MAX,
                        WORLD_LYRICS_SCALE, WORLD_LYRICS_SPREAD, WORLD_LYRICS_GLOW_STRENGTH,
                        WORLD_LYRICS_GLOW_SPREAD -> WORLD;
                case DYNAMIC_ISLAND_SCALE, DYNAMIC_ISLAND_Y, DYNAMIC_ISLAND_TEXT_SCALE,
                        DYNAMIC_ISLAND_MAX_WIDTH, DYNAMIC_ISLAND_PROGRESS_HEIGHT,
                        ISLAND_MUSIC_CAPSULE_MAX_WIDTH -> ISLAND;
                case DYNAMIC_ISLAND_ENTRANCE_DURATION, DYNAMIC_ISLAND_OVERSHOOT,
                        DYNAMIC_ISLAND_EXPAND_SPEED, DYNAMIC_ISLAND_COLLAPSE_SPEED,
                        DYNAMIC_ISLAND_CONTENT_SPEED, ISLAND_MINI_CARD_SCALE -> EXPAND;
                case DYNAMIC_ISLAND_SPINNER_SPEED -> SPINNER;
                case SPECTRUM_BAR_COUNT_CUSTOM, SPECTRUM_HEIGHT, SPECTRUM_OPACITY -> SPECTRUM;
                case BLOSSOM_BLUR, BLOSSOM_OPACITY, BLOSSOM_BORDER,
                        GLASS_BLUR, GLASS_TINT, GLASS_EDGE_GLOW, GLASS_BLUR_ISLAND, GLASS_BLUR_PLAYER,
                        GLASS_BLUR_LYRIC, GLASS_BLUR_EDITORS -> GLASS;
                case TRANSPARENT_COMPRESSION, TRANSPARENT_WIDTH -> SQUASH;
                case SPIN_STEP, SPIN_BASE_SPEED -> SPIN;
                default -> null;
            };
        }
    }

    /** 颜色条目的身份。取色器要知道自己在编辑哪一个，才能把 HSB 写回正确的字段。 */
    public enum ColorTarget {
        NONE,
        /** 当前演唱行的颜色。 */
        CURRENT,
        /** 其余歌词行的颜色。 */
        NORMAL,
        /** 3D 世界歌词的文字颜色（存 PlayerConfig.worldLyricsColorRgb，无 OneConfig 值对象）。 */
        WORLD_LYRICS,
        /** 3D 世界歌词的发光颜色（存 PlayerConfig.worldLyricsGlowColorRgb，同上直写）。 */
        WORLD_LYRICS_GLOW,
        /** 3D 歌词手动色板 0..3（封面渐变端点，存 PlayerConfig.worldLyricsCoverPaletteRgbN）。 */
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
        public final PlayerSetting setting;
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
        private String onlyChoice;
        private String choiceLimitHint;
        private Boolean defaultToggleState;
        private Supplier<String> actionLabel;
        private MusicPlatform platform;
        private LyricPriority.Order priority;

        Entry priority(LyricPriority.Order order) {
            priority = order;
            return this;
        }

        public LyricPriority.Order priority() { return priority; }
        public int itemAt(int position) { return priority.itemAt(PlayerConfig.lyricPriority, position); }
        public void moveItem(int position, int destination) {
            if (!isLocked()) com.muoniumplayer.lyrics.providers.LyricRequests.changePriority(
                    priority.place(PlayerConfig.lyricPriority, position, destination));
        }

        Entry platform(MusicPlatform value) {
            platform = value;
            return this;
        }

        public MusicPlatform platform() { return platform; }
        private Preview preview;
        private MotionSample sample;

        Entry sample(MotionSample type) {
            sample = type;
            return this;
        }

        public MotionSample motionSample() {
            return sample != null || setting == null ? sample : MotionSample.forSlider(setting);
        }

        Entry illustrate(Preview style) {
            preview = style;
            return this;
        }

        public Preview preview() { return preview; }

        Entry caption(String text) {
            return caption(() -> text);
        }

        Entry caption(Supplier<String> text) {
            actionLabel = text;
            return this;
        }

        /** 动作按钮标题来自条目本身。存储管理沿用原有的动态确认文案。 */
        public String actionText() {
            if (actionLabel != null) return actionLabel.get();
            String current = getValueText();
            return current.isBlank() ? "打开" : current;
        }

        private Entry(Kind kind, Supplier<String> label, String description, PlayerSetting setting,
                      BooleanSupplier state, Runnable action, Supplier<String> value,
                      ColorTarget colorTarget) {
            this(kind, label, description, setting, state, action, value, colorTarget, null, null, null);
        }

        private Entry(Kind kind, Supplier<String> label, String description, PlayerSetting setting,
                      BooleanSupplier state, Runnable action, Supplier<String> value,
                      ColorTarget colorTarget, String[] choices, Consumer<String> choiceSetter) {
            this(kind, label, description, setting, state, action, value, colorTarget, choices,
                    choiceSetter, null);
        }

        private Entry(Kind kind, Supplier<String> label, String description, PlayerSetting setting,
                      BooleanSupplier state, Runnable action, Supplier<String> value,
                      ColorTarget colorTarget, String[] choices, Consumer<String> choiceSetter,
                      BooleanSupplier visibleWhen) {
            this(kind, label, description, setting, state, action, value, colorTarget, choices,
                    choiceSetter, visibleWhen, false, null);
        }

        private Entry(Kind kind, Supplier<String> label, String description, PlayerSetting setting,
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
         * 上整体禁用后（见 {@code PlayerTheme.isSelectable}），这些材质参数只是摆设，留着可点
         * 会让人以为改了有用。置灰画在渲染层，这里的 {@link #isLocked()} 是行为闸。</p>
         */
        private BooleanSupplier lockedWhen;
        private String lockedHint = "";
        private boolean glass, unsupportedGlass;

        Entry lockedWhen(BooleanSupplier when, String hint) {
            lockedHint = hint;
            return lockedWhen(when);
        }

        /** 锁定说明和锁定条件在同一处声明。材质前提优先于单个表面开关。 */
        public String lockedHint() {
            if (unsupportedGlass) return "当前渲染器不支持真玻璃";
            if (glass && !PlayerTheme.isTrueGlass()) return "先选择「液态玻璃」或「琉璃」主题";
            return lockedHint;
        }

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

        private boolean cacheSummary;
        private boolean detailTarget;
        public boolean detailTarget() { return detailTarget; }
        public void selectCache(int index) { CacheSettings.select(index); }
        public int selectedCache() { return CacheSettings.selected(); }
        public boolean cacheSummary() { return cacheSummary; }
        public int cacheIndex() { return cacheKind == null ? -1 : cacheKind.ordinal(); }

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

        /** 保留完整选项列表和当前可用项，供菜单说明其余选项的限制。 */
        Entry restrictTo(String available, String hint) {
            onlyChoice = available;
            choiceLimitHint = hint;
            return this;
        }

        public boolean isChoiceEnabled(String option) {
            return onlyChoice == null || onlyChoice.equals(option);
        }

        public boolean hasChoiceLimit() { return onlyChoice != null; }
        public String choiceLimitHint() { return choiceLimitHint; }

        /** 外部 UI 直写 CHOICE；没有直写实现时沿用循环动作。 */
        public void setChoice(String selected) {
            if (isLocked() || !isChoiceEnabled(selected)) return;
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
            if (isLocked() || action == null || onlyChoice != null) return;
            try {
                action.run();
            } catch (RuntimeException ignored) {
            }
        }

        /**
         * COLOR 专用：当前颜色。取不到时给一个中性灰，避免界面出现 null。
         *
         * <p>只有当前行 / 普通行两种颜色存在歌词控件里；3D 歌词那几种直接读 {@code PlayerConfig}，
         * 不依赖歌词控件在不在。所以「控件取不到」只挡前两种 —— 以前挡在分目标之前，
         * 控件不在时 3D 歌词的颜色项永远显示成兜底灰，改了色色块也不动（写得进、读不出）。</p>
         */
        public Color getColor() {
            try {
                if (colorTarget == ColorTarget.WORLD_LYRICS) return new Color(PlayerConfig.worldLyricsColorRgb);
                if (colorTarget == ColorTarget.WORLD_LYRICS_GLOW) return new Color(PlayerConfig.worldLyricsGlowColorRgb);
                if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_0) return new Color(PlayerConfig.worldLyricsCoverPaletteRgb0);
                if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_1) return new Color(PlayerConfig.worldLyricsCoverPaletteRgb1);
                if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_2) return new Color(PlayerConfig.worldLyricsCoverPaletteRgb2);
                if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_3) return new Color(PlayerConfig.worldLyricsCoverPaletteRgb3);
                if (colorTarget == ColorTarget.CURRENT) return new Color(PlayerConfig.currentLyricColorRgb, true);
                if (colorTarget == ColorTarget.NORMAL) return new Color(PlayerConfig.lyricColorRgb, true);
            } catch (RuntimeException ignored) {
            }
            return new Color(0x9AA6B8);
        }

        /**
         * COLOR 专用：写入颜色。
         *
         * <p>刻意只改内存不落盘：取色器是拖着改的，每帧写一次 JSON 会明显卡顿。界面在鼠标松开时
         * 统一 {@code PlayerConfig.save()}。</p>
         */
        public void setColor(Color selected) {
            if (selected == null) return;
            if (colorTarget == ColorTarget.WORLD_LYRICS) {
                // 3D 歌词没有 OneConfig 值对象，直写 PlayerConfig（alpha 位剥掉，存 RGB 低 24 位）。
                // 「改过色」必须单独记旗：0xFFFFFF 本身是合法的自定义色（纯白），
                // 拿值当旗标会让「选白色」被回落逻辑替换成暖白肉色。
                PlayerConfig.worldLyricsColorRgb = selected.getRGB() & 0xFFFFFF;
                PlayerConfig.worldLyricsColorCustom = true;
                return;
            }
            if (colorTarget == ColorTarget.WORLD_LYRICS_GLOW) {
                PlayerConfig.worldLyricsGlowColorRgb = selected.getRGB() & 0xFFFFFF;
                return;
            }
            if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_0) {
                PlayerConfig.worldLyricsCoverPaletteRgb0 = selected.getRGB() & 0xFFFFFF;
                return;
            }
            if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_1) {
                PlayerConfig.worldLyricsCoverPaletteRgb1 = selected.getRGB() & 0xFFFFFF;
                return;
            }
            if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_2) {
                PlayerConfig.worldLyricsCoverPaletteRgb2 = selected.getRGB() & 0xFFFFFF;
                return;
            }
            if (colorTarget == ColorTarget.WORLD_LYRICS_PALETTE_3) {
                PlayerConfig.worldLyricsCoverPaletteRgb3 = selected.getRGB() & 0xFFFFFF;
                return;
            }
            if (colorTarget == ColorTarget.CURRENT) PlayerConfig.currentLyricColorRgb = selected.getRGB();
            else if (colorTarget == ColorTarget.NORMAL) PlayerConfig.lyricColorRgb = selected.getRGB();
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
        /** 分组标题左侧的图标码位，取 {@link SettingsIcons} 的常量。 */
        public final String icon;
        public final Entry[] entries;


        Group(String title, String icon, Entry... entries) {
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
        /** 侧边栏与标题上代表这一分类的图标码位，取 {@link SettingsIcons} 的常量。 */
        public final String icon;
        public final Group[] groups;

        Category(String title, String subtitle, int accent, String icon,
                         Group... groups) {
            this("", title, subtitle, accent, icon, groups);
        }

        Category(String id, String title, String subtitle, int accent, String icon,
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

    static Entry info(String label, String description, Supplier<String> value) {
        return new Entry(Kind.INFO, () -> label, description, null, null, null, value, ColorTarget.NONE);
    }

    static Entry slider(PlayerSetting setting, String description) {
        final PlayerSetting target = setting;
        return new Entry(Kind.SLIDER, new Supplier<String>() {
            public String get() {
                return target.getLabel();
            }
        }, description, setting, null, null, null, ColorTarget.NONE);
    }

    static Entry slider(PlayerSetting setting, String description, BooleanSupplier visibleWhen) {
        final PlayerSetting target = setting;
        return new Entry(Kind.SLIDER, new Supplier<String>() {
            public String get() { return target.getLabel(); }
        }, description, setting, null, null, null, ColorTarget.NONE, null, null, visibleWhen);
    }

    static Entry toggle(final String label, String description,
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

    static Entry toggle(Supplier<String> label, String description,
                                BooleanSupplier state, Runnable action) {
        return dynamic(new Entry(Kind.TOGGLE, label, description, null, state, action, null, ColorTarget.NONE));
    }
    static Entry toggle(final String label, String description,
                                BooleanSupplier state, Runnable action, BooleanSupplier visibleWhen) {
        return new Entry(Kind.TOGGLE, new Supplier<String>() {
            public String get() { return label; }
        }, description, null, state, action, null, ColorTarget.NONE, null, null, visibleWhen);
    }
    static String[] engineChoices() {
        AutomixSettings.Engine[] engines = AutomixSettings.Engine.values();
        String[] labels = new String[engines.length];
        for (int i = 0; i < engines.length; i++) labels[i] = engines[i].getLabel();
        return labels;
    }

    static void setEngineChoice(String value) {
        AutomixSettings.setEngine(AutomixSettings.Engine.fromStored(value));
    }
    static Entry color(final String label, String description, ColorTarget target) {
        return new Entry(Kind.COLOR, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, null, null, null, target);
    }

    static final String[] SPECTRUM_BAR_COUNT_CHOICES = {
            "64 根", "96 根", "128 根", "160 根", "192 根", "自定义"
    };

    static String spectrumBarCountPresetLabel() {
        int preset = PlayerConfig.spectrumBarCountPreset;
        return preset >= 0 && preset < SPECTRUM_BAR_COUNT_CHOICES.length
                ? SPECTRUM_BAR_COUNT_CHOICES[preset] : SPECTRUM_BAR_COUNT_CHOICES[0];
    }

    static void setSpectrumBarCountPreset(String selected) {
        for (int i = 0; i < SPECTRUM_BAR_COUNT_CHOICES.length; i++) {
            if (SPECTRUM_BAR_COUNT_CHOICES[i].equals(selected)) {
                PlayerConfig.spectrumBarCountPreset = i;
                saveNow();
                return;
            }
        }
    }

    static Entry choice(final String label, String description,
                                Supplier<String> value, Runnable next) {
        return choice(label, description, value, next, null, null);
    }

    static Entry choice(final String label, String description,
                                Supplier<String> value, Runnable next,
                                String[] choices, Consumer<String> setter) {
        return new Entry(Kind.CHOICE, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, null, next, value, ColorTarget.NONE, choices, setter);
    }
    static Entry choice(final String label, String description,
                                Supplier<String> value, Runnable next,
                                String[] choices, Consumer<String> setter,
                                BooleanSupplier visibleWhen) {
        return new Entry(Kind.CHOICE, new Supplier<String>() {
            public String get() { return label; }
        }, description, null, null, next, value, ColorTarget.NONE, choices, setter, visibleWhen);
    }

    /** 带逐项说明的那档瓦片：见 {@link Entry#getChoiceHints()}。 */
    static Entry choice(final String label, String description,
                                Supplier<String> value, Runnable next,
                                String[] choices, Consumer<String> setter, String[] hints) {
        return new Entry(Kind.CHOICE, new Supplier<String>() {
            public String get() { return label; }
        }, description, null, null, next, value, ColorTarget.NONE, choices, setter, null,
                false, hints);
    }

    /** 带可见性条件 + 逐项说明的 choice（3D 渲染画质档：只在现代化渲染开启时可见）。 */
    static Entry choice(final String label, String description,
                                Supplier<String> value, Runnable next,
                                String[] choices, Consumer<String> setter,
                                BooleanSupplier visibleWhen, String[] hints) {
        return new Entry(Kind.CHOICE, new Supplier<String>() {
            public String get() { return label; }
        }, description, null, null, next, value, ColorTarget.NONE, choices, setter, visibleWhen,
                false, hints);
    }

    static Entry themeGrid() {
        return new Entry(Kind.THEME_GRID, new Supplier<String>() {
            public String get() {
                return "配色预设";
            }
        }, "点选缩略图切换主题", null, null, null, PlayerTheme::getCurrentName, ColorTarget.NONE,
                themeChoices(), SettingsModel::setThemeChoice);
    }

    static Entry action(final String label, String description, Runnable run) {
        return new Entry(Kind.ACTION, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, null, run, null, ColorTarget.NONE);
    }

    static Entry action(Supplier<String> label, String description, Runnable run) {
        return dynamic(new Entry(Kind.ACTION, label, description, null, null, run, null, ColorTarget.NONE));
    }
    static Entry action(Supplier<String> label, String description, Runnable run,
                                BooleanSupplier visibleWhen) {
        return dynamic(new Entry(Kind.ACTION, label, description, null, null, run, null, ColorTarget.NONE,
                null, null, visibleWhen));
    }

    static Entry action(final String label, String description, Runnable run,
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
    static Entry button(final String label, String description, Runnable run) {
        return new Entry(Kind.ACTION, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, null, run, null, ColorTarget.NONE, null, null, null, true, null);
    }

    static Entry button(final String label, String description, Runnable run,
                                BooleanSupplier visibleWhen) {
        return new Entry(Kind.ACTION, new Supplier<String>() {
            public String get() {
                return label;
            }
        }, description, null, null, run, null, ColorTarget.NONE, null, null, visibleWhen,
                true, null);
    }

    static Entry button(Supplier<String> label, String description, Runnable run) {
        return dynamic(new Entry(Kind.ACTION, label, description, null, null, run, null,
                ColorTarget.NONE, null, null, null, true, null));
    }

    static Entry button(Supplier<String> label, String description, Runnable run,
                                BooleanSupplier visibleWhen) {
        return dynamic(new Entry(Kind.ACTION, label, description, null, null, run, null,
                ColorTarget.NONE, null, null, visibleWhen, true, null));
    }


    /** 开关改完立刻落盘：开关是离散动作，不像拖动那样每帧都在变。 */
    static void saveNow() {
        try {
            PlayerConfig.save();
        } catch (Throwable ignored) {
        }
    }

    private static Category[] cache;

    /**
     * 全部分类。结果被缓存：条目本身无状态（取值都走 Supplier），重复构造只是浪费。
     */
    public static Category[] categories() {
        if (cache == null) cache = build();
        return cache;
    }
    private static Category[] build() {
        List<Category> categories = new ArrayList<>();
        categories.add(GeneralSection.create());
        categories.add(PlaybackSection.create());
        categories.add(LyricsSection.create());
        categories.add(AppearanceSection.create());
        categories.add(StorageSection.create());
        categories.add(StorageSection.security());
        categories.add(AboutSection.create());
        return categories.toArray(Category[]::new);
    }
    static Entry storageRow(Supplier<String> label, String description, Supplier<String> caption, Runnable action) {
        return dynamic(new Entry(Kind.ACTION, label, description, null, null, action, caption, ColorTarget.NONE));
    }

    static Entry diskSummary() {
        Entry entry = storageRow(CacheSettings::disk, "磁盘剩余空间不计入缓存额度",
                () -> "刷新", CacheSettings::refresh);

        return entry;
    }

    static Entry storageSummary() {
        Entry entry = storageRow(CacheSettings::summary, "点色块查看明细，不限额时显示各类占比",
                () -> "刷新", CacheSettings::refresh);
        entry.cacheSummary = true;
        return entry;
    }

    static Entry storageKind(MediaCache.Kind kind, String description) {
        Entry entry = storageRow(() -> CacheSettings.category(kind), description,
                () -> CacheSettings.button(kind, -1), () -> CacheSettings.clear(kind, -1));
        entry.cacheKind = kind;
        return entry;
    }

    static Entry detailHeader() {
        Entry entry = storageRow(CacheSettings::pages, "切换缓存分类。没有使用记录时按文件时间排序", () -> "换分类", CacheSettings::cycle);
        entry.detailTarget = true;
        return entry;
    }

    static Entry trackRow(int row) {
        return storageRow(() -> CacheSettings.song(row), "第 " + (row + 1) + " 项 · 仅清除此项，保留使用中的文件",
                () -> CacheSettings.button(MediaCache.Kind.AUDIO, row),
                () -> CacheSettings.clear(MediaCache.Kind.AUDIO, row)).lockedWhen(() -> CacheSettings.empty(row), "这里还没有缓存文件");
    }

    static void installModel(FoliaModelManager.Kind kind) {
        FoliaModelManager.downloadAsync(kind, (ok, detail) ->
                DownloadDynamicIsland.showModelOperationResult(ok ? "模型安装完成" : "模型安装失败", detail, ok));
    }

    static void scanModels() {
        MultiThreadingUtil.runAsync(() -> {
            String detail = FoliaModelManager.scanKnownFolders();
            boolean found = !detail.startsWith("没有找到");
            DownloadDynamicIsland.showModelOperationResult(found ? "模型扫描完成" : "模型扫描未找到", detail, found);
        });
    }

    private static long modelRemovalDeadline;

    static String deleteModelsCaption() {
        return modelRemovalDeadline != 0 && System.nanoTime() < modelRemovalDeadline ? "确认卸载" : "卸载";
    }

    static void deleteModels() {
        long now = System.nanoTime();
        if (modelRemovalDeadline == 0 || now - modelRemovalDeadline >= 0) {
            modelRemovalDeadline = now + 5_000_000_000L;
            DownloadDynamicIsland.showModelOperationResult("确认卸载受管模型", "影响共享实例，5 秒内再次点击确认", false);
            return;
        }
        modelRemovalDeadline = 0;
        MultiThreadingUtil.runAsync(() -> {
            try {
                int count = FoliaModelManager.deleteAll();
                DownloadDynamicIsland.showModelOperationResult("模型卸载",
                        count == 0 ? "没有可卸载的受管组件，自定义目录和无收据环境已保留"
                                : count + " 项已登记，全部实例退出后下次启动卸载，可在下载管理撤销", count > 0);
            } catch (java.io.IOException failure) {
                DownloadDynamicIsland.showModelOperationResult("卸载登记未完成", "请检查下载管理及目录权限", false);
            }
        });
    }

    static String[] overlapChoices() {
        return new String[] {"1.5 秒", "2 秒", "3 秒", "4 秒", "6 秒", "8 秒", "10 秒"};
    }

    static void setOverlapChoice(String value) {
        if (value == null) return;
        String normalized = value.replace("秒", "").trim();
        try {
            AutomixSettings.setOverlapSeconds(Float.parseFloat(normalized));
        } catch (RuntimeException ignored) {
        }
    }

    static String[] tagLanguageChoices() {
        return new String[] {"中文", "English"};
    }

    static void setTagLanguage(String value) {
        PlayerPreferences.setNowPlayingTagsInEnglish("English".equalsIgnoreCase(value));
    }

    static String[] cacheLimitChoices() {
        int[] options = PlayerPreferences.MUSIC_CACHE_LIMIT_OPTIONS;
        String[] labels = new String[options.length];
        for (int i = 0; i < options.length; i++) {
            labels[i] = options[i] <= 0 ? "不限制" : options[i] + " GB";
        }
        return labels;
    }

    static void setCacheLimit(String value) {
        if (value == null) return;
        if (value.startsWith("不限制")) {
            PlayerPreferences.setMusicCacheLimitGigabytes(0);
            return;
        }
        try {
            PlayerPreferences.setMusicCacheLimitGigabytes(
                    Integer.parseInt(value.replace("GB", "").trim()));
        } catch (RuntimeException ignored) {
        }
    }
    public static String playbackFeedLabel() {
        if (!PlayerConfig.HUD_PLAYBACK_FEED_MIRROR.equals(PlayerConfig.playbackFeed)) return "内置播放器";
        if (!ExternalPlayback.supportsPlatform()) return "系统镜像（仅 Windows）";
        return "系统镜像 · " + ExternalPlayback.statusLabel();
    }

    /** 内置 ↔ 系统镜像。两档循环，没有第三种取值。 */
    static void cyclePlaybackFeed() {
        setPlaybackFeedChoice(PlayerConfig.HUD_PLAYBACK_FEED_MIRROR.equals(PlayerConfig.playbackFeed)
                ? PlayerConfig.HUD_PLAYBACK_FEED_INTERNAL : PlayerConfig.HUD_PLAYBACK_FEED_MIRROR);
    }

    /**
     * 直写播放态来源，并立刻让镜像链路跟上。
     *
     * <p>认中文标签也认存储值：外部 UI（OneConfig / ModernUI 的下拉）递回来的是标签文案，
     * 而 {@code cyclePlaybackFeed()} 递回来的是常量。两种都要能用，否则外部那两层
     * 界面上选了没反应。</p>
     */
    static void setPlaybackFeedChoice(String value) {
        if (value == null) return;
        boolean mirror = PlayerConfig.HUD_PLAYBACK_FEED_MIRROR.equalsIgnoreCase(value)
                || value.contains("镜像");
        PlayerConfig.playbackFeed = mirror
                ? PlayerConfig.HUD_PLAYBACK_FEED_MIRROR : PlayerConfig.HUD_PLAYBACK_FEED_INTERNAL;
        saveNow();
        ExternalPlayback.syncFromSettings();
        try {
            DownloadDynamicIsland.showExternalMedia(mirror
                    ? "已交给系统里正在播的外部播放器" : "已切回内置播放器", true);
        } catch (Throwable ignored) {
        }
    }

    /** 设置页那一行的动作：丢掉缓存的失败结论，重新探一遍系统媒体助手。 */
    static void probeExternalMedia() {
        ExternalPlayback.retryProbe();
        try {
            DownloadDynamicIsland.showExternalMedia("正在重新探测系统媒体助手", true);
        } catch (Throwable ignored) {
        }
    }

    static String[] themeChoices() {
        PlayerTheme.ThemePreset[] presets = PlayerTheme.ThemePreset.values();
        // 手机档跳过真玻璃主题（液态玻璃/琉璃）：下拉里根本不出现，选不到。
        java.util.ArrayList<String> names = new java.util.ArrayList<String>(presets.length);
        for (int i = 0; i < presets.length; i++) {
            if (PlayerTheme.isSelectable(presets[i])) names.add(presets[i].getDisplayName());
        }
        return names.toArray(new String[0]);
    }

    static void setThemeChoice(String value) {
        for (PlayerTheme.ThemePreset preset : PlayerTheme.ThemePreset.values()) {
            if (preset.getDisplayName().equals(value)) {
                if (!PlayerTheme.isSelectable(preset)) return;
                PlayerTheme.setCurrent(preset);
                applyTheme(preset);
                return;
            }
        }
    }

    static void applyTheme(PlayerTheme.ThemePreset preset) {
        DownloadDynamicIsland.showTheme(preset == null ? PlayerTheme.getCurrentName() : preset.getDisplayName());
    }


    // ==================== 数值格式化 ====================

    /**
     * 滑块右侧显示的数值文本。
     *
     * <p>放在模型里而不是各界面里：两个界面显示同一个值时必须写法一致，否则同一项在新旧界面
     * 会读出不同的单位。</p>
     */
    public static String formatValue(PlayerSetting setting, float value) {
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
            case PLAYER_UI_SWITCH_SPEED:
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

    /** 声明里出现过的全部 {@link PlayerSetting}。探针用它断言没有滑块被漏掉。 */
    public static List<PlayerSetting> declaredSettings() {
        List<PlayerSetting> found = new ArrayList<PlayerSetting>();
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
