package com.muoniumplayer.core.screens.hud;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.ncm.music.lyrics.LyricPriority;
import com.muoniumplayer.core.ncm.music.MusicPlatform;

import com.muoniumplayer.core.MuoniumPlayerExtension;
import com.muoniumplayer.automix.config.AutomixSettings;
import com.muoniumplayer.core.ncm.music.ExternalPlayback;
import com.muoniumplayer.automix.model.FoliaModelManager;
import com.muoniumplayer.core.ncm.music.MediaCache;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import com.muoniumplayer.core.rendering.HudSettingsIcons;
import com.muoniumplayer.core.settings.NCMPlayerConfig;
import com.muoniumplayer.core.screens.ncm.NCMTheme;
import com.muoniumplayer.core.settings.DesktopLyricSetting;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;
import com.muoniumplayer.core.update.UpdateChecker;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.other.BrowserUtils;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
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

        static MotionSample forSlider(HudSetting setting) {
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
        public int itemAt(int position) { return priority.itemAt(HudConfig.lyricPriority, position); }
        public void moveItem(int position, int destination) {
            if (!isLocked()) com.muoniumplayer.core.ncm.music.lyrics.LyricRequests.changePriority(
                    priority.place(HudConfig.lyricPriority, position, destination));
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

        private boolean gameOnly;
        Entry gameOnly() { gameOnly = true; return this; }

        public boolean isVisible() {
            if (gameOnly && !hasGameUi()) return false;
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
        private String lockedHint = "";
        private boolean glass, unsupportedGlass;

        Entry lockedWhen(BooleanSupplier when, String hint) {
            lockedHint = hint;
            return lockedWhen(when);
        }

        /** 锁定说明和锁定条件在同一处声明。材质前提优先于单个表面开关。 */
        public String lockedHint() {
            if (unsupportedGlass) return "当前渲染器不支持真玻璃";
            if (glass && !NCMTheme.isTrueGlass()) return "先选择「液态玻璃」或「琉璃」主题";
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

        private boolean gameOnly;
        Group gameOnly() { gameOnly = true; return this; }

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
        /** 侧边栏与标题上代表这一分类的图标码位，取 {@link HudSettingsIcons} 的常量。 */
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
            this.groups = hasGameUi() ? groups : java.util.Arrays.stream(groups)
                    .filter(group -> !group.gameOnly).toArray(Group[]::new);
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

    static Entry slider(HudSetting setting, String description) {
        final HudSetting target = setting;
        return new Entry(Kind.SLIDER, new Supplier<String>() {
            public String get() {
                return target.getLabel();
            }
        }, description, setting, null, null, null, ColorTarget.NONE);
    }

    static Entry slider(HudSetting setting, String description, BooleanSupplier visibleWhen) {
        final HudSetting target = setting;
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

    // ---- 绘光关键字着色预置方案（关键字染色的 MC 化：choice 循环方案） ----
    private static final String KW_PRESET_OFF = "关闭";
    private static final String KW_PRESET_SAKURA = "樱红";
    private static final String KW_PRESET_AZURE = "苍蓝";
    private static final String KW_PRESET_VERDANT = "翠绿";
    private static final String KW_PRESET_AMBER = "琥珀";

    static String[] keywordPresetChoices() {
        return new String[] {KW_PRESET_OFF, KW_PRESET_SAKURA, KW_PRESET_AZURE,
                KW_PRESET_VERDANT, KW_PRESET_AMBER};
    }

    // ==================== 3D 歌词渲染画质档（烘焙超采样） ====================

    private static final String[] QUALITY_CHOICES = {"自动", "流畅", "标准", "高清", "极致"};

    /** 当前档名（0=自动按帧缓冲高度分档，4~7=手动烘焙倍率）。 */
    static String qualityTierLabel() {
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

    static void cycleQualityTier() {
        int idx = (qualityChoiceIndex(HudConfig.worldLyricsQualityTier) + 1) % QUALITY_CHOICES.length;
        setQualityTier(idx);
    }

    /** Consumer&lt;String&gt; 口径（choice 的 setter 契约）：按当前档名反查下标再切。 */
    static void setQualityTier(String selected) {
        for (int i = 0; i < QUALITY_CHOICES.length; i++) {
            if (QUALITY_CHOICES[i].equals(selected)) {
                setQualityTier(i);
                return;
            }
        }
    }

    static void setQualityTier(int choiceIdx) {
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

    static String[] engineChoices() {
        AutomixSettings.Engine[] engines = AutomixSettings.Engine.values();
        String[] labels = new String[engines.length];
        for (int i = 0; i < engines.length; i++) labels[i] = engines[i].getLabel();
        return labels;
    }

    static void setEngineChoice(String value) {
        AutomixSettings.setEngine(AutomixSettings.Engine.fromStored(value));
    }
    static String keywordPresetLabel() {
        return keywordPresetOf(HudConfig.worldLyricsKeywordColors);
    }

    static void cycleKeywordPreset() {
        setKeywordPreset(keywordPresetLabel());
    }

    static void setKeywordPreset(String selected) {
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
        int preset = HudConfig.spectrumBarCountPreset;
        return preset >= 0 && preset < SPECTRUM_BAR_COUNT_CHOICES.length
                ? SPECTRUM_BAR_COUNT_CHOICES[preset] : SPECTRUM_BAR_COUNT_CHOICES[0];
    }

    static void setSpectrumBarCountPreset(String selected) {
        for (int i = 0; i < SPECTRUM_BAR_COUNT_CHOICES.length; i++) {
            if (SPECTRUM_BAR_COUNT_CHOICES[i].equals(selected)) {
                HudConfig.spectrumBarCountPreset = i;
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
        }, "点选缩略图切换主题", null, null, null, NCMTheme::getCurrentName, ColorTarget.NONE,
                themeChoices(), HudSettingsModel::setThemeChoice);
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

    private static MusicLyricsWidget lyrics() {
        try {
            return MuoniumPlayerExtension.getInstance().musicLyrics;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 开关改完立刻落盘：开关是离散动作，不像拖动那样每帧都在变。 */
    static void saveNow() {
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

    static final String[] ISLAND_EXPAND_TRIGGER_CHOICES = {
            "打开聊天栏自动展开", "聊天栏点击灵动岛展开"
    };

    static String islandExpandTriggerName() {
        return ISLAND_EXPAND_TRIGGER_CHOICES[HudConfig.clampInt(HudConfig.islandExpandTrigger,
                0, HudConfig.ISLAND_EXPAND_TRIGGER_MAX)];
    }

    /** String CHOICE 直写只改内存；各 UI 宿主在 setChoice 后统一保存，循环动作自行保存。 */
    static void setIslandExpandTrigger(String selected) {
        for (int i = 0; i < ISLAND_EXPAND_TRIGGER_CHOICES.length; i++) {
            if (ISLAND_EXPAND_TRIGGER_CHOICES[i].equals(selected)) {
                HudConfig.islandExpandTrigger = i;
                return;
            }
        }
    }

    private static Category[] cache;
    private static boolean gameModel;

    /**
     * 全部分类。结果被缓存：条目本身无状态（取值都走 Supplier），重复构造只是浪费。
     */
    public static Category[] categories() {
        if (cache == null || gameModel != hasGameUi()) {
            gameModel = hasGameUi();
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
                    entry.glass = true;
                    entry.unsupportedGlass = mobileHardDisabled;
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
        List<Category> categories = new ArrayList<>();
        categories.add(GeneralHudSection.create());
        categories.add(PlaybackHudSection.create());
        categories.add(DesktopLyricsHudSection.create());
        if (hasGameUi()) {
            categories.add(WorldLyricsHudSection.create());
            categories.add(IslandHudSection.create());
            categories.add(SongCardHudSection.create());
            categories.add(SpectrumHudSection.create());
        }
        categories.add(AppearanceHudSection.create());
        if (hasGameUi()) {
            categories.add(RenderingHudSection.create());
            categories.add(EntertainmentHudSection.create());
            categories.add(EnvironmentHudSection.create());
        }
        categories.add(PresetsHudSection.create());
        categories.add(PresetsHudSection.security());
        categories.add(AboutHudSection.create());
        Category[] catalog = categories.toArray(Category[]::new);
        return gameModel ? inPreferredOrder(catalog) : catalog;
    }

    /** 「版本」那一行的标签：{@code MuoniumPlayer 2.6.1 · Minecraft 26.3-fabric}。 */
    static String versionLabel() {
        String mod = UpdateChecker.currentVersion();
        String channel = UpdateChecker.channel();
        StringBuilder label = new StringBuilder("MuoniumPlayer");
        if (mod != null && !mod.isEmpty()) label.append(' ').append(mod);
        if (channel != null && !channel.isEmpty()) label.append(" · Minecraft ").append(channel);
        return label.toString();
    }

    /** 「更新」那一行的标签，跟着 UpdateChecker 的状态走。 */
    static String updateStateLabel() {
        switch (UpdateChecker.state()) {
            case UpdateChecker.STATE_UP_TO_DATE:
                return "已是最新版本";
            case UpdateChecker.STATE_OUTDATED: {
                String latest = UpdateChecker.latestVersion();
                return latest == null || latest.isEmpty() ? "有新版本" : "有新版本 " + latest;
            }
            case UpdateChecker.STATE_CHECK_FAILED:
                return "暂时无法连接更新服务器";
            default:
                return "正在检查更新…";
        }
    }

    /** 「更新」那一行的动作：有新版本就去下载页，否则（含正在检查时）发起一次重新检查。 */
    static void onUpdateAction() {
        if (UpdateChecker.state() == UpdateChecker.STATE_OUTDATED) {
            openDownloadPage();
            return;
        }
        if (!UpdateChecker.retryCheck()) showNotice("上一次检查还在跑，稍等一下再试");
    }

    /** 下载页地址由 UpdateChecker 保证是 https 且域名在白名单里。 */
    static void openDownloadPage() {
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
    static void backupCurrentSettings() {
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
            "渲染方式",
            "娱乐",          // 整活特效集中页
            "场景声学",
            "模板与缓存",
            "账号与音源",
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

    static void openAnnouncements() {
        com.muoniumplayer.compat.mc.SettingsHostAccess.openAnnouncements();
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

    static String[] blossomStyleChoices() {
        return new String[] {"经典", "Blossom"};
    }

    static void setBlossomStyle(String value) {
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
    static Entry osdAlignChoice() {
        return choice("桌面歌词对齐",
                "调整整行位置，对唱仍按左右分列",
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
    static final String[] GLASS_SCALE_CHOICES = {"原始", "一半", "四分之一"};

    static String glassScaleName(int scale) {
        if (scale <= 1) return GLASS_SCALE_CHOICES[0];
        return scale <= 2 ? GLASS_SCALE_CHOICES[1] : GLASS_SCALE_CHOICES[2];
    }

    /** 按显示名写回倍率；认不出的名字退回 2（出厂默认），不抛。 */
    static void setGlassScale(String value) {
        int scale = GLASS_SCALE_CHOICES[0].equals(value) ? 1
                : (GLASS_SCALE_CHOICES[1].equals(value) ? 2
                : (GLASS_SCALE_CHOICES[2].equals(value) ? 4 : 2));
        if (HudConfig.glassBackdropScale == scale) return;
        HudConfig.glassBackdropScale = scale;
        saveNow();
    }

    static String[] islandStyleChoices() {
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

    static void setIslandStyle(String value) {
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

    static String infoCardBackdropName() {
        int value = Math.max(0, Math.min(HudConfig.INFO_CARD_BACKDROP_MAX, HudConfig.infoCardBackdrop));
        return INFO_CARD_BACKDROP_NAMES[value];
    }

    static String[] infoCardBackdropChoices() {
        return INFO_CARD_BACKDROP_NAMES.clone();
    }

    static void setInfoCardBackdrop(String value) {
        for (int i = 0; i < INFO_CARD_BACKDROP_NAMES.length; i++) {
            if (INFO_CARD_BACKDROP_NAMES[i].equals(value)) {
                if (HudConfig.infoCardBackdrop == i) return;
                HudConfig.infoCardBackdrop = i;
                saveNow();
                return;
            }
        }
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
        NCMPlayerConfig.setNowPlayingTagsInEnglish("English".equalsIgnoreCase(value));
    }

    static String[] cacheLimitChoices() {
        int[] options = NCMPlayerConfig.MUSIC_CACHE_LIMIT_OPTIONS;
        String[] labels = new String[options.length];
        for (int i = 0; i < options.length; i++) {
            labels[i] = options[i] <= 0 ? "不限制" : options[i] + " GB";
        }
        return labels;
    }

    static void setCacheLimit(String value) {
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

    // ---------- 3D 歌词动效风格（六档单选） ----------

    static final String[] WORLD_EFFECTS = { "无", "逐词弹出", "心象", "绘光", "商籁", "花信" };

    /** 老配置异常多开时按商籁 > 绘光 > 心象 > 逐词弹出读取；新界面写入时保持互斥。 */
    static String worldEffectName() {
        if (HudConfig.worldLyricsSonnet) return WORLD_EFFECTS[4];
        if (HudConfig.worldLyricsHuiguang) return WORLD_EFFECTS[3];
        if (HudConfig.worldLyricsCadenza) return WORLD_EFFECTS[2];
        if (HudConfig.worldLyricsBlossom) return WORLD_EFFECTS[5];
        if (HudConfig.worldLyricsWordPop) return WORLD_EFFECTS[1];
        return WORLD_EFFECTS[0];
    }

    static void cycleWorldEffect() {
        for (int i = 0; i < WORLD_EFFECTS.length; i++) {
            if (WORLD_EFFECTS[i].equals(worldEffectName())) {
                setWorldEffect(WORLD_EFFECTS[(i + 1) % WORLD_EFFECTS.length]);
                return;
            }
        }
        setWorldEffect(WORLD_EFFECTS[0]);
    }

    /** 单选写入：只点亮选中的那档 —— 互斥由这里保证，不再依赖用户自己记得「别同时开」。 */
    static void setWorldEffect(String value) {
        HudConfig.worldLyricsWordPop = WORLD_EFFECTS[1].equals(value);
        HudConfig.worldLyricsCadenza = WORLD_EFFECTS[2].equals(value);
        HudConfig.worldLyricsHuiguang = WORLD_EFFECTS[3].equals(value);
        HudConfig.worldLyricsSonnet = WORLD_EFFECTS[4].equals(value);
        HudConfig.worldLyricsBlossom = WORLD_EFFECTS[5].equals(value);
        if (HudConfig.worldLyricsBlossom) HudConfig.worldLyricsModernStyle = true;
        saveNow();
    }

    // ---------- 3D 歌词出现位置（中心 + 四角 + 随机单选） ----------

    /**
     * 出现位置档位名，下标即 {@code HudConfig.worldLyricsScreenAnchor} 的取值
     * （{@code WorldLyricsState.ANCHOR_*}）：0 中心 / 1 左上 / 2 右上 / 3 左下 / 4 右下 / 5 随机。
     */
    static final String[] WORLD_ANCHORS = {"屏幕中心", "左上", "右上", "左下", "右下", "随机"};

    static final String[] WORLD_ANCHOR_HINTS = {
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

    static void cycleWorldAnchor() {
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

    static void cycleIslandSpeed() {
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
    static void cyclePlaybackFeed() {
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
    static void setPlaybackFeedChoice(String value) {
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
    static void probeExternalMedia() {
        ExternalPlayback.retryProbe();
        try {
            DownloadDynamicIsland.showExternalMedia("正在重新探测系统媒体助手", true);
        } catch (Throwable ignored) {
        }
    }

    static String[] themeChoices() {
        NCMTheme.ThemePreset[] presets = NCMTheme.ThemePreset.values();
        // 手机档跳过真玻璃主题（液态玻璃/琉璃）：下拉里根本不出现，选不到。
        java.util.ArrayList<String> names = new java.util.ArrayList<String>(presets.length);
        for (int i = 0; i < presets.length; i++) {
            if (NCMTheme.isSelectable(presets[i])) names.add(presets[i].getDisplayName());
        }
        return names.toArray(new String[0]);
    }

    static void setThemeChoice(String value) {
        for (NCMTheme.ThemePreset preset : NCMTheme.ThemePreset.values()) {
            if (preset.getDisplayName().equals(value)) {
                if (!NCMTheme.isSelectable(preset)) return;
                NCMTheme.setCurrent(preset);
                applyTheme(preset);
                return;
            }
        }
    }

    static void applyTheme(NCMTheme.ThemePreset preset) {
        DownloadDynamicIsland.showTheme(preset == null ? NCMTheme.getCurrentName() : preset.getDisplayName());
    }

    static boolean infoEnabled() { return HudVisibility.INFO.enabled(); }

    static void setInfoEnabled(boolean enabled) {
        HudVisibility.INFO.set(enabled);
        saveNow();
    }

    static boolean lyricsEnabled() { return HudVisibility.LYRICS.enabled(); }

    static void setLyricsEnabled(boolean enabled) {
        HudVisibility.LYRICS.set(enabled);
        saveNow();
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
