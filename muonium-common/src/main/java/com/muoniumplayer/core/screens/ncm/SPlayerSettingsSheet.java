package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.screens.ncm.search.SettingsSearch;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.settings.HudConfig;
import com.muoniumplayer.core.settings.HudSetting;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaClip;
import com.muoniumplayer.render.skija.SkijaShapes;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.RRect;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * SPlayer 的全局设置：盖在主界面上的应用内对话框，与 {@code SettingsContent.vue} 同一版式。
 *
 * <p>左栏是标题、搜索与分类菜单，右栏是分区标题加一列条目卡片；每张卡片左边「标签 + 说明」、
 * 右边一枚控件。它<b>不是</b>独立 Screen：和字体选择、主题调色板一样是 {@code NCMScreen} 的一层，
 * 共用主界面的主题色、字体、图标与 {@link SPlayerStyle#px} 尺寸口径。</p>
 *
 * <p>条目全部来自 {@link HudSettingsModel}（分类 → 分组 → 条目），本类只负责画和命中，
 * 不另存一份设置；读写走条目自带的 Supplier / Runnable，所以每帧都反映最新状态。</p>
 */
public final class SPlayerSettingsSheet extends NcmSheet {

    private Panel dialog, sidebar, content;
    private ScrollPanel menu, body, searchList;
    private TextFieldWidget search;
    private Panel searchResults;

    private final List<CategoryRow> menuRows = new ArrayList<>();
    private final List<AbstractWidget<?>> contentRows = new ArrayList<>();
    private final List<SettingRow> rows = new ArrayList<>();
    /** 搜索跳转后要高亮的那一条，以及高亮到期的时刻（纳秒）。 */
    private HudSettingsModel.Entry highlightKey;
    private long highlightUntil;
    /** 搜索跳转后要滚到视野中央的那一条；滚过一次就清。 */
    private HudSettingsModel.Entry scrollTarget;

    private String activeCategory = "";
    private String signature = "";
    private String displayedPage = "";

    private HudSettingsModel.Entry openChoice;
    private HudSettingsModel.Entry editingColor;
    private float colorHue, colorSaturation, colorBrightness;
    private double lastMouseX = -1e6, lastMouseY = -1e6;
    /** 有改过内存还没落盘：滑条拖动、取色器拖动途中置位，松手/关面板时统一保存。 */
    private boolean pendingSave;

    /** 本层的缩放系数；每帧从宿主宽度重算，窗口变了整层跟着等比缩放。 */
    private double unit = 1.0;
    /** 右栏这一页内容的入场起点（纳秒）：切分类或改搜索词时重记，条目从这里开始错峰滑入。 */
    private long pageEnteredAt = System.nanoTime();

    /** SPlayer 的 CSS 像素 → 逻辑单位。所有版式尺寸都走这里，不走主界面的 {@code SPlayerStyle.px}。 */
    private double u(double css) {
        return css * this.unit;
    }

    /**
     * 按缩放后的字号挑字体档。{@code SPlayerStyle} 的那几档是给主界面 1:1 用的，
     * 整层缩小后字号也跟着小，直接沿用会让字比控件还大。
     */
    /** 一档字体缓存键：半像素字号 + 粗细 + 锚点字体的版本。 */
    private static final class FontKey {
        private final int halfPixels;
        private final boolean bold;
        private final long revision;

        FontKey(int halfPixels, boolean bold, long revision) {
            this.halfPixels = halfPixels;
            this.bold = bold;
            this.revision = revision;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof FontKey that)) return false;
            return halfPixels == that.halfPixels && bold == that.bold && revision == that.revision;
        }

        @Override
        public int hashCode() {
            return java.util.Objects.hash(halfPixels, bold, revision);
        }
    }

    /** 设计字号 → 渲染器。档位不多（5 种 × 粗细 2 种 × 缩放档），整层生命周期内复用。 */
    private static final java.util.Map<FontKey, CFontRenderer> FONT_CACHE = new java.util.HashMap<>();

    /**
     * 按<b>SPlayer 的 CSS 像素</b>取一档字。
     *
     * <p>不能借用 {@link SPlayerStyle#textBase} 那一组：{@code FontManager.create(18, …)} 内部乘了
     * 0.5，{@code pf18} 实际是 9px 的字，它是和主界面 {@code UNIT = 0.6} 的版式配套用的。设置弹层在
     * 窗口放得下时是 1:1 的，拿 9px 的字去填 16px 的位置，就是「字又细又小、卡片里空荡荡」。</p>
     *
     * <p>这里用 {@link CFontRenderer#deriveAtSize} 从当前正文字体族派生出精确字号的档：主字体、
     * 回退链、字距、假粗设置全部沿用，用户换了界面字体，弹层也跟着换。</p>
     */
    private static CFontRenderer font(double scaledSize, boolean bold) {
        CFontRenderer anchor = bold ? FontManager.pf16bold : FontManager.pf16;
        if (anchor == null) return bold ? SPlayerStyle.textBase(true) : SPlayerStyle.textBase(false);
        // 半像素对齐：窗口拖动时 unit 连续变化，不对齐的话每一帧都是一个新键，缓存无限长。
        long key = Math.round(scaledSize * 2.0);
        // 用户换界面字体时 FontManager 是原地 retarget 那几档 pf*，metricsRevision 随之变化：
        // 带上它当键的一部分，换字体后派生档才会跟着重建，而不是继续画旧字体。
        FontKey cacheKey = new FontKey((int) key, bold, anchor.metricsRevision());
        CFontRenderer cached = FONT_CACHE.get(cacheKey);
        if (cached != null) return cached;
        CFontRenderer made = anchor.deriveAtSize(key * .5f);
        FONT_CACHE.put(cacheKey, made);
        return made;
    }

    @Override
    public void onInit() {
        beginPage();
        // 骨架延到第一帧再建：onInit 时宿主还没给出边界（getWidth()==0），
        // 那一刻算出来的缩放系数和对话框宽度都是错的，而 sheet() 的宽度一旦定下就不再变。
    }

    public void handleEscape() {
        if (this.openChoice != null) {
            this.openChoice = null;
            return;
        }
        if (this.editingColor != null) {
            closeColorEditor();
            return;
        }
        // 数值框正在输入时，Esc 的意思是「不要刚才输的」，不是关掉整个设置。
        // 输入框自己会把 Esc 放行上来（TextFieldWidget 不吃 ESC），所以一定会走到这里。
        if (editingSlider != null) {
            editingSlider.cancelEdit();
            return;
        }
        dispose();
    }

    /** 宿主要关掉整层：把拖动途中只改了内存的值落盘，再收起浮层。 */
    public void flush() {
        this.openChoice = null;
        this.editingColor = null;
        this.colorDragChannel = COLOR_DRAG_NONE;
        // 输到一半的数值：按「失焦即提交」处理，别把草稿丢掉。
        if (editingSlider != null) editingSlider.commitEdit();
        commit();
    }

    /** 当前正在输入数值的滑块控件；没有则为 null。同一时刻至多一个。 */
    private SliderControl editingSlider;

    /**
     * 有滑块进入/退出编辑时同步登记；换人了就把上一个按「点到框外」提交掉。
     * 面板靠这一个引用做三件事：Esc 回滚、点到别处提交、关闭时提交。
     */
    private void editingSlider(SliderControl control) {
        if (editingSlider != null && editingSlider != control) editingSlider.commitEdit();
        editingSlider = control;
    }

    /**
     * 什么时候可以回收这一层：按 SPlayer 的 {@code dialog-out}（150ms）算，而不是基类那条瀑布。
     * 基类的 {@code clock} 仍在走，但 {@code presentation} 已被 {@link #dialogClock} 覆盖，
     * 它走到哪儿都不影响画面；这里只认自己的时钟。
     */
    @Override
    public boolean shouldClose() {
        return closing && dialogClock.gone();
    }

    /**
     * SPlayer 的对话框进出时钟：{@code dialog-in} 200ms {@code cubic-bezier(0.16, 1, 0.3, 1)}，
     * {@code dialog-out} 150ms {@code ease-in}。中途反向时从当前进度原路折回，不跳变。
     */
    private static final class DialogClock {
        /** 开度的时间参数：0 全关，1 全开。方向切换时它保持连续，画面不会跳。 */
        private double t;
        private long stamp;

        double tick(boolean closing) {
            long now = SPlayerSettingsMotion.now();
            double frameMs = stamp == 0L ? 0.0 : (now - stamp) / 1_000_000.0;
            stamp = now;
            frameMs = Math.max(0.0, Math.min(50.0, frameMs));
            double ms = closing ? SPlayerSettingsMotion.DIALOG_OUT_MS : SPlayerSettingsMotion.DIALOG_IN_MS;
            t = closing ? Math.max(0.0, t - frameMs / ms) : Math.min(1.0, t + frameMs / ms);
            // 进场走 dialog-in 的 expo；退场是它的镜像（dialog-out 的 keyframes 反着写，配 ease-in）。
            double shown = closing ? 1.0 - SPlayerSettingsMotion.EASE_IN.at(1.0 - t)
                    : SPlayerSettingsMotion.EXPO.at(t);
            return shown;
        }

        boolean gone() {
            return t <= 0.0;
        }
    }

    // ──────────────────────────── 左栏 ────────────────────────────

    private void buildSidebar() {
        sidebar = new Panel() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                // SPlayer：bg-surface-panel p-5。
                SPlayerStyle.fill(dialog.getX(), dialog.getY(), sidebar.getWidth(), sidebar.getHeight(),
                        0, SPlayerStyle.a(SPlayerSettingsPalette.panel(), 1.0, dialog.getAlpha()));
            }
        };
        contentHost.addChild(sidebar);
        sidebar.setClickable(false);
        sidebar.setBeforeRenderCallback(() ->
                sidebar.setBounds(u(SPlayerSettingsGeometry.SIDEBAR), dialog.getHeight()));

        // 标题块：h2 text-2xl font-bold + mb-1，p text-sm mb-5，都在 px-1 里。
        // 用墨迹带定位而不是 LabelWidget 的行盒：行盒含 ascent/descent，24px 的标题会整体偏下。
        AbstractWidget<?> heading = new Heading();
        sidebar.addChild(heading);
        // 标题行里有「编辑 HUD」按钮，所以它必须是一块真的可点区域：原来 1×1 且不可点，
        // 结果是按钮画出来但永远收不到点击。命中区覆盖左栏顶部（标题 + 副标题），
        // 向下不越过搜索框。
        heading.setClickable(true);
        heading.setBeforeRenderCallback(() -> heading
                .setBounds(u(SPlayerSettingsGeometry.SIDEBAR), u(SPlayerSettingsGeometry.TITLE_HIT_HEIGHT))
                .setPosition(0, 0));

        buildSearch();
        buildMenu();
        buildSearchResults();
        buildFooter();
    }

    /** 左栏顶部那两行：{@code h2 text-2xl font-bold} 与 {@code p text-sm}。 */
    private final class Heading extends AbstractWidget<Heading> {
        /** 「编辑 HUD」按钮：整条标题行右侧的胶囊，进出场与标题同步淡入。 */
        private final SPlayerSettingsMotion.Tween hover =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.CARD_MS, SPlayerSettingsMotion.EASE_OUT);
        /**
         * 本帧按钮矩形，<b>相对本组件原点</b>（{@code x, y, w, h}）。
         *
         * <p>点击回调收到的是相对坐标（框架传 {@code mouseX - child.getX()}），所以命中判定必须用
         * 这一份；绘制要的是屏幕坐标，用 {@code dialog.getX()/Y() + 本矩形}。两件事分开算，
         * 不能像以前那样拿屏幕坐标去比相对坐标。</p>
         */
        private double[] buttonLocal;
        private boolean buttonVisible;

        Heading() {
            setClickable(true);
            setOnClickCallback((x, y, button) -> {
                // 只有落在按钮上才算：标题行其它地方点了什么也不该发生。
                if (button != 0 || !buttonVisible || buttonLocal == null) return false;
                double bx = buttonLocal[0], by = buttonLocal[1], bw = buttonLocal[2], bh = buttonLocal[3];
                if (x < bx || x > bx + bw || y < by || y > by + bh) return false;
                com.muoniumplayer.compat.mc.SettingsHostAccess.openHudStudio();
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = dialog.getAlpha();
            double x = dialog.getX() + u(SPlayerSettingsGeometry.PAD + 1);
            SPlayerStyle.text(font(u(24), true), "设置", x,
                    dialog.getY() + u(SPlayerSettingsGeometry.TITLE_CENTER_Y),
                    u(200), SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), 1.0, alpha));
            SPlayerStyle.text(font(u(14), false), "调整您的专属配置", x,
                    dialog.getY() + u(SPlayerSettingsGeometry.SUBTITLE_CENTER_Y),
                    u(220), SPlayerStyle.a(SPlayerSettingsPalette.onSurfaceVariant(), .80, alpha));

            // 「编辑 HUD」：SPlayer 的标题行右侧动作。进全屏 HUD 工作室（拖动 / 滚轮缩放 / 眼睛开关）。
            // 用左右两栏的分界作为右端，按钮压在左栏标题区里，不与右栏的卡片打架。
            double buttonH = u(28);
            double padX = u(12);
            com.muoniumplayer.core.rendering.font.CFontRenderer label = font(u(12), true);
            double textW = label.getStringWidthD("编辑 HUD");
            double buttonW = textW + padX * 2 + u(18);
            // 本地坐标：本组件原点就在左栏左上角（内容宿主与左栏都摆在对话框原点）。
            double localX = u(SPlayerSettingsGeometry.SIDEBAR) - u(SPlayerSettingsGeometry.PAD) - buttonW;
            double localY = u(SPlayerSettingsGeometry.TITLE_CENTER_Y) - buttonH * .5;
            buttonLocal = new double[] {localX, localY, buttonW, buttonH};
            buttonVisible = true;
            double bx = dialog.getX() + localX;
            double by = dialog.getY() + localY;
            boolean inside = mouseX >= bx && mouseX <= bx + buttonW && mouseY >= by && mouseY <= by + buttonH;
            double lit = hover.update(inside ? 1 : 0, SPlayerSettingsMotion.now());
            SPlayerStyle.fill(bx, by, buttonW, buttonH, buttonH * .5,
                    SPlayerStyle.a(SPlayerStyle.primary(), .10 + .10 * lit, alpha));
            SPlayerStyle.stroke(bx, by, buttonW, buttonH, buttonH * .5, SPlayerStyle.px(1),
                    SPlayerStyle.a(SPlayerStyle.primary(), .35 + .25 * lit, alpha));
            if (com.muoniumplayer.core.rendering.SPlayerIcons.has(com.muoniumplayer.core.rendering.SPlayerIcons.SLIDERS)) {
                com.muoniumplayer.core.rendering.SPlayerIcons.draw(
                        com.muoniumplayer.core.rendering.SPlayerIcons.SLIDERS,
                        bx + padX + u(4), by + buttonH * .5, u(12),
                        SPlayerStyle.a(SPlayerStyle.primary(), .95, alpha));
            }
            SPlayerStyle.text(label, "编辑 HUD",
                    bx + padX + u(16), by + buttonH * .5, textW + u(4),
                    SPlayerStyle.a(SPlayerStyle.primary(), .95, alpha));
        }
    }

    /** 搜索框：{@code SInput}，34px 高，聚焦时主色描边。 */
    private void buildSearch() {
        RoundedRectWidget box = new RoundedRectWidget();
        sidebar.addChild(box);
        box.setRadius(u(SPlayerSettingsGeometry.RADIUS_LG));
        box.setShouldOverrideMouseCursor(true);
        box.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            search.setFocused(true);
            return true;
        });
        box.setBeforeRenderCallback(() -> {
            focusT = focusTween.update(search != null && search.isFocused() ? 1 : 0, SPlayerSettingsMotion.now());
            box.setBounds(u(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2),
                    u(SPlayerSettingsGeometry.SEARCH_HEIGHT));
            box.setPosition(u(SPlayerSettingsGeometry.PAD), u(SPlayerSettingsGeometry.SEARCH_TOP));
            // SInput：未聚焦 bg-on-surface/3 + border-on-surface/15；
            // 聚焦 bg-on-surface/8 + border-primary + ring-2 ring-primary/20。过渡 250ms。
            box.setColor(SPlayerSettingsPalette.onSurface());
            box.setFillAlpha((float) (.03 + .05 * focusT));
            // ring-2 ring-primary/20：贴着描边外面一圈 2px 的柔光，只在聚焦时出现。
            box.setAlpha(1f);
            if (focusT > .003) {
                SPlayerStyle.stroke(box.getX() - u(2), box.getY() - u(2), box.getWidth() + u(4),
                        box.getHeight() + u(4), u(SPlayerSettingsGeometry.RADIUS_LG) + u(2), u(2),
                        SPlayerStyle.a(SPlayerStyle.primary(), .20 * focusT, getAlpha()));
            }
        });
        stroke(box, u(SPlayerSettingsGeometry.RADIUS_LG),
                () -> SPlayerStyle.mix(SPlayerSettingsPalette.onSurface(), SPlayerStyle.primary(), focusT),
                () -> .15 + .85 * focusT);

        SearchIcon icon = new SearchIcon();
        sidebar.addChild(icon);
        icon.setClickable(false);
        icon.setBeforeRenderCallback(() -> icon
                .setBounds(u(14), u(14))
                .setPosition(u(SPlayerSettingsGeometry.PAD + 12),
                        u(SPlayerSettingsGeometry.SEARCH_TOP) + (u(SPlayerSettingsGeometry.SEARCH_HEIGHT) - u(14)) * .5));

        search = new TextFieldWidget(font(u(14), false));
        sidebar.addChild(search);
        // SPlayer 的设置打开时搜索框不自动聚焦：灰描边、无光环，点进去才亮（聚焦过渡 250ms）。
        search.setEnabled(true).setFocused(false).drawUnderline(false);
        search.setPlaceholder("搜索设置项...");
        search.setBeforeRenderCallback(() -> {
            search.setBounds(u(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2 - 50),
                    u(20));
            search.setPosition(u(SPlayerSettingsGeometry.PAD + 36),
                    u(SPlayerSettingsGeometry.SEARCH_TOP) + u(7));
            search.setColor(SPlayerSettingsPalette.onSurface());
            search.setDisabledTextColor(SPlayerStyle.a(SPlayerSettingsPalette.onSurfaceVariant(), .50));
        });
    }

    /** 搜索框聚焦进度（SInput 的 {@code transition 250ms}）。 */
    private double focusT;
    private final SPlayerSettingsMotion.Tween focusTween =
            new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.FIELD_MS, SPlayerSettingsMotion.EASE_OUT);

    private void buildMenu() {
        menu = new ScrollPanel();
        sidebar.addChild(menu);
        menu.setSpacing(u(SPlayerSettingsGeometry.MENU_GAP))
                .setScrollStrength(30)
                .setAlignment(ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL);
        menu.setBeforeRenderCallback(() -> {
            double top = u(SPlayerSettingsGeometry.MENU_TOP);
            // 左栏是 w-70 p-5：内容宽 280 - 40 = 240。SMenu 的行自带 px-3，所以行宽就是 240。
            // SPlayer 给菜单滚动区加了 -mr-5 pr-5（给稳定滚动槽让位），这里滚动条画在视口外，不需要。
            menu.setBounds(u(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2),
                    Math.max(1, sidebar.getHeight() - top - u(SPlayerSettingsGeometry.MENU_BOTTOM_RESERVE)));
            menu.setPosition(u(SPlayerSettingsGeometry.PAD), top);
            // 显隐与淡出由弹层的 onRender 设置（理由同搜索结果浮层）。
        });
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            CategoryRow row = new CategoryRow(category);
            menu.addChild(row);
            menuRows.add(row);
        }
    }

    private void buildSearchResults() {
        searchResults = new Panel();
        sidebar.addChild(searchResults);
        searchResults.setClickable(false);
        // 显隐与过渡（位移、透明度）不在这里设：隐藏的控件不渲染，也就永远不会再跑这个回调，
        // 写在这里的 setHidden(true) 会把浮层锁死。它们由弹层的 onRender 每帧设置，见 applySearchSwap()。
        searchResults.setBeforeRenderCallback(() -> {
            searchResults.setBounds(sidebar.getWidth(), sidebar.getHeight());
        });

        RoundedRectWidget plate = new RoundedRectWidget();
        searchResults.addChild(plate);
        plate.setRadius(u(SPlayerSettingsGeometry.RADIUS_LG));
        plate.setBeforeRenderCallback(() -> {
            // 搜索结果浮层：absolute top-full mt-2（搜索框下 8px），max-h = calc(75vh - 220px)，
            // bg-surface-bright + border-outline-variant/80 + p-1 + shadow。
            double top = u(SPlayerSettingsGeometry.SEARCH_TOP + SPlayerSettingsGeometry.SEARCH_HEIGHT + 8);
            plate.setBounds(u(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2),
                    Math.max(1, Math.min(u(SPlayerSettingsGeometry.DESIGN_HEIGHT - 220),
                            sidebar.getHeight() - top - u(SPlayerSettingsGeometry.PAD))));
            plate.setPosition(u(SPlayerSettingsGeometry.PAD), top);
            plate.setColor(SPlayerSettingsPalette.bright());
        });
        stroke(plate, u(SPlayerSettingsGeometry.RADIUS_LG),
                () -> SPlayerSettingsPalette.outlineVariant(), () -> .80);

        searchList = new ScrollPanel();
        searchResults.addChild(searchList);
        searchList.setSpacing(2).setScrollStrength(30)
                .setAlignment(ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL);
        searchList.setBeforeRenderCallback(() -> {
            searchList.setBounds(u(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2 - 8),
                    Math.max(1, plate.getHeight() - u(8)));
            // 列表在底板（plate）里再缩进 p-1。位置是「相对浮层」的，用底板回调里的同一组常量来算：
            // 底板在 (PAD, top)，列表再各加 4。只写 (4, 4) 的话列表会贴到浮层顶部 —— 正好压在搜索框上；
            // 而读 plate.getX()/getY() 是错的：那是屏幕绝对坐标，再塞给 setPosition 就会把列表甩出侧栏。
            double top = u(SPlayerSettingsGeometry.SEARCH_TOP + SPlayerSettingsGeometry.SEARCH_HEIGHT + 8);
            searchList.setPosition(u(SPlayerSettingsGeometry.PAD) + u(4), top + u(4));
        });
    }

    private void buildFooter() {
        // SButton variant="text" size="tiny"：h-6 px-1.5 text-xs，图标 size-3.5（14px）。
        SPlayerButton repo = SPlayerButton.pill(SPlayerIcons.GLOBE, "MuoniumPlayer", SPlayerButton.Variant.GHOST);
        sidebar.addChild(repo);
        repo.font(font(u(12), false)).iconSize(u(14));
        Tag version = new Tag("v" + com.muoniumplayer.core.MuoniumPlayerExtension.VERSION);
        sidebar.addChild(version);
        // 两个控件的位置在同一次布局里算：Tag 要贴在仓库名右侧，而仓库名的宽度
        // 只有它自己的 beforeRender 跑过才有值——分开挂回调时 Tag 读到的还是 0，于是叠在一起。
        double[] repoWidth = {0};
        repo.setBeforeRenderCallback(() -> {
            // 底部行：pt-4 px-1 items-center gap-1，整行贴 p-5 的下沿。
            repoWidth[0] = u(6) + repo.preferredWidth(u(24));
            repo.setBounds(repoWidth[0], u(24))
                    .setPosition(u(SPlayerSettingsGeometry.PAD),
                            sidebar.getHeight() - u(SPlayerSettingsGeometry.FOOTER_BOTTOM) - u(24));
        });
        version.setBeforeRenderCallback(() -> version
                .setBounds(version.preferredWidth(), u(16))
                .setPosition(u(SPlayerSettingsGeometry.PAD) + repoWidth[0] + u(4),
                        sidebar.getHeight() - u(SPlayerSettingsGeometry.FOOTER_BOTTOM) - u(20)));
    }

    // ──────────────────────────── 右栏 ────────────────────────────

    /** 对话框当前的缩放（0.96 → 1），由 {@link #restageDialog} 每帧写、变换回调读。 */
    private double dialogScale = 1.0;
    /**
     * 对话框自己的进出时钟：SPlayer 的 {@code dialog-in} 是 200ms、{@code dialog-out} 是 150ms，
     * 而 {@link NcmSheet} 基类那条瀑布是 1150/750ms 再除以界面速度倍率（默认档约 383/250ms）。
     * 那条是给「底板 → 页眉 → 卡片 → 页脚」分层到场用的；设置弹层只有一块板子缩放淡入，
     * 沿用它会比原版慢近一倍，读起来就是「拖」。这里每帧在 {@code super.onRender} 之后
     * 覆盖 {@code presentation}，同帧所有子节点读到的就是这条时钟的值。
     */
    private final DialogClock dialogClock = new DialogClock();
    /** 遮罩进场进度（overlay-in 200ms / overlay-out 150ms），和对话框那条不是同一条曲线。 */
    private double overlay;
    private double overlayFrom;
    private long overlayStamp;
    private boolean overlayWasClosing;
    private SPlayerButton closeButton;
    /**
     * 对话框里装左栏与右栏的容器，带 {@code rounded-xl} 圆角裁剪（{@code SDialog} 的 overflow-hidden）。
     * 底板和阴影留在裁剪外，关闭按钮与描边叠在裁剪之上。
     */
    private Panel contentHost;

    /**
     * 把对话框的进场从「上浮 14px」换成 SPlayer 的 {@code dialog-in}：{@code scale 0.96 → 1} + 淡入。
     *
     * <p>进出场进度仍用基类那条时钟（{@code presentation}）：它和 {@code closing} / {@code shouldClose()}
     * 是同一套，另起一条时钟会出现「基类还没回收、这里已经透明」的空壳帧。
     * 只换这一个实例的定位回调，不动其它浮层共用的基类。</p>
     */
    private void restageDialog() {
        // sheet() 的底板按播放器主题取色；SPlayer 的对话框是 surface-alt + outline-variant/30 的
        // 中性面板。它是 dialog 的第二个子节点（第一个是阴影），直接改它的取色回调。
        if (dialog.getChildren().size() > 1 && dialog.getChildren().get(1) instanceof RoundedRectWidget plate) {
            plate.setBeforeRenderCallback(() -> {
                plate.setMargin(0);
                // SDialog 是 rounded-xl（12px），sheet() 默认的 10 换掉。
                plate.setRadius(u(SPlayerSettingsGeometry.RADIUS_XL));
                plate.setColor(SPlayerSettingsPalette.surfaceAlt());
                plate.setFillAlpha(1f);
            });
            // sheet() 给底板挂的那圈描边是播放器 PRIMARY_TEXT/10，圆角也锁在 10；
            // 隐藏它，由 restageDialog 的回调按 SPlayer 的 outline-variant/30 + rounded-xl 自己画。
            if (!plate.getChildren().isEmpty()) plate.getChildren().get(0).setHidden(true);
        }
        contentHost = new Panel() {
            @Override
            protected void beforeRenderChildren(double mouseX, double mouseY) {
                // 这套框架不做矩阵平移，控件一律用屏幕绝对坐标绘制；只有 dialog 的缩放
                // （0.96→1）在矩阵栈上，所以形状要按 dialog 的绝对位置登记，圆角跟着一起缩。
                SkijaClip.beginClip(() -> {
                    double radius = u(SPlayerSettingsGeometry.RADIUS_XL);
                    SkijaShapes.roundedRect(dialog.getX(), dialog.getY(), dialog.getWidth(), dialog.getHeight(),
                            radius, 0xFF000000);
                });
            }

            @Override
            protected void afterRenderChildren(double mouseX, double mouseY) {
                SkijaClip.endClip();
            }
        };
        contentHost.setClickable(false);
        contentHost.setBeforeRenderCallback(() -> contentHost
                .setBounds(Math.max(1, dialog.getWidth()), Math.max(1, dialog.getHeight()))
                .setPosition(0, 0));
        dialog.addChild(contentHost);
        // 遮罩：sheet() 默认写成 presentation * .40；SPlayer 的 overlay-in 是独立的 200ms ease-out，
        // 关闭时 overlay-out 150ms ease-in，比对话框先走完。
        if (!getChildren().isEmpty() && getChildren().get(0) instanceof com.muoniumplayer.core.rendering.ui.widgets.RectWidget mask) {
            mask.setBeforeRenderCallback(() -> {
                mask.setMargin(0);
                long now = SPlayerSettingsMotion.now();
                boolean closingNow = closing;
                if (closingNow != overlayWasClosing || overlayStamp == 0) {
                    overlayWasClosing = closingNow;
                    overlayStamp = now;
                    overlayFrom = overlay;
                }
                double ms = closingNow ? SPlayerSettingsMotion.OVERLAY_OUT_MS : SPlayerSettingsMotion.OVERLAY_IN_MS;
                double t = (now - overlayStamp) / 1_000_000.0 / ms;
                TransitionCurveCache.CachedBezier curve = closingNow ? SPlayerSettingsMotion.EASE_IN : SPlayerSettingsMotion.EASE_OUT;
                overlay = overlayFrom + ((closingNow ? 0 : 1) - overlayFrom) * curve.at(Math.max(0, Math.min(1, t)));
                mask.setAlpha((float) (overlay * .40));
            });
        }
        dialog.setTransformations(() -> {
            if (dialogScale >= .9995) return;
            double cx = dialog.getX() + dialog.getWidth() * .5, cy = dialog.getY() + dialog.getHeight() * .5;
            SkijaGfx.translate(cx, cy);
            SkijaGfx.scale(dialogScale, dialogScale);
            SkijaGfx.translate(-cx, -cy);
        });
        dialog.setBeforeRenderCallback(() -> {
            double width = SPlayerSettingsGeometry.dialogWidth(getWidth());
            double height = Math.max(1, Math.min(u(SPlayerSettingsGeometry.DESIGN_HEIGHT), getHeight() - 24));
            dialog.setBounds(width, height);
            dialogScale = .96 + .04 * presentation;
            dialog.setAlpha((float) presentation);
            dialog.setPosition(getWidth() * .5 - width * .5, getHeight() * .5 - height * .5);
        });
    }

    private void ensureContent() {
        if (body != null) return;
        body = new ScrollPanel();
        // 右栏内容直接是 dialog 的子节点：滚动区自己会裁视口，左栏底和右栏底各画各的矩形。
        // 「圆角」由本层的 beforeRenderChildren/afterRenderChildren 统一裁（见 onRender）。
        content = new Panel();
        content.setClickable(false);
        content.setBeforeRenderCallback(() -> {
            double left = u(SPlayerSettingsGeometry.SIDEBAR);
            content.setBounds(Math.max(1, dialog.getWidth() - left), dialog.getHeight());
            content.setPosition(left, 0);
            // SPlayer：bg-surface py-6 px-8。
            SPlayerStyle.fill(dialog.getX() + left, dialog.getY(),
                    content.getWidth(), content.getHeight(), 0,
                    SPlayerStyle.a(SPlayerSettingsPalette.surface(), 1.0, dialog.getAlpha()));
        });
        contentHost.addChild(content);
        content.addChild(body);
        // 条目卡之间 gap-2.5（10px）。分区头自己的高度里已经含了上下留白，所以它参与同样的间距。
        // 滚动条画在视口外侧（scrollbar-gutter:stable 那条细灰条），不占右栏内容宽。
        body.setSpacing(u(SPlayerSettingsGeometry.ROW_GAP)).setScrollStrength(40);
        body.setAlignment(ScrollPanel.Alignment.VERTICAL);
        body.setBeforeRenderCallback(() -> {
            body.setBounds(Math.max(1, content.getWidth() - u(SPlayerSettingsGeometry.CONTENT_X) * 2),
                    Math.max(1, content.getHeight() - u(SPlayerSettingsGeometry.CONTENT_TOP) * 2));
            body.setPosition(u(SPlayerSettingsGeometry.CONTENT_X),
                    u(SPlayerSettingsGeometry.CONTENT_TOP));
            // SPlayer：切分类时整块走 animate-fade-in（150ms ease-out），条目再在它上面叠 slide-in-item。
            body.setAlpha((float) pageAlpha());
        });

        // SDialog 的关闭按钮：absolute top-3 right-3，SButton ghost small circle。
        closeButton = SPlayerButton.icon(SPlayerIcons.CLOSE, SPlayerButton.Variant.GHOST);
        dialog.addChild(closeButton);
        // 取色弹层里的 HEX 输入框：挂在对话框上、画在内容之上；不编辑时是隐藏的。
        hexField.setHidden(true);
        dialog.addChild(hexField);
        closeButton.iconSize(u(16));
        closeButton.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            dispose();
            return true;
        });
        closeButton.setBeforeRenderCallback(() -> closeButton
                .setBounds(u(30), u(30))
                .setPosition(dialog.getWidth() - u(12) - u(30), u(12)));

        // 描边画在裁剪外、压在内容之上：border-outline-variant/30 贴着 rounded-xl 的内沿。
        final AbstractWidget<?> outline = new DialogOutline();
        dialog.addChild(outline);
        outline.setClickable(false);
        outline.setBeforeRenderCallback(() -> {
            outline.setMargin(0);
            outline.setBounds(dialog.getWidth(), dialog.getHeight());
            outline.setPosition(0, 0);
        });
    }

    /** 压在内容之上的 {@code border-outline-variant/30}，圆角与 {@code rounded-xl} 的裁剪对齐。 */
    private final class DialogOutline extends AbstractWidget<DialogOutline> {
        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerStyle.stroke(dialog.getX(), dialog.getY(), dialog.getWidth(), dialog.getHeight(),
                    u(SPlayerSettingsGeometry.RADIUS_XL), u(1),
                    SPlayerStyle.a(SPlayerSettingsPalette.outlineVariant(), .30, getAlpha()));
        }
    }

    // ──────────────────────────── 每帧同步 ────────────────────────────

    @Override
    public void onRender(double mouseX, double mouseY) {
        super.onRender(mouseX, mouseY);
        presentation = dialogClock.tick(closing);
        // 窗口尺寸变了，整层的缩放系数跟着变；版式都读 u()，下一帧自然重排。
        this.unit = SPlayerSettingsGeometry.unit(getWidth());
        this.lastMouseX = mouseX;
        this.lastMouseY = mouseY;
        advanceSearchSwap();
        applySearchSwap();
        if (dialog == null) {
            if (getWidth() <= 1 || getHeight() <= 1) return;
            // SPlayer：width=min(1024px, 100vw-40px)、height=75vh（封顶 600px），都经本层缩放折成逻辑单位。
            dialog = sheet(SPlayerSettingsGeometry.dialogWidth(getWidth()),
                    () -> u(SPlayerSettingsGeometry.DESIGN_HEIGHT));
            restageDialog();
            buildSidebar();
        }
        ensureContent();
        // 取色器：按住期间每帧跟随指针，松手落盘。
        if (colorDragChannel >= 0) {
            if (!Mouse.isButtonDown(0)) {
                colorDragChannel = COLOR_DRAG_NONE;
                commit();
            } else if (editingColor != null) {
                applyColorFromMouse(mouseX, mouseY);
            }
        }
        // HEX 框失焦（点到别处）= 提交，与 SInput 的 update-on="blur" 一致。
        if (hexEditing && !hexField.isFocused()) commitHex();
        syncRows();
    }

    private String query() {
        return search == null ? "" : normalize(search.getText());
    }

    /**
     * 搜索结果浮层是否激活：输入框聚焦且有关键词（SPlayer：{@code isFocused && query}）。
     * 失焦后延迟 {@link #SEARCH_BLUR_GRACE_MS} 再收起，让结果行的按下事件先于失焦触发。
     */
    private boolean searchActive() {
        if (query().isEmpty()) return false;
        if (search.isFocused()) {
            searchBlurredAt = 0L;
            return true;
        }
        if (searchBlurredAt == 0L) searchBlurredAt = SPlayerSettingsMotion.now();
        return SPlayerSettingsMotion.now() - searchBlurredAt < SEARCH_BLUR_GRACE_MS * 1_000_000L;
    }

    /** SPlayer：{@code handleBlur → setTimeout(() => isFocused = false, 150)}。 */
    private static final long SEARCH_BLUR_GRACE_MS = 150;
    private long searchBlurredAt;

    /** 菜单与搜索结果浮层共用的那一条交叉过渡进度：0 = 菜单，1 = 结果浮层。 */
    private double searchSwap;
    private long searchSwapStamp;
    private double searchSwapFrom;
    private boolean searchSwapWasActive = true;

    /**
     * 推进「菜单 ⇄ 搜索结果」的过渡。菜单是 {@code fade} 150ms；结果浮层进 200ms ease-out
     * （上移 4px + 淡入）、收起 150ms ease-in —— 两条曲线不同，所以按方向各取各的。
     */
    private void advanceSearchSwap() {
        boolean active = searchActive();
        long now = SPlayerSettingsMotion.now();
        if (active != searchSwapWasActive || searchSwapStamp == 0) {
            searchSwapWasActive = active;
            searchSwapStamp = now;
            searchSwapFrom = searchSwap;
        }
        double ms = active ? SPlayerSettingsMotion.POPOVER_IN_MS : SPlayerSettingsMotion.POPOVER_OUT_MS;
        TransitionCurveCache.CachedBezier curve = active
                ? SPlayerSettingsMotion.EASE_OUT : SPlayerSettingsMotion.EASE_IN;
        double t = Math.max(0, Math.min(1, (now - searchSwapStamp) / 1_000_000.0 / ms));
        searchSwap = searchSwapFrom + ((active ? 1 : 0) - searchSwapFrom) * curve.at(t);
    }

    /**
     * 把「菜单 ⇄ 搜索结果」的过渡进度落到两个容器上：谁显示、淡到多少、浮层上移多少。
     *
     * <p>必须放在弹层自己的 {@link #onRender} 里，紧跟 {@link #advanceSearchSwap()}，赶在子树渲染之前。
     * 原先这几句分别写在两个容器<b>自己的</b> beforeRender 回调里 —— 而隐藏的控件不渲染、也就不跑
     * 回调：浮层第一次被判为「隐藏」之后就再也没人能把它放开，搜索结果永远出不来。
     * 菜单同理：被搜索隐藏之后就回不到分类列表。</p>
     */
    private void applySearchSwap() {
        boolean results = searchSwap > .001, menu = searchSwap < .999;
        if (this.menu != null) {
            // Transition name="fade"：淡出期间仍然可渲染，透明度归零才真正收起。
            this.menu.setHidden(!menu);
            this.menu.setAlpha((float) (1 - searchSwap));
        }
        if (searchResults != null) {
            searchResults.setHidden(!results);
            // 进场：opacity 0→1 + translateY(-4px)→0。
            searchResults.setPosition(0, -u(4) * (1 - searchSwap));
            searchResults.setAlpha((float) searchSwap);
        }
        if (searchList != null) searchList.setHidden(!results);
    }

    /** 归一化只有一份规则，放在 {@link SettingsSearch} 里；缓存签名与「是否有查询」都走它。 */
    static String normalize(String text) {
        return SettingsSearch.normalize(text);
    }

    /** 分类、搜索词、可见性都没变就不重建：右栏那几十张卡每帧 new 一遍是白花钱。 */
    private void syncRows() {
        if (activeCategory.isEmpty()) {
            HudSettingsModel.Category[] all = HudSettingsModel.categories();
            if (all.length > 0) activeCategory = all[0].title;
        }
        String page = activeCategory + "\u0000" + query();
        String next = page + "\u0000" + visibleSignature();
        if (next.equals(signature)) return;
        signature = next;
        boolean navigate = !page.equals(displayedPage) || scrollTarget != null;
        displayedPage = page;
        rebuild(navigate);
    }

    private String visibleSignature() {
        StringBuilder out = new StringBuilder();
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            for (HudSettingsModel.Group group : category.groups) {
                for (HudSettingsModel.Entry entry : group.entries) {
                    out.append(entry.isVisible() ? '1' : '0');
                }
            }
        }
        return out.toString();
    }

    private void rebuild(boolean navigate) {
        // 联动显隐时复用仍在原页的控件，保留开关补间、编辑草稿和滚动位置。
        var retained = new java.util.IdentityHashMap<HudSettingsModel.Entry, SettingRow>();
        if (!navigate) {
            for (SettingRow row : rows) retained.put(row.entry, row);
        }
        for (AbstractWidget<?> row : contentRows) row.clearViewportHover();
        body.getChildren().clear();
        searchList.getChildren().clear();
        contentRows.clear();
        rows.clear();
        // 这一页内容从现在起错峰滑入（SPlayer：:key="activeCategory.id" 让整块重新走 fade-in + 逐项 slide-in）。
        if (navigate) pageEnteredAt = SPlayerSettingsMotion.now();

        String q = query();
        if (q.isEmpty()) {
            int index = 0;
            boolean firstSection = true;
            for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
                if (!category.title.equals(activeCategory)) continue;
                for (HudSettingsModel.Group group : category.groups) {
                    List<HudSettingsModel.Entry> visible = new ArrayList<>();
                    for (HudSettingsModel.Entry entry : group.entries) {
                        if (entry.isVisible()) visible.add(entry);
                    }
                    if (visible.isEmpty()) continue;
                    // 分区之间 mb-8（32px）：滚动区自己有 10px 间距，这里再补 22px。
                    if (!firstSection) {
                        body.addChild(new Gap(u(SPlayerSettingsGeometry.SECTION_GAP
                                - SPlayerSettingsGeometry.ROW_GAP)));
                    }
                    firstSection = false;
                    SectionHead head = new SectionHead(group, index);
                    body.addChild(head);
                    contentRows.add(head);
                    index++;
                    for (HudSettingsModel.Entry entry : visible) {
                        SettingRow row = retained.remove(entry);
                        if (row == null) row = new SettingRow(entry, category, group, index);
                        row.index = index++;
                        body.addChild(row);
                        contentRows.add(row);
                        rows.add(row);
                    }
                }
                break;
            }
        } else {
            // 把所有条目摊平成纯文本文档，交给 SettingsSearch 匹配并按相关度排序。
            // documents 与 entries 同下标：命中里的 index 两边通用。
            // 额外键里保留条目的英文枚举名（如 OSD_WIDTH）：旧搜索一直能按它找，不能丢。
            List<SettingsSearch.Document> documents = new ArrayList<>();
            List<HudSettingsModel.Entry> entries = new ArrayList<>();
            List<HudSettingsModel.Category> owners = new ArrayList<>();
            for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
                for (HudSettingsModel.Group group : category.groups) {
                    for (HudSettingsModel.Entry entry : group.entries) {
                        if (!entry.isVisible()) continue;
                        String enumName = entry.setting != null ? entry.setting.name() : null;
                        // 额外键：滑条的枚举名（OSD_WIDTH 这种），旧搜索一直能按它找，不能丢。
                        // 拼音走 withPinyin：标签与说明都带，且命中能换算回原文位置 —— 于是输「ldd」
                        // 或「lingdongdao」都能搜到「灵动岛」，输说明里的词的拼音也能搜到，命中处还会点亮。
                        String label = entry.getLabel();
                        documents.add(SettingsSearch.Document.withPinyin(label, entry.description,
                                group.title, category.title, enumName));
                        entries.add(entry);
                        owners.add(category);
                    }
                }
            }
            // 传原始查询文本：切词与归一化由匹配器负责，这里不预先处理。
            for (SettingsSearch.Hit hit : SettingsSearch.search(documents, query())) {
                SearchResultRow row = new SearchResultRow(entries.get(hit.index), owners.get(hit.index), hit);
                searchList.addChild(row);
                contentRows.add(row);
            }
            if (searchList.getChildren().isEmpty()) {
                SearchResultRow empty = new SearchResultRow(null, null, null);
                searchList.addChild(empty);
            }
        }
        body.invalidateLayout();
        searchList.invalidateLayout();
        // 切分类/改搜索词后，滚动区必须从顶部开始（SPlayer：nextTick(() => scrollRef.scrollTo({top: 0}))）。
        // 不归零的话，新内容会带着上一页的偏移出现，第一帧看到的是列表中段。
        if (navigate) {
            body.scrollToOffsetImmediately(0);
            searchList.scrollToOffsetImmediately(0);
        }
        // 排版要赶在滚动区的 alignChildren 之前：它在本层 onRender 里、子项渲染之前跑，
        // 读到的是上一帧的行高。新建的行此刻高度还是 0，会被排成一叠，下一帧 measure 才撑开 ——
        // 那一跳就是「切换时抽搐」。这里先把视口尺寸给 body，再同步量好每一行。
        layoutBodyNow();
        for (AbstractWidget<?> row : body.getChildren()) {
            if (row instanceof SettingRow setting) setting.measureNow();
            else if (row instanceof SectionHead head) head.measureNow();
            else if (row instanceof Gap gap) gap.measureNow();
        }
        // 搜索结果同理，而且更容易漏：结果浮层在「菜单 → 结果」交叉过渡期间是隐藏的，
        // 隐藏的子项不渲染，也就不会跑它们的 beforeRender 回调 —— 行高一直是 0。
        // 等过渡走完浮层显示出来时，滚动区看到「子项数/视口/滚动值都没变」就不再重排，
        // 于是 47 条结果全部叠在 y=0、一条都看不见。必须在建行的那一刻就量好。
        if (!q.isEmpty()) layoutSearchNow();
        scrollHighlightedIntoView();
    }

    /**
     * 把搜索结果滚动区的视口尺寸立刻定下来，并同步量好每一行。与 {@link #layoutBodyNow} 同一个理由：
     * 不等到它们的 beforeRender —— 那一刻可能因为浮层隐藏而根本不来。
     *
     * <p>宽度用常量公式而不是 {@code searchList.getWidth()}：那一刻它可能还没渲染过，宽度仍是 0。</p>
     */
    private void layoutSearchNow() {
        if (searchResults == null || searchList == null) return;
        double top = u(SPlayerSettingsGeometry.SEARCH_TOP + SPlayerSettingsGeometry.SEARCH_HEIGHT + 8);
        double sidebarHeight = Math.max(1, dialog.getHeight());
        searchResults.setBounds(u(SPlayerSettingsGeometry.SIDEBAR), sidebarHeight);
        // 与 buildSearchResults() 里底板/列表的回调同一组公式（那时 plate 可能还没渲染过，读不到它的位置）。
        double plateHeight = Math.max(1, Math.min(u(SPlayerSettingsGeometry.DESIGN_HEIGHT - 220),
                sidebarHeight - top - u(SPlayerSettingsGeometry.PAD)));
        searchList.setBounds(u(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2 - 8),
                Math.max(1, plateHeight - u(8)));
        searchList.setPosition(u(SPlayerSettingsGeometry.PAD) + u(4), top + u(4));
        for (AbstractWidget<?> row : searchList.getChildren()) {
            if (row instanceof SearchResultRow result) result.measureNow();
        }
    }

    /** SPlayer：切分类时整块走 {@code animate-fade-in}（150ms ease-out）。 */
    private double pageAlpha() {
        if (pageEnteredAt <= 0L) return 1.0;
        double t = (SPlayerSettingsMotion.now() - pageEnteredAt) / 1_000_000.0 / SPlayerSettingsMotion.FADE_IN_MS;
        return SPlayerSettingsMotion.EASE_OUT.at(Math.max(0.0, Math.min(1.0, t)));
    }

    /** 把右栏滚动区的视口尺寸立刻定下来，不等到它的 beforeRender。 */
    private void layoutBodyNow() {
        if (content == null || body == null) return;
        // 不读 sidebar.getWidth()：切分类那一帧它可能还没渲染过，宽度仍是 0。
        double left = u(SPlayerSettingsGeometry.SIDEBAR);
        content.setBounds(Math.max(1, dialog.getWidth() - left), dialog.getHeight());
        content.setPosition(left, 0);
        body.setBounds(Math.max(1, content.getWidth() - u(SPlayerSettingsGeometry.CONTENT_X) * 2),
                Math.max(1, content.getHeight() - u(SPlayerSettingsGeometry.CONTENT_TOP) * 2));
        body.setPosition(u(SPlayerSettingsGeometry.CONTENT_X), u(SPlayerSettingsGeometry.CONTENT_TOP));
    }

    /**
     * 搜索跳转后把目标条目滚到视野中央（{@code scrollIntoView({block: "center"})}）。
     *
     * <p>必须先把偏移归零再排版：{@code getY()} 是减过滚动量的屏幕坐标，而此刻的滚动量是
     * 上一页残留的，直接读会把目标算到错误的位置。归零 → 排版 → 读内容坐标 → 钉到目标。</p>
     */
    private void scrollHighlightedIntoView() {
        if (scrollTarget == null || body == null) return;
        HudSettingsModel.Entry target = scrollTarget;
        scrollTarget = null;
        body.scrollToOffsetImmediately(0);
        body.alignChildren();
        for (SettingRow row : rows) {
            if (row.entry != target) continue;
            double center = row.getY() - body.getY() + row.getHeight() * .5;
            body.scrollToOffsetImmediately(center - body.getHeight() * .5);
            return;
        }
    }

    // ──────────────────────────── 菜单行 ────────────────────────────

    /**
     * 搜索结果的一行（{@code SettingsSearch.vue}）：{@code px-3 py-2 rounded-lg}，
     * 三行依次是分类名（xs，/40）、条目名（sm，medium）、说明（xs，/50，单行截断）。
     * 按下即跳到该条目并高亮 —— 和 SPlayer 的 {@code onSearchSelect} 一致。
     */
    private final class SearchResultRow extends AbstractWidget<SearchResultRow> {
        private final HudSettingsModel.Entry entry;
        private final HudSettingsModel.Category category;
        /** 这条结果为什么被搜到：每个查询词在标签里的位置，用来给标签命中处着强调色。 */
        private final SettingsSearch.Hit hit;
        /**
         * 行右侧可以直接操作的控件；{@code null} = 这一条只支持「点击跳到分类页」。
         * 只有开关、下拉和动作按钮放进来：滑条要拖一段距离、取色器是一大块浮层，
         * 在结果行的宽度里都不好使，这两类仍然跳转。
         */
        private Control inline;
        private final SPlayerSettingsMotion.Tween hover =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.CHEVRON_MS, SPlayerSettingsMotion.EASE_OUT);

        SearchResultRow(HudSettingsModel.Entry entry, HudSettingsModel.Category category, SettingsSearch.Hit hit) {
            this.entry = entry;
            this.category = category;
            this.hit = hit;
            setClickable(entry != null);
            setShouldOverrideMouseCursor(entry != null);
            setBeforeRenderCallback(this::measureNow);
        }

        /** 这一条能不能在结果行里直接操作（见 {@link #inline}）。 */
        private boolean supportsInline() {
            if (entry == null || entry.isLocked()) return false;
            return switch (entry.kind) {
                case TOGGLE -> true;
                case CHOICE -> entry.getChoices().length > 0;
                case ACTION -> entry.inlineButton;
                default -> false;
            };
        }

        /** 行内控件占的宽度（含它与文字之间的 8px 间距）；没有行内控件时为 0。 */
        private double inlineWidth() {
            if (inline == null) return 0;
            return inline.preferredWidth() + u(8);
        }

        /** 与 {@link SettingRow#measureNow} 同理：高度必须在滚动区排版之前定下来。 */
        void measureNow() {
            double width = Math.max(1, getParent().getWidth());
            if (inline == null && supportsInline()) {
                inline = newControl(entry);
                addChild(inline);
            }
            // 控件尺寸每帧重算（下拉的宽度跟当前值走）。行高要用到它，所以先定尺寸。
            if (inline != null) inline.setBounds(inline.preferredWidth(), inline.preferredHeight());
            // 没有说明时只有两行；有说明时三行。行高按 Tailwind：xs 16、sm 20。
            double lines = entry == null ? 1 : entry.description == null || entry.description.isBlank() ? 2 : 3;
            double textHeight = u(16) + lines * u(16);
            double height = inline == null ? textHeight : Math.max(textHeight, u(16) + inline.preferredHeight());
            if (width != getWidth() || height != getHeight()) {
                setBounds(width, height);
                if (getParent() instanceof ScrollPanel scroll) scroll.invalidateLayout();
            }
            // 位置放在行尺寸定下来之后：它读的是行自己的宽高，放前面读到的是上一帧的值（首次是 0），
            // 控件会被摆到负坐标上去。
            // 之所以在这里设而不是在 onRender 里：视口外的行不渲染，放 onRender 的话它们滚进视口的
            // 那一帧控件会先出现在 (0,0) 再跳到位。
            // setPosition 收的是「相对父容器」的坐标，不是屏幕坐标。
            if (inline != null) {
                inline.setPosition(getWidth() - u(12) - inline.getWidth(),
                        (getHeight() - inline.getHeight()) * .5);
            }
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = getAlpha();
            if (entry == null) {
                // common.noData：px-3 py-4 text-sm 居中。
                SPlayerStyle.text(font(u(14), false), "暂无数据", getX() + getWidth() * .5,
                        getY() + getHeight() * .5, getWidth() - u(24),
                        SPlayerStyle.a(SPlayerSettingsPalette.onSurfaceVariant(), .50, alpha));
                return;
            }
            double hovered = hover.update(isHovering() ? 1 : 0, SPlayerSettingsMotion.now());
            if (hovered > .003) {
                SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), u(SPlayerSettingsGeometry.RADIUS_LG),
                        SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), .08 * hovered, alpha));
            }
            double x = getX() + u(12);
            // 文字只占行内控件左边的那部分，不和控件叠在一起。
            double w = getWidth() - u(24) - inlineWidth();
            double y = getY() + u(8);
            SPlayerStyle.text(font(u(12), false), category.title, x, y + u(8), w,
                    SPlayerStyle.a(SPlayerSettingsPalette.onSurfaceVariant(), .40, alpha));
            y += u(16);
            drawLabel(entry.getLabel(), x, y + u(10), w, alpha);
            if (entry.description != null && !entry.description.isBlank()) {
                y += u(20);
                drawDescription(entry.description, x, y + u(8), w, alpha);
            }
            if (inline != null) {
                // 位置已在 measureNow() 里设好；这里只同步透明度（行随弹层淡入淡出，控件要跟着）。
                inline.setAlpha(alpha);
            }
        }

        /**
         * 结果行的说明：命中的词用强调色；命中处在说明后半段时，从命中处前面一点开始显示，而不是从头截断。
         *
         * <p>说明往往比一行宽，只能显示开头一段。可是「为什么搜到这一条」的词经常在后半句 ——
         * 从头截断的话，用户看到的是一句和查询毫无关系的话。所以先看命中在哪：在放得下的范围内就照常从头画；
         * 超出了就裁一段以命中处开头（最前面补一个省略号表示前面还有字），高亮区间跟着平移。</p>
         */
        private void drawDescription(String description, double x, double centerY, double maxWidth, float alpha) {
            CFontRenderer font = font(u(12), false);
            int plain = SPlayerStyle.a(SPlayerSettingsPalette.onSurfaceVariant(), .50, alpha);
            if (hit == null || !hit.highlightsDescription()) {
                SPlayerStyle.text(font, description, x, centerY, maxWidth, plain);
                return;
            }
            int marked = SPlayerStyle.a(SPlayerStyle.primary(), .95, alpha);
            // 从头画放得下第一处命中吗？放得下就不必裁。
            int first = hit.firstDescriptionHit();
            String ellipsis = "…";
            boolean scroll = font.getStringWidthD(description.substring(0, first)) > maxWidth;
            String shown = description;
            int offset = 0;
            if (scroll) {
                // 省略号占掉一点宽度，所以裁出来的那段要比整行略短。
                double budget = maxWidth - font.getStringWidthD(ellipsis);
                String tail = description.substring(first);
                shown = SPlayerStyle.truncate(font, tail, budget);
                offset = first;
            } else {
                shown = SPlayerStyle.truncate(font, description, maxWidth);
            }
            double cursor = x;
            if (scroll) {
                SPlayerStyle.text(font, ellipsis, cursor, centerY, maxWidth, plain);
                cursor += font.getStringWidthD(ellipsis);
            }
            double budget = x + maxWidth - cursor;
            for (int[] segment : hit.descriptionSegments(shown.length() + offset)) {
                int start = segment[0] - offset, end = segment[1] - offset;
                if (end <= 0 || start >= shown.length()) continue;
                String part = shown.substring(Math.max(0, start), Math.min(shown.length(), end));
                if (part.isEmpty()) continue;
                SPlayerStyle.text(font, part, cursor, centerY, budget, segment[2] == 1 ? marked : plain);
                double width = font.getStringWidthD(part);
                cursor += width;
                budget -= width;
            }
        }

        /**
         * 结果行的标签：命中的那几个字用强调色，其余是常规文字色。
         *
         * <p>先按可用宽度截断整条标签，再按命中区间切成「普通 / 高亮」交替的段逐段画。区间是在
         * <b>完整</b>标签上算的，所以要用截断后的长度去裁（{@link SettingsSearch.Hit#segments}），
         * 否则被省略号替掉的那几个字仍会被算进高亮。</p>
         */
        private void drawLabel(String label, double x, double centerY, double maxWidth, float alpha) {
            CFontRenderer font = font(u(14), true);
            int plain = SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), 1.0, alpha);
            if (hit == null || !hit.highlightsLabel()) {
                SPlayerStyle.text(font, label, x, centerY, maxWidth, plain);
                return;
            }
            String shown = SPlayerStyle.truncate(font, label, maxWidth);
            int marked = SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha);
            double cursor = x;
            double budget = maxWidth;
            for (int[] segment : hit.segments(shown.length())) {
                String part = shown.substring(segment[0], segment[1]);
                SPlayerStyle.text(font, part, cursor, centerY, budget, segment[2] == 1 ? marked : plain);
                double width = font.getStringWidthD(part);
                cursor += width;
                budget -= width;
            }
        }

        @Override
        public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
            if (mouseButton != 0 || entry == null) return false;
            // onSearchSelect：切分类、清空搜索词、滚到条目并高亮 2.5s。
            activeCategory = category.title;
            highlightKey = entry;
            highlightUntil = SPlayerSettingsMotion.now() + 2_500_000_000L;
            scrollTarget = entry;
            search.setText("");
            signature = "";
            return true;
        }
    }

    /** {@code SMenu} medium：42px 行高，选中 {@code bg-primary/10 text-primary} 加左侧主色竖条。 */
    private final class CategoryRow extends AbstractWidget<CategoryRow> {
        private final HudSettingsModel.Category category;
        private final String icon;
        /** SMenu：{@code transition-[background-color,color] duration-250}，按墙上的毫秒走。 */
        private final SPlayerSettingsMotion.Tween hovered =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.FIELD_MS, SPlayerSettingsMotion.CSS_EASE);
        private final SPlayerSettingsMotion.Tween activated =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.FIELD_MS, SPlayerSettingsMotion.CSS_EASE);

        CategoryRow(HudSettingsModel.Category category) {
            this.category = category;
            this.icon = SPlayerSettingsCategories.iconFor(category);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
            setBeforeRenderCallback(this::measure);
        }

        /** 行高要在菜单滚动区排版之前定下来，理由同 {@link SettingRow#measure}。 */
        private void measure() {
            double width = menu.getWidth();
            double height = u(SPlayerSettingsGeometry.MENU_ROW);
            if (width != getWidth() || height != getHeight()) {
                setBounds(width, height);
                menu.invalidateLayout();
            }
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean selected = category.title.equals(activeCategory);
            long now = SPlayerSettingsMotion.now();
            double hover = hovered.update(isHovering() ? 1 : 0, now);
            double active = activated.update(selected ? 1 : 0, now);
            float alpha = getAlpha();
            int ink = SPlayerStyle.mix(SPlayerSettingsPalette.onSurface(), SPlayerStyle.primary(), active);
            if (active > .01f || hover > .01f) {
                SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), u(SPlayerSettingsGeometry.RADIUS_LG),
                        SPlayerStyle.a(SPlayerStyle.primary(), .10 * active, alpha));
                SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), u(SPlayerSettingsGeometry.RADIUS_LG),
                        SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), .05 * hover * (1 - active), alpha));
            }
            if (active > .01f) {
                // SMenu：absolute left-0 top-2 bottom-2 w-0.75 rounded-full bg-primary，Transition fade。
                double bar = u(3);
                double length = (getHeight() - u(16)) * (.35 + .65 * active);
                SPlayerStyle.fill(getX(), getY() + (getHeight() - length) * .5, bar, length,
                        bar * .5, SPlayerStyle.a(SPlayerStyle.primary(), active, alpha));
            }
            // SMenu medium：h-10.5 px-3 text-sm gap-3，图标 size-5（20px）。
            SPlayerIcons.draw(icon, getX() + u(12) + u(10), getY() + getHeight() * .5,
                    u(20), SPlayerStyle.a(ink, .80 + .20 * active, alpha));
            CFontRenderer font = font(u(14), false);
            SPlayerStyle.text(font, category.title,
                    getX() + u(12) + u(20) + u(12),
                    getY() + getHeight() * .5,
                    getX() + getWidth() - (getX() + u(12) + u(20) + u(12)) - u(12),
                    SPlayerStyle.a(ink, .80 + .20 * active, alpha));
        }

        @Override
        public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
            if (mouseButton != 0) return false;
            if (category.title.equals(activeCategory) && query().isEmpty()) return true;
            activeCategory = category.title;
            signature = "";
            search.setText("");
            return true;
        }
    }

    /** 搜索框左侧的放大镜。 */
    private final class SearchIcon extends AbstractWidget<SearchIcon> {
        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerIcons.draw(SPlayerIcons.SEARCH, getX() + getWidth() * .5, getY() + getHeight() * .5,
                    u(14),
                    SPlayerStyle.a(SPlayerSettingsPalette.onSurfaceVariant(), .50, getAlpha()));
        }
    }

    /** {@code STag size="tiny"}：{@code h-4 px-1 text-[10px]}，soft 底 {@code bg-primary/15 text-primary}。 */
    private final class Tag extends AbstractWidget<Tag> {
        private final String text;

        Tag(String text) {
            this.text = text;
            setClickable(false);
        }

        double preferredWidth() {
            return font(u(10), false).getStringWidthD(text) + u(8);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), getHeight() * .5,
                    SPlayerStyle.a(SPlayerStyle.primary(), .15, getAlpha()));
            SPlayerStyle.text(font(u(10), false), text, getX() + u(4),
                    getY() + getHeight() * .5, getWidth() - u(8),
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, getAlpha()));
        }
    }

    // ──────────────────────────── 分区标题 ────────────────────────────

    /** 纯占位的间隔行：高度在滚动区排版之前定好。 */
    private final class Gap extends AbstractWidget<Gap> {
        private final double height;

        Gap(double height) {
            this.height = height;
            setClickable(false);
            setBeforeRenderCallback(this::measureNow);
        }

        void measureNow() {
            double width = Math.max(1, getParent().getWidth());
            if (width != getWidth()) {
                setBounds(width, height);
                if (getParent() instanceof ScrollPanel scroll) scroll.invalidateLayout();
            }
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
        }
    }

    /**
     * {@code SettingsSection} 的头：18px 粗体 + 前面一根 3×16 的主色竖条，{@code mb-3}，
     * 分区之间再空 {@code mb-8}（32px）。
     */
    private final class SectionHead extends AbstractWidget<SectionHead> {
        private final HudSettingsModel.Group group;
        private final int index;

        SectionHead(HudSettingsModel.Group group, int index) {
            this.group = group;
            this.index = index;
            setClickable(false);
            setBeforeRenderCallback(this::measureNow);
        }

        /** 与 {@link SettingRow#measure} 同理：高度要在滚动区排版之前定下来。 */
        void measureNow() {
            double width = Math.max(1, getParent().getWidth());
            double height = u(SPlayerSettingsGeometry.sectionHeight());
            if (width != getWidth() || height != getHeight()) {
                setBounds(width, height);
                if (getParent() instanceof ScrollPanel scroll) scroll.invalidateLayout();
            }
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double enter = SPlayerSettingsMotion.enter(pageEnteredAt, SPlayerSettingsMotion.now(), index,
                    SPlayerSettingsMotion.ITEM_IN_MS, SPlayerSettingsMotion.SLIDE_ITEM);
            float alpha = getAlpha() * (float) enter;
            if (alpha <= .003f) return;
            double tickW = u(3), tickH = u(16);
            double offset = u(8) * (1 - enter);
            // h3：flex items-center gap-2 px-1；竖条 w-0.75 h-4 与标题在同一中线上。
            double center = u(SPlayerSettingsGeometry.SECTION_TITLE_LINE) * .5 + offset;
            SPlayerStyle.fill(getX() + u(4), getY() + center - tickH * .5, tickW, tickH,
                    tickW * .5, SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
            SPlayerStyle.text(font(u(18), true), group.title,
                    getX() + u(4) + tickW + u(8),
                    getY() + center,
                    Math.max(1, getWidth() - u(20)),
                    SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), 1.0, alpha));
        }
    }

    // ──────────────────────────── 条目卡片 ────────────────────────────

    /** 一条设置：{@code rounded-xl bg-surface-panel px-4 py-3.5}，左标签右控件。 */
    private final class SettingRow extends AbstractWidget<SettingRow> {
        private final HudSettingsModel.Entry entry;
        private final HudSettingsModel.Category category;
        private final HudSettingsModel.Group group;
        private int index;
        /** 描边与底色共用一条悬停过渡。 */
        private final SPlayerSettingsMotion.Tween hover =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.CARD_MS, SPlayerSettingsMotion.EASE_OUT);
        private double labelHeight;
        /** 标签那一行的 CSS 行盒高（逻辑单位）。 */
        private double titleLineHeight;
        /** 说明每一行占的高度（逻辑单位），measure() 量好。 */
        private double descLineHeight;
        /** measure() 量好的说明折行，onRender 只读不算。 */
        private List<String> descLines = List.of();
        private Control control;
        /** 本帧的入场进度，给变换回调用：子控件在 onRender 之后才渲染，必须和卡片走同一次位移。 */
        private double enter = 1.0;

        SettingRow(HudSettingsModel.Entry entry, HudSettingsModel.Category category,
                   HudSettingsModel.Group group, int index) {
            this.entry = entry;
            this.category = category;
            this.group = group;
            this.index = index;
            if (entry.kind == HudSettingsModel.Kind.TOGGLE) {
                setClickable(true);
                setShouldOverrideMouseCursor(true);
                setOnClickCallback((x, y, button) -> {
                    if (button != 0 || control == null || !control.usable() || enter < .1) return false;
                    changed(entry::activate);
                    commit();
                    return true;
                });
            } else {
                setClickable(false);
            }
            // slide-in-item 的位移要贯穿整张卡（底、描边、文字、控件）。子控件是在 onRender 之后
            // 由基类渲染的，写在 onRender 里的 push/pop 矩阵包不住它们——控件会留在原位、
            // 等卡片落位后才「对齐」。挂成变换回调，基类会把整棵子树放在同一次平移里。
            setTransformations(() -> {
                if (enter >= .9995) return;
                SkijaGfx.translate(0, u(8) * (1 - enter));
            });
            // 高度必须在父容器排版之前定下来：ScrollPanel 先 alignChildren 再渲染子项，
            // 而「子项数/视口/滚动值」都没变时它会跳过重排。等到 onRender 里才算高度，
            // 第一帧所有行就全是 0 高、叠在 y=0，之后也不再重排 —— 只有滚动一下才恢复。
            setBeforeRenderCallback(this::measureNow);
        }

        /** 算出本行宽高；尺寸变了就请求滚动区重排。 */
        void measureNow() {
            if (control == null) {
                control = newControl(entry);
                addChild(control);
            }
            double width = Math.max(1, getParent().getWidth());
            double controlHeight = control.preferredHeight();
            double textWidth = Math.max(1, width - u(SPlayerSettingsGeometry.ROW_PAD_X) * 2
                    - u(SPlayerSettingsGeometry.CONTROL_WIDTH) - u(16));
            String desc = entry.description == null ? "" : entry.description;
            CFontRenderer descFont = font(u(14), false);
            List<String> lines = wrap(descFont, desc, textWidth);
            // 行高按 CSS 行盒算，不按墨迹：Tailwind 的 text-base 是 16/24，text-sm 是 14/20。
            // 单行说明的卡片 = 14 + 24 + 2 + 20 + 14 = 74px，和 SPlayer 截图量到的一致。
            double titleLine = u(SPlayerSettingsGeometry.BODY_LINE);
            double descLine = u(SPlayerSettingsGeometry.SMALL_LINE);
            double label = titleLine + (lines.isEmpty() ? 0 : u(2) + lines.size() * descLine);
            // rowHeight 收的是逻辑单位；上下内边距 py-3.5 由本层缩放给出。
            double height = SPlayerSettingsGeometry.rowHeight(label, controlHeight);
            double top = (height - Math.max(label, controlHeight)) * .5;
            double cx = width - u(SPlayerSettingsGeometry.ROW_PAD_X)
                    - u(SPlayerSettingsGeometry.CONTROL_WIDTH);
            double cy = top + (Math.max(label, controlHeight) - controlHeight) * .5;
            if (width != getWidth() || height != getHeight()) {
                setBounds(width, height);
                if (getParent() instanceof ScrollPanel scroll) scroll.invalidateLayout();
            }
            labelHeight = label;
            descLineHeight = descLine;
            titleLineHeight = titleLine;
            descLines = lines;
            control.setBounds(u(SPlayerSettingsGeometry.CONTROL_WIDTH), controlHeight);
            control.setPosition(cx, cy);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean disabled = !entry.isVisible() || entry.isLocked();
            boolean focused = openChoice == entry || editingColor == entry
                    || control instanceof SliderControl slider && (slider.dragging || slider.editing);
            boolean inside = !disabled && openChoice == null && editingColor == null && testHovered(mouseX, mouseY);
            double hovered = hover.update(focused ? 1 : inside ? .65 : 0, SPlayerSettingsMotion.now());
            // slide-in-item：上移 8px + 淡入，210ms，前五档各错开 18ms。
            enter = enterProgress();
            float alpha = getAlpha() * (disabled ? .5f : 1f) * (float) enter;
            // 控件与卡片同进同退：基类在 onRender 之后才渲染子控件，且不受下面的 return 影响，
            // 所以它的 alpha 必须在这里就同步好——否则卡片还没画、开关和滑条先冒出来。
            if (control != null) control.setHidden(alpha <= .003f);
            if (alpha <= .003f) return;
            // 入场位移贯穿整张卡（底、描边、文字、控件），所以整体平移，而不是只挪描边。
            double width = Math.max(1, getParent().getWidth());
            double textWidth = Math.max(1, width - u(SPlayerSettingsGeometry.ROW_PAD_X) * 2
                    - u(SPlayerSettingsGeometry.CONTROL_WIDTH) - u(16));
            double controlHeight = control.preferredHeight();
            double height = getHeight();
            String title = entry.getLabel();

            // 卡片底：bg-surface-panel + border-outline-variant/15（不是 on-surface：SPlayer 用的是 zinc 灰）。
            SPlayerStyle.fill(getX(), getY(), width, height, u(SPlayerSettingsGeometry.ROW_RADIUS),
                    SPlayerStyle.a(SPlayerSettingsPalette.panel(), 1.0, alpha));
            SPlayerStyle.stroke(getX(), getY(), width, height, u(SPlayerSettingsGeometry.ROW_RADIUS),
                    u(1), SPlayerStyle.a(SPlayerStyle.mix(SPlayerSettingsPalette.outlineVariant(), SPlayerStyle.primary(), hovered),
                            .15 + .55 * hovered, alpha));
            if (hovered > .001) {
                SPlayerStyle.fill(getX(), getY(), width, height, u(SPlayerSettingsGeometry.ROW_RADIUS),
                        SPlayerStyle.a(SPlayerStyle.primary(), .085 * hovered, alpha));
            }
            // highlight-pulse：2s 一轮的 box-shadow 脉冲，3px 外圈在 .30 与 .15 之间呼吸。
            if (highlightKey == entry) {
                long now = SPlayerSettingsMotion.now();
                if (now >= highlightUntil) {
                    highlightKey = null;
                } else {
                    double phase = (now % 2_000_000_000L) / 2_000_000_000.0;
                    // 关键帧：0/1 → 0，.25/.75 → 1，.5 → .5。分段线性插值即可。
                    double pulse;
                    if (phase < .25) pulse = phase / .25;
                    else if (phase < .5) pulse = 1.0 - (phase - .25) / .25 * .5;
                    else if (phase < .75) pulse = .5 + (phase - .5) / .25 * .5;
                    else pulse = 1.0 - (phase - .75) / .25;
                    SPlayerStyle.stroke(getX() - u(2), getY() - u(2), width + u(4), height + u(4),
                            u(SPlayerSettingsGeometry.ROW_RADIUS) + u(2), u(3),
                            SPlayerStyle.a(SPlayerStyle.primary(), .30 * pulse, alpha));
                }
            }

            double padX = u(SPlayerSettingsGeometry.ROW_PAD_X);
            double blockHeight = Math.max(labelHeight, controlHeight);
            double top = getY() + (height - blockHeight) * .5;
            // 每一行文字在自己的 CSS 行盒里按墨迹居中。
            SPlayerStyle.text(font(u(16), false), title, getX() + padX, top + titleLineHeight * .5,
                    textWidth, SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), 1.0, alpha));
            double descY = top + titleLineHeight + u(2);
            for (String line : descLines) {
                SPlayerStyle.text(font(u(14), false), line, getX() + padX, descY + descLineHeight * .5,
                        textWidth, SPlayerStyle.a(SPlayerSettingsPalette.onSurfaceVariant(), .70, alpha));
                descY += descLineHeight;
            }

            double share = entry.storageFraction();
            if (share >= 0) {
                double meterY = getY() + height - u(7);
                SPlayerStyle.fill(getX() + padX, meterY, textWidth, u(3), u(1.5),
                        SPlayerStyle.a(SPlayerSettingsPalette.onSurfaceVariant(), .18, alpha));
                if (share > 0) SPlayerStyle.fill(getX() + padX, meterY, Math.max(u(2), textWidth * share),
                        u(3), u(1.5), SPlayerStyle.a(SPlayerStyle.primary(), .85, alpha));
            }
            control.setAlpha(alpha);
        }

        /** 本行的 slide-in-item 进度：整层首次打开、以及每次切换分类，都从这一页的起点算。 */
        private double enterProgress() {
            return SPlayerSettingsMotion.enter(SPlayerSettingsSheet.this.pageEnteredAt,
                    SPlayerSettingsMotion.now(), index, SPlayerSettingsMotion.ITEM_IN_MS,
                    SPlayerSettingsMotion.SLIDE_ITEM);
        }
    }

    private Control newControl(HudSettingsModel.Entry entry) {
        return switch (entry.kind) {
            case TOGGLE -> new ToggleControl(entry);
            case SLIDER -> new SliderControl(entry);
            case CHOICE -> entry.getChoices().length == 0 ? new ButtonControl(entry) : new ChoiceControl(entry);
            case COLOR -> new ColorControl(entry);
            case ACTION -> new ButtonControl(entry);
            default -> new InfoControl(entry);
        };
    }

    /** 条目卡右侧的控件公共面：自己决定高度，并在值改动后请求落盘。 */
    private abstract class Control extends AbstractWidget<Control> {
        final HudSettingsModel.Entry entry;

        Control(HudSettingsModel.Entry entry) {
            this.entry = entry;
        }

        double preferredHeight() {
            return u(34);
        }

        /**
         * 控件自己想要的宽度。分类页里条目卡把整列控件宽度给它，不用问；
         * 搜索结果行里空间紧，要按这个宽度给它留位。默认给下拉用的宽度。
         */
        double preferredWidth() {
            return u(132);
        }

        boolean usable() {
            return !closing && entry.isVisible() && !entry.isLocked();
        }

        /** 写值：先改内存（实时预览），再标记待落盘，松手时统一保存。 */
        void changed(Runnable write) {
            if (!usable()) return;
            SPlayerSettingsSheet.this.changed(write);
        }

        void commit() {
            SPlayerSettingsSheet.this.commit();
        }
    }

    /** 写值：只改内存（实时预览），标记待落盘；由下一次 {@link #commit()} 统一保存。 */
    private void changed(Runnable write) {
        write.run();
        pendingSave = true;
    }

    /** 把这一轮拖动/点击改过的值落盘一次；没有改动就不写文件。 */
    private void commit() {
        if (!pendingSave) return;
        pendingSave = false;
        HudConfig.save();
    }

    /** {@code SSwitch}：40×22 胶囊，关态 on-surface/20、开态 primary/80。 */
    private final class ToggleControl extends Control {
        /** 首帧按真实值显示，只有用户改动时才播放开关动画。 */
        private final SPlayerSettingsMotion.Tween knob =
                new SPlayerSettingsMotion.Tween(entry.isOn() ? 1 : 0, SPlayerSettingsMotion.SWITCH_MS, SPlayerSettingsMotion.SWITCH);
        private final SPlayerSettingsMotion.Tween track =
                new SPlayerSettingsMotion.Tween(entry.isOn() ? 1 : 0, SPlayerSettingsMotion.SWITCH_MS, SPlayerSettingsMotion.EASE_OUT);
        private final SPlayerSettingsMotion.Tween pressed =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.CHEVRON_MS, SPlayerSettingsMotion.EASE_OUT);

        private float highlight;

        ToggleControl(HudSettingsModel.Entry entry) {
            super(entry);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || !usable()) return false;
                changed(entry::activate);
                commit();
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double w = u(40), h = u(22);
            boolean on = entry.isOn();
            long now = SPlayerSettingsMotion.now();
            double slid = knob.update(on ? 1 : 0, now);
            double tinted = track.update(on ? 1 : 0, now);
            // 按住时滑块拉宽（SSwitch 的 group-active:w-5：16 → 20px）。
            boolean over = testHovered(mouseX, mouseY) && usable();
            highlight = SPlayerStyle.approach(highlight, over ? 1f : 0f);
            double squashed = pressed.update(over && Mouse.isButtonDown(0) ? 1 : 0, now);
            float alpha = getAlpha();
            double x = getX() + getWidth() - w, y = getY() + (getHeight() - h) * .5;
            SPlayerStyle.fill(x, y, w, h, h * .5,
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerSettingsPalette.onSurface(), SPlayerStyle.primary(), tinted),
                            .20 + .60 * tinted + .06 * highlight, alpha));
            double size = u(16) + u(4) * squashed;
            SPlayerStyle.fill(x + u(3) + (w - size - u(6)) * slid, y + u(3), size, u(16), u(8),
                    SPlayerStyle.a(0xFFFFFF, 1.0, alpha));
        }

        @Override
        double preferredHeight() {
            return u(22);
        }

        @Override
        double preferredWidth() {
            return u(40);
        }
    }

    /**
     * 滑条 + 右侧常驻的数值框（本项目需求，原作 {@code SSlider} 没有常驻数值）。
     *
     * <p>滑条本体仍是 {@code SSlider}：轨道 {@code bg-on-surface/12}、填充 {@code bg-primary}、
     * 4px 粗、滑块 14px；拖动或悬停滑块时在上方 8px 弹出气泡。拖动只改内存，松手落盘。</p>
     *
     * <p>数值框按 {@code SNumberInput} 的规格：{@code h-8.5}、{@code rounded-lg}、{@code text-sm}，
     * 常态 {@code bg-on-surface/3 border-on-surface/15}，聚焦 {@code border-primary ring-2 ring-primary/20}。
     * 点进去直接编辑；失焦或回车提交（{@code update-on="blur"}），Esc 回滚；解析不了的输入回退到当前值。</p>
     */
    private final class SliderControl extends Control {
        /** 控件列里数值框的宽度；滑条占剩下的。 */
        private static final double FIELD_CSS = 72, FIELD_GAP_CSS = 8;

        private boolean dragging;
        private final SPlayerSettingsMotion.Tween hover =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.CHEVRON_MS, SPlayerSettingsMotion.EASE_OUT);
        /** 数值框聚焦进度：边框换成主色、外圈光环淡入。 */
        private final SPlayerSettingsMotion.Tween focused =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.FIELD_MS, SPlayerSettingsMotion.EASE_OUT);
        private final TextFieldWidget field = new TextFieldWidget(font(u(14), false));
        private boolean editing;

        private float shownRatio = -1f;

        SliderControl(HudSettingsModel.Entry entry) {
            super(entry);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
            field.setEnabled(true).setFocused(false).drawUnderline(false);
            field.getTextField().setMaxStringLength(12);
            // 焦点由本控件管：进编辑时给、提交或回滚时收。输入框自己的「点到框外就失焦」在这里会误判 ——
            // 它是在被点中的那一帧才从隐藏变成显示的，位置要等本帧 onRender 才写进去，那一帧它量出来的
            // 悬停是假的，于是刚聚焦就失焦，下一帧 onRender 看到「编辑中却没焦点」立刻提交：点进去什么都打不了。
            field.getTextField().setCanLoseFocus(false);
            // 只放行数字、小数点、正负号：输入框里不该出现别的字符。
            field.getTextField().setPredicate(text -> text.matches("[0-9.\\-+]*"));
            field.setOnKeyTypedCallback((character, keyCode) -> {
                if (!editing) return false;
                if (keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_RETURN
                        || keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_NUMPADENTER) {
                    commitEdit();
                    return true;
                }
                if (keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_ESCAPE) {
                    cancelEdit();
                    return true;
                }
                return field.isFocused();
            });
            addChild(field);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            HudSetting setting = entry.setting;
            if (setting == null) return;
            if (dragging) {
                if (TouchGestures.get().isVerticalDrag()) {
                    dragging = false;
                } else if (Mouse.isButtonDown(0)) {
                    applyFromMouse(mouseX, Math.max(1, getWidth() - u(FIELD_CSS) - u(FIELD_GAP_CSS)));
                } else {
                    dragging = false;
                    commit();
                }
            }
            // 编辑中要关掉整层（切屏、按关闭）：输入框的焦点没人收，下一次打开会带着半截草稿。关掉即提交。
            if (editing && closing) commitEdit();

            float alpha = getAlpha();
            double fieldW = u(FIELD_CSS), gap = u(FIELD_GAP_CSS);
            double trackW = Math.max(1, getWidth() - fieldW - gap);
            double trackH = u(4), thumb = u(14);
            double trackX = getX(), trackY = getY() + getHeight() * .5;
            float target = ratio(setting);
            // 直接拖动始终跟手。数值编辑和预设联动才让滑块平滑到位。
            shownRatio = dragging || shownRatio < 0f ? target : SPlayerStyle.approach(shownRatio, target);
            float ratio = shownRatio;

            // ── 滑条 ──
            boolean overThumb = inside(mouseX, mouseY, trackX + trackW * ratio - u(10),
                    getY() - u(10), u(20), getHeight() + u(20));
            hover.update(dragging || overThumb ? 1 : 0, SPlayerSettingsMotion.now());
            SPlayerStyle.fill(trackX, trackY - trackH * .5, trackW, trackH, trackH * .5,
                    SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), .12, alpha));
            SPlayerStyle.fill(trackX, trackY - trackH * .5, trackW * ratio, trackH, trackH * .5,
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
            if (hover.value() > .003) {
                SPlayerStyle.circle(trackX + trackW * ratio, trackY, thumb * .5 + u(6) * hover.value(),
                        SPlayerStyle.a(SPlayerStyle.primary(), .16 * hover.value(), alpha));
            }
            SPlayerStyle.circle(trackX + trackW * ratio, trackY, thumb * .5,
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
            double shown = hover.value();
            if (shown > .003) {
                String value = HudSettingsModel.formatValue(setting, setting.getValue());
                CFontRenderer font = font(u(12), false);
                double textW = font.getStringWidthD(value);
                double w = textW + u(16), h = u(22);
                double bx = trackX + trackW * ratio - w * .5, by = getY() - u(8) - h + u(4) * (1 - shown);
                bx = Math.max(getX(), Math.min(bx, trackX + trackW - w));
                SPlayerStyle.fill(bx, by + u(2), w, h, u(SPlayerSettingsGeometry.RADIUS_LG),
                        SPlayerStyle.a(0x000000, .12 * shown, alpha));
                SPlayerStyle.fill(bx, by, w, h, u(SPlayerSettingsGeometry.RADIUS_LG),
                        SPlayerStyle.a(SPlayerSettingsPalette.bright(), shown, alpha));
                SPlayerStyle.stroke(bx, by, w, h, u(SPlayerSettingsGeometry.RADIUS_LG), u(1),
                        SPlayerStyle.a(SPlayerSettingsPalette.outlineVariant(), .30 * shown, alpha));
                SPlayerStyle.text(font, value, bx + u(8), by + h * .5, w - u(16),
                        SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), shown, alpha));
            }

            // ── 数值框（SNumberInput 的外框；文字由子控件 TextField 画）──
            double fx = getX() + getWidth() - fieldW, fy = getY() + (getHeight() - u(34)) * .5, fh = u(34);
            double focus = focused.update(editing ? 1 : 0, SPlayerSettingsMotion.now());
            int border = SPlayerStyle.mix(SPlayerSettingsPalette.onSurface(), SPlayerStyle.primary(), focus);
            SPlayerStyle.fill(fx, fy, fieldW, fh, u(SPlayerSettingsGeometry.RADIUS_LG),
                    SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), .03 + .05 * focus, alpha));
            SPlayerStyle.stroke(fx, fy, fieldW, fh, u(SPlayerSettingsGeometry.RADIUS_LG), u(1),
                    SPlayerStyle.a(border, .15 + .85 * focus, alpha));
            if (focus > .001) {
                SPlayerStyle.stroke(fx, fy, fieldW, fh, u(SPlayerSettingsGeometry.RADIUS_LG) + u(2), u(2),
                        SPlayerStyle.a(SPlayerStyle.primary(), .20 * focus, alpha));
            }
            // 数值框里的字始终由子控件 TextField 画（平时显示带后缀的值，编辑中显示输入的数字）。
            // 只有一条画文字的路，两种状态的左沿、基线、选区与光标就天然对得上 —— 以前非编辑态是
            // SPlayerStyle.text 贴着框的左沿画、编辑态才是带 6px 内边距的 TextField，一进编辑数字就横跳一下。
            // 平时每帧把当前值写进去：值会跟着滑条拖动、模板套用、别处的联动变，不能只在进编辑时写一次。
            if (!editing) field.setText(HudSettingsModel.formatValue(setting, setting.getValue()));
            field.setHidden(false);
            // 位置是「相对本控件」的偏移，不能用上面的 fx/fy：那是屏幕绝对坐标（画外框用的），
            // 里面已经含了本控件自己的位置，再当偏移传进去就会被加第二遍，输入框被甩到数值框右边很远的地方。
            // 以前就是这样错的 —— 而那时输入框平时是隐藏的，所以只看得出「数字贴着框的左沿、不居中」。
            field.setBounds(getWidth() - fieldW + u(6), (getHeight() - u(34)) * .5,
                    Math.max(1.0, fieldW - u(12)), fh);
            field.setColor(SPlayerSettingsPalette.onSurface());
            // 未聚焦时 TextField 用的是「未启用色」，平时显示的值会发暗：把它也指到正常文字色。
            field.setDisabledTextColor(SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), 1.0, alpha));
            field.setAlpha(alpha);
            // 非编辑态不接收点击：点击落到本控件，由它决定是进编辑还是拖滑条。
            field.setClickable(editing);
        }

        private float ratio(HudSetting setting) {
            float min = setting.getMin(), max = setting.getMax();
            float ratio = max <= min ? 0 : (setting.getValue() - min) / (max - min);
            return Math.max(0f, Math.min(1f, ratio));
        }

        @Override
        public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
            if (mouseButton != 0) return false;
            // 编辑中：落在数值框里的点击交给输入框（定位光标、拖选）；落在别处的点击 = 点到框外，提交并收起编辑。
            // 焦点是本控件管的（见构造器），「点到框外就提交」只能在这里做。
            if (editing) {
                if (relativeX >= getWidth() - u(FIELD_CSS)) return true;
                commitEdit();
                if (!usable()) return true;
            } else if (!usable()) {
                return false;
            }
            double fieldW = u(FIELD_CSS);
            if (relativeX >= getWidth() - fieldW) {
                // 点数值框：进入编辑，填入去掉后缀的当前值。
                editing = true;
                editingSlider(this);
                field.setText(trimSuffix(HudSettingsModel.formatValue(entry.setting, entry.setting.getValue())));
                field.setFocused(true);
                // SNumberInput 聚焦即全选：直接打字就替换掉旧值。
                field.getTextField().selectAll();
                return true;
            }
            dragging = true;
            applyFromMouse(getX() + relativeX, getWidth() - fieldW - u(FIELD_GAP_CSS));
            return true;
        }

        /** 屏幕坐标 {@code (mouseX, mouseY)} 是否落在本控件的数值框里（只有编辑中才可能为 true）。 */
        private boolean hitValueField(double mouseX, double mouseY) {
            if (!editing) return false;
            double fx = getX() + getWidth() - u(FIELD_CSS), fy = getY() + (getHeight() - u(34)) * .5;
            return mouseX >= fx && mouseX <= fx + u(FIELD_CSS)
                    && mouseY >= fy && mouseY <= fy + u(34);
        }

        /** 提交编辑：解析输入 → 换算回存储值 → 夹到范围 → 写值落盘；解析不了就什么都不做。 */
        private void commitEdit() {
            if (!editing) return;
            editing = false;
            editingSlider(null);
            field.setFocused(false);
            Float parsed = parseNumber(field.getText());
            // 解析失败就保持原值：草稿是四舍五入后的显示值，写回去会把 1.0115 变成 1.01。
            // 锁死途中也不写（比如编辑时切了主题）：收起编辑，值不动。
            if (parsed == null || !usable()) return;
            float value = displayToValue(parsed);
            changed(() -> {
                entry.setting.setValue(value);
                HudSettingsModel.syncWorldLyricsQuality();
                HudSettingsModel.syncAnimatedCoverModuleValue();
                HudSettingsModel.syncLyricViewportModuleValues();
            });
            commit();
        }

        private void cancelEdit() {
            if (!editing) return;
            editing = false;
            editingSlider(null);
            field.setFocused(false);
        }

        /**
         * 编辑框里填的是用户<b>看到</b>的那个数（{@code 101%} 的 {@code 101}），提交时得换回存储值。
         * {@code formatValue} 对百分比型做了 {@code ×100}，这里做逆变换；其它类型显示值就是存储值。
         * 判定不复制 {@code formatValue} 的 case 列表，而是看它的真实输出是否以 % 结尾——两边永远一致。
         */
        private float displayToValue(float display) {
            return isPercent(entry.setting) ? display / 100f : display;
        }

        private static boolean isPercent(HudSetting setting) {
            return HudSettingsModel.formatValue(setting, setting.getValue()).endsWith("%");
        }

        /** 去掉格式化值末尾的非数字后缀（%、×、px 等），只留给输入框可编辑的数字部分。 */
        private static String trimSuffix(String formatted) {
            int end = formatted.length();
            while (end > 0) {
                char c = formatted.charAt(end - 1);
                if (Character.isDigit(c) || c == '.' || c == '-') break;
                end--;
            }
            return formatted.substring(0, end).trim();
        }

        /** 解析用户输入的数字；允许末尾带单位或百分号，允许前后空白。 */
        private static Float parseNumber(String raw) {
            if (raw == null) return null;
            String text = raw.trim();
            int end = 0;
            boolean digit = false;
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (Character.isDigit(c)) {
                    digit = true;
                    end = i + 1;
                } else if (c == '.' || c == '-' || c == '+') {
                    end = i + 1;
                } else if (c == '%' && i == text.length() - 1) {
                    end = i;
                } else if (Character.isWhitespace(c) && end == 0) {
                    continue;
                } else {
                    break;
                }
            }
            if (!digit || end == 0) return null;
            try {
                return Float.parseFloat(text.substring(0, end));
            } catch (NumberFormatException failure) {
                return null;
            }
        }

        private void applyFromMouse(double mouseX, double trackW) {
            HudSetting setting = entry.setting;
            double progress = Math.max(0, Math.min(1, (mouseX - getX()) / trackW));
            float value = setting.getMin() + (setting.getMax() - setting.getMin()) * (float) progress;
            if (Math.abs(value - setting.getValue()) < 1e-4f) return;
            changed(() -> {
                setting.setValue(value);
                HudSettingsModel.syncWorldLyricsQuality();
                HudSettingsModel.syncAnimatedCoverModuleValue();
                HudSettingsModel.syncLyricViewportModuleValues();
            });
        }

        @Override
        double preferredHeight() {
            return u(34);
        }
    }

    /** {@code SSelect}：34px 高触发器（bg-field、on-surface/20 描边、右侧下箭头），点开浮层。 */
    private final class ChoiceControl extends Control {
        private final SPlayerSettingsMotion.Tween hover =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.HOVER_MS, SPlayerSettingsMotion.EASE_OUT);
        /** SSelect 箭头：{@code transition-transform duration-200}，打开转 180°。 */
        private final SPlayerSettingsMotion.Tween chevron =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.CHEVRON_MS, SPlayerSettingsMotion.EXPO);

        ChoiceControl(HudSettingsModel.Entry entry) {
            super(entry);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || !usable()) return false;
                openChoice = openChoice == entry ? null : entry;
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean open = openChoice == entry;
            long now = SPlayerSettingsMotion.now();
            double hovered = hover.update(isHovering() && usable() ? 1 : 0, now);
            double turned = chevron.update(open ? 1 : 0, now);
            // data-[state=open]：ring-2 ring-primary/25，随箭头一起淡入。
            double ring = turned;
            float alpha = getAlpha();
            double h = u(34), r = u(SPlayerSettingsGeometry.RADIUS_LG);
            SPlayerStyle.fill(getX(), getY() + (getHeight() - h) * .5, getWidth(), h, r,
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerSettingsPalette.field(), SPlayerSettingsPalette.onSurface(),
                            .10 * hovered + .08 * ring), 1.0, alpha));
            SPlayerStyle.stroke(getX(), getY() + (getHeight() - h) * .5, getWidth(), h, r, u(1),
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerSettingsPalette.onSurface(), SPlayerStyle.primary(), ring),
                            .20 + .30 * hovered + .50 * ring, alpha));
            if (ring > .001) {
                SPlayerStyle.stroke(getX(), getY() + (getHeight() - h) * .5, getWidth(), h, r + u(2),
                        u(2), SPlayerStyle.a(SPlayerStyle.primary(), .25 * ring, alpha));
            }
            SPlayerStyle.text(font(u(14), false), entry.getValueText(), getX() + u(12),
                    getY() + getHeight() * .5, getWidth() - u(36),
                    SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), 1.0, alpha));
            // 箭头：打开时转 180°。
            SkijaGfx.pushMatrix();
            try {
                double cx = getX() + getWidth() - u(14), cy = getY() + getHeight() * .5;
                SkijaGfx.translate(cx, cy);
                SkijaGfx.rotateZ((float) (180 * turned));
                SPlayerIcons.draw(SPlayerIcons.CHEVRON_DOWN, 0, 0, u(14),
                        SPlayerStyle.a(SPlayerSettingsPalette.onSurfaceVariant(), .50, alpha));
            } finally {
                SkijaGfx.popMatrix();
            }
        }

        @Override
        double preferredWidth() {
            // 够显示当前值：文字区 = 宽 − 36（右侧留给箭头）。夹在 96..180 之间，太长的值在框里截断。
            double text = font(u(14), false).getStringWidthD(entry.getValueText());
            return Math.max(u(96), Math.min(u(180), text + u(36)));
        }
    }

    /** {@code SColor}：色块 + HEX 文本，点开本层内的取色器。 */
    private final class ColorControl extends Control {
        ColorControl(HudSettingsModel.Entry entry) {
            super(entry);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || !usable()) return false;
                editingColor = entry;
                loadEditingColor();
                openChoice = null;
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = getAlpha();
            double h = u(34), r = u(SPlayerSettingsGeometry.RADIUS_LG);
            double y = getY() + (getHeight() - h) * .5;
            boolean editing = editingColor == entry;
            SPlayerStyle.fill(getX(), y, getWidth(), h, r, SPlayerStyle.a(SPlayerSettingsPalette.field(), 1.0, alpha));
            SPlayerStyle.stroke(getX(), y, getWidth(), h, r, u(1),
                    SPlayerStyle.a(editing ? SPlayerStyle.primary() : SPlayerSettingsPalette.onSurface(),
                            editing ? 1.0 : .20, alpha));
            Color color = entry.getColor();
            double swatch = u(20);
            SPlayerStyle.fill(getX() + u(8), y + (h - swatch) * .5, swatch, swatch, u(4),
                    SPlayerStyle.a(color.getRGB(), 1.0, alpha));
            SPlayerStyle.stroke(getX() + u(8), y + (h - swatch) * .5, swatch, swatch, u(4),
                    u(1), SPlayerStyle.a(SPlayerSettingsPalette.outlineVariant(), 1.0, alpha));
            SPlayerStyle.text(font(u(14), false), String.format(Locale.ROOT, "#%06X", color.getRGB() & 0xFFFFFF),
                    getX() + u(36), y + h * .5, getWidth() - u(46),
                    SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), 1.0, alpha));
        }
    }

    /** {@code SButton} secondary small：动作与无选项的 CHOICE。 */
    private final class ButtonControl extends Control {
        /** SButton secondary：{@code hover:bg-primary/22}，颜色过渡 200ms。 */
        private final SPlayerSettingsMotion.Tween hover =
                new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.CHEVRON_MS, SPlayerSettingsMotion.EASE_OUT);

        ButtonControl(HudSettingsModel.Entry entry) {
            super(entry);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || !usable()) return false;
                changed(entry::activate);
                commit();
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double hovered = hover.update(isHovering() && usable() ? 1 : 0, SPlayerSettingsMotion.now());
            float alpha = getAlpha();
            String text = entry.kind == HudSettingsModel.Kind.ACTION || entry.getChoices().length == 0
                    ? entry.getValueText().isEmpty() ? "执行" : entry.getValueText() : entry.getValueText();
            CFontRenderer font = font(u(14), false);
            double textW = font.getStringWidthD(text);
            // SButton small：h-8 px-2.5 rounded-lg；secondary：bg-primary/16，hover /22，active /28。
            double w = Math.min(getWidth(), textW + u(20));
            double h = u(32);
            double x = getX() + getWidth() - w, y = getY() + (getHeight() - h) * .5;
            SPlayerStyle.fill(x, y, w, h, u(SPlayerSettingsGeometry.RADIUS_LG),
                    SPlayerStyle.a(SPlayerStyle.primary(), .16 + .06 * hovered, alpha));
            SPlayerStyle.text(font, text, x + u(10), y + h * .5, w - u(20),
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
        }

        @Override
        double preferredWidth() {
            // 与 onRender 里的画法同一个公式：文字宽 + 左右各 10px 内边距。
            String text = entry.getValueText().isEmpty() ? "执行" : entry.getValueText();
            return font(u(14), false).getStringWidthD(text) + u(20);
        }
    }

    /** 读不到控件类型时的占位：显示当前值，不可点。 */
    private final class InfoControl extends Control {
        InfoControl(HudSettingsModel.Entry entry) {
            super(entry);
            setClickable(false);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            String value = entry.getValueText();
            if (value.isEmpty()) return;
            SPlayerStyle.text(font(u(14), false), value, getX(), getY() + getHeight() * .5, getWidth(),
                    SPlayerStyle.a(SPlayerSettingsPalette.onSurfaceVariant(), 1.0, getAlpha()));
        }
    }

    // ──────────────────────────── 浮层：下拉与取色器 ────────────────────────────

    /** 下拉菜单与取色器画在整层最后，压过右栏与左栏。 */
    @Override
    protected void afterRenderChildren(double mouseX, double mouseY) {
        super.afterRenderChildren(mouseX, mouseY);
        if (openChoice != null) drawChoiceMenu();
        if (editingColor != null) drawColorEditor();
    }

    private void drawChoiceMenu() {
        HudSettingsModel.Entry entry = openChoice;
        String[] choices = entry.getChoices();
        float alpha = dialog.getAlpha();
        double rowH = u(34);
        double width = u(SPlayerSettingsGeometry.CONTROL_WIDTH);
        // 锚在触发器下方 4px；下方放不下就翻到上面。
        double x = dialog.getX() + dialog.getWidth() - u(SPlayerSettingsGeometry.CONTENT_X)
                - u(SPlayerSettingsGeometry.ROW_PAD_X) - width;
        double anchorBottom = choiceAnchorBottom(entry);
        double height = u(8) + choices.length * rowH;
        double y = anchorBottom + u(4);
        if (y + height > dialog.getY() + dialog.getHeight() - u(12)) {
            y = anchorBottom - u(34) - u(4) - height;
        }
        y = Math.max(dialog.getY() + u(12), y);
        shadow(x, y, width, height, u(SPlayerSettingsGeometry.RADIUS_XL));
        SPlayerStyle.fill(x, y, width, height, u(SPlayerSettingsGeometry.RADIUS_XL),
                SPlayerStyle.a(SPlayerSettingsPalette.bright(), 1.0, alpha));
        SPlayerStyle.stroke(x, y, width, height, u(SPlayerSettingsGeometry.RADIUS_XL), u(1),
                SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), .08, alpha));
        double rowY = y + u(4);
        String current = entry.getValueText();
        for (String choice : choices) {
            boolean hovered = inside(lastMouseX, lastMouseY, x + u(4), rowY,
                    width - u(8), rowH);
            boolean selected = choice.equals(current);
            if (hovered) {
                SPlayerStyle.fill(x + u(4), rowY, width - u(8), rowH, u(SPlayerSettingsGeometry.RADIUS_MD),
                        SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), .08, alpha));
            }
            SPlayerStyle.text(font(u(14), false), choice, x + u(12), rowY + rowH * .5,
                    width - u(40),
                    SPlayerStyle.a(selected ? SPlayerStyle.primary() : SPlayerSettingsPalette.onSurface(), 1.0, alpha));
            if (selected) {
                SPlayerIcons.draw(SPlayerIcons.CHECK, x + width - u(14), rowY + rowH * .5,
                        u(14), SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
            }
            rowY += rowH;
        }
    }

    /** 触发器的下沿（屏幕坐标）；找不到那行时退到弹窗中线。 */
    private double choiceAnchorBottom(HudSettingsModel.Entry entry) {
        Control control = findControl(entry);
        return control == null ? dialog.getY() + dialog.getHeight() * .5
                : control.getY() + control.getHeight() * .5 + u(17);
    }

    /**
     * 某个条目此刻在界面上的控件：分类页的条目卡，或搜索结果行右侧的行内控件。
     *
     * <p>下拉菜单靠它定位（锚在被点开的那个控件下面）。只查分类页的话，在搜索结果里
     * 点开下拉会找不到控件，菜单就退到弹窗中线去了。</p>
     */
    private Control findControl(HudSettingsModel.Entry entry) {
        for (SettingRow row : rows) if (row.entry == entry) return row.control;
        for (AbstractWidget<?> widget : searchList.getChildren()) {
            if (widget instanceof SearchResultRow row && row.entry == entry) return row.inline;
        }
        return null;
    }

    // ──────────────────────────── 取色器（SColor 的弹层）────────────────────────────

    /**
     * 取色弹层的几何，每帧由 {@link #drawColorEditor} 算一次、{@link #handleColorClick} 与拖动读同一份。
     * 画与点各算一遍是旧实现漂移的根源：SV 面板、色相条、文本框三块的位置必须只有一份。
     */
    private final class ColorEditorLayout {
        double x, y, w, h;
        /** SV 饱和度/明度面板：正方形。 */
        double svX, svY, svSize;
        /** 色相条。 */
        double hueX, hueY, hueW, hueH;
        /** HEX 文本框。 */
        double hexX, hexY, hexW, hexH;

        boolean inSv(double px, double py) {
            return inside(px, py, svX, svY, svSize, svSize);
        }

        boolean inHue(double px, double py) {
            return inside(px, py, hueX - u(6), hueY - u(6), hueW + u(12), hueH + u(12));
        }

        boolean inHex(double px, double py) {
            return inside(px, py, hexX, hexY, hexW, hexH);
        }

        boolean anywhere(double px, double py) {
            return inside(px, py, x, y, w, h);
        }
    }

    /** 弹层里三块可拖的东西：SV 面板、色相条、HEX 文本框。 */
    private static final int COLOR_DRAG_NONE = -1, COLOR_DRAG_SV = 0, COLOR_DRAG_HUE = 1;

    /** 命中范围留一点余量，手指/鼠标不必正好落在细条上。 */
    private ColorEditorLayout colorLayout;
    private final TextFieldWidget hexField = new TextFieldWidget(font(u(14), false));
    private boolean hexEditing;

    {
        hexField.setEnabled(true).setFocused(false).drawUnderline(false);
        hexField.getTextField().setMaxStringLength(7);
        hexField.getTextField().setPredicate(text -> text.matches("#?[0-9a-fA-F]*"));
        hexField.setOnKeyTypedCallback((character, keyCode) -> {
            if (!hexEditing) return false;
            if (keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_RETURN
                    || keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_NUMPADENTER) {
                commitHex();
                return true;
            }
            if (keyCode == com.muoniumplayer.compat.lwjgl2.Keyboard.KEY_ESCAPE) {
                hexEditing = false;
                hexField.setFocused(false);
                return true;
            }
            return hexField.isFocused();
        });
    }

    /**
     * {@code SColor} 的弹层：宽 176px，内含 SV 饱和度/明度面板（正方形）、色相条，下面是可输入的 HEX 框。
     * 本项目的颜色不带透明度，所以不画透明度条。弹层对齐色块右侧（{@code align="end"}），
     * 上方放不下就放下方。
     */
    private void drawColorEditor() {
        HudSettingsModel.Entry entry = editingColor;
        float alpha = dialog.getAlpha();
        hexFocus.update(hexEditing ? 1 : 0, SPlayerSettingsMotion.now());
        ColorEditorLayout layout = colorEditorLayout();
        colorLayout = layout;

        shadow(layout.x, layout.y, layout.w, layout.h, u(SPlayerSettingsGeometry.RADIUS_LG));
        SPlayerStyle.fill(layout.x, layout.y, layout.w, layout.h, u(SPlayerSettingsGeometry.RADIUS_LG),
                SPlayerStyle.a(SPlayerSettingsPalette.bright(), 1.0, alpha));
        SPlayerStyle.stroke(layout.x, layout.y, layout.w, layout.h, u(SPlayerSettingsGeometry.RADIUS_LG), u(1),
                SPlayerStyle.a(SPlayerSettingsPalette.outlineVariant(), .30, alpha));

        // ── SV 面板：底色 = 当前色相的纯色；横向叠白→透明，纵向叠透明→黑 ──
        double s = layout.svSize;
        int hueRgb = Color.HSBtoRGB(colorHue, 1f, 1f);
        // 第一层横向：白 → 当前色相；第二层纵向：透明 → 黑。两层叠出 SV 平面。
        SkijaShapes.roundedRectGradient(layout.svX, layout.svY, s, s, u(SPlayerSettingsGeometry.RADIUS_MD),
                alpha(0xFFFFFF, alpha), alpha(hueRgb, alpha), true);
        SkijaShapes.roundedRectGradient(layout.svX, layout.svY, s, s, u(SPlayerSettingsGeometry.RADIUS_MD),
                alpha(0x000000, 0f), alpha(0x000000, alpha), false);

        // 指示圈：白边、带阴影的小圆，钉在 (饱和度, 1 − 明度)。
        double cx = layout.svX + s * colorSaturation, cy = layout.svY + s * (1 - colorBrightness);
        double ring = u(7);
        SPlayerStyle.circle(cx + u(1), cy + u(1), ring, SPlayerStyle.a(0x000000, .35, alpha));
        SPlayerStyle.circle(cx, cy, ring, SPlayerStyle.a(0xFFFFFF, 1.0, alpha));
        SPlayerStyle.circle(cx, cy, ring - u(2), SPlayerStyle.a(currentColor(), 1.0, alpha));

        // ── 色相条：七段彩虹 + 白边圆钮 ──
        int segments = 24;
        double segW = layout.hueW / segments;
        for (int i = 0; i < segments; i++) {
            SkijaShapes.roundedRectGradient(layout.hueX + i * segW, layout.hueY, segW + .5, layout.hueH,
                    layout.hueH * .5,
                    alpha(Color.HSBtoRGB(i / (float) segments, 1f, 1f), alpha),
                    alpha(Color.HSBtoRGB((i + 1) / (float) segments, 1f, 1f), alpha), true);
        }
        double hx = layout.hueX + layout.hueW * colorHue, hy = layout.hueY + layout.hueH * .5;
        SPlayerStyle.circle(hx, hy, u(8), SPlayerStyle.a(0xFFFFFF, 1.0, alpha));
        SPlayerStyle.circle(hx, hy, u(6), SPlayerStyle.a(hueRgb, 1.0, alpha));

        // ── HEX 文本框（SInput 风格：34px 高、圆角、灰描边；聚焦时主色描边 + 光环）──
        double focus = hexFocus.value();
        int border = SPlayerStyle.mix(SPlayerSettingsPalette.onSurface(), SPlayerStyle.primary(), focus);
        SPlayerStyle.fill(layout.hexX, layout.hexY, layout.hexW, layout.hexH,
                u(SPlayerSettingsGeometry.RADIUS_LG),
                SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), .03 + .05 * focus, alpha));
        SPlayerStyle.stroke(layout.hexX, layout.hexY, layout.hexW, layout.hexH,
                u(SPlayerSettingsGeometry.RADIUS_LG), u(1),
                SPlayerStyle.a(border, .15 + .85 * focus, alpha));
        if (focus > .001) {
            SPlayerStyle.stroke(layout.hexX, layout.hexY, layout.hexW, layout.hexH,
                    u(SPlayerSettingsGeometry.RADIUS_LG) + u(2), u(2),
                    SPlayerStyle.a(SPlayerStyle.primary(), .20 * focus, alpha));
        }
        // 编辑中由 TextField 画光标与文字；平时画带 # 的当前值。
        if (!hexEditing) {
            SPlayerStyle.text(font(u(14), false), String.format(Locale.ROOT, "#%06X", currentColor() & 0xFFFFFF),
                    layout.hexX + u(10), layout.hexY + layout.hexH * .5, layout.hexW - u(20),
                    SPlayerStyle.a(SPlayerSettingsPalette.onSurface(), 1.0, alpha));
        }
        hexField.setHidden(!hexEditing);
        // hexField 挂在 dialog 下，要的是相对 dialog 的坐标；layout 里存的是绝对坐标。
        hexField.setBounds(layout.hexX - dialog.getX() + u(10), layout.hexY - dialog.getY(),
                Math.max(1.0, layout.hexW - u(20)), layout.hexH);
        hexField.setColor(SPlayerSettingsPalette.onSurface());
        hexField.setAlpha(alpha);
    }

    /** HEX 框的聚焦过渡。 */
    private final SPlayerSettingsMotion.Tween hexFocus =
            new SPlayerSettingsMotion.Tween(0, SPlayerSettingsMotion.FIELD_MS, SPlayerSettingsMotion.EASE_OUT);

    /** 弹层几何：宽 176，高 = 内边距 + SV 正方形 + 间距 + 色相条 + 间距 + HEX 框 + 内边距。 */
    private ColorEditorLayout colorEditorLayout() {
        ColorEditorLayout layout = new ColorEditorLayout();
        double pad = u(10), gap = u(10);
        double width = u(176);
        double sv = width - pad * 2;
        double hueH = u(12), hexH = u(34);
        double height = pad + sv + gap + hueH + gap + hexH + pad;
        Control control = findControl(editingColor);
        double x = control == null ? dialog.getX() + dialog.getWidth() * .5
                : control.getX() + control.getWidth() - width;
        x = Math.max(dialog.getX() + u(12),
                Math.min(x, dialog.getX() + dialog.getWidth() - width - u(12)));
        // 垂直：优先在色块上方（SPopover 默认 side=top）；放不下就翻到下方；两处都放不下
        // 就夹进对话框内。不做最后这一步，弹层会伸出对话框被裁掉——整块看不见。
        double top = dialog.getY() + u(12), bottom = dialog.getY() + dialog.getHeight() - u(12);
        double y;
        if (control == null) {
            y = dialog.getY() + dialog.getHeight() * .5;
        } else if (control.getY() - height - u(8) >= top) {
            y = control.getY() - height - u(8);
        } else if (control.getY() + control.getHeight() + u(8) + height <= bottom) {
            y = control.getY() + control.getHeight() + u(8);
        } else {
            y = top;
        }
        y = Math.max(top, Math.min(y, bottom - height));
        layout.x = x;
        layout.y = y;
        layout.w = width;
        layout.h = height;
        layout.svX = x + pad;
        layout.svY = y + pad;
        layout.svSize = sv;
        layout.hueX = x + pad;
        layout.hueY = layout.svY + sv + gap;
        layout.hueW = sv;
        layout.hueH = hueH;
        layout.hexX = x + pad;
        layout.hexY = layout.hueY + hueH + gap;
        layout.hexW = sv;
        layout.hexH = hexH;
        return layout;
    }

    /** 弹层打开时把 HEX 框和拖动状态复位。 */
    private void resetColorEditorState() {
        hexEditing = false;
        hexField.setFocused(false);
        colorDragChannel = COLOR_DRAG_NONE;
        colorLayout = null;
    }

    private static int alpha(int rgb, float alpha) {
        return ((int) Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f) << 24) | (rgb & 0xFFFFFF);
    }

    private void loadEditingColor() {
        int rgb = editingColor.getColor().getRGB();
        float[] hsb = Color.RGBtoHSB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, null);
        this.colorHue = hsb[0];
        this.colorSaturation = hsb[1];
        this.colorBrightness = hsb[2];
        resetColorEditorState();
    }

    private int currentColor() {
        return Color.HSBtoRGB(colorHue, colorSaturation, colorBrightness);
    }

    private void closeColorEditor() {
        if (editingColor == null) return;
        editingColor = null;
        commit();
    }

    /** 取色器里当前指针按住的东西：{@link #COLOR_DRAG_NONE} / {@link #COLOR_DRAG_SV} / {@link #COLOR_DRAG_HUE}。 */
    private int colorDragChannel = COLOR_DRAG_NONE;

    private boolean handleColorClick(double mouseX, double mouseY, boolean press) {
        if (editingColor == null) return false;
        ColorEditorLayout layout = colorLayout == null ? colorEditorLayout() : colorLayout;
        colorLayout = layout;
        // HEX 框里的点击交给 TextField 自己处理（它已聚焦时会收到）。
        if (layout.inHex(mouseX, mouseY)) {
            if (!hexEditing) {
                hexEditing = true;
                hexField.setText(String.format(Locale.ROOT, "%06X", currentColor() & 0xFFFFFF));
                hexField.setFocused(true);
                hexField.getTextField().selectAll();
            }
            return true;
        }
        // 从 HEX 框点到别处 = 提交（update-on="blur"）。
        if (hexEditing) commitHex();
        if (layout.inHue(mouseX, mouseY)) {
            colorDragChannel = COLOR_DRAG_HUE;
            applyColorFromMouse(mouseX, mouseY);
            return true;
        }
        if (layout.inSv(mouseX, mouseY)) {
            colorDragChannel = COLOR_DRAG_SV;
            applyColorFromMouse(mouseX, mouseY);
            return true;
        }
        // 点在弹层内但不在可拖的地方：吞掉，不落到后面的条目上。
        return layout.anywhere(mouseX, mouseY);
    }

    /** 拖动中每帧跟随指针；按住的是 SV 面板就改饱和度与明度，是色相条就改色相。 */
    private void applyColorFromMouse(double mouseX, double mouseY) {
        if (editingColor == null || colorLayout == null || !usable(editingColor)) return;
        if (colorDragChannel == COLOR_DRAG_SV) {
            colorSaturation = (float) Math.max(0, Math.min(1,
                    (mouseX - colorLayout.svX) / Math.max(1, colorLayout.svSize)));
            colorBrightness = (float) Math.max(0, Math.min(1,
                    1 - (mouseY - colorLayout.svY) / Math.max(1, colorLayout.svSize)));
        } else if (colorDragChannel == COLOR_DRAG_HUE) {
            colorHue = (float) Math.max(0, Math.min(1,
                    (mouseX - colorLayout.hueX) / Math.max(1, colorLayout.hueW)));
        } else {
            return;
        }
        changed(() -> editingColor.setColor(new Color(currentColor())));
    }

    /** 提交 HEX：接受 {@code #RRGGBB} / {@code RRGGBB}；解析不了就回退到当前值。 */
    private void commitHex() {
        if (!hexEditing) return;
        hexEditing = false;
        hexField.setFocused(false);
        if (editingColor == null || !usable(editingColor)) return;
        String raw = hexField.getText().trim();
        if (raw.startsWith("#")) raw = raw.substring(1);
        if (raw.length() != 6 || !raw.matches("[0-9a-fA-F]{6}")) return;
        try {
            int rgb = Integer.parseInt(raw, 16);
            changed(() -> editingColor.setColor(new Color(rgb)));
            // 把面板状态同步到输入的颜色，下次拖动从这里出发。
            float[] hsb = Color.RGBtoHSB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, null);
            colorHue = hsb[0];
            colorSaturation = hsb[1];
            colorBrightness = hsb[2];
            commit();
        } catch (NumberFormatException ignored) {
            // 六位十六进制不会到这里；保险起见保持原值。
        }
    }

    private boolean handleChoiceClick(double mouseX, double mouseY) {
        HudSettingsModel.Entry entry = openChoice;
        if (entry == null) return false;
        openChoice = null;
        String[] choices = entry.getChoices();
        double rowH = u(34);
        double width = u(SPlayerSettingsGeometry.CONTROL_WIDTH);
        double x = dialog.getX() + dialog.getWidth() - u(SPlayerSettingsGeometry.CONTENT_X)
                - u(SPlayerSettingsGeometry.ROW_PAD_X) - width;
        double anchorBottom = choiceAnchorBottom(entry);
        double height = u(8) + choices.length * rowH;
        double y = anchorBottom + u(4);
        if (y + height > dialog.getY() + dialog.getHeight() - u(12)) {
            y = anchorBottom - u(34) - u(4) - height;
        }
        y = Math.max(dialog.getY() + u(12), y);
        double rowY = y + u(4);
        for (String choice : choices) {
            if (inside(mouseX, mouseY, x + u(4), rowY, width - u(8), rowH)) {
                if (usable(entry)) {
                    changed(() -> entry.setChoice(choice));
                    commit();
                }
                return true;
            }
            rowY += rowH;
        }
        return false;
    }

    private static boolean inside(double px, double py, double x, double y, double w, double h) {
        return px >= x && py >= y && px < x + w && py < y + h;
    }

    private static boolean usable(HudSettingsModel.Entry entry) {
        return entry.isVisible() && !entry.isLocked();
    }

    /** 一圈柔和阴影，压在浮层底板之前。 */
    private void shadow(double x, double y, double width, double height, double radius) {
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null) return;
        canvas.drawRRect(RRect.makeXYWH((float) x, (float) (y + u(3)),
                        (float) width, (float) height, (float) radius),
                SkijaGfx.fillBlurred(SPlayerStyle.a(0x000000, .30, dialog.getAlpha()), (float) u(8)));
    }

    /**
     * 文本换行：按字符累加宽度，超宽就另起一行。
     *
     * <p>不能用 {@code CFontRenderer.trim} 来切：它是「截断 + 省略号」，切出来的每一行末尾都会带
     * 三个点。说明文案以中文为主，没有空格可断，所以按码点逐个累加。</p>
     */
    static List<String> wrap(CFontRenderer font, String text, double width) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isBlank() || width <= 0) return lines;
        StringBuilder line = new StringBuilder();
        double lineWidth = 0;
        for (int i = 0; i < text.length(); ) {
            int next = i + Character.charCount(text.codePointAt(i));
            String glyph = text.substring(i, next);
            double glyphWidth = font.getStringWidthD(glyph);
            if (lineWidth + glyphWidth > width && line.length() > 0) {
                lines.add(line.toString().trim());
                line.setLength(0);
                lineWidth = 0;
                if (glyph.isBlank()) {
                    i = next;
                    continue;
                }
            }
            line.append(glyph);
            lineWidth += glyphWidth;
            i = next;
        }
        if (line.length() > 0 && !line.toString().isBlank()) lines.add(line.toString().trim());
        return lines;
    }

    // ──────────────────────────── 输入 ────────────────────────────

    @Override
    public void onMouseClickReceived(double mouseX, double mouseY, int mouseButton) {
        // 下拉与取色器是这一层里的模态：打开时先吃掉点击，不让它落到后面的条目上。
        if (mouseButton == 0 && openChoice != null) {
            if (!handleChoiceClick(mouseX, mouseY)) openChoice = null;
            return;
        }
        if (mouseButton == 0 && editingColor != null) {
            if (!handleColorClick(mouseX, mouseY, true)) {
                closeColorEditor();
            }
            return;
        }
        // 退场途中 NCMPanel 会把输入整个吞掉；这里只在正常状态才让浮层们收到点击。
        if (isDismissing()) return;
        // 有数值框正在输入时，点到别处就意味着「点到框外了」，先提交掉。被点的正是它自己的数值框时不算：
        // 那一下要交给它自己处理（定位光标、拖选），否则编辑中再点一下框就会被提交并重新全选，光标定不到位。
        if (editingSlider != null && !editingSlider.hitValueField(mouseX, mouseY)) {
            editingSlider.commitEdit();
        }
        super.onMouseClickReceived(mouseX, mouseY, mouseButton);
    }

    @Override
    public void onDWheelReceived(double mouseX, double mouseY, int dWheel) {
        if (openChoice != null || editingColor != null) return;
        super.onDWheelReceived(mouseX, mouseY, dWheel);
    }

}

