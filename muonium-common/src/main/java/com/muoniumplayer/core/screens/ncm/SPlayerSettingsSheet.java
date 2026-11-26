package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.rendering.GlassLook;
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

    private static final double SHEET_W = 1024;
    private static final double SHEET_H = 600;

    private Panel dialog, sidebar, content;
    private ScrollPanel menu, body, searchList;
    private TextFieldWidget search;
    private Panel searchResults;

    private final List<CategoryRow> menuRows = new ArrayList<>();
    private final List<AbstractWidget<?>> contentRows = new ArrayList<>();
    private final List<SettingRow> rows = new ArrayList<>();
    private final List<SettingRow> searchRows = new ArrayList<>();

    private String activeCategory = "";
    private String signature = "";

    private HudSettingsModel.Entry openChoice;
    private HudSettingsModel.Entry editingColor;
    private float colorHue, colorSaturation, colorBrightness;
    private double lastMouseX = -1e6, lastMouseY = -1e6;
    /** 有改过内存还没落盘：滑条拖动、取色器拖动途中置位，松手/关面板时统一保存。 */
    private boolean pendingSave;

    @Override
    public void onInit() {
        beginPage();
        // SPlayer：width=min(1024px, 100vw-40px)、height=75vh。常量是 CSS 像素，
        // 与主界面同一根尺子（SPlayerStyle.px）折成播放器逻辑单位。
        dialog = sheet(SPlayerStyle.px(SHEET_W), () -> SPlayerStyle.px(SPlayerSettingsGeometry.dialogHeight(
                getHeight() / SPlayerStyle.UNIT)));
        buildSidebar();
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
        dispose();
    }

    /** 宿主要关掉整层：把拖动途中只改了内存的值落盘，再收起浮层。 */
    public void flush() {
        this.openChoice = null;
        this.editingColor = null;
        this.colorDragChannel = -1;
        commit();
    }

    // ──────────────────────────── 左栏 ────────────────────────────

    private void buildSidebar() {
        sidebar = new Panel() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                // SPlayer：bg-surface-panel p-5。
                SPlayerStyle.fill(dialog.getX(), dialog.getY(), sidebar.getWidth(), sidebar.getHeight(),
                        0, SPlayerStyle.a(SPlayerStyle.panel(), 1.0, dialog.getAlpha()));
            }
        };
        dialog.addChild(sidebar);
        sidebar.setClickable(false);
        sidebar.setBeforeRenderCallback(() ->
                sidebar.setBounds(SPlayerStyle.px(SPlayerSettingsGeometry.SIDEBAR), dialog.getHeight()));

        LabelWidget title = new LabelWidget("设置", SPlayerStyle.text2xl());
        sidebar.addChild(title);
        title.setClickable(false);
        title.setBeforeRenderCallback(() -> title
                .setColor(SPlayerStyle.onSurface())
                .setPosition(SPlayerStyle.px(SPlayerSettingsGeometry.PAD + 1), SPlayerStyle.px(18)));

        LabelWidget subtitle = new LabelWidget("调整您的专属配置", SPlayerStyle.textSm(false));
        sidebar.addChild(subtitle);
        subtitle.setClickable(false);
        subtitle.setBeforeRenderCallback(() -> subtitle
                .setColor(SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .80))
                .setPosition(SPlayerStyle.px(SPlayerSettingsGeometry.PAD + 1), SPlayerStyle.px(54)));

        buildSearch();
        buildMenu();
        buildSearchResults();
        buildFooter();
    }

    /** 搜索框：{@code SInput}，34px 高，聚焦时主色描边。 */
    private void buildSearch() {
        RoundedRectWidget box = new RoundedRectWidget();
        sidebar.addChild(box);
        box.setRadius(SPlayerStyle.RADIUS_LG);
        box.setShouldOverrideMouseCursor(true);
        box.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            search.setFocused(true);
            return true;
        });
        box.setBeforeRenderCallback(() -> {
            box.setBounds(SPlayerStyle.px(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2),
                    SPlayerStyle.px(34));
            box.setPosition(SPlayerStyle.px(SPlayerSettingsGeometry.PAD), SPlayerStyle.px(86));
            box.setColor(SPlayerStyle.mix(SPlayerStyle.bright(), SPlayerStyle.onSurface(),
                    search.isFocused() ? .04 : .00));
        });
        stroke(box, SPlayerStyle.RADIUS_LG,
                () -> search.isFocused() ? SPlayerStyle.primary() : SPlayerStyle.onSurface(),
                () -> search.isFocused() ? 1.0 : .20);

        SearchIcon icon = new SearchIcon();
        sidebar.addChild(icon);
        icon.setClickable(false);
        icon.setBeforeRenderCallback(() -> icon
                .setBounds(SPlayerStyle.px(14), SPlayerStyle.px(14))
                .setPosition(SPlayerStyle.px(SPlayerSettingsGeometry.PAD + 12),
                        SPlayerStyle.px(86) + (SPlayerStyle.px(34) - SPlayerStyle.px(14)) * .5));

        search = new TextFieldWidget(SPlayerStyle.textSm(false));
        sidebar.addChild(search);
        search.setEnabled(true).setFocused(true).drawUnderline(false);
        search.setPlaceholder("搜索设置项...");
        search.setBeforeRenderCallback(() -> {
            search.setBounds(SPlayerStyle.px(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2 - 50),
                    SPlayerStyle.px(20));
            search.setPosition(SPlayerStyle.px(SPlayerSettingsGeometry.PAD + 36),
                    SPlayerStyle.px(86) + SPlayerStyle.px(7));
            search.setColor(SPlayerStyle.onSurface());
            search.setDisabledTextColor(SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50));
        });
    }

    private void buildMenu() {
        menu = new ScrollPanel();
        sidebar.addChild(menu);
        menu.setSpacing(SPlayerStyle.px(SPlayerSettingsGeometry.MENU_GAP))
                .setScrollStrength(30)
                .setAlignment(ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL);
        menu.setBeforeRenderCallback(() -> {
            double top = SPlayerStyle.px(136);
            menu.setBounds(SPlayerStyle.px(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD),
                    Math.max(1, sidebar.getHeight() - top - SPlayerStyle.px(64)));
            menu.setPosition(SPlayerStyle.px(SPlayerSettingsGeometry.PAD), top);
            menu.setHidden(searchActive());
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
        searchResults.setBeforeRenderCallback(() -> {
            searchResults.setBounds(sidebar.getWidth(), sidebar.getHeight());
            searchResults.setPosition(0, 0);
            searchResults.setHidden(!searchActive());
        });

        RoundedRectWidget plate = new RoundedRectWidget();
        searchResults.addChild(plate);
        plate.setRadius(SPlayerStyle.RADIUS_LG);
        plate.setGlassSheet(GlassLook.Surface.PLAYER);
        plate.setBeforeRenderCallback(() -> {
            plate.setBounds(SPlayerStyle.px(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2),
                    Math.max(1, sidebar.getHeight() - SPlayerStyle.px(132)));
            plate.setPosition(SPlayerStyle.px(SPlayerSettingsGeometry.PAD), SPlayerStyle.px(128));
            plate.setColor(SPlayerStyle.bright());
        });

        searchList = new ScrollPanel();
        searchResults.addChild(searchList);
        searchList.setSpacing(2).setScrollStrength(30)
                .setAlignment(ScrollPanel.Alignment.VERTICAL_WITH_HORIZONTAL_FILL);
        searchList.setBeforeRenderCallback(() -> {
            searchList.setBounds(SPlayerStyle.px(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2 - 8),
                    Math.max(1, plate.getHeight() - SPlayerStyle.px(8)));
            searchList.setPosition(SPlayerStyle.px(4), SPlayerStyle.px(4));
            searchList.setHidden(!searchActive());
        });
    }

    private void buildFooter() {
        SPlayerButton repo = SPlayerButton.pill(SPlayerIcons.GLOBE, "MuoniumPlayer", SPlayerButton.Variant.GHOST);
        sidebar.addChild(repo);
        repo.font(SPlayerStyle.textSm(false)).iconSize(SPlayerStyle.px(14));
        Tag version = new Tag("v" + com.muoniumplayer.core.MuoniumPlayerExtension.VERSION);
        sidebar.addChild(version);
        // 两个控件的位置在同一次布局里算：Tag 要贴在仓库名右侧，而仓库名的宽度
        // 只有它自己的 beforeRender 跑过才有值——分开挂回调时 Tag 读到的还是 0，于是叠在一起。
        double[] repoWidth = {0};
        repo.setBeforeRenderCallback(() -> {
            repoWidth[0] = repo.preferredWidth(SPlayerStyle.px(28));
            repo.setBounds(repoWidth[0], SPlayerStyle.px(28))
                    .setPosition(SPlayerStyle.px(SPlayerSettingsGeometry.PAD + 1),
                            sidebar.getHeight() - SPlayerStyle.px(44));
        });
        version.setBeforeRenderCallback(() -> version
                .setBounds(version.preferredWidth(), SPlayerStyle.px(22))
                .setPosition(SPlayerStyle.px(SPlayerSettingsGeometry.PAD + 1) + repoWidth[0]
                        + SPlayerStyle.px(6), sidebar.getHeight() - SPlayerStyle.px(41)));
    }

    // ──────────────────────────── 右栏 ────────────────────────────

    private void ensureContent() {
        if (body != null) return;
        content = new Panel();
        dialog.addChild(content);
        content.setClickable(false);
        content.setBeforeRenderCallback(() -> {
            content.setBounds(Math.max(1, dialog.getWidth() - sidebar.getWidth()), dialog.getHeight());
            content.setPosition(sidebar.getWidth(), 0);
            // SPlayer：bg-surface py-6 px-8。
            SPlayerStyle.fill(dialog.getX() + sidebar.getWidth(), dialog.getY(),
                    content.getWidth(), content.getHeight(), 0,
                    SPlayerStyle.a(SPlayerStyle.surface(), 1.0, dialog.getAlpha()));
        });

        body = new ScrollPanel();
        content.addChild(body);
        // 条目卡之间 gap-2.5（10px）。分区头自己的高度里已经含了上下留白，所以它参与同样的间距。
        body.setSpacing(SPlayerStyle.px(SPlayerSettingsGeometry.ROW_GAP)).setScrollStrength(40)
                .setIndicatorInsideViewport();
        body.setAlignment(ScrollPanel.Alignment.VERTICAL);
        body.setBeforeRenderCallback(() -> {
            body.setBounds(Math.max(1, content.getWidth() - SPlayerStyle.px(SPlayerSettingsGeometry.CONTENT_X) * 2),
                    Math.max(1, content.getHeight() - SPlayerStyle.px(SPlayerSettingsGeometry.CONTENT_TOP) * 2));
            body.setPosition(SPlayerStyle.px(SPlayerSettingsGeometry.CONTENT_X),
                    SPlayerStyle.px(SPlayerSettingsGeometry.CONTENT_TOP));
        });
    }

    // ──────────────────────────── 每帧同步 ────────────────────────────

    @Override
    public void onRender(double mouseX, double mouseY) {
        super.onRender(mouseX, mouseY);
        this.lastMouseX = mouseX;
        this.lastMouseY = mouseY;
        ensureContent();
        // 取色器：按住期间每帧跟随指针，松手落盘。
        if (colorDragChannel >= 0) {
            if (!Mouse.isButtonDown(0)) {
                colorDragChannel = -1;
                commit();
            } else if (editingColor != null) {
                applyColorFromMouse(mouseX);
            }
        }
        syncRows();
    }

    private String query() {
        return search == null ? "" : normalize(search.getText());
    }

    private boolean searchActive() {
        return !query().isEmpty();
    }

    static String normalize(String text) {
        return text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
    }

    /** 分类、搜索词、可见性都没变就不重建：右栏那几十张卡每帧 new 一遍是白花钱。 */
    private void syncRows() {
        if (activeCategory.isEmpty()) {
            HudSettingsModel.Category[] all = HudSettingsModel.categories();
            if (all.length > 0) activeCategory = all[0].title;
        }
        String next = activeCategory + "\u0000" + query() + "\u0000" + visibleSignature();
        if (next.equals(signature)) return;
        signature = next;
        rebuild();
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

    private void rebuild() {
        for (AbstractWidget<?> row : contentRows) row.clearViewportHover();
        body.getChildren().clear();
        searchList.getChildren().clear();
        contentRows.clear();
        rows.clear();
        searchRows.clear();

        String q = query();
        if (q.isEmpty()) {
            int index = 0;
            for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
                if (!category.title.equals(activeCategory)) continue;
                for (HudSettingsModel.Group group : category.groups) {
                    List<HudSettingsModel.Entry> visible = new ArrayList<>();
                    for (HudSettingsModel.Entry entry : group.entries) {
                        if (entry.isVisible()) visible.add(entry);
                    }
                    if (visible.isEmpty()) continue;
                    SectionHead head = new SectionHead(group);
                    body.addChild(head);
                    contentRows.add(head);
                    index++;
                    for (HudSettingsModel.Entry entry : visible) {
                        SettingRow row = new SettingRow(entry, category, group, index++);
                        body.addChild(row);
                        contentRows.add(row);
                        rows.add(row);
                    }
                }
                break;
            }
        } else {
            int index = 0;
            for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
                for (HudSettingsModel.Group group : category.groups) {
                    for (HudSettingsModel.Entry entry : group.entries) {
                        if (!entry.isVisible()) continue;
                        String haystack = normalize(entry.getLabel() + " " + entry.description
                                + " " + category.title + " " + group.title
                                + (entry.setting != null ? " " + entry.setting.name() : ""));
                        if (!haystack.contains(q)) continue;
                        SettingRow row = new SettingRow(entry, category, group, index++);
                        searchList.addChild(row);
                        contentRows.add(row);
                        searchRows.add(row);
                    }
                }
            }
            if (searchRows.isEmpty()) {
                LabelWidget empty = new LabelWidget("没有匹配的设置项", SPlayerStyle.textSm(false));
                searchList.addChild(empty);
                empty.setClickable(false);
                empty.setBeforeRenderCallback(() -> empty
                        .setColor(SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50))
                        .setPosition(SPlayerStyle.px(12), SPlayerStyle.px(16)));
            }
        }
        body.invalidateLayout();
        searchList.invalidateLayout();
    }

    // ──────────────────────────── 菜单行 ────────────────────────────

    /** {@code SMenu} medium：42px 行高，选中 {@code bg-primary/10 text-primary} 加左侧主色竖条。 */
    private final class CategoryRow extends AbstractWidget<CategoryRow> {
        private final HudSettingsModel.Category category;
        private final String icon;
        private float hover, active;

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
            double height = SPlayerStyle.px(SPlayerSettingsGeometry.MENU_ROW);
            if (width != getWidth() || height != getHeight()) {
                setBounds(width, height);
                menu.invalidateLayout();
            }
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean selected = category.title.equals(activeCategory);
            hover = SPlayerStyle.approach(hover, isHovering() ? 1f : 0f);
            active = SPlayerStyle.approach(active, selected ? 1f : 0f);
            float alpha = getAlpha();
            int ink = SPlayerStyle.mix(SPlayerStyle.onSurface(), SPlayerStyle.primary(), active);
            if (active > .01f || hover > .01f) {
                SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), SPlayerStyle.RADIUS_LG,
                        SPlayerStyle.a(SPlayerStyle.primary(), .10 * active, alpha));
                SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), SPlayerStyle.RADIUS_LG,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .05 * hover * (1 - active), alpha));
            }
            if (active > .01f) {
                double bar = SPlayerStyle.px(3);
                SPlayerStyle.fill(getX(), getY() + SPlayerStyle.px(8), bar, getHeight() - SPlayerStyle.px(16),
                        bar * .5, SPlayerStyle.a(SPlayerStyle.primary(), active, alpha));
            }
            SPlayerIcons.draw(icon, getX() + SPlayerStyle.px(12) + SPlayerStyle.px(10), getY() + getHeight() * .5,
                    SPlayerStyle.px(20), SPlayerStyle.a(SPlayerStyle.onSurface(), .80 + .20 * active, alpha));
            CFontRenderer font = SPlayerStyle.textSm(false);
            SPlayerStyle.text(font, category.title,
                    getX() + SPlayerStyle.px(12) + SPlayerStyle.px(20) + SPlayerStyle.px(12),
                    getY() + getHeight() * .5,
                    getX() + getWidth() - (getX() + SPlayerStyle.px(12) + SPlayerStyle.px(20) + SPlayerStyle.px(12)) - SPlayerStyle.px(10),
                    SPlayerStyle.a(ink, .80 + .20 * active, alpha));
        }

        @Override
        public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
            if (mouseButton != 0) return false;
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
                    SPlayerStyle.px(14),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, getAlpha()));
        }
    }

    /** {@code STag}：小号胶囊标签。 */
    private final class Tag extends AbstractWidget<Tag> {
        private final String text;

        Tag(String text) {
            this.text = text;
            setClickable(false);
        }

        double preferredWidth() {
            return SPlayerStyle.textXs(false).getStringWidthD(text) + SPlayerStyle.px(14);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), getHeight() * .5,
                    SPlayerStyle.a(SPlayerStyle.onSurface(), .08, getAlpha()));
            SPlayerStyle.text(SPlayerStyle.textXs(false), text, getX() + SPlayerStyle.px(7),
                    getY() + getHeight() * .5, getWidth() - SPlayerStyle.px(14),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), 1.0, getAlpha()));
        }
    }

    // ──────────────────────────── 分区标题 ────────────────────────────

    /**
     * {@code SettingsSection} 的头：18px 粗体 + 前面一根 3×16 的主色竖条，{@code mb-3}，
     * 分区之间再空 {@code mb-8}（32px）。
     */
    private final class SectionHead extends AbstractWidget<SectionHead> {
        private final HudSettingsModel.Group group;

        SectionHead(HudSettingsModel.Group group) {
            this.group = group;
            setClickable(false);
            setBeforeRenderCallback(this::measure);
        }

        /** 与 {@link SettingRow#measure} 同理：高度要在滚动区排版之前定下来。 */
        private void measure() {
            double width = Math.max(1, getParent().getWidth());
            double height = SPlayerStyle.px(SPlayerSettingsGeometry.sectionHeight());
            if (width != getWidth() || height != getHeight()) {
                setBounds(width, height);
                if (getParent() instanceof ScrollPanel scroll) scroll.invalidateLayout();
            }
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = getAlpha();
            double height = getHeight();
            double tickW = SPlayerStyle.px(3), tickH = SPlayerStyle.px(16);
            SPlayerStyle.fill(getX() + SPlayerStyle.px(4), getY() + SPlayerStyle.px(1), tickW, tickH,
                    tickW * .5, SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
            SPlayerStyle.text(SPlayerStyle.textLg(), group.title,
                    getX() + SPlayerStyle.px(4) + tickW + SPlayerStyle.px(8),
                    getY() + SPlayerStyle.px(1) + tickH * .5,
                    Math.max(1, getWidth() - SPlayerStyle.px(20)),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
        }
    }

    // ──────────────────────────── 条目卡片 ────────────────────────────

    /** 一条设置：{@code rounded-xl bg-surface-panel px-4 py-3.5}，左标签右控件。 */
    private final class SettingRow extends AbstractWidget<SettingRow> {
        private final HudSettingsModel.Entry entry;
        private final HudSettingsModel.Category category;
        private final HudSettingsModel.Group group;
        private final int index;
        private float hover;
        private double labelHeight;
        /** measure() 量好的说明折行，onRender 只读不算。 */
        private List<String> descLines = List.of();
        private Control control;

        SettingRow(HudSettingsModel.Entry entry, HudSettingsModel.Category category,
                   HudSettingsModel.Group group, int index) {
            this.entry = entry;
            this.category = category;
            this.group = group;
            this.index = index;
            setClickable(false);
            // 高度必须在父容器排版之前定下来：ScrollPanel 先 alignChildren 再渲染子项，
            // 而「子项数/视口/滚动值」都没变时它会跳过重排。等到 onRender 里才算高度，
            // 第一帧所有行就全是 0 高、叠在 y=0，之后也不再重排 —— 只有滚动一下才恢复。
            setBeforeRenderCallback(this::measure);
        }

        /** 算出本行宽高；尺寸变了就请求滚动区重排。 */
        private void measure() {
            if (control == null) {
                control = newControl(entry);
                addChild(control);
            }
            double width = Math.max(1, getParent().getWidth());
            double controlHeight = control.preferredHeight();
            double textWidth = Math.max(1, width - SPlayerStyle.px(SPlayerSettingsGeometry.ROW_PAD_X) * 2
                    - SPlayerStyle.px(SPlayerSettingsGeometry.CONTROL_WIDTH) - SPlayerStyle.px(16));
            String desc = entry.description == null ? "" : entry.description;
            List<String> lines = wrap(SPlayerStyle.textSm(false), desc, textWidth);
            double titleHeight = SPlayerStyle.textBase(false).getStringHeight(entry.getLabel());
            double label = titleHeight + (lines.isEmpty() ? 0
                    : SPlayerStyle.px(2) + lines.size() * SPlayerStyle.px(20));
            double height = SPlayerStyle.px(SPlayerSettingsGeometry.rowHeight(
                    label / SPlayerStyle.UNIT, controlHeight / SPlayerStyle.UNIT));
            double top = (height - Math.max(label, controlHeight)) * .5;
            double cx = width - SPlayerStyle.px(SPlayerSettingsGeometry.ROW_PAD_X)
                    - SPlayerStyle.px(SPlayerSettingsGeometry.CONTROL_WIDTH);
            double cy = top + (Math.max(label, controlHeight) - controlHeight) * .5;
            if (width != getWidth() || height != getHeight()) {
                setBounds(width, height);
                if (getParent() instanceof ScrollPanel scroll) scroll.invalidateLayout();
            }
            labelHeight = label;
            descLines = lines;
            control.setBounds(SPlayerStyle.px(SPlayerSettingsGeometry.CONTROL_WIDTH), controlHeight);
            control.setPosition(cx, cy);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean disabled = !entry.isVisible() || entry.isLocked();
            hover = SPlayerStyle.approach(hover, !disabled && testHovered(mouseX, mouseY) ? 1f : 0f);
            float alpha = getAlpha() * (disabled ? .5f : 1f);
            double width = Math.max(1, getParent().getWidth());
            double textWidth = Math.max(1, width - SPlayerStyle.px(SPlayerSettingsGeometry.ROW_PAD_X) * 2
                    - SPlayerStyle.px(SPlayerSettingsGeometry.CONTROL_WIDTH) - SPlayerStyle.px(16));
            double controlHeight = control.preferredHeight();
            double height = getHeight();
            double titleHeight = labelHeight - (descLines.isEmpty() ? 0
                    : SPlayerStyle.px(2) + descLines.size() * SPlayerStyle.px(20));
            String title = entry.getLabel();

            // 卡片底：bg-surface-panel + border-outline-variant/15。
            SPlayerStyle.fill(getX(), getY(), width, height, SPlayerStyle.px(SPlayerSettingsGeometry.ROW_RADIUS),
                    SPlayerStyle.a(SPlayerStyle.card(), 1.0, alpha));
            SPlayerStyle.stroke(getX(), getY(), width, height, SPlayerStyle.px(SPlayerSettingsGeometry.ROW_RADIUS),
                    SPlayerStyle.px(1), SPlayerStyle.a(SPlayerStyle.onSurface(), .08 + .04 * hover, alpha));
            if (hover > .01f) {
                SPlayerStyle.fill(getX(), getY(), width, height, SPlayerStyle.px(SPlayerSettingsGeometry.ROW_RADIUS),
                        SPlayerStyle.a(SPlayerStyle.primary(), .03 * hover, alpha));
            }

            double padX = SPlayerStyle.px(SPlayerSettingsGeometry.ROW_PAD_X);
            double blockHeight = Math.max(labelHeight, controlHeight);
            double top = getY() + (height - blockHeight) * .5;
            SPlayerStyle.text(SPlayerStyle.textBase(false), title, getX() + padX, top + titleHeight * .5,
                    textWidth, SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
            double descY = top + titleHeight + SPlayerStyle.px(2);
            for (String line : descLines) {
                SPlayerStyle.text(SPlayerStyle.textSm(false), line, getX() + padX, descY + SPlayerStyle.px(10),
                        textWidth, SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .70, alpha));
                descY += SPlayerStyle.px(20);
            }

            control.setAlpha(alpha);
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
            return SPlayerStyle.px(34);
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
        private float knob;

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
            double w = SPlayerStyle.px(40), h = SPlayerStyle.px(22);
            boolean on = entry.isOn();
            knob = SPlayerStyle.approach(knob, on ? 1f : 0f);
            float alpha = getAlpha();
            double x = getX() + getWidth() - w, y = getY() + (getHeight() - h) * .5;
            SPlayerStyle.fill(x, y, w, h, h * .5,
                    SPlayerStyle.a(on ? SPlayerStyle.primary() : SPlayerStyle.onSurface(),
                            (on ? .80 : .20) + .06 * (isHovering() ? 1 : 0), alpha));
            double size = SPlayerStyle.px(16);
            SPlayerStyle.circle(x + SPlayerStyle.px(3) + size * .5 + (w - size - SPlayerStyle.px(6)) * knob,
                    y + h * .5, size * .5, SPlayerStyle.a(0xFFFFFF, 1.0, alpha));
        }

        @Override
        double preferredHeight() {
            return SPlayerStyle.px(22);
        }
    }

    /** {@code SSlider}：4px 轨道、14px 滑块、右侧数值。拖动只改内存，松手落盘。 */
    private final class SliderControl extends Control {
        private boolean dragging;
        private float hover;

        SliderControl(HudSettingsModel.Entry entry) {
            super(entry);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            HudSetting setting = entry.setting;
            if (setting == null) return;
            hover = SPlayerStyle.approach(hover, testHovered(mouseX, mouseY) && usable() ? 1f : 0f);
            if (dragging) {
                if (TouchGestures.get().isVerticalDrag()) {
                    dragging = false;
                } else if (Mouse.isButtonDown(0)) {
                    applyFromMouse(mouseX);
                } else {
                    dragging = false;
                    commit();
                }
            }
            float alpha = getAlpha();
            double valueW = SPlayerStyle.px(52);
            double trackW = Math.max(1, getWidth() - valueW - SPlayerStyle.px(12));
            double trackH = SPlayerStyle.px(4), thumb = SPlayerStyle.px(14);
            double trackX = getX(), trackY = getY() + getHeight() * .5;
            float min = setting.getMin(), max = setting.getMax();
            float ratio = max <= min ? 0 : (setting.getValue() - min) / (max - min);
            ratio = Math.max(0f, Math.min(1f, ratio));
            SPlayerStyle.fill(trackX, trackY - trackH * .5, trackW, trackH, trackH * .5,
                    SPlayerStyle.a(SPlayerStyle.onSurface(), .12, alpha));
            SPlayerStyle.fill(trackX, trackY - trackH * .5, trackW * ratio, trackH, trackH * .5,
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
            SPlayerStyle.circle(trackX + trackW * ratio, trackY, thumb * .5,
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));

            String value = HudSettingsModel.formatValue(setting, setting.getValue());
            SPlayerStyle.text(SPlayerStyle.textSm(false), value, getX() + getWidth() - valueW,
                    trackY, valueW, SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), 1.0, alpha));
        }

        @Override
        public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
            if (mouseButton != 0 || !usable()) return false;
            dragging = true;
            applyFromMouse(getX() + relativeX);
            return true;
        }

        private void applyFromMouse(double mouseX) {
            HudSetting setting = entry.setting;
            double valueW = SPlayerStyle.px(52);
            double trackW = Math.max(1, getWidth() - valueW - SPlayerStyle.px(12));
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
            return SPlayerStyle.px(14);
        }
    }

    /** {@code SSelect}：34px 高触发器（bg-field、on-surface/20 描边、右侧下箭头），点开浮层。 */
    private final class ChoiceControl extends Control {
        private float hover;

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
            hover = SPlayerStyle.approach(hover, isHovering() && usable() ? 1f : 0f);
            boolean open = openChoice == entry;
            float alpha = getAlpha();
            double h = SPlayerStyle.px(34), r = SPlayerStyle.RADIUS_LG;
            SPlayerStyle.fill(getX(), getY() + (getHeight() - h) * .5, getWidth(), h, r,
                    SPlayerStyle.a(SPlayerStyle.mix(SPlayerStyle.bright(), SPlayerStyle.onSurface(),
                            open ? .06 : .02 * hover), 1.0, alpha));
            SPlayerStyle.stroke(getX(), getY() + (getHeight() - h) * .5, getWidth(), h, r, SPlayerStyle.px(1),
                    SPlayerStyle.a(open ? SPlayerStyle.primary() : SPlayerStyle.onSurface(),
                            open ? 1.0 : .20 + .30 * hover, alpha));
            if (open) {
                SPlayerStyle.stroke(getX(), getY() + (getHeight() - h) * .5, getWidth(), h, r + SPlayerStyle.px(2),
                        SPlayerStyle.px(2), SPlayerStyle.a(SPlayerStyle.primary(), .25, alpha));
            }
            SPlayerStyle.text(SPlayerStyle.textSm(false), entry.getValueText(), getX() + SPlayerStyle.px(12),
                    getY() + getHeight() * .5, getWidth() - SPlayerStyle.px(36),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
            // 箭头：打开时转 180°。
            SkijaGfx.pushMatrix();
            try {
                double cx = getX() + getWidth() - SPlayerStyle.px(14), cy = getY() + getHeight() * .5;
                SkijaGfx.translate(cx, cy);
                SkijaGfx.rotateZ(open ? 180f : 0f);
                SPlayerIcons.draw(SPlayerIcons.CHEVRON_DOWN, 0, 0, SPlayerStyle.px(14),
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, alpha));
            } finally {
                SkijaGfx.popMatrix();
            }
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
            double h = SPlayerStyle.px(34), r = SPlayerStyle.RADIUS_LG;
            double y = getY() + (getHeight() - h) * .5;
            boolean editing = editingColor == entry;
            SPlayerStyle.fill(getX(), y, getWidth(), h, r, SPlayerStyle.a(SPlayerStyle.bright(), 1.0, alpha));
            SPlayerStyle.stroke(getX(), y, getWidth(), h, r, SPlayerStyle.px(1),
                    SPlayerStyle.a(editing ? SPlayerStyle.primary() : SPlayerStyle.onSurface(),
                            editing ? 1.0 : .20, alpha));
            Color color = entry.getColor();
            double swatch = SPlayerStyle.px(18);
            SPlayerStyle.fill(getX() + SPlayerStyle.px(8), y + (h - swatch) * .5, swatch, swatch, SPlayerStyle.px(4),
                    SPlayerStyle.a(color.getRGB(), 1.0, alpha));
            SPlayerStyle.stroke(getX() + SPlayerStyle.px(8), y + (h - swatch) * .5, swatch, swatch, SPlayerStyle.px(4),
                    SPlayerStyle.px(1), SPlayerStyle.a(SPlayerStyle.onSurface(), .25, alpha));
            SPlayerStyle.text(SPlayerStyle.textSm(false), String.format(Locale.ROOT, "#%06X", color.getRGB() & 0xFFFFFF),
                    getX() + SPlayerStyle.px(34), y + h * .5, getWidth() - SPlayerStyle.px(44),
                    SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
        }
    }

    /** {@code SButton} secondary small：动作与无选项的 CHOICE。 */
    private final class ButtonControl extends Control {
        private float hover;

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
            hover = SPlayerStyle.approach(hover, isHovering() && usable() ? 1f : 0f);
            float alpha = getAlpha();
            String text = entry.kind == HudSettingsModel.Kind.ACTION || entry.getChoices().length == 0
                    ? entry.getValueText().isEmpty() ? "执行" : entry.getValueText() : entry.getValueText();
            CFontRenderer font = SPlayerStyle.textSm(false);
            double textW = font.getStringWidthD(text);
            double w = Math.min(getWidth(), textW + SPlayerStyle.px(24));
            double h = SPlayerStyle.px(30);
            double x = getX() + getWidth() - w, y = getY() + (getHeight() - h) * .5;
            SPlayerStyle.fill(x, y, w, h, SPlayerStyle.px(6),
                    SPlayerStyle.a(SPlayerStyle.primary(), .16 + .06 * hover, alpha));
            SPlayerStyle.text(font, text, x + SPlayerStyle.px(12), y + h * .5, w - SPlayerStyle.px(24),
                    SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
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
            SPlayerStyle.text(SPlayerStyle.textSm(false), value, getX(), getY() + getHeight() * .5, getWidth(),
                    SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), 1.0, getAlpha()));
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
        double rowH = SPlayerStyle.px(34);
        double width = SPlayerStyle.px(SPlayerSettingsGeometry.CONTROL_WIDTH);
        // 锚在触发器下方 4px；下方放不下就翻到上面。
        double x = dialog.getX() + dialog.getWidth() - SPlayerStyle.px(SPlayerSettingsGeometry.CONTENT_X)
                - SPlayerStyle.px(SPlayerSettingsGeometry.ROW_PAD_X) - width;
        double anchorBottom = choiceAnchorBottom(entry);
        double height = SPlayerStyle.px(8) + choices.length * rowH;
        double y = anchorBottom + SPlayerStyle.px(4);
        if (y + height > dialog.getY() + dialog.getHeight() - SPlayerStyle.px(12)) {
            y = anchorBottom - SPlayerStyle.px(34) - SPlayerStyle.px(4) - height;
        }
        y = Math.max(dialog.getY() + SPlayerStyle.px(12), y);
        shadow(x, y, width, height, SPlayerStyle.RADIUS_XL);
        SPlayerStyle.fill(x, y, width, height, SPlayerStyle.RADIUS_XL,
                SPlayerStyle.a(SPlayerStyle.bright(), 1.0, alpha));
        SPlayerStyle.stroke(x, y, width, height, SPlayerStyle.RADIUS_XL, SPlayerStyle.px(1),
                SPlayerStyle.a(SPlayerStyle.onSurface(), .08, alpha));
        double rowY = y + SPlayerStyle.px(4);
        String current = entry.getValueText();
        for (String choice : choices) {
            boolean hovered = inside(lastMouseX, lastMouseY, x + SPlayerStyle.px(4), rowY,
                    width - SPlayerStyle.px(8), rowH);
            boolean selected = choice.equals(current);
            if (hovered) {
                SPlayerStyle.fill(x + SPlayerStyle.px(4), rowY, width - SPlayerStyle.px(8), rowH, SPlayerStyle.RADIUS_MD,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .08, alpha));
            }
            SPlayerStyle.text(SPlayerStyle.textSm(false), choice, x + SPlayerStyle.px(12), rowY + rowH * .5,
                    width - SPlayerStyle.px(40),
                    SPlayerStyle.a(selected ? SPlayerStyle.primary() : SPlayerStyle.onSurface(), 1.0, alpha));
            if (selected) {
                SPlayerIcons.draw(SPlayerIcons.CHECK, x + width - SPlayerStyle.px(14), rowY + rowH * .5,
                        SPlayerStyle.px(14), SPlayerStyle.a(SPlayerStyle.primary(), 1.0, alpha));
            }
            rowY += rowH;
        }
    }

    /** 触发器的下沿（屏幕坐标）；找不到那行时退到弹窗中线。 */
    private double choiceAnchorBottom(HudSettingsModel.Entry entry) {
        Control control = findControl(entry);
        return control == null ? dialog.getY() + dialog.getHeight() * .5
                : control.getY() + control.getHeight() * .5 + SPlayerStyle.px(17);
    }

    private Control findControl(HudSettingsModel.Entry entry) {
        for (SettingRow row : rows) if (row.entry == entry) return row.control;
        for (SettingRow row : searchRows) if (row.entry == entry) return row.control;
        return null;
    }

    private void drawColorEditor() {
        HudSettingsModel.Entry entry = editingColor;
        float alpha = dialog.getAlpha();
        double width = SPlayerStyle.px(248), height = SPlayerStyle.px(196);
        Control control = findControl(entry);
        double x = control == null ? dialog.getX() + dialog.getWidth() * .5
                : control.getX() + control.getWidth() - width;
        double y = control == null ? dialog.getY() + dialog.getHeight() * .5
                : control.getY() - height - SPlayerStyle.px(8);
        x = Math.max(dialog.getX() + SPlayerStyle.px(12),
                Math.min(x, dialog.getX() + dialog.getWidth() - width - SPlayerStyle.px(12)));
        if (y < dialog.getY() + SPlayerStyle.px(12)) {
            y = control == null ? y : control.getY() + control.getHeight() + SPlayerStyle.px(8);
        }
        shadow(x, y, width, height, SPlayerStyle.RADIUS_XL);
        SPlayerStyle.fill(x, y, width, height, SPlayerStyle.RADIUS_XL,
                SPlayerStyle.a(SPlayerStyle.bright(), 1.0, alpha));
        SPlayerStyle.stroke(x, y, width, height, SPlayerStyle.RADIUS_XL, SPlayerStyle.px(1),
                SPlayerStyle.a(SPlayerStyle.onSurface(), .08, alpha));
        double pad = SPlayerStyle.px(12);
        drawHsvSlider(x + pad, y + pad, width - pad * 2, 0);
        drawHsvSlider(x + pad, y + pad + SPlayerStyle.px(30), width - pad * 2, 1);
        drawHsvSlider(x + pad, y + pad + SPlayerStyle.px(60), width - pad * 2, 2);
        double sw = SPlayerStyle.px(40);
        int rgb = currentColor();
        SPlayerStyle.fill(x + pad, y + pad + SPlayerStyle.px(96), sw, SPlayerStyle.px(28), SPlayerStyle.px(6),
                SPlayerStyle.a(rgb, 1.0, alpha));
        SPlayerStyle.stroke(x + pad, y + pad + SPlayerStyle.px(96), sw, SPlayerStyle.px(28), SPlayerStyle.px(6),
                SPlayerStyle.px(1), SPlayerStyle.a(SPlayerStyle.onSurface(), .25, alpha));
        SPlayerStyle.text(SPlayerStyle.textSm(false), String.format(Locale.ROOT, "#%06X", rgb & 0xFFFFFF),
                x + pad + sw + SPlayerStyle.px(10), y + pad + SPlayerStyle.px(110), width - pad * 2 - sw - SPlayerStyle.px(10),
                SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
    }

    /** 三条 HSV 通道滑条：色相是彩虹带，饱和/明度是两端渐变。 */
    private void drawHsvSlider(double x, double y, double width, int channel) {
        float alpha = dialog.getAlpha();
        double trackH = SPlayerStyle.px(10), r = trackH * .5;
        double knob = SPlayerStyle.px(14);
        double value = switch (channel) {
            case 0 -> colorHue;
            case 1 -> colorSaturation;
            default -> colorBrightness;
        };
        if (channel == 0) {
            int segments = 24;
            double segmentWidth = width / segments;
            for (int i = 0; i < segments; i++) {
                int from = alpha(Color.HSBtoRGB(i / (float) segments, 1f, 1f), alpha);
                int to = alpha(Color.HSBtoRGB((i + 1) / (float) segments, 1f, 1f), alpha);
                SkijaShapes.roundedRectGradient(x + i * segmentWidth, y, segmentWidth + .5, trackH, r,
                        from, to, true);
            }
        } else {
            int from = channel == 1 ? Color.HSBtoRGB(colorHue, 0f, colorBrightness) : 0x000000;
            int to = channel == 1 ? Color.HSBtoRGB(colorHue, 1f, colorBrightness)
                    : Color.HSBtoRGB(colorHue, colorSaturation, 1f);
            SkijaShapes.roundedRectGradient(x, y, width, trackH, r,
                    alpha(from, alpha), alpha(to, alpha), true);
        }
        SPlayerStyle.circle(x + width * value, y + trackH * .5, knob * .5,
                SPlayerStyle.a(0xFFFFFF, .96, alpha));
        SPlayerStyle.circle(x + width * value, y + trackH * .5, (knob - SPlayerStyle.px(4)) * .5,
                SPlayerStyle.a(currentColor(), 1.0, alpha));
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
    }

    private int currentColor() {
        return Color.HSBtoRGB(colorHue, colorSaturation, colorBrightness);
    }

    private void closeColorEditor() {
        if (editingColor == null) return;
        editingColor = null;
        commit();
    }

    /** 取色器里当前指针按住的通道；-1 表示没在拖。 */
    private int colorDragChannel = -1;

    private boolean handleColorClick(double mouseX, double mouseY, boolean press) {
        if (editingColor == null) return false;
        double width = SPlayerStyle.px(248), pad = SPlayerStyle.px(12);
        Control control = findControl(editingColor);
        double x = control == null ? dialog.getX() + dialog.getWidth() * .5
                : control.getX() + control.getWidth() - width;
        double y = control == null ? dialog.getY() + dialog.getHeight() * .5
                : control.getY() - SPlayerStyle.px(196) - SPlayerStyle.px(8);
        x = Math.max(dialog.getX() + SPlayerStyle.px(12),
                Math.min(x, dialog.getX() + dialog.getWidth() - width - SPlayerStyle.px(12)));
        if (y < dialog.getY() + SPlayerStyle.px(12) && control != null) {
            y = control.getY() + control.getHeight() + SPlayerStyle.px(8);
        }
        double sx = x + pad, sw = width - pad * 2;
        for (int channel = 0; channel < 3; channel++) {
            double sy = y + pad + channel * SPlayerStyle.px(30);
            if (inside(mouseX, mouseY, sx - SPlayerStyle.px(6), sy - SPlayerStyle.px(6),
                    sw + SPlayerStyle.px(12), SPlayerStyle.px(22))) {
                colorDragChannel = channel;
                applyColorFromMouse(mouseX, sx, sw, channel);
                return true;
            }
        }
        // 点在取色器面板内但不在滑条上：吞掉，不落到后面的条目上。
        return inside(mouseX, mouseY, x, y, width, SPlayerStyle.px(196));
    }

    private void applyColorFromMouse(double mouseX, double x, double width, int channel) {
        float value = (float) Math.max(0, Math.min(1, (mouseX - x) / Math.max(1, width)));
        if (editingColor == null || !usable(editingColor)) return;
        if (channel == 0) colorHue = value;
        else if (channel == 1) colorSaturation = value;
        else colorBrightness = value;
        changed(() -> editingColor.setColor(new Color(currentColor())));
    }

    private boolean handleChoiceClick(double mouseX, double mouseY) {
        HudSettingsModel.Entry entry = openChoice;
        if (entry == null) return false;
        openChoice = null;
        String[] choices = entry.getChoices();
        double rowH = SPlayerStyle.px(34);
        double width = SPlayerStyle.px(SPlayerSettingsGeometry.CONTROL_WIDTH);
        double x = dialog.getX() + dialog.getWidth() - SPlayerStyle.px(SPlayerSettingsGeometry.CONTENT_X)
                - SPlayerStyle.px(SPlayerSettingsGeometry.ROW_PAD_X) - width;
        double anchorBottom = choiceAnchorBottom(entry);
        double height = SPlayerStyle.px(8) + choices.length * rowH;
        double y = anchorBottom + SPlayerStyle.px(4);
        if (y + height > dialog.getY() + dialog.getHeight() - SPlayerStyle.px(12)) {
            y = anchorBottom - SPlayerStyle.px(34) - SPlayerStyle.px(4) - height;
        }
        y = Math.max(dialog.getY() + SPlayerStyle.px(12), y);
        double rowY = y + SPlayerStyle.px(4);
        for (String choice : choices) {
            if (inside(mouseX, mouseY, x + SPlayerStyle.px(4), rowY, width - SPlayerStyle.px(8), rowH)) {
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
        canvas.drawRRect(RRect.makeXYWH((float) x, (float) (y + SPlayerStyle.px(3)),
                        (float) width, (float) height, (float) radius),
                SkijaGfx.fillBlurred(SPlayerStyle.a(0x000000, .30, dialog.getAlpha()), (float) SPlayerStyle.px(8)));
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
        super.onMouseClickReceived(mouseX, mouseY, mouseButton);
    }

    @Override
    public void onDWheelReceived(double mouseX, double mouseY, int dWheel) {
        if (openChoice != null || editingColor != null) return;
        super.onDWheelReceived(mouseX, mouseY, dWheel);
    }

    private void applyColorFromMouse(double mouseX) {
        double width = SPlayerStyle.px(248), pad = SPlayerStyle.px(12);
        Control control = findControl(editingColor);
        double x = control == null ? dialog.getX() + dialog.getWidth() * .5
                : control.getX() + control.getWidth() - width;
        x = Math.max(dialog.getX() + SPlayerStyle.px(12),
                Math.min(x, dialog.getX() + dialog.getWidth() - width - SPlayerStyle.px(12)));
        applyColorFromMouse(mouseX, x + pad, width - pad * 2, colorDragChannel);
    }
}
