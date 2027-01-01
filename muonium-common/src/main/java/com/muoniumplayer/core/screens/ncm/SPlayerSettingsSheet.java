package com.muoniumplayer.core.screens.ncm;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.core.rendering.ui.control.ChoiceMenuLayout;
import com.muoniumplayer.core.rendering.ui.control.ColorPickerLayout;
import com.muoniumplayer.core.rendering.ui.control.SettingInput;
import com.muoniumplayer.core.rendering.ui.control.SettingsControlPaint;
import com.muoniumplayer.core.rendering.ui.control.SliderScale;
import com.muoniumplayer.core.rendering.ui.control.ToggleMotion;
import com.muoniumplayer.core.screens.hud.SettingSlider;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.rendering.ui.theme.SettingsMetrics;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.ncm.search.SettingsSearch;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.BrandVectorIcons;
import com.muoniumplayer.core.rendering.texture.AccountAvatar;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.motion.MotionCurve;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.screens.ncm.effects.EffectsMotion;
import com.muoniumplayer.core.screens.ncm.effects.EffectsPalette;
import com.muoniumplayer.core.screens.ncm.effects.WorkbenchControls;
import com.muoniumplayer.core.screens.ncm.SPlayerSettingsMotion.Press;
import com.muoniumplayer.core.rendering.ui.widgets.DialogWidgets;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.rendering.ui.widgets.TextFieldWidget;
import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.ncm.music.MusicPlatform;
import com.muoniumplayer.core.ncm.music.MusicServices;
import com.muoniumplayer.core.settings.NCMPlayerConfig;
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
 * 播放器内的全局设置。目录、正文、搜索和色卡都读同一个 HudSettingsModel。
 * 每页只持有显示状态，所有修改仍通过条目提交。
 */
public final class SPlayerSettingsSheet extends NcmSheet {

    private SettingsPalette palette;
    private final Tween lightness = new Tween(0, 280, t -> t * t * (3 - 2 * t));
    private EffectsPalette colors;
    private WorkbenchControls workbench;
    private SPlayerSettingsTabs tabs;
    private final SPlayerSettingsRail rail = new SPlayerSettingsRail();
    /** 上一页仅在离场时绘制。它从不挂回输入树，也不拥有纹理或画布。 */
    private Panel leaving;
    private boolean paintingExit;
    private double leavingOpacity;
    private final Tween topShade = new Tween(0, 120, SettingsMotion.EASE_OUT);
    private final Tween bottomShade = new Tween(0, 120, SettingsMotion.EASE_OUT);
    private HudSettingsModel.Category page;
    private final EffectsMotion.Spring indicator =
            new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    private boolean indicatorReady;
    private final Tween headerHover = new Tween(0, 170, SettingsMotion.EASE_OUT);
    private final SPlayerSettingsGlyph headingGlyph = new SPlayerSettingsGlyph();
    private final Press changePulse = new Press();
    private final Tween saveMark = new Tween(0, 155, SettingsMotion.EASE_OUT);
    private boolean showingSave;
    private long savedAt;
    private int menuGroups;
    private double rowSize;
    private boolean menuReveal;
    private double previousWidth;
    private long fontRevision;
    private int resultIndex;
    private String listedQuery = "";
    private long resultsAt;
    private final List<SearchResultRow> results = new ArrayList<>();
    private final Tween searchHover = new Tween(0, 160, SettingsMotion.EASE_OUT);
    private Panel dialog, sidebar, content;
    private ScrollPanel menu, body, searchList;
    private TextFieldWidget search;
    private Panel searchResults;

    private final List<CategoryRow> menuRows = new ArrayList<>();
    private final List<SettingRow> rows = new ArrayList<>();
    /** 搜索跳转后要高亮的那一条，以及高亮到期的时刻（纳秒）。 */
    private HudSettingsModel.Entry highlightKey;
    private long highlightUntil;
    /** 搜索跳转后要滚到视野中央的那一条；滚过一次就清。 */
    private HudSettingsModel.Entry scrollTarget;

    private static final int[] MEDIA_COLORS = {0xFFF26067, 0xFF41C9A1, 0xFF65A6FF, 0xFFB48CFF, 0xFFF3B454};
    private static final String[] MEDIA_LABELS = {"歌曲与解码", "封面", "歌词", "分析", "临时", "剩余"};
    private SheetHeroRelay.Origin accountOrigin;

    @Override
    public void claimHero(SheetHeroRelay.Origin origin) {
        if (origin != null) accountOrigin = origin;
    }

    void showAccounts() {
        if (!"账号与音源".equals(activeCategory)) {
            if (search != null) clearSearch();
            activeCategory = "账号与音源";
        }
    }

    void showStorage() { activeCategory = hasGameUi() ? "模板与缓存" : "缓存管理"; }

    private String activeCategory = "";
    private String signature = "";
    private String displayedPage = "";

    private HudSettingsModel.Entry openChoice;
    private ChoiceControl choiceAnchor;
    private SPlayerChoicePopup choicePopup;
    private final EffectsMotion colorOpacity = new EffectsMotion(0);
    private final Tween hueHover = new Tween(0, 140, SettingsMotion.EASE_OUT);
    private final Tween svHover = new Tween(0, 140, SettingsMotion.EASE_OUT);
    private final Press hexError = new Press();
    private boolean colorClosing;
    private HudSettingsModel.Entry editingColor;
    private float colorHue, colorSaturation, colorBrightness;
    private double lastMouseX = -1e6, lastMouseY = -1e6;
    /** 有改过内存还没落盘：滑条拖动、取色器拖动途中置位，松手/关面板时统一保存。 */
    private boolean pendingSave;

    /** 本层的缩放系数；每帧从宿主宽度重算，窗口变了整层跟着等比缩放。 */
    private double unit = 1.0;
    /** 只在切分类时重置。搜索、显隐与锁定变化沿用本页的时钟。 */
    private long pageEnteredAt;

    /** 设计像素转播放器布局坐标。 */
    private double u(double css) {
        return css * this.unit;
    }

    private final SPlayerSettingsFonts fonts = new SPlayerSettingsFonts();

    private CFontRenderer font(double size, boolean bold) {
        return fonts.get(size, bold);
    }

    @Override
    public void onInit() {
        beginPage();
        // 等第一帧拿到宿主边界再创建控件。
    }

    public void handleEscape() {
        if (sorting != null) { cancelSort(); return; }
        if (this.openChoice != null) {
            closeChoice();
            return;
        }
        if (this.editingColor != null) {
            if (hexEditing) {
                hexEditing = false;
                hexField.setFocused(false);
                return;
            }
            closeColorEditor();
            return;
        }
        // 数值框正在输入时，Esc 的意思是「不要刚才输的」，不是关掉整个设置。
        // 输入框自己会把 Esc 放行上来（TextFieldWidget 不吃 ESC），所以一定会走到这里。
        if (editingSlider != null) {
            editingSlider.cancelEdit();
            return;
        }
        if (search != null && (!query().isEmpty() || search.isFocused())) {
            clearSearch();
            return;
        }
        dispose();
    }

    @Override
    public void dispose() {
        if (!closing) finishEdits();
        super.dispose();
    }

    /** 宿主要关掉整层：把拖动途中只改了内存的值落盘，再收起浮层。 */
    public void flush() {
        finishEdits();
        releaseBrushes();
    }

    private void releaseBrushes() {
        leaving = null;
        fonts.close();
        if (workbench != null) workbench.close();
        workbench = null;
    }

    private void finishEdits() {
        cancelSort();
        if (search != null) search.setFocused(false);
        if (hexEditing) commitHex();
        choiceAnchor = null;
        this.openChoice = null;
        choicePopup = null;
        colorClosing = false;
        this.editingColor = null;
        resetColorEditorState();
        // 输到一半的数值：按「失焦即提交」处理，别把草稿丢掉。
        if (editingSlider != null) editingSlider.commitEdit();
        for (SettingRow row : rows) if (row.control instanceof SliderControl slider) slider.dragging = false;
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

    @Override
    public boolean shouldClose() {
        if (!super.shouldClose()) return false;
        releaseBrushes();
        return true;
    }

    // ──────────────────────────── 左栏 ────────────────────────────

    private void buildSidebar() {
        sidebar = new Panel() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), 0,
                        SPlayerStyle.a(palette.panel(), 1, getAlpha()));
                SkijaShapes.roundedRectGradient(getX(), getY(), getWidth(), u(154), 0,
                        SPlayerStyle.a(palette.primary(), .065, getAlpha()), 0, false);
            }
        };
        contentHost.addChild(sidebar);
        sidebar.setClickable(false);
        sidebar.setBeforeRenderCallback(() ->
                sidebar.setBounds(u(SPlayerSettingsGeometry.SIDEBAR), dialog.getHeight()));

        AbstractWidget<?> heading = new Heading();
        sidebar.addChild(heading);
        heading.setClickable(true);
        heading.setBeforeRenderCallback(() -> heading
                .setBounds(u(SPlayerSettingsGeometry.SIDEBAR), u(SPlayerSettingsGeometry.TITLE_HIT_HEIGHT))
                .setPosition(0, 0));
        buildSearch();
        buildMenu();
        buildSearchResults();
        buildFooter();
    }

    private final class Heading extends AbstractWidget<Heading> {
        private final Tween hover = new Tween(0, SettingsMotion.CARD_MS, SettingsMotion.EASE_OUT);
        private final Tween down = new Tween(0, 85, SettingsMotion.EASE_OUT);
        private final double[] buttonLocal = new double[4];
        private final SPlayerSettingsGlyph edit = new SPlayerSettingsGlyph();

        Heading() {
            var game = com.muoniumplayer.api.OpenAPI.gameControls();
            if (game == null) return;
            useClickBounds();
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || !inside(x, y, buttonLocal[0], buttonLocal[1], buttonLocal[2], buttonLocal[3])) {
                    return false;
                }
                finishEdits();
                game.openHudStudio();
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = getAlpha();
            double cy = dialog.getY() + u(SPlayerSettingsGeometry.TITLE_CENTER_Y);
            double x = dialog.getX() + u(19);
            var label = font(u(12.5), true);
            double w = hasGameUi() ? label.getStringWidthD("编辑 HUD") + u(38) : 0;
            double localX = u(SPlayerSettingsGeometry.SIDEBAR - 15) - w;
            double bx = dialog.getX() + localX;
            buttonLocal[0] = localX;
            buttonLocal[1] = u(SPlayerSettingsGeometry.TITLE_CENTER_Y - 15);
            buttonLocal[2] = w;
            buttonLocal[3] = u(30);
            boolean over = !blocked() && inside(mouseX, mouseY, bx, cy - u(15), w, u(30));
            long now = SPlayerSettingsMotion.now();
            double h = hover.update(over ? 1 : 0, now);
            double inset = u(1.5) * down.update(over && Mouse.isButtonDown(0) ? 1 : 0, now);
            SPlayerStyle.text(font(u(21), true), "全局设置", x, cy, bx - x - u(5),
                    SPlayerStyle.a(palette.onSurface(), 1, alpha));
            if (!hasGameUi()) return;
            SPlayerStyle.fill(bx + inset, cy - u(15) + inset, w - 2 * inset, u(30) - 2 * inset, u(9 + 4 * h),
                    SPlayerStyle.a(palette.primary(), .12 + .09 * h, alpha));
            edit.update(over, false, now);
            edit.draw(SPlayerIcons.LAYOUT_GRID, bx + u(16), cy, u(14 + h),
                    SPlayerStyle.a(palette.primary(), 1, alpha));
            SPlayerStyle.text(label, "编辑 HUD", bx + u(28), cy, w - u(32),
                    SPlayerStyle.a(palette.primary(), 1, alpha));
        }
    }

    private boolean blocked() {
        return sorting != null || paintingExit || closing || editingColor != null || openChoice != null;
    }

    private void clearSearch() {
        search.setText("");
        search.setFocused(false);
    }

    private void buildSearch() {
        RoundedRectWidget box = new RoundedRectWidget();
        sidebar.addChild(box);
        box.setRadius(u(SettingsMetrics.RADIUS_LG));
        box.useClickBounds();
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
            box.setColor(palette.onSurface());
            double glow = searchHover.update(box.isHovering() && !blocked() ? 1 : 0, SPlayerSettingsMotion.now());
            box.setRadius(u(SettingsMetrics.RADIUS_LG + 2 * focusT));
            box.setFillAlpha((float) (.06 + .04 * focusT + .035 * glow));
            // ring-2 ring-primary/20：贴着描边外面一圈 2px 的柔光，只在聚焦时出现。
            box.setAlpha(1f);
            if (focusT > .003) {
                SPlayerStyle.stroke(box.getX() - u(2), box.getY() - u(2), box.getWidth() + u(4),
                        box.getHeight() + u(4), u(SettingsMetrics.RADIUS_LG) + u(2), u(2),
                        SPlayerStyle.a(palette.primary(), .20 * focusT, getAlpha()));
            }
        });
        stroke(box, u(SettingsMetrics.RADIUS_LG),
                () -> SPlayerStyle.mix(palette.onSurface(), palette.primary(), focusT),
                () -> .04 + .70 * focusT + .12 * searchHover.value());

        SearchIcon icon = new SearchIcon();
        sidebar.addChild(icon);
        icon.setClickable(false);
        icon.setBeforeRenderCallback(() -> icon
                .setBounds(u(14), u(14))
                .setPosition(u(SPlayerSettingsGeometry.PAD + 12),
                        u(SPlayerSettingsGeometry.SEARCH_TOP) + (u(SPlayerSettingsGeometry.SEARCH_HEIGHT) - u(14)) * .5));

        search = new TextFieldWidget(font(u(SettingsMetrics.SMALL), false));
        sidebar.addChild(search);
        search.setEnabled(true).setFocused(false).drawUnderline(false);
        search.setPlaceholder("搜索设置");
        search.setBeforeRenderCallback(() -> {
            search.getTextField().setFontRenderer(font(u(SettingsMetrics.SMALL), false));
            search.setBounds(u(SPlayerSettingsGeometry.SIDEBAR - SPlayerSettingsGeometry.PAD * 2 - 76), u(24));
            search.setPosition(u(SPlayerSettingsGeometry.PAD + 32), u(SPlayerSettingsGeometry.SEARCH_TOP + 5));
            search.setColor(palette.onSurface());
            search.setDisabledTextColor(SPlayerStyle.a(palette.onSurface(), .86));
        });
        Panel clear = new Panel() {
            private final Tween hover = new Tween(0, 120, SettingsMotion.EASE_OUT);
            private final Tween blend = new Tween(0, 155, SettingsMotion.CSS_EASE);

            @Override
            public void onRender(double mouseX, double mouseY) {
                long now = SPlayerSettingsMotion.now();
                double hot = hover.update(testHovered(mouseX, mouseY) && !blocked() ? 1 : 0, now);
                double visible = blend.update(search.getText().isEmpty() ? 0 : 1, now);
                double cx = getX() + getWidth() * .5, cy = getY() + getHeight() * .5;
                SPlayerStyle.fill(getX() + u(1), cy - u(10), getWidth() - u(2), u(20), u(5),
                        SPlayerStyle.a(palette.onSurface(), .06 * (1 - visible) + hot * .06, getAlpha()));
                SPlayerStyle.textCentered(font(u(11), false), "Ctrl F", getX(), cy, getWidth(),
                        SPlayerStyle.a(colors.muted(), SPlayerSettingsMotion.labelOpacity(1 - visible), getAlpha()));
                SPlayerIcons.draw(SPlayerIcons.CIRCLE_CLOSE, cx, cy, u(12 + 4 * visible + hot),
                        SPlayerStyle.a(palette.onSurface(), SPlayerSettingsMotion.labelOpacity(visible) * (.7 + .3 * hot), getAlpha()));
            }
        };
        sidebar.addChild(clear);
        clear.useClickBounds();
        clear.setShouldOverrideMouseCursor(true);
        clear.setBeforeRenderCallback(() -> clear.setBounds(u(SPlayerSettingsGeometry.SIDEBAR
                - SPlayerSettingsGeometry.PAD - 42), u(SPlayerSettingsGeometry.SEARCH_TOP + 2), u(37), u(30)));
        clear.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            if (!search.getText().isEmpty()) clearSearch();
            else search.setFocused(true);
            return true;
        });
    }

    /** 搜索框聚焦进度（SInput 的 {@code transition 250ms}）。 */
    private double focusT;
    private final Tween focusTween = new Tween(0, SettingsMotion.FIELD_MS, SettingsMotion.EASE_OUT);

    private void buildMenu() {
        menu = new ScrollPanel() {
            @Override
            protected void beforeRenderChildren(double x, double y) {
                super.beforeRenderChildren(x, y);
                drawSelection();
            }

            @Override
            protected boolean acceptsTouchInput() {
                return !blocked() && searchSwap < .5 && super.acceptsTouchInput();
            }
        };
        sidebar.addChild(menu);
        menu.setScrollStrength(30).setAlignment(ScrollPanel.Alignment.VERTICAL);
        menu.setBeforeRenderCallback(() -> {
            double top = u(SPlayerSettingsGeometry.MENU_TOP);
            double height = Math.max(1, sidebar.getHeight() - top - u(SPlayerSettingsGeometry.MENU_BOTTOM_RESERVE));
            double width = u(SPlayerSettingsGeometry.SIDEBAR - 2 * SPlayerSettingsGeometry.PAD);
            menu.setBounds(u(SPlayerSettingsGeometry.PAD), top, width, height);
            menu.setSpacing(u(SPlayerSettingsGeometry.MENU_GAP));
            rowSize = u(SPlayerSettingsGeometry.menuHeight(height / unit, menuRows.size(), menuGroups));
            double cursor = 0;
            for (var child : menu.getChildren()) {
                double h = child instanceof CategoryRow ? rowSize : u(SPlayerSettingsGeometry.MENU_GROUP);
                child.setBounds(width, h);
                if (menuReveal && child instanceof CategoryRow row && row.category == page) {
                    if (cursor < menu.actualScrollOffset) menu.targetScrollOffset = cursor;
                    if (cursor + h > height + menu.actualScrollOffset) menu.targetScrollOffset = cursor + h - height;
                }
                cursor += h + u(SPlayerSettingsGeometry.MENU_GAP);
            }
            menuReveal = false;
        });

        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            String group = SPlayerSettingsCategories.section(category.title);
            if (!group.isEmpty()) {
                menuGroups++;
                Panel label = new Panel() {
                    @Override
                    public void onRender(double x, double y) {
                        SPlayerStyle.text(font(u(12), false), group, getX() + u(10), getY() + getHeight() * .55,
                                getWidth() - u(20), SPlayerStyle.a(colors.muted(), .93, getAlpha()));
                    }
                };
                label.setClickable(false);
                menu.addChild(label);
            }
            CategoryRow row = new CategoryRow(category);
            menu.addChild(row);
            menuRows.add(row);
        }
    }

    private void drawSelection() {
        for (CategoryRow row : menuRows) {
            if (row.category != page) continue;
            long now = SPlayerSettingsMotion.now();
            double goal = (row.getRelativeY() + menu.actualScrollOffset) / unit;
            if (!indicatorReady) indicator.snap(goal);
            indicatorReady = true;
            indicator.retarget(goal, now, .80);
            double y = menu.getY() + u(indicator.value(now)) - menu.actualScrollOffset;
            double stretch = Math.min(1, Math.abs(indicator.velocity(now)) / 1200);
            double height = rowSize - u(1);
            double x = menu.getX(), w = menu.getWidth();
            SPlayerStyle.fill(x, y, w, height, u(9 + 4 * stretch),
                    SPlayerStyle.a(palette.primary(), .15, menu.getAlpha()));
            double mark = height * (.50 + .33 * stretch);
            SPlayerStyle.fill(x, y + (height - mark) * .5, u(3), mark, u(1.5),
                    SPlayerStyle.a(palette.primary(), 1, menu.getAlpha()));
            break;
        }
    }

    private void buildSearchResults() {
        searchResults = new Panel();
        sidebar.addChild(searchResults);
        searchResults.setClickable(false);
        RoundedRectWidget plate = new RoundedRectWidget();
        searchResults.addChild(plate);
        plate.setClickable(false);
        plate.setBeforeRenderCallback(() -> {
            plate.setRadius(u(10));
            plate.setColor(palette.surface());
            plate.setBounds(u(SPlayerSettingsGeometry.PAD), u(SPlayerSettingsGeometry.MENU_TOP),
                    searchList.getWidth() + u(8), searchList.getHeight() + u(8));
        });

        searchList = new ScrollPanel() {
            @Override
            protected boolean acceptsTouchInput() {
                return !blocked() && searchSwap >= .5 && super.acceptsTouchInput();
            }
        };
        searchResults.addChild(searchList);
        searchList.setScrollStrength(30).setAlignment(ScrollPanel.Alignment.VERTICAL);
    }

    private void buildFooter() {
        Panel footer = new Panel() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                long now = SPlayerSettingsMotion.now();
                float alpha = getAlpha();
                double cy = getY() + getHeight() * .5;
                SPlayerStyle.fill(getX(), getY(), getWidth(), u(1), 0,
                        SPlayerStyle.a(palette.onSurface(), .08, alpha));
                if (showingSave && now - savedAt > 1_420_000_000L) showingSave = false;
                double mark = saveMark.update(showingSave ? 1 : 0, now);
                double pulse = changePulse.value(now);
                double cx = getX() + u(13);
                SPlayerStyle.circle(cx, cy, u(10 + 2 * pulse), SPlayerStyle.a(palette.primary(), .15, alpha));
                SPlayerIcons.draw(SPlayerIcons.DISC, cx, cy, u(15), SPlayerStyle.a(palette.primary(), 1 - mark, alpha));
                SPlayerIcons.draw(SPlayerIcons.CHECK, cx, cy, u(13 + 3 * mark),
                        SPlayerStyle.a(palette.primary(), mark, alpha));
                double x = getX() + u(30);
                SPlayerStyle.text(font(u(12.5), true), "MuoniumPlayer", x, cy - u(4 * mark), u(117),
                        SPlayerStyle.a(palette.onSurface(), SPlayerSettingsMotion.labelOpacity(1 - mark), alpha));
                SPlayerStyle.text(font(u(13), true), "已调整", x, cy + u(5 * (1 - mark)), u(92),
                        SPlayerStyle.a(palette.primary(), SPlayerSettingsMotion.labelOpacity(mark), alpha));
                String suffix = query().isEmpty() ? "v" + com.muoniumplayer.core.MuoniumPlayerExtension.VERSION
                        : results.size() + " 项";
                var label = font(u(11.5), false);
                double width = label.getStringWidthD(suffix) + u(15);
                double right = getX() + getWidth();
                SPlayerStyle.fill(right - width, cy - u(10), width, u(20), u(7),
                        SPlayerStyle.a(palette.onSurface(), .065, alpha));
                SPlayerStyle.textCentered(label, suffix, right - width, cy, width, SPlayerStyle.a(colors.muted(), 1, alpha));
            }
        };
        sidebar.addChild(footer);
        footer.setClickable(false);
        footer.setBeforeRenderCallback(() -> footer.setBounds(u(SPlayerSettingsGeometry.PAD),
                sidebar.getHeight() - u(42), sidebar.getWidth() - u(SPlayerSettingsGeometry.PAD * 2), u(42)));
    }

    // ──────────────────────────── 右栏 ────────────────────────────

    private double dialogScale = 1.0;
    public SPlayerSettingsSheet() {
        super(new DialogClock());
    }
    private final SPlayerSettingsBackdrop backdrop = new SPlayerSettingsBackdrop();
    private Panel closeButton;
    /**
     * 对话框里装左栏与右栏的容器，带 {@code rounded-xl} 圆角裁剪（{@code SDialog} 的 overflow-hidden）。
     * 底板和阴影留在裁剪外，关闭按钮与描边叠在裁剪之上。
     */
    private Panel contentHost;

    /** 外部遮罩独立淡入，面板围绕中心缩放。子树与点击都反算到缩放前的坐标。 */
    private void restageDialog() {
        setOnClickCallback((x, y, button) -> {
            if (button == 0) dispose();
            return button == 0;
        });
        useClickBounds();
        dialog = DialogWidgets.dialog(this);
        dialog.useClickBounds();
        RoundedRectWidget plate = DialogWidgets.background(dialog, u(SettingsMetrics.RADIUS_XL), () -> palette.surfaceAlt());
        plate.setBeforeRenderCallback(() -> {
            plate.setMargin(0);
            plate.setRadius(u(SettingsMetrics.RADIUS_XL));
            plate.setColor(palette.surfaceAlt());
            plate.setFillAlpha(1f);
        });
        contentHost = new Panel() {
            @Override
            public void renderWidget(double x, double y, int wheel) {
                super.renderWidget(localX(x), localY(y), sorting == null ? wheel : 0);
            }

            @Override
            protected void beforeRenderChildren(double mouseX, double mouseY) {
                // 这套框架不做矩阵平移，控件一律用屏幕绝对坐标绘制；只有 dialog 的缩放
                // （0.96→1）在矩阵栈上，所以形状要按 dialog 的绝对位置登记，圆角跟着一起缩。
                SkijaClip.beginClip(() -> {
                    double radius = u(SettingsMetrics.RADIUS_XL);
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
        dialog.setTransformations(() -> {
            if (dialogScale >= .9995) return;
            double cx = dialog.getX() + dialog.getWidth() * .5, cy = dialog.getY() + dialog.getHeight() * .5;
            SkijaGfx.translate(cx, cy);
            SkijaGfx.scale(dialogScale, dialogScale);
            SkijaGfx.translate(-cx, -cy);
        });
        dialog.setBeforeRenderCallback(() -> dialog.setAlpha((float) presentation));
    }

    private double localX(double x) {
        double center = getX() + getWidth() * .5;
        return dialogScale >= .9995 ? x : center + (x - center) / dialogScale;
    }

    private double localY(double y) {
        double center = getY() + getHeight() * .5;
        return dialogScale >= .9995 ? y : center + (y - center) / dialogScale;
    }

    private void sizeDialog() {
        double width = SPlayerSettingsGeometry.dialogWidth(getWidth());
        double height = SPlayerSettingsGeometry.dialogHeight(getHeight(), unit);
        dialog.setBounds((getWidth() - width) * .5, (getHeight() - height) * .5, width, height);
        dialogScale = .96 + .04 * presentation;
    }

    private void ensureContent() {
        if (body != null) return;
        body = new ScrollPanel() {
            @Override
            protected void paintScrollIndicator(double cx, double top, double width, double length,
                                                double maximum, float opacity, boolean hot, boolean dragging) {
                rail.draw(tabs, fonts, palette, unit, getAlpha(), cx, getY(), getHeight(),
                        top, length, actualScrollOffset, maximum, opacity,
                        !blocked() && hot, !blocked() && dragging, SPlayerSettingsMotion.now());
            }

            @Override
            protected boolean shouldRenderChildren(AbstractWidget<?> child, double x, double y) {
                boolean visible = super.shouldRenderChildren(child, x, y);
                if (!visible) child.clearViewportHover();
                return visible;
            }

            @Override
            protected void beforeRenderChildren(double x, double y) {
                super.beforeRenderChildren(x, y);
                drawLeavingPage();
            }

            @Override
            protected void afterRenderChildren(double x, double y) {
                super.afterRenderChildren(x, y);
                shadeScrollEdges();
            }

            @Override
            protected boolean acceptsTouchInput() {
                return !blocked() && super.acceptsTouchInput();
            }
        };
        content = new Panel() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), 0,
                        SPlayerStyle.a(palette.surface(), 1, getAlpha()));
                drawPageHeading(mouseX, mouseY);
            }
        };
        content.setClickable(false);
        contentHost.addChild(content);
        content.addChild(body);
        body.setSpacing(0).setScrollStrength(36).setAlignment(ScrollPanel.Alignment.VERTICAL);
        body.setBeforeRenderCallback(() -> body.setAlpha((float) pageAlpha()));

        tabs = new SPlayerSettingsTabs(fonts, body);
        content.addChild(tabs);
        tabs.setBeforeRenderCallback(() -> {
            tabs.setBounds(body.getRelativeX(), u(67), body.getWidth(), u(36));
            tabs.frame(unit, palette, !blocked());
        });

        closeButton = new Panel() {
            private final Tween lit = new Tween(0, 165, SettingsMotion.CSS_EASE);
            private final Tween pressed = new Tween(0, 80, SettingsMotion.EASE_OUT);

            @Override
            public void onRender(double mouseX, double mouseY) {
                long now = SPlayerSettingsMotion.now();
                boolean hot = !blocked() && testHovered(mouseX, mouseY);
                double hover = lit.update(hot ? 1 : 0, now);
                double down = pressed.update(hot && Mouse.isButtonDown(0) ? 1 : 0, now);
                double cx = getX() + getWidth() * .5, cy = getY() + getHeight() * .5;
                SPlayerStyle.circle(cx, cy, u(14 + 2 * hover - 2 * down),
                        SPlayerStyle.a(palette.onSurface(), .045 + .065 * hover + .05 * down, getAlpha()));
                SkijaGfx.pushMatrix();
                try {
                    SkijaGfx.translate(cx, cy);
                    SkijaGfx.rotateZ((float) (hover * 90 + (closing ? 45 * (1 - presentation) : 0)));
                    SPlayerIcons.draw(SPlayerIcons.CLOSE, 0, 0, u(17 + 2 * hover - 2 * down),
                            SPlayerStyle.a(palette.onSurface(), .8 + .2 * hover, getAlpha()));
                } finally {
                    SkijaGfx.popMatrix();
                }
            }
        };
        dialog.addChild(closeButton);
        closeButton.useClickBounds();
        closeButton.setShouldOverrideMouseCursor(true);
        closeButton.setOnClickCallback((x, y, button) -> {
            if (button != 0) return false;
            dispose();
            return true;
        });
        closeButton.setBeforeRenderCallback(() ->
                closeButton.setBounds(dialog.getWidth() - u(54), u(18), u(34), u(34)));
        // HEX 由取色浮层在最上方绘制和派发输入，避免同一帧画两次。
        hexField.setParent(dialog);
        hexField.setHidden(true);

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

    private void shadeScrollEdges() {
        if (body.getChildren().isEmpty()) return;
        long now = SPlayerSettingsMotion.now();
        double top = topShade.update(body.actualScrollOffset > unit ? 1 : 0, now);
        var last = body.getChildren().get(body.getChildren().size() - 1);
        double bottom = bottomShade.update(last.getRelativeY() + last.getHeight() > body.getHeight() + unit ? 1 : 0, now);
        int clear = palette.surface() & 0xFFFFFF;
        if (top > .001) SkijaShapes.roundedRectGradient(body.getX(), body.getY(), body.getWidth(), u(16), 0,
                SPlayerStyle.a(clear, .98 * top, body.getAlpha()), clear, false);
        if (bottom > .001) SkijaShapes.roundedRectGradient(body.getX(), body.getY() + body.getHeight() - u(22),
                body.getWidth(), u(22), 0, clear, SPlayerStyle.a(clear, .98 * bottom, body.getAlpha()), false);
    }

    private void saveVisiblePage(long now) {
        if (page == null || previousWidth != body.getWidth()) return;
        // 下一次快速改向只接走已经可见的内容，最多保留一份，且不读取新页的动画时钟。
        double opacity = pageAlpha();
        if (leaving != null && opacity < .5) {
            leavingOpacity *= leaveAmount(now);
            return;
        }
        leaving = new Panel();
        leaving.setParent(content);
        leaving.setBounds(body.getRelativeX(), body.getRelativeY(), body.getWidth(), body.getHeight());
        leavingOpacity = opacity;
        for (var child : body.getChildren()) {
            if (child.getRelativeY() + child.getHeight() < 0 || child.getRelativeY() > body.getHeight()) continue;
            leaving.addChild(child);
        }
    }

    private double leaveAmount(long now) {
        double remaining = Math.max(0, Math.min(1, 1 - (now - pageEnteredAt) / 145_000_000.0));
        return remaining * remaining;
    }

    private void drawLeavingPage() {
        if (leaving == null) return;
        double amount = leaveAmount(SPlayerSettingsMotion.now());
        if (amount * leavingOpacity < .005 || leaving.getWidth() != body.getWidth()) {
            leaving = null;
            return;
        }
        leaving.setAlpha((float) (amount * leavingOpacity));
        leaving.setPosition(body.getRelativeX(), body.getRelativeY() - u(7 * (1 - amount)));
        paintingExit = true;
        try {
            leaving.renderWidget(-1e6, -1e6, 0);
        } finally {
            paintingExit = false;
        }
    }

    private void drawPageHeading(double mouseX, double mouseY) {
        if (page == null || SkijaGfx.canvas() == null) return;
        long now = SPlayerSettingsMotion.now();
        double t = SettingsMotion.enter(pageEnteredAt, now, 0, 305, SettingsMotion.EASE_OUT);
        double spring = EffectsMotion.spatial(t, EffectsMotion.Scheme.FAST_SPATIAL);
        double x = body.getX(), cy = content.getY() + u(35);
        float alpha = content.getAlpha();
        boolean over = inside(mouseX, mouseY, x, cy - u(22), u(42), u(44));
        double hover = headerHover.update(!blocked() && over ? 1 : 0, now);
        double r = u(21 + 1.5 * hover);
        double cx = x + u(21);
        SPlayerStyle.fill(cx - r, cy - r, r * 2, r * 2, u(13 + 5 * hover),
                SPlayerStyle.a(palette.primary(), (.13 + .06 * hover) * t, alpha));
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(cx, cy);
            SkijaGfx.rotateZ((float) (-18 * (1 - spring) + hover * 7));
            headingGlyph.update(!blocked() && over, false, now);
            headingGlyph.draw(SPlayerSettingsCategories.iconFor(page), 0, 0, u(22 * spring + 1.5 * hover),
                    SPlayerStyle.a(palette.primary(), t, alpha));
        } finally {
            SkijaGfx.popMatrix();
        }
        workbench.heading(x + u(55), cy, body.getWidth() - u(110), unit, alpha,
                SPlayerSettingsCategories.caption(page.title), page.subtitle, now);
        SPlayerStyle.fill(x, content.getY() + u(109), body.getWidth(), u(1), 0,
                SPlayerStyle.a(palette.onSurface(), .075, alpha));
    }

    /** 压在内容之上的 {@code border-outline-variant/30}，圆角与 {@code rounded-xl} 的裁剪对齐。 */
    private final class DialogOutline extends AbstractWidget<DialogOutline> {
        @Override
        public void onRender(double mouseX, double mouseY) {
            SPlayerStyle.stroke(dialog.getX(), dialog.getY(), dialog.getWidth(), dialog.getHeight(),
                    u(SettingsMetrics.RADIUS_XL), u(1),
                    SPlayerStyle.a(palette.outlineVariant(), .30, getAlpha()));
        }
    }

    // ──────────────────────────── 每帧同步 ────────────────────────────

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (workbench == null) workbench = new WorkbenchControls();
        SettingsPalette target = NCMTheme.settingsPalette();
        if (palette == null) lightness.jump(target.lightness());
        double tone = lightness.update(target.lightness(), SPlayerSettingsMotion.now());
        SettingsPalette frame = tone == target.lightness() ? target : new SettingsPalette(tone, target.primary());
        colors = workbench.palette(frame);
        palette = SettingsPalette.resolve(palette, tone, colors.primary());
        super.onRender(mouseX, mouseY);
        // 窗口尺寸变了，整层的缩放系数跟着变；版式都读 u()，下一帧自然重排。
        this.unit = SPlayerSettingsGeometry.unit(getWidth());
        this.lastMouseX = mouseX;
        this.lastMouseY = mouseY;
        if (getWidth() <= 1 || getHeight() <= 1) return;
        if (dialog == null) {
            restageDialog();
            buildSidebar();
        }
        sizeDialog();
        backdrop.paint(this, dialog, unit, dialogScale, presentation, closing, SPlayerSettingsMotion.now());
        ensureContent();
        layoutBodyNow();
        advanceSearchSwap();
        applySearchSwap();
        // 触屏只从手柄起拖，正文的其余区域仍交给滚动面板。
        var gesture = TouchGestures.get();
        if (!blocked() && gesture.isVerticalDrag() && gesture.claimedBy() == null
                && inside(gesture.startX(), gesture.startY(), body.getX(), body.getY(), body.getWidth(), body.getHeight())) {
            for (SettingRow row : rows) {
                if (!(row.control instanceof PriorityControl list) || !list.usable()) continue;
                double x = gesture.startX() - list.getX();
                int slot = list.slot(x, gesture.startY() - list.getY());
                if (slot >= 0 && slot < list.count && x >= list.getWidth() - u(48) && gesture.claim(list)) {
                    list.begin(slot, gesture.startY(), true);
                    break;
                }
            }
        }
        if (sorting != null) sorting.updateDrag(localX(mouseX), localY(mouseY));
        if (editingColor != null && colorLayout != null && gesture.isPressed()
                && colorDragChannel < 0 && (gesture.isHorizontalDrag() || gesture.isVerticalDrag())) {
            if (colorLayout.inHue(gesture.startX(), gesture.startY())) colorDragChannel = COLOR_DRAG_HUE;
            else if (colorLayout.inSv(gesture.startX(), gesture.startY())) colorDragChannel = COLOR_DRAG_SV;
            if (colorDragChannel >= 0 && hexEditing) commitHex();
        }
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
        long revision = FontManager.pf16 == null ? 0 : FontManager.pf16.metricsRevision();
        if (previousWidth != body.getWidth() || revision != fontRevision) {
            leaving = null;
            previousWidth = body.getWidth();
            fontRevision = revision;
            measureBody();
            layoutSearchNow();
            menuReveal = true;
        }
        if (searchList.getHeight() != searchHeight()) layoutSearchNow();
        updateReveal();
    }

    private String query() {
        return search == null ? "" : normalize(search.getText());
    }

    /** 点击结果中的控件会使输入框失焦，保留查询，直到清空或定位。 */
    private boolean searchActive() {
        return !query().isEmpty();
    }

    /** 菜单与搜索结果浮层共用的那一条交叉过渡进度：0 = 菜单，1 = 结果浮层。 */
    private double searchSwap;
    private long searchSwapStamp;
    private boolean swapping;
    private double searchSwapFrom;
    private boolean searchSwapWasActive = true;

    /**
     * 推进「菜单 ⇄ 搜索结果」的过渡。菜单是 {@code fade} 150ms；结果浮层进 200ms ease-out
     * （上移 4px + 淡入）、收起 150ms ease-in —— 两条曲线不同，所以按方向各取各的。
     */
    private void advanceSearchSwap() {
        boolean active = searchActive();
        long now = SPlayerSettingsMotion.now();
        if (active != searchSwapWasActive || !swapping) {
            swapping = true;
            searchSwapWasActive = active;
            searchSwapStamp = now;
            searchSwapFrom = searchSwap;
        }
        double ms = active ? SettingsMotion.POPOVER_IN_MS : SettingsMotion.POPOVER_OUT_MS;
        MotionCurve curve = active
                ? SettingsMotion.EASE_OUT : SettingsMotion.EASE_IN;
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
            this.menu.setClickable(searchSwap < .5);
            this.menu.setPosition(u(SPlayerSettingsGeometry.PAD), u(SPlayerSettingsGeometry.MENU_TOP));
        }
        if (searchResults != null) {
            searchResults.setHidden(!results);
            // 进场：opacity 0→1 + translateY(-4px)→0。
            searchResults.setPosition(0, -u(4) * (1 - searchSwap));
            searchResults.setAlpha((float) searchSwap);
        }
        if (searchList != null) {
            searchList.setHidden(!results);
            searchList.setClickable(searchSwap >= .5);
        }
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
        String q = query();
        String next = visibleSignature(!q.isEmpty());
        boolean change = !activeCategory.equals(displayedPage);
        boolean refresh = !next.equals(signature);
        if (change || refresh || scrollTarget != null) {
            displayedPage = activeCategory;
            signature = next;
            rebuild(change);
        }
        // 搜索和正文各自拥有控件。打字不重置正文滚动位置，失焦也不留下空白页。
        if (!q.equals(listedQuery) || refresh && !q.isEmpty()) {
            boolean edited = !q.equals(listedQuery);
            listedQuery = q;
            if (!q.isEmpty()) {
                clearResults();
                if (edited) {
                    resultsAt = SPlayerSettingsMotion.now();
                    resultIndex = 0;
                    searchList.scrollToOffsetImmediately(0);
                }
                buildSearchRows();
                resultIndex = Math.min(resultIndex, Math.max(0, results.size() - 1));
                layoutSearchNow();
            }
        }
        if (q.isEmpty() && searchSwap <= .001 && !searchList.getChildren().isEmpty()) clearResults();
    }

    private void clearResults() {
        for (SearchResultRow result : results) {
            if (result.inline != null) releaseRow(result.entry, result.inline);
            result.clearViewportHover();
        }
        results.clear();
        searchList.getChildren().clear();
        searchList.invalidateLayout();
    }

    private String visibleSignature(boolean all) {
        StringBuilder out = new StringBuilder(all ? 280 : 48);
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            if (!all && !category.title.equals(activeCategory)) continue;
            for (HudSettingsModel.Group group : category.groups) {
                for (HudSettingsModel.Entry entry : group.entries) {
                    out.append(!entry.isVisible() ? '0' : entry.isLocked() ? '2' : '1');
                }
            }
        }
        return out.toString();
    }

    /** 行离开当前页或失去可编辑性时收回输入，仍可见的同行继续使用原来的动画。 */
    private void releaseRow(HudSettingsModel.Entry entry, Control control) {
        if (entry == openChoice && control == choiceAnchor) closeChoice();
        if (entry == editingColor && control instanceof ColorControl) closeColorEditor();
        if (control instanceof SliderControl slider) {
            if (slider.editing) slider.commitEdit();
            if (slider.dragging) {
                slider.dragging = false;
                commit();
            }
        }
    }

    private void buildSearchRows() {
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
            row.order = results.size();
            results.add(row);
            searchList.addChild(row);
        }
        if (searchList.getChildren().isEmpty()) {
            SearchResultRow empty = new SearchResultRow(null, null, null);
            searchList.addChild(empty);
        }
    }

    private void rebuild(boolean navigate) {
        cancelSort();
        var retained = new java.util.IdentityHashMap<HudSettingsModel.Entry, SettingRow>();
        for (SettingRow row : rows) {
            if (navigate || !usable(row.entry)) releaseRow(row.entry, row.control);
            if (!navigate) retained.put(row.entry, row);
        }
        if (navigate) saveVisiblePage(SPlayerSettingsMotion.now());
        for (var child : body.getChildren()) child.clearViewportHover();
        body.getChildren().clear();
        rows.clear();
        if (navigate) {
            pageEnteredAt = SPlayerSettingsMotion.now();
            workbench.changeHeading(pageEnteredAt);
            headingGlyph.trigger();
            rail.reset();
            menuReveal = true;
            body.scrollToOffsetImmediately(0);
        }
        tabs.begin(pageEnteredAt, navigate);
        int index = 0;
        for (HudSettingsModel.Category category : HudSettingsModel.categories()) {
            if (!category.title.equals(activeCategory)) continue;
            page = category;
            for (HudSettingsModel.Group group : category.groups) {
                List<SettingRow> groupRows = new ArrayList<>();
                for (HudSettingsModel.Entry entry : group.entries) {
                    SettingRow row = retained.remove(entry);
                    boolean visible = entry.isVisible();
                    if (!visible && (row == null || row.reveal.value() <= .001)) continue;
                    if (row == null) {
                        row = new SettingRow(entry, index);
                        if (!navigate) row.reveal.jump(0);
                    }
                    row.expanded = visible;
                    row.index = index + 1 + groupRows.size();
                    groupRows.add(row);
                }
                if (groupRows.isEmpty()) continue;
                SectionHead head = new SectionHead(group, index);
                tabs.add(group.title, head);
                body.addChild(head);
                for (int i = 0; i < groupRows.size(); i++) {
                    SettingRow row = groupRows.get(i);
                    row.first = i == 0;
                    row.last = i == groupRows.size() - 1;
                    body.addChild(row);
                    rows.add(row);
                }
                index += 1 + groupRows.size();
            }
            break;
        }
        tabs.finish();
        body.invalidateLayout();
        measureBody();
        scrollHighlightedIntoView();
    }

    /** 视口外的行不会收到绘制回调。先在同一帧量好，第一次排版就能定位。 */
    private void measureBody() {
        for (var row : body.getChildren()) {
            if (row instanceof SettingRow setting) setting.measureNow();
            if (row instanceof SectionHead head) head.measureNow();
        }
    }

    private void updateReveal() {
        long now = SPlayerSettingsMotion.now();
        for (SettingRow row : rows) {
            double before = row.reveal.value();
            double current = row.reveal.update(row.expanded ? 1 : 0, now);
            if (before == current) continue;
            row.measureNow();
            if (!row.expanded && current <= .001) signature = "";
        }
    }

    private double searchHeight() {
        return Math.max(1, dialog.getHeight() - u(SPlayerSettingsGeometry.MENU_TOP
                + SPlayerSettingsGeometry.MENU_BOTTOM_RESERVE + 8));
    }

    private void layoutSearchNow() {
        searchResults.setBounds(u(SPlayerSettingsGeometry.SIDEBAR), dialog.getHeight());
        double x = u(SPlayerSettingsGeometry.PAD + 4);
        searchList.setBounds(x, u(SPlayerSettingsGeometry.MENU_TOP + 4),
                u(SPlayerSettingsGeometry.SIDEBAR) - x * 2, searchHeight());
        searchList.setSpacing(u(3));
        for (var row : searchList.getChildren()) {
            if (row instanceof SearchResultRow result) result.measureNow();
        }
        searchList.invalidateLayout();
    }

    /** SPlayer：切分类时整块走 {@code animate-fade-in}（150ms ease-out）。 */
    private double pageAlpha() {
        double t = (SPlayerSettingsMotion.now() - pageEnteredAt) / 1_000_000.0 / SettingsMotion.FADE_IN_MS;
        return SettingsMotion.EASE_OUT.at(Math.max(0.0, Math.min(1.0, t)));
    }

    /** 把右栏滚动区的视口尺寸立刻定下来，不等到它的 beforeRender。 */
    private void layoutBodyNow() {
        if (content == null || body == null) return;
        // 不读 sidebar.getWidth()：切分类那一帧它可能还没渲染过，宽度仍是 0。
        double left = u(SPlayerSettingsGeometry.SIDEBAR);
        content.setBounds(Math.max(1, dialog.getWidth() - left), dialog.getHeight());
        content.setPosition(left, 0);
        body.setBounds(Math.max(1, content.getWidth() - u(SPlayerSettingsGeometry.CONTENT_X) * 2),
                Math.max(1, content.getHeight() - u(SPlayerSettingsGeometry.CONTENT_TOP + SPlayerSettingsGeometry.CONTENT_BOTTOM)));
        body.setPosition(u(SPlayerSettingsGeometry.CONTENT_X), u(SPlayerSettingsGeometry.CONTENT_TOP));
        body.setIndicatorInsideViewport().setIndicatorInsideInset(-u(SPlayerSettingsGeometry.CONTENT_X * .5));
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

    /** 点标题定位，操作右侧控件时保留查询和正文。 */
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
        private int order;
        private final Tween selected = new Tween(0, 135, SettingsMotion.EASE_OUT);
        private final Tween hover = new Tween(0, SettingsMotion.CHEVRON_MS, SettingsMotion.EASE_OUT);

        SearchResultRow(HudSettingsModel.Entry entry, HudSettingsModel.Category category, SettingsSearch.Hit hit) {
            this.entry = entry;
            this.category = category;
            this.hit = hit;
            useClickBounds();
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
            if (inline != null) inline.setBounds(Math.min(inline.preferredWidth(), width - u(24)), inline.preferredHeight());
            boolean separate = inline != null && !(inline instanceof ToggleControl);
            double height = entry == null ? u(115) : u(67) + (separate ? inline.getHeight() + u(3) : 0);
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
                        separate ? getHeight() - inline.getHeight() - u(7) : u(11));
            }
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            long now = SPlayerSettingsMotion.now();
            double in = SettingsMotion.enter(resultsAt, now, order, 140, SettingsMotion.EASE_OUT);
            float alpha = getAlpha() * (float) in;
            if (entry == null) {
                SPlayerIcons.draw(SPlayerIcons.SEARCH_X, getX() + getWidth() * .5, getY() + u(30 + 6 * (1 - in)),
                        u(24), SPlayerStyle.a(colors.muted(), 1, alpha));
                SPlayerStyle.textCentered(font(u(14), true), "没找到相关设置", getX(), getY() + u(58),
                        getWidth(), SPlayerStyle.a(palette.onSurface(), 1, alpha));
                SPlayerStyle.textCentered(font(u(12), false), "试试拼音或更短的词", getX(), getY() + u(81),
                        getWidth(), SPlayerStyle.a(colors.muted(), 1, alpha));
                return;
            }
            double hot = hover.update(!blocked() && testHovered(mouseX, mouseY) ? 1 : 0, now);
            double lit = selected.update(order == resultIndex && search.isFocused() ? 1 : 0, now);
            SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), u(8),
                    SPlayerStyle.a(palette.primary(), .08 * hot + .10 * lit, alpha));
            double x = getX() + u(12);
            double w = getWidth() - u(24);
            double titleW = w - (inline instanceof ToggleControl ? inlineWidth() : 0);
            double y = getY() + u(4 * (1 - in));
            SPlayerStyle.text(font(u(11.5), false), category.title, x, y + u(14), titleW,
                    SPlayerStyle.a(colors.muted(), 1, alpha));
            drawLabel(entry.getLabel(), x, y + u(32), titleW, alpha);
            if (entry.description != null && !entry.description.isBlank()) {
                drawDescription(entry.description, x, y + u(52), w, alpha);
            }
            if (inline != null) inline.setAlpha((float) (in * (entry.isLocked() ? .55 : 1)));
        }

        /**
         * 结果行的说明：命中的词用强调色；命中处在说明后半段时，从命中处前面一点开始显示，而不是从头截断。
         *
         * <p>说明往往比一行宽，只能显示开头一段。可是「为什么搜到这一条」的词经常在后半句 ——
         * 从头截断的话，用户看到的是一句和查询毫无关系的话。所以先看命中在哪：在放得下的范围内就照常从头画；
         * 超出了就裁一段以命中处开头（最前面补一个省略号表示前面还有字），高亮区间跟着平移。</p>
         */
        private void drawDescription(String description, double x, double centerY, double maxWidth, float alpha) {
            CFontRenderer font = font(u(SettingsMetrics.TINY), false);
            int plain = SPlayerStyle.a(colors.muted(), 1, alpha);
            if (hit == null || !hit.highlightsDescription()) {
                SPlayerStyle.text(font, SPlayerStyle.fitTitle(font, description, maxWidth), x, centerY, maxWidth, plain);
                return;
            }
            int marked = SPlayerStyle.a(palette.primary(), .95, alpha);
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
                shown = SPlayerStyle.fitTitle(font, tail, budget);
                offset = first;
            } else {
                shown = SPlayerStyle.fitTitle(font, description, maxWidth);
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
            CFontRenderer font = font(u(SettingsMetrics.SMALL), true);
            int plain = SPlayerStyle.a(palette.onSurface(), 1.0, alpha);
            if (hit == null || !hit.highlightsLabel()) {
                SPlayerStyle.text(font, SPlayerStyle.fitTitle(font, label, maxWidth), x, centerY, maxWidth, plain);
                return;
            }
            String shown = SPlayerStyle.fitTitle(font, label, maxWidth);
            int marked = SPlayerStyle.a(palette.primary(), 1.0, alpha);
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
            if (mouseButton != 0 || entry == null || blocked() || !entry.isVisible() || !searchActive()) return false;
            // onSearchSelect：切分类、清空搜索词、滚到条目并高亮 2.5s。
            activeCategory = category.title;
            highlightKey = entry;
            highlightUntil = SPlayerSettingsMotion.now() + 2_500_000_000L;
            scrollTarget = entry;
            clearSearch();
            menuReveal = true;
            signature = "";
            return true;
        }
    }

    private final class CategoryRow extends AbstractWidget<CategoryRow> {
        private final HudSettingsModel.Category category;
        private final String icon, name;
        private final SPlayerSettingsGlyph glyph = new SPlayerSettingsGlyph();
        private final Tween hovered = new Tween(0, 140, SettingsMotion.EASE_OUT);
        private final Tween activated = new Tween(0, 185, SettingsMotion.CSS_EASE);
        private final Press press = new Press();

        CategoryRow(HudSettingsModel.Category category) {
            useClickBounds();
            this.category = category;
            icon = SPlayerSettingsCategories.iconFor(category);
            name = SPlayerSettingsCategories.caption(category.title);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            long now = SPlayerSettingsMotion.now();
            boolean over = !blocked() && searchSwap < .5 && testHovered(mouseX, mouseY)
                    && inside(mouseX, mouseY, menu.getX(), menu.getY(), menu.getWidth(), menu.getHeight());
            double hover = hovered.update(over ? 1 : 0, now);
            double active = activated.update(page == category ? 1 : 0, now);
            double down = press.value(now);
            float alpha = getAlpha();
            int ink = SPlayerStyle.mix(SPlayerStyle.mix(colors.muted(), palette.onSurface(), hover), palette.primary(), active);
            double cy = getY() + getHeight() * .5;
            double left = getX() + u(2 * hover + 2 * active + down);
            SPlayerStyle.fill(getX() + u(down), getY(), getWidth() - u(2 * down), getHeight() - u(1), u(9),
                    SPlayerStyle.a(palette.onSurface(), .065 * hover * (1 - .55 * active) + .05 * down, alpha));
            glyph.update(over, page == category, now);
            glyph.draw(icon, left + u(20), cy, u(17 + 1.5 * hover + active - down),
                    SPlayerStyle.a(ink, 1, alpha));
            SPlayerStyle.text(font(u(14.5), false), name, left + u(40), cy,
                    getWidth() - u(76), SPlayerStyle.a(ink, 1, alpha));
            // 选中项右缘用三根短柱呼应工作台的开关。只在移入和切换时起伏。
            if (active > .005) {
                for (int j = 0; j < 3; j++) {
                    double beat = Math.sin((now - pageEnteredAt) * 1.8e-8 + j * 2.1);
                    double height = u((j == 1 ? 14 : j == 0 ? 7 : 10) * active
                            * (1 + .25 * beat * hover + .12 * down));
                    SPlayerStyle.fill(getX() + getWidth() - u(24 - j * 4), cy - height * .5, u(2.3), height, u(1.1),
                            SPlayerStyle.a(ink, .88 * active, alpha));
                }
            }
        }

        @Override
        public boolean onMouseClicked(double relativeX, double relativeY, int button) {
            if (button != 0 || blocked() || searchSwap > .5) return false;
            press.trigger(SPlayerSettingsMotion.now());
            if (page == category) {
                glyph.trigger();
                headingGlyph.trigger();
                body.targetScrollOffset = 0;
            }
            activeCategory = category.title;
            highlightKey = null;
            clearSearch();
            return true;
        }
    }

    /** 搜索框左侧的放大镜。 */
    private final class SearchIcon extends AbstractWidget<SearchIcon> {
        private final SPlayerSettingsGlyph lens = new SPlayerSettingsGlyph();

        @Override
        public void onRender(double mouseX, double mouseY) {
            lens.update(!blocked() && searchHover.value() > .2, search.isFocused(), SPlayerSettingsMotion.now());
            lens.draw(SPlayerIcons.SEARCH, getX() + getWidth() * .5, getY() + getHeight() * .5,
                    u(15 + focusT),
                    SPlayerStyle.a(SPlayerStyle.mix(colors.muted(), palette.primary(), focusT), 1, getAlpha()));
        }
    }

    // ──────────────────────────── 分区标题 ────────────────────────────

    /** 分组标题同时作为分组导航的滚动锚点。 */
    private final class SectionHead extends AbstractWidget<SectionHead> {
        private final HudSettingsModel.Group group;
        private final int index;

        private double lastEnter;
        SectionHead(HudSettingsModel.Group group, int index) {
            this.group = group;
            this.index = index;
            setClickable(false);
            setBeforeRenderCallback(this::measureNow);
        }

        /** 与 {@link SettingRow#measure} 同理：高度要在滚动区排版之前定下来。 */
        void measureNow() {
            double width = Math.max(1, getParent().getWidth());
            double height = u(SPlayerSettingsGeometry.sectionHeight() + (index == 0 ? 0 : 13));
            if (width != getWidth() || height != getHeight()) {
                setBounds(width, height);
                if (getParent() instanceof ScrollPanel scroll) scroll.invalidateLayout();
            }
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double enter = paintingExit ? lastEnter : SettingsMotion.itemEnter(pageEnteredAt, SPlayerSettingsMotion.now(), index);
            lastEnter = enter;
            float alpha = getAlpha() * (float) enter;
            if (alpha <= .003f) return;
            double center = getY() + getHeight() - u(19) + u(5) * (1 - enter);
            SPlayerStyle.text(font(u(15), true), group.title, getX() + u(2), center,
                    getWidth() - u(8), SPlayerStyle.a(palette.onSurface(), 1, alpha));
        }
    }

    // ──────────────────────────── 条目卡片 ────────────────────────────

    /** 组首和组尾绘制外圆角。其余条目共享底板，仅保留内侧分隔线。 */
    private final class SettingRow extends AbstractWidget<SettingRow> {
        private StorageMeter meter;
        private SPlayerMotionPreview preview;
        private boolean first, last, expanded = true;
        private final Tween reveal = new Tween(1, 210, SettingsMotion.CSS_EASE);
        private final Tween lock = new Tween(0, 175, SettingsMotion.EASE_OUT);
        private final Press feedback = new Press();
        private final Tween hint = new Tween(0, 175, SettingsMotion.CSS_EASE);
        private long hintUntil;
        private boolean explaining;

        private final class StorageMeter {
            private final Tween[] segments = new Tween[5];
            private final Tween[] emphasis = new Tween[6];
            private final Tween percent = new Tween(0, 470, SettingsMotion.EASE_OUT);
            private final double[] ends = new double[5];
            private final String[] amounts = new String[6];
            private final com.muoniumplayer.core.ncm.music.MediaCache.Kind[] kinds =
                    com.muoniumplayer.core.ncm.music.MediaCache.Kind.values();
            private com.muoniumplayer.core.ncm.music.MediaCache.Snapshot last;
            private long lastLimit = -1;
            private long selectedAt;
            private int selected = -1;

            StorageMeter() {
                for (int i = 0; i < segments.length; i++) segments[i] = new Tween(0, 470, SettingsMotion.EASE_OUT);
                for (int i = 0; i < emphasis.length; i++) emphasis[i] = new Tween(0, 155, SettingsMotion.EASE_OUT);
            }

            private int hit(double x, double y) {
                double pad = u(SettingsMetrics.ROW_PAD_X);
                double width = getWidth() - 2 * pad;
                x -= pad;
                if (width <= 0 || x < 0 || x >= width) return -1;
                if (y >= u(66) && y <= u(90)) {
                    for (int i = 0; i < ends.length; i++) if (x < ends[i]) return i;
                }
                if (y >= u(96) && y < u(176)) {
                    int index = (int) (x * 3 / width) + (y >= u(136) ? 3 : 0);
                    if (index < 5) return index;
                }
                return -1;
            }

            boolean click(double x, double y, int button) {
                if (button != 0 || closing || enter < .2 || openChoice != null || editingColor != null) return false;
                int index = hit(x, y);
                if (index < 0) return false;
                selected = index;
                selectedAt = SPlayerSettingsMotion.now();
                entry.selectCache(index);
                return true;
            }

            void draw(double mouseX, double mouseY, float alpha) {
                long now = SPlayerSettingsMotion.now();
                var usage = com.muoniumplayer.core.ncm.music.MediaCache.snapshot();
                long limit = NCMPlayerConfig.getMusicCacheLimitBytes();
                long total = usage == null ? 0 : usage.total();
                double divisor = Math.max(1L, Math.max(limit, total));
                if (lastLimit != limit || last != usage) {
                    for (int i = 0; i < amounts.length; i++) {
                        long bytes = i == 5 ? Math.max(0, limit - total) : usage == null ? 0 : usage.usage().get(kinds[i]).bytes();
                        amounts[i] = com.muoniumplayer.core.ncm.music.MediaCache.size(bytes);
                    }
                    last = usage;
                    lastLimit = limit;
                }
                double pad = u(SettingsMetrics.ROW_PAD_X);
                double start = getX() + pad;
                double width = getWidth() - 2 * pad;
                double y = getY();
                int hovered = testHovered(mouseX, mouseY) ? hit(mouseX - getX(), mouseY - y) : -1;
                double display = percent.update(limit == 0 ? 0 : 100.0 * total / limit, now);
                String percentText = limit == 0 ? "不限" : Math.round(display) + "%";
                SPlayerStyle.text(font(u(29), true), percentText, start, y + u(33), u(96),
                        SPlayerStyle.a(total > limit && limit > 0 ? MEDIA_COLORS[0] : palette.onSurface(), 1, alpha));
                double labelX = start + u(92);
                double labelW = Math.max(0, width - u(92) - control.preferredWidth() - u(12));
                SPlayerStyle.text(font(u(16), true), entry.getLabel(), labelX, y + u(23), labelW,
                        SPlayerStyle.a(palette.onSurface(), 1, alpha));
                String hint = hovered < 0 ? "点击色块或分类查看明细" : MEDIA_LABELS[hovered] + "  ·  "
                        + (usage == null ? 0 : usage.usage().get(kinds[hovered]).files()) + " 个文件";
                SPlayerStyle.text(font(u(13), false), hint, labelX, y + u(45), labelW,
                        SPlayerStyle.a(hovered < 0 ? palette.onSurfaceVariant() : MEDIA_COLORS[hovered], .9, alpha));

                double left = 0;
                SPlayerStyle.fill(start, y + u(69), width, u(18), u(6), SPlayerStyle.a(palette.onSurfaceVariant(), .19, alpha));
                for (int i = 0; i < 6; i++) {
                    boolean rest = i == 5;
                    if (rest && limit == 0) continue;
                    int tint = rest ? palette.onSurfaceVariant() : MEDIA_COLORS[i];
                    double hover = emphasis[i].update(hovered == i || selected == i ? 1 : 0, now);
                    double press = selected == i ? Math.max(0, 1 - (now - selectedAt) / 170_000_000.0) : 0;
                    if (!rest) {
                        double part = segments[i].update(usage == null ? 0 : usage.usage().get(kinds[i]).bytes() / divisor, now);
                        double w = part * width;
                        double lift = u(2.5) * (hover - press);
                        if (w > 0) SPlayerStyle.fill(start + left, y + u(69) - lift, w, u(18) + lift * 2,
                                Math.min(u(2), w * .25), SPlayerStyle.a(tint, .92 + hover * .08, alpha));
                        ends[i] = left += w;
                    }
                    double cell = width / 3;
                    double lx = start + cell * (i % 3);
                    double ly = y + u(116 + 40 * (i / 3));
                    SPlayerStyle.fill(lx + u(1), ly - u(17), cell - u(5), u(34), u(8),
                            SPlayerStyle.a(tint, .045 + .12 * hover + .16 * press, alpha));
                    SPlayerStyle.fill(lx + u(10), ly - u(4), u(8), u(8), u(4), SPlayerStyle.a(tint, .95, alpha));
                    SPlayerStyle.text(font(u(13), false), MEDIA_LABELS[i], lx + u(24), ly, cell * .48,
                            SPlayerStyle.a(palette.onSurfaceVariant(), 1, alpha));
                    String value = amounts[i];
                    var valueFont = font(u(13), true);
                    double valueW = Math.min(cell * .42, valueFont.getStringWidthD(value) + u(2));
                    SPlayerStyle.text(valueFont, value, lx + cell - valueW - u(13), ly, valueW,
                            SPlayerStyle.a(palette.onSurface(), 1, alpha));
                }
                if (!paintingExit && selected >= 0 && now - selectedAt > 155_000_000L) {
                    selected = -1;
                    for (SettingRow row : rows) if (row.entry.detailTarget()) {
                        scrollTarget = highlightKey = row.entry;
                        highlightUntil = now + 2_500_000_000L;
                        signature = "";
                        break;
                    }
                }
            }
        }
        private final HudSettingsModel.Entry entry;
        private int index;
        /** 描边与底色共用一条悬停过渡。 */
        private final Tween hover = new Tween(0, SettingsMotion.CARD_MS, SettingsMotion.EASE_OUT);
        private double labelHeight;
        /** 标签那一行的 CSS 行盒高（逻辑单位）。 */
        private double titleLineHeight;
        /** 说明每一行占的高度（逻辑单位），measure() 量好。 */
        private double descLineHeight;
        /** measure() 量好的说明折行，onRender 只读不算。 */
        private List<String> descLines = List.of();
        private Control control;
        private String measuredDescription;
        private CFontRenderer measuredFont;
        private double measuredWidth;
        /** 本帧的入场进度，给变换回调用：子控件在 onRender 之后才渲染，必须和卡片走同一次位移。 */
        private double enter = 1.0;

        private RoundedImageWidget avatar;

        SettingRow(HudSettingsModel.Entry entry, int index) {
            useClickBounds();
            this.entry = entry;
            this.index = index;
            lock.jump(entry.isLocked() ? 1 : 0);
            if (entry.motionSample() != null) {
                preview = new SPlayerMotionPreview(fonts, entry);
                addChild(preview);
            }
            if (entry.platform() != null) {
                MusicPlatform platform = entry.platform();
                if (platform != MusicPlatform.GD) {
                    avatar = new RoundedImageWidget(() -> {
                        if (!MusicServices.isLoggedIn(platform)) return null;
                        var location = MusicServices.getAccountAvatarLocation(platform);
                        return location != null && AccountAvatar.textureOrNull(
                                MusicServices.getAccountAvatarUrl(platform), location) != null ? location : null;
                    }, 0, 0, 0, 0);
                    avatar.setClickable(false);
                    avatar.setLinearFilter(true);
                    addChild(avatar);
                }
                setClickable(true);
                setShouldOverrideMouseCursor(true);
                setOnClickCallback((x, y, button) -> {
                    if (button != 0 || blocked() || control == null || !control.usable() || enter < .45) return false;
                    feedback.trigger(SPlayerSettingsMotion.now());
                    entry.activate();
                    return true;
                });
            } else if (entry.cacheSummary()) {
                meter = new StorageMeter();
                setClickable(true);
                setShouldOverrideMouseCursor(true);
                setOnClickCallback(meter::click);
            } else if (entry.kind == HudSettingsModel.Kind.TOGGLE) {
                setClickable(true);
                setShouldOverrideMouseCursor(true);
                setOnClickCallback((x, y, button) -> {
                    if (button != 0 || control == null || !control.usable() || enter < .1) return false;
                    control.changed(entry::activate);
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
                if (!paintingExit) enter = enterProgress();
                if (enter < .9995) SkijaGfx.translate(0, u(7) * (1 - enter));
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
            boolean gallery = control instanceof ThemeControl || control instanceof PriorityControl;
            double pad = u(SettingsMetrics.ROW_PAD_X);
            double controlHeight = control.preferredHeight();
            double controlWidth = Math.min(width - 2 * pad, control.preferredWidth());
            if (gallery) controlWidth = width - 2 * pad;
            if (entry.kind == HudSettingsModel.Kind.INFO) controlWidth = 0;
            double sampleSpace = preview == null ? 0 : u(SPlayerMotionPreview.WIDTH + SPlayerMotionPreview.GAP)
                    + (entry.kind == HudSettingsModel.Kind.TOGGLE ? u(50) - controlWidth : 0);
            double textWidth = Math.max(1, width - 2 * pad - controlWidth - sampleSpace - u(18));
            String desc = entry.kind == HudSettingsModel.Kind.INFO ? entry.getValueText() : entry.description;
            CFontRenderer descFont = font(u(13.5), false);
            if (!gallery && (measuredFont != descFont || measuredWidth != textWidth
                    || !java.util.Objects.equals(measuredDescription, desc))) {
                measuredFont = descFont;
                measuredWidth = textWidth;
                measuredDescription = desc;
                descLines = wrap(descFont, desc, textWidth);
            }
            titleLineHeight = u(21);
            descLineHeight = u(18.5);
            labelHeight = titleLineHeight + (descLines.isEmpty() ? 0 : u(2) + descLines.size() * descLineHeight);
            double height = SPlayerSettingsGeometry.rowHeight(labelHeight, controlHeight,
                    u(control instanceof ChoiceControl choice && choice.illustrated() ? 13 : 10.5));
            if (entry.platform() != null) {
                height = u(68);
                controlWidth = Math.min(controlWidth, Math.max(u(62), width - 2 * pad - u(170)));
                if (controlWidth < u(142) && entry.platform() != MusicPlatform.GD) {
                    height = u(104);
                    controlWidth = width - 2 * pad;
                }
            }
            if (preview != null) height = Math.max(height, u(SPlayerMotionPreview.HEIGHT + 20));
            if (meter != null) height = u(186);
            if (gallery) height = controlHeight + u(30);
            height *= reveal.value();
            if (width != getWidth() || height != getHeight()) {
                setBounds(width, height);
                if (getParent() instanceof ScrollPanel scroll) scroll.invalidateLayout();
            }
            double cy = meter == null ? (height - controlHeight) * .5 : u(33) - controlHeight * .5;
            if (entry.platform() != null && controlWidth == width - 2 * pad) cy = u(62);
            control.setBounds(width - pad - controlWidth, cy, controlWidth, controlHeight);
            if (preview != null) {
                double ph = u(SPlayerMotionPreview.HEIGHT);
                preview.setBounds(control.getRelativeX() - sampleSpace, (height - ph) * .5,
                        u(SPlayerMotionPreview.WIDTH), ph);
            }
        }

        @Override
        public void renderWidget(double mouseX, double mouseY, int dWheel) {
            boolean clipped = reveal.value() < .999;
            if (clipped) SkijaClip.beginClip(() -> SkijaShapes.roundedRect(
                    getX(), getY(), getWidth(), getHeight(), 0, 0xFF000000));
            try {
                super.renderWidget(mouseX, mouseY, dWheel);
            } finally {
                if (clipped) SkijaClip.endClip();
            }
        }

        private void background(float alpha, double hovered, double pulse) {
            double x = getX(), y = getY(), width = getWidth(), height = getHeight();
            double r = Math.min(height * .5, u(13));
            int panel = SPlayerStyle.a(palette.panel(), 1, alpha);
            SPlayerStyle.fill(x, y, width, height, first || last ? r : 0, panel);
            if (first != last) {
                SPlayerStyle.fill(x, first ? y + height - r : y, width, r, 0, panel);
            }
            double pad = u(SettingsMetrics.ROW_PAD_X);
            if (!first) {
                SPlayerStyle.fill(x + pad, y, width - 2 * pad, u(1), 0,
                        SPlayerStyle.a(palette.onSurface(), .073, alpha));
            }
            if (hovered > .001 || pulse > .001) {
                double inset = u(3 + 2 * pulse);
                SPlayerStyle.fill(x + inset, y + inset, width - inset * 2, height - inset * 2, u(10),
                        SPlayerStyle.a(palette.primary(), .075 * hovered + .075 * pulse, alpha));
            }
            if (paintingExit || highlightKey != entry) return;
            long remaining = highlightUntil - SPlayerSettingsMotion.now();
            if (remaining <= 0) {
                highlightKey = null;
                return;
            }
            double strength = SPlayerSettingsMotion.locatePulse(remaining);
            SPlayerStyle.fill(x + u(3), y + u(3), width - u(6), height - u(6), u(10),
                    SPlayerStyle.a(palette.primary(), .12 * strength, alpha));
            SPlayerStyle.stroke(x + u(3), y + u(3), width - u(6), height - u(6), u(10), u(1.5),
                    SPlayerStyle.a(palette.primary(), .73 * strength, alpha));
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            long now = SPlayerSettingsMotion.now();
            boolean disabled = !expanded || entry.isLocked();
            boolean focused = choiceAnchor == control && openChoice != null || editingColor == entry
                    || control instanceof SliderControl slider && (slider.dragging || slider.editing);
            boolean over = !blocked() && testHovered(mouseX, mouseY)
                    && inside(mouseX, mouseY, body.getX(), body.getY(), body.getWidth(), body.getHeight());
            if (explaining && now >= hintUntil) explaining = false;
            boolean showHint = disabled && expanded && (over || explaining) && !entry.lockedHint().isEmpty();
            double help = hint.update(showHint ? 1 : 0, now);
            double hot = hover.update(focused ? 1 : over ? .7 : 0, now);
            double dim = lock.update(disabled ? 1 : 0, now);
            double shown = enter * reveal.value();
            control.setHidden(shown <= .003);
            control.setAlpha((float) (shown * (1 - .52 * dim)));
            if (preview != null) {
                preview.setHidden(shown <= .003);
                preview.setAlpha(control.getWidgetAlpha());
                String candidate = control instanceof ChoiceControl choice && !disabled && !paintingExit
                        ? choice.previewOption(mouseX, mouseY) : null;
                preview.frame(unit, palette, !blocked() && !disabled && shown > .2, over,
                        control instanceof SliderControl slider && slider.dragging, candidate);
            }
            if (avatar != null) avatar.setAlpha((float) shown);
            if (shown <= .003) return;
            float opacity = getAlpha() * (float) shown;
            background(opacity, hot, feedback.value(now));
            if (control instanceof ThemeControl || control instanceof PriorityControl) return;
            float alpha = opacity * (float) (1 - .42 * dim);
            if (meter != null) {
                meter.draw(mouseX, mouseY, alpha);
                return;
            }
            double pad = u(SettingsMetrics.ROW_PAD_X);
            double left = getX() + pad;
            if (entry.platform() != null) {
                drawPlatform(left, hot, alpha);
                return;
            }
            double top = getY() + (getHeight() - labelHeight) * .5;
            double textWidth = measuredWidth;
            double titleY = top + titleLineHeight * .5;
            if (dim > .001) {
                double nudge = feedback.value(now) * u(2.5);
                SPlayerIcons.draw(SPlayerIcons.LOCK, left + u(6) + nudge, titleY, u(13 + help),
                        SPlayerStyle.a(SPlayerStyle.mix(colors.muted(), palette.primary(), help), dim, opacity));
            }
            double indent = u(19 * dim);
            var title = font(u(15), false);
            SPlayerStyle.text(title, SPlayerStyle.fitTitle(title, entry.getLabel(), textWidth - indent), left + indent, titleY,
                    textWidth - indent, SPlayerStyle.a(palette.onSurface(), 1, alpha));
            double descY = top + titleLineHeight + u(2);
            for (String line : descLines) {
                SPlayerStyle.text(measuredFont, line, left, descY + descLineHeight * .5 - u(3 * help), textWidth,
                        SPlayerStyle.a(colors.muted(), SPlayerSettingsMotion.labelOpacity(1 - help), alpha));
                descY += descLineHeight;
            }
            if (help > .001) {
                SPlayerStyle.text(measuredFont, entry.lockedHint(), left,
                        top + titleLineHeight + u(2 + 4 * (1 - help)) + descLineHeight * .5,
                        textWidth, SPlayerStyle.a(palette.primary(), SPlayerSettingsMotion.labelOpacity(help), opacity));
            }
        }

        private void drawPlatform(double x, double hot, float alpha) {
            MusicPlatform platform = entry.platform();
            boolean stacked = control.getRelativeY() > u(45);
            double cy = getY() + (stacked ? u(31) : getHeight() * .5);
            double width = Math.max(1, (stacked ? getX() + getWidth() - u(SettingsMetrics.ROW_PAD_X)
                    : control.getX() - u(12)) - x - u(52));
            double size = u(36 + 2 * hot) * (.84 + .16 * enter);
            double cx = x + u(19);
            if (avatar != null) {
                avatar.setBounds(cx - getX() - size * .5, cy - getY() - size * .5, size, size);
                avatar.setRadius(size * .5);
            }
            if (BrandVectorIcons.has(platform)) {
                SPlayerStyle.fill(cx - size * .5, cy - size * .5, size, size, u(9),
                        SPlayerStyle.a(palette.onSurface(), .064, alpha));
                BrandVectorIcons.drawCentered(platform, cx, cy, size * .56,
                        SPlayerStyle.a(SPlayerStyle.mix(colors.muted(), palette.primary(), hot), 1, alpha));
            } else {
                PlatformAppIcons.drawCentered(platform, cx, cy, size, SPlayerStyle.a(0xFFFFFF, 1, alpha));
            }
            if (platform == MusicPlatform.QISHUI) {
                int tone = MusicSourceOverlay.qishuiBackendStatusColor();
                SPlayerStyle.fill(x + u(29), cy + u(12), u(8), u(8), u(4), SPlayerStyle.a(tone, 1, alpha));
            }
            var title = font(u(15), false);
            var note = font(u(13), false);
            SPlayerStyle.text(title, SPlayerStyle.fitTitle(title, entry.getLabel(), width), x + u(52), cy - u(10),
                    width, SPlayerStyle.a(palette.onSurface(), 1, alpha));
            String status = platform == MusicPlatform.GD || platform == MusicPlatform.QISHUI
                    || MusicServices.isLoggedIn(platform) ? MusicSourceOverlay.accountStatus(platform) : "未登录";
            SPlayerStyle.text(note, SPlayerStyle.fitTitle(note, status, width), x + u(52), cy + u(11),
                    width, SPlayerStyle.a(colors.muted(), 1, alpha));
        }

        /** 本行的 slide-in-item 进度：整层首次打开、以及每次切换分类，都从这一页的起点算。 */
        private double enterProgress() {
            return SettingsMotion.itemEnter(SPlayerSettingsSheet.this.pageEnteredAt,
                    SPlayerSettingsMotion.now(), index);
        }
    }

    private Control newControl(HudSettingsModel.Entry entry) {
        if (entry.priority() != null) return new PriorityControl(entry);
        if (entry.platform() != null) return new PlatformControl(entry);
        return switch (entry.kind) {
            case THEME_GRID -> new ThemeControl(entry);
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
            useClickBounds();
            this.entry = entry;
        }

        double preferredHeight() {
            return u(SettingsMetrics.CONTROL_H);
        }

        /**
         * 控件自己想要的宽度。分类页里开关按实际宽度布局，其余控件占整列；
         * 搜索结果行里空间紧，要按这个宽度给它留位。默认给下拉用的宽度。
         */
        double preferredWidth() {
            return u(SPlayerSettingsGeometry.CONTROL_WIDTH);
        }

        boolean usable() {
            return !paintingExit && !closing && entry.isVisible() && !entry.isLocked()
                    && (!(getParent() instanceof SettingRow row) || row.expanded && row.reveal.value() > .75)
                    && (!(getParent() instanceof SearchResultRow) || searchActive());
        }

        /** 写值：先改内存（实时预览），再标记待落盘，松手时统一保存。 */
        void changed(Runnable write) {
            if (!usable()) return;
            if (getParent() instanceof SettingRow row) row.feedback.trigger(SPlayerSettingsMotion.now());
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
        changePulse.trigger(SPlayerSettingsMotion.now());
    }

    /** 把这一轮拖动/点击改过的值落盘一次；没有改动就不写文件。 */
    private void commit() {
        commit(true);
    }

    private void commit(boolean signal) {
        if (!pendingSave) return;
        pendingSave = false;
        HudConfig.save();
        if (!signal) return;
        savedAt = SPlayerSettingsMotion.now();
        showingSave = true;
    }

    private PriorityControl sorting;

    private void cancelSort() {
        if (sorting != null) sorting.finish(false);
    }

    /** 拖动时只改变槽位预览。松开时整段插入，只向匹配器提交一次。 */
    private final class PriorityControl extends Control {
        private static final int HEADER = 49, STEP = 40;
        private final int count;
        private final EffectsMotion.Spring[] positions;
        private final Tween[] hover;
        private final Tween resetHover = new Tween(0, 140, SettingsMotion.EASE_OUT);
        private final Press resetPress = new Press();
        private final Press landed = new Press();
        private final EffectsMotion.Spring lift = new EffectsMotion.Spring(0, EffectsMotion.Scheme.FAST_SPATIAL);
        private int moving = -1, from, destination;
        private double grab, pointerStart, initialUnit;
        private long previous;
        private boolean dragged, touch;

        PriorityControl(HudSettingsModel.Entry entry) {
            super(entry);
            count = entry.priority().labels.size();
            positions = new EffectsMotion.Spring[count];
            for (int i = 0; i < count; i++) {
                positions[entry.itemAt(i)] = new EffectsMotion.Spring(i, EffectsMotion.Scheme.FAST_SPATIAL);
            }
            hover = new Tween[count];
            java.util.Arrays.setAll(hover, i -> new Tween(0, 125, SettingsMotion.EASE_OUT));
            setShouldOverrideMouseCursor(true);
        }

        @Override double preferredHeight() { return u(HEADER + STEP * count); }

        private boolean resetHit(double x, double y) {
            return inside(x, y, getWidth() - u(74), u(2), u(74), u(32));
        }

        private int slot(double x, double y) {
            if (x < 0 || x > getWidth() || y < u(HEADER) || y >= getHeight()) return -1;
            return (int) ((y / unit - HEADER) / STEP);
        }

        private void begin(int row, double y, boolean touchscreen) {
            sorting = this;
            touch = touchscreen;
            dragged = false;
            from = destination = row;
            moving = entry.itemAt(row);
            pointerStart = y;
            initialUnit = unit;
            grab = (y - getY()) / unit - HEADER - row * STEP;
            body.targetScrollOffset = body.actualScrollOffset;
            previous = SPlayerSettingsMotion.now();
            lift.retarget(1, previous, .78);
        }

        @Override public boolean onMouseClicked(double x, double y, int button) {
            if (button != 0 || !usable() || blocked()) return false;
            if (resetHit(x, y)) {
                resetPress.trigger(SPlayerSettingsMotion.now());
                changed(entry::activate);
                commit();
                return true;
            }
            int row = slot(x, y);
            if (row < 0 || row >= count) return false;
            begin(row, getY() + y, false);
            return true;
        }

        void updateDrag(double mx, double my) {
            if (initialUnit != unit || !usable() || entry.itemAt(from) != moving) {
                finish(false);
                return;
            }
            long now = SPlayerSettingsMotion.now();
            double dt = Math.min(.05, Math.max(0, now - previous) / 1e9);
            previous = now;
            boolean held = touch ? TouchGestures.get().isPressed() : Mouse.isButtonDown(0);
            if (Math.abs(my - pointerStart) > u(3)) dragged = true;
            if (dragged) {
                double top = body.getY(), bottom = top + body.getHeight();
                double offset = 0;
                if (held && my < top + u(34) && getY() + u(HEADER) < top)
                    offset = -Math.min(1, (top + u(34) - my) / u(34));
                if (held && my > bottom - u(34) && getY() + getHeight() > bottom)
                    offset = Math.min(1, (my - bottom + u(34)) / u(34));
                if (offset != 0) body.scrollToOffsetImmediately(body.actualScrollOffset + u(350 * dt * offset));
                double pos = ((my - getY()) / unit - HEADER - grab) / STEP;
                pos = Math.max(0, Math.min(count - 1, pos));
                if (Math.abs(pos - destination) > .55) destination = (int) Math.round(pos);
                positions[moving].snap(pos);
            }
            if (!held) finish(inside(mx, my, getX() - u(24), body.getY() - u(24),
                    getWidth() + u(48), body.getHeight() + u(48)));
        }

        void finish(boolean accept) {
            sorting = null;
            long now = SPlayerSettingsMotion.now();
            lift.retarget(0, now, .90);
            if (accept && dragged && from != destination && usable()) {
                changed(() -> entry.moveItem(from, destination));
                landed.trigger(now);
                commit();
            }
        }

        private int preview(int index) {
            if (sorting != this) return index;
            if (index == from) return destination;
            if (index > from && index <= destination) return index - 1;
            if (index < from && index >= destination) return index + 1;
            return index;
        }

        @Override public void onRender(double mx, double my) {
            long now = SPlayerSettingsMotion.now();
            double x = getX(), y = getY(), width = getWidth();
            float alpha = getAlpha();
            boolean active = usable() && !blocked();
            int hot = active ? slot(mx - x, my - y) : -1;
            double reset = resetHover.update(active && resetHit(mx - x, my - y) ? 1 : 0, now);
            double down = resetPress.value(now);
            SPlayerStyle.text(font(u(15), true), entry.getLabel(), x, y + u(10), width - u(78),
                    SPlayerStyle.a(palette.onSurface(), 1, alpha));
            SPlayerStyle.text(font(u(13), false), entry.isLocked() ? entry.lockedHint() : entry.description,
                    x, y + u(31), width - u(78), SPlayerStyle.a(palette.onSurfaceVariant(), .86, alpha));
            SPlayerStyle.fill(x + width - u(74 - down), y + u(3 + down), u(74 - 2 * down), u(30 - 2 * down),
                    u(10), SPlayerStyle.a(palette.primary(), .06 + .1 * reset + .12 * down, alpha));
            SPlayerStyle.textCentered(font(u(13), false), "恢复默认", x + width - u(74), y + u(18 - reset), u(74),
                    SPlayerStyle.a(palette.primary(), .92, alpha));
            double floating = Math.max(0, lift.value(now));
            if (sorting == this) {
                double gap = y + u(HEADER + STEP * destination);
                SPlayerStyle.fill(x, gap, width, u(35), u(10), SPlayerStyle.a(palette.primary(), .065, alpha));
                SPlayerStyle.stroke(x, gap, width, u(35), u(10), u(1), SPlayerStyle.a(palette.primary(), .38, alpha));
            }
            int front = -1;
            for (int i = 0; i < count; i++) {
                int id = entry.itemAt(i);
                int target = preview(i);
                if (id != moving || sorting != this) positions[id].retarget(target, now, .86);
                hover[id].update(hot == i ? 1 : 0, now);
                if (id == moving) front = target;
                else drawItem(id, target, now, 0, 0);
            }
            if (front >= 0) drawItem(moving, front, now, floating, landed.value(now));
        }

        private void drawItem(int id, int target, long now, double raised, double flash) {
            double hot = hover[id].value();
            double cy = getY() + u(HEADER + positions[id].value(now) * STEP + 17.5);
            double x = getX() - u(3 * raised), width = getWidth() + u(6 * raised);
            double h = u(35 + 2 * raised);
            float alpha = getAlpha();
            double focus = Math.min(1, .65 * hot + raised + flash);
            int base = SPlayerStyle.mix(palette.panel(), palette.onSurface(), .055 + hot * .03);
            int fill = SPlayerStyle.mix(base, palette.primary(), (target == 0 ? .075 : 0) + .12 * focus);
            if (raised > .01) SPlayerStyle.shadowLg(x, cy - h / 2, width, h, u(10), (float) (alpha * raised));
            SPlayerStyle.fill(x, cy - h / 2, width, h, u(10), SPlayerStyle.a(fill, 1, alpha));
            if (raised > .01 || flash > .01) SPlayerStyle.stroke(x, cy - h / 2, width, h, u(10), u(1.2),
                    SPlayerStyle.a(palette.primary(), .66 * raised + .3 * flash, alpha));
            SPlayerStyle.textCentered(font(u(13), true), Integer.toString(target + 1), x, cy, u(36),
                    SPlayerStyle.a(palette.primary(), target == 0 ? 1 : .78, alpha));
            SPlayerStyle.text(font(u(14), true), entry.priority().labels.get(id), x + u(37 + focus * 3),
                    cy, width - u(88), SPlayerStyle.a(palette.onSurface(), 1, alpha));
            double size = u(2.7 + .45 * focus);
            for (int i = 0; i < 6; i++) {
                double dx = x + width - u(24 - (i % 2) * 5.6);
                double dy = cy + u((i / 2 - 1) * (5 + focus));
                SPlayerStyle.fill(dx - size / 2, dy - size / 2, size, size, size / 2,
                        SPlayerStyle.a(SPlayerStyle.mix(palette.onSurfaceVariant(), palette.primary(), focus),
                                .63 + focus * .35, alpha));
            }
        }
    }

    private final class ThemeControl extends Control {
        private final SPlayerThemeGallery gallery;

        ThemeControl(HudSettingsModel.Entry entry) {
            super(entry);
            gallery = new SPlayerThemeGallery(fonts, entry);
            setShouldOverrideMouseCursor(true);
        }

        @Override
        double preferredHeight() {
            return u(gallery.height());
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            gallery.paint(palette, getX(), getY(), getWidth(), unit, getAlpha(),
                    blocked() ? -1e6 : mouseX, mouseY, entry, SPlayerSettingsMotion.now());
        }

        @Override
        public boolean onMouseClicked(double x, double y, int button) {
            if (button != 0 || !usable() || blocked()) return false;
            String selected = gallery.pick(x / unit, y / unit, getWidth() / unit, SPlayerSettingsMotion.now());
            if (selected == null) return false;
            if (!selected.equals(entry.getValueText())) {
                changed(() -> entry.setChoice(selected));
                commit();
            }
            return true;
        }
    }

    /** 组首使用工作台的电平开关，组内使用紧凑开关。 */
    private final class ToggleControl extends Control {
        /** 首帧按真实值显示，只有用户改动时才播放开关动画。 */
        private final ToggleMotion motion = new ToggleMotion(entry.isOn());
        private final Tween pressed = new Tween(0, SettingsMotion.CHEVRON_MS, SettingsMotion.EASE_OUT);

        private final Tween highlight = new Tween(0, 155, SettingsMotion.EASE_OUT);
        private final Press click = new Press();

        ToggleControl(HudSettingsModel.Entry entry) {
            super(entry);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || !usable()) return false;
                click.trigger(SPlayerSettingsMotion.now());
                changed(entry::activate);
                commit();
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            long now = SPlayerSettingsMotion.now();
            motion.update(entry.isOn(), now);
            boolean over = testHovered(mouseX, mouseY) && usable() && !blocked();
            double rowHot = getParent() instanceof SettingRow row && usable() ? row.hover.value() : 0;
            double hot = highlight.update(over ? 1 : 0, now);
            hot = Math.max(hot, .65 * rowHot);
            double down = pressed.update(over && Mouse.isButtonDown(0) ? 1 : 0, now);
            double pulse = getParent() instanceof SettingRow row ? row.feedback.value(now) : click.value(now);
            workbench.toggle(getX() + getWidth() * .5, getY() + getHeight() * .5, unit,
                    getAlpha(), large(), motion.tint(), motion.position(), hot, Math.max(pulse, down));
        }

        private boolean large() {
            return getParent() instanceof SettingRow row && row.first;
        }

        @Override
        double preferredHeight() {
            return u(large() ? 28 : SPlayerSettingsGeometry.SWITCH_H);
        }

        @Override
        double preferredWidth() {
            return u(large() ? 50 : SettingsMetrics.SWITCH_W);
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
        private boolean dragging;
        private final Tween hover = new Tween(0, SettingsMotion.CHEVRON_MS, SettingsMotion.EASE_OUT);
        /** 数值框聚焦进度：边框换成主色、外圈光环淡入。 */
        private final Tween focused = new Tween(0, SettingsMotion.FIELD_MS, SettingsMotion.EASE_OUT);
        private final TextFieldWidget field = new TextFieldWidget(font(u(SettingsMetrics.SMALL), false));
        private boolean editing;

        private final Tween thumb = new Tween(0, 220, SettingsMotion.EXPO);
        private final Tween aiming = new Tween(0, 125, SettingsMotion.EASE_OUT);
        private final Press grip = new Press();
        private double aim;
        private final Press error = new Press();
        private boolean initialRatio = true;
        private String draftStart;

        @Override
        double preferredWidth() {
            return u(255);
        }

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
            var touch = TouchGestures.get();
            if (!dragging && !editing && !blocked() && usable() && touch.isHorizontalDrag()
                    && inside(touch.startX(), touch.startY(), getX(), getY(),
                    getWidth() - u(SettingsMetrics.FIELD_W), getHeight())
                    && inside(touch.startX(), touch.startY(), body.getX(), body.getY(), body.getWidth(), body.getHeight())) {
                dragging = true;
            }
            if (dragging) {
                if (touch.isVerticalDrag() || !usable() || blocked()) {
                    dragging = false;
                    commit();
                } else if (Mouse.isButtonDown(0)) {
                    applyFromMouse(mouseX);
                } else {
                    dragging = false;
                    commit();
                }
            }
            // 编辑中要关掉整层（切屏、按关闭）：输入框的焦点没人收，下一次打开会带着半截草稿。关掉即提交。
            if (editing && closing) commitEdit();

            float alpha = getAlpha();
            double fieldW = u(SettingsMetrics.FIELD_W);
            double trackW = trackWidth();
            double trackX = getX(), trackY = getY() + getHeight() * .5;
            float target = (float) SettingSlider.ratio(setting);
            // 直接拖动始终跟手。数值编辑和预设联动才让滑块平滑到位。
            if (dragging || initialRatio) thumb.jump(target);
            initialRatio = false;
            double ratio = thumb.update(target, SPlayerSettingsMotion.now());

            // ── 滑条 ──
            boolean overThumb = inside(mouseX, mouseY, trackX + trackW * ratio - u(10),
                    getY() - u(10), u(20), getHeight() + u(20));
            boolean over = !blocked() && usable() && testHovered(mouseX, mouseY);
            long now = SPlayerSettingsMotion.now();
            boolean targetable = over && !editing && !dragging && mouseX <= trackX + trackW + u(7);
            if (targetable) aim = Math.max(0, Math.min(1, (mouseX - trackX) / trackW));
            double ghost = aiming.update(targetable && !overThumb ? 1 : 0, now);
            double shown = hover.update(dragging || targetable ? 1 : 0, now);
            SettingsControlPaint.track(palette, unit, alpha, trackX, trackY, trackW, ratio, shown);
            if (ghost > .003) {
                double start = trackX + trackW * Math.min(aim, ratio);
                SPlayerStyle.fill(start, trackY - u(2), trackW * Math.abs(aim - ratio), u(4), u(2),
                        SPlayerStyle.a(aim < ratio ? palette.panel() : palette.primary(), .44 * ghost, alpha));
                SPlayerStyle.circle(trackX + aim * trackW, trackY, u(4.3 * ghost),
                        SPlayerStyle.a(palette.primary(), ghost, alpha));
            }
            double tap = grip.value(now);
            if (tap > .003) {
                double r = u(10 + 5 * tap);
                SPlayerStyle.stroke(trackX + trackW * ratio - r, trackY - r, 2 * r, 2 * r, r, u(1.5),
                        SPlayerStyle.a(palette.primary(), .58 * tap, alpha));
            }
            if (shown > .003) {
                double pointer = targetable && !overThumb ? aim : ratio;
                float previewValue = targetable && !overThumb
                        ? SettingSlider.valueAt(setting, mouseX, trackX, trackW) : setting.getValue();
                String value = HudSettingsModel.formatValue(setting, previewValue);
                CFontRenderer font = font(u(SettingsMetrics.TINY), false);
                double textW = font.getStringWidthD(value);
                double w = textW + u(16), h = u(22);
                double bx = trackX + trackW * pointer - w * .5;
                double by = getY() - u(6) - h + u(4) * (1 - shown);
                if (by < body.getY() + u(3)) by = trackY + u(11 + 4 * shown);
                bx = Math.max(getX(), Math.min(bx, trackX + trackW - w));
                SettingsControlPaint.bubble(palette, unit, alpha, bx, by, w, h, shown);
                SPlayerStyle.text(font, value, bx + u(8), by + h * .5, w - u(16),
                        SPlayerStyle.a(palette.onSurface(), shown, alpha));
            }

            // ── 数值框（SNumberInput 的外框；文字由子控件 TextField 画）──
            double fx = getX() + getWidth() - fieldW, fy = getY() + (getHeight() - u(SettingsMetrics.CONTROL_H)) * .5, fh = u(SettingsMetrics.CONTROL_H);
            double focus = focused.update(editing ? 1 : over && mouseX >= fx ? .32 : 0, SPlayerSettingsMotion.now());
            SettingsControlPaint.numberField(palette, unit, alpha, fx, fy, fieldW, fh, focus);
            double rejected = error.value(now);
            if (rejected > .001) SPlayerStyle.stroke(fx, fy, fieldW, fh, u(8), u(2),
                    SPlayerStyle.a(colors.error(), rejected, alpha));
            field.getTextField().setFontRenderer(font(u(13.5), true));
            // 数值框里的字始终由子控件 TextField 画（平时显示带后缀的值，编辑中显示输入的数字）。
            // 只有一条画文字的路，两种状态的左沿、基线、选区与光标就天然对得上 —— 以前非编辑态是
            // SPlayerStyle.text 贴着框的左沿画、编辑态才是带 6px 内边距的 TextField，一进编辑数字就横跳一下。
            // 平时每帧把当前值写进去：值会跟着滑条拖动、模板套用、别处的联动变，不能只在进编辑时写一次。
            if (!editing) field.setText(HudSettingsModel.formatValue(setting, setting.getValue()));
            field.setHidden(false);
            // 位置是「相对本控件」的偏移，不能用上面的 fx/fy：那是屏幕绝对坐标（画外框用的），
            // 里面已经含了本控件自己的位置，再当偏移传进去就会被加第二遍，输入框被甩到数值框右边很远的地方。
            // 以前就是这样错的 —— 而那时输入框平时是隐藏的，所以只看得出「数字贴着框的左沿、不居中」。
            field.setBounds(getWidth() - fieldW + u(6), (getHeight() - u(SettingsMetrics.CONTROL_H)) * .5,
                    Math.max(1.0, fieldW - u(12)), fh);
            field.setColor(palette.onSurface());
            // 未聚焦时 TextField 用的是「未启用色」，平时显示的值会发暗：把它也指到正常文字色。
            field.setDisabledTextColor(SPlayerStyle.a(palette.onSurface(), 1.0));
            field.setAlpha(1);
            // 非编辑态不接收点击：点击落到本控件，由它决定是进编辑还是拖滑条。
            field.setClickable(editing);
        }

        @Override
        public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
            if (mouseButton != 0) return false;
            // 编辑中：落在数值框里的点击交给输入框（定位光标、拖选）；落在别处的点击 = 点到框外，提交并收起编辑。
            // 焦点是本控件管的（见构造器），「点到框外就提交」只能在这里做。
            if (editing) {
                if (relativeX >= getWidth() - u(SettingsMetrics.FIELD_W)) return true;
                commitEdit();
                if (!usable()) return true;
            } else if (!usable()) {
                return false;
            }
            double fieldW = u(SettingsMetrics.FIELD_W);
            if (relativeX >= getWidth() - fieldW) {
                // 点数值框：进入编辑，填入去掉后缀的当前值。
                editing = true;
                editingSlider(this);
                draftStart = SettingInput.trimSuffix(HudSettingsModel.formatValue(entry.setting, entry.setting.getValue()));
                field.setText(draftStart);
                field.setFocused(true);
                // SNumberInput 聚焦即全选：直接打字就替换掉旧值。
                field.getTextField().selectAll();
                return true;
            }
            dragging = true;
            grip.trigger(SPlayerSettingsMotion.now());
            applyFromMouse(getX() + relativeX);
            return true;
        }

        /** 屏幕坐标 {@code (mouseX, mouseY)} 是否落在本控件的数值框里（只有编辑中才可能为 true）。 */
        private boolean hitValueField(double mouseX, double mouseY) {
            if (!editing) return false;
            double fx = getX() + getWidth() - u(SettingsMetrics.FIELD_W), fy = getY() + (getHeight() - u(SettingsMetrics.CONTROL_H)) * .5;
            return mouseX >= fx && mouseX <= fx + u(SettingsMetrics.FIELD_W)
                    && mouseY >= fy && mouseY <= fy + u(SettingsMetrics.CONTROL_H);
        }

        /** 提交编辑：解析输入 → 换算回存储值 → 夹到范围 → 写值落盘；解析不了就什么都不做。 */
        private void commitEdit() {
            if (!editing) return;
            editing = false;
            editingSlider(null);
            field.setFocused(false);
            Float parsed = SettingSlider.parse(entry.setting, field.getText());
            // 解析失败就保持原值：草稿是四舍五入后的显示值，写回去会把 1.0115 变成 1.01。
            // 锁死途中也不写（比如编辑时切了主题）：收起编辑，值不动。
            if (parsed == null) error.trigger(SPlayerSettingsMotion.now());
            if (parsed == null || !usable() || field.getText().equals(draftStart)) return;
            changed(() -> SettingSlider.write(entry.setting, parsed));
            commit();
        }

        private void cancelEdit() {
            if (!editing) return;
            editing = false;
            editingSlider(null);
            field.setFocused(false);
        }

        private double trackWidth() {
            return SliderScale.trackWidth(getWidth() - u(8), unit);
        }

        private void applyFromMouse(double mouseX) {
            HudSetting setting = entry.setting;
            double width = trackWidth();
            float value = SettingSlider.valueAt(setting, mouseX, getX(), width);
            if (Math.abs(value - setting.getValue()) < 1e-4f) return;
            changed(() -> SettingSlider.write(setting, value));
        }

        @Override
        double preferredHeight() {
            return u(SettingsMetrics.CONTROL_H);
        }
    }

    /** 同一份 CHOICE 按内容和可用宽度绘制为图形选项、分段选择器或下拉菜单。 */
    private final class ChoiceControl extends Control {
        private final Tween hover = new Tween(0, SettingsMotion.HOVER_MS, SettingsMotion.EASE_OUT);
        /** SSelect 箭头：{@code transition-transform duration-200}，打开转 180°。 */
        private final Tween chevron = new Tween(0, SettingsMotion.CHEVRON_MS, SettingsMotion.EXPO);
        private final SPlayerSettingsMotion.Caption caption = new SPlayerSettingsMotion.Caption();

        private final String[] options;
        private final SPlayerChoiceSamples samples;
        private final EffectsMotion.Spring selection = new EffectsMotion.Spring(0, EffectsMotion.Scheme.FAST_SPATIAL);
        private final Tween[] segments;
        private final Press press = new Press();
        private boolean segmented;

        ChoiceControl(HudSettingsModel.Entry entry) {
            super(entry);
            options = entry.getChoices();
            samples = entry.preview() == null ? null : new SPlayerChoiceSamples(fonts, entry.preview(), options, index());
            segments = new Tween[options.length];
            java.util.Arrays.setAll(segments, i -> new Tween(0, 130, SettingsMotion.EASE_OUT));
            selection.snap(Math.max(0, index()));
            setClickable(true);
            setShouldOverrideMouseCursor(true);
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || !usable()) return false;
                if (blocked()) return false;
                long now = SPlayerSettingsMotion.now();
                press.trigger(now);
                if (illustrated()) {
                    int pos = samples.click(x / unit, y / unit, now);
                    if (pos >= 0 && pos != index()) {
                        changed(() -> entry.setChoice(options[pos]));
                        commit();
                    }
                    return true;
                }
                if (segmented) {
                    int pos = Math.max(0, Math.min(options.length - 1, (int) ((x - u(3)) / partWidth())));
                    if (pos != index()) {
                        changed(() -> entry.setChoice(options[pos]));
                        commit();
                    }
                    return true;
                }
                choiceAnchor = this;
                openChoice = entry;
                choicePopup = new SPlayerChoicePopup(fonts, entry, now);
                choicePopup.place(dialog, this, unit);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            boolean open = openChoice == entry && choiceAnchor == this;
            long now = SPlayerSettingsMotion.now();
            if (illustrated()) {
                int hot = usable() && !blocked() ? samples.hit((mouseX - getX()) / unit, (mouseY - getY()) / unit) : -1;
                samples.draw(getX(), getY(), unit, palette, getAlpha(), now, index(), hot);
                return;
            }
            if (segmented && index() >= 0) {
                drawSegments(mouseX, mouseY, now);
                return;
            }
            double hovered = hover.update(testHovered(mouseX, mouseY) && usable() && !blocked() ? 1 : 0, now);
            double turned = chevron.update(open ? 1 : 0, now);
            // data-[state=open]：ring-2 ring-primary/25，随箭头一起淡入。
            float alpha = getAlpha();
            double h = u(SettingsMetrics.CONTROL_H - 2 * press.value(now));
            SettingsControlPaint.dropdown(palette, unit, alpha, getX(), getY() + (getHeight() - h) * .5,
                    getWidth(), h, hovered, turned);
            caption.update(entry.getValueText(), now);
            SPlayerStyle.text(font(u(SettingsMetrics.SMALL), false), caption.text(), getX() + u(12),
                    getY() + getHeight() * .5 + u(caption.offset()), getWidth() - u(36),
                    SPlayerStyle.a(palette.onSurface(), caption.opacity(), alpha));
            // 箭头：打开时转 180°。
            SkijaGfx.pushMatrix();
            try {
                double cx = getX() + getWidth() - u(14), cy = getY() + getHeight() * .5;
                SkijaGfx.translate(cx, cy);
                SkijaGfx.rotateZ((float) (180 * turned));
                SPlayerIcons.draw(SPlayerIcons.CHEVRON_DOWN, 0, 0, u(14),
                        SPlayerStyle.a(palette.onSurfaceVariant(), .50, alpha));
            } finally {
                SkijaGfx.popMatrix();
            }
        }

        /** 只改变小样。标签、选中底板和存档始终取已提交值。 */
        String previewOption(double mx, double my) {
            if (choiceAnchor == this && choicePopup != null && openChoice == entry) return choicePopup.choice();
            if (!segmented || blocked() || !usable() || !testHovered(mx, my)
                    || !inside(mx, my, body.getX(), body.getY(), body.getWidth(), body.getHeight())) return null;
            int pos = (int) ((mx - getX() - u(3)) / partWidth());
            return options[Math.max(0, Math.min(options.length - 1, pos))];
        }

        private boolean illustrated() {
            return samples != null && getParent() instanceof SettingRow;
        }

        @Override
        double preferredHeight() {
            return illustrated() ? u(samples.height()) : super.preferredHeight();
        }

        private int index() {
            String value = entry.getValueText();
            for (int i = 0; i < options.length; i++) if (value.equals(options[i])) return i;
            return -1;
        }

        private double partWidth() {
            return (getWidth() - u(6)) / options.length;
        }

        private void drawSegments(double mx, double my, long now) {
            double step = partWidth();
            double x = getX() + u(3), mid = getY() + getHeight() * .5;
            double down = press.value(now);
            selection.retarget(index(), now, .80);
            double at = selection.value(now);
            float alpha = getAlpha();
            SPlayerStyle.fill(getX(), getY(), getWidth(), getHeight(), getHeight() * .5,
                    SPlayerStyle.a(palette.onSurface(), .065, alpha));
            double height = getHeight() - u(6 + down * 3);
            SPlayerStyle.fill(x + at * step, mid - height * .5, step, height, height * .5,
                    SPlayerStyle.a(palette.primary(), .17, alpha));
            for (int i = 0; i < options.length; i++) {
                double left = x + i * step;
                boolean over = !blocked() && usable() && inside(mx, my, left, getY(), step, getHeight());
                double hot = segments[i].update(over ? 1 : 0, now);
                double focus = Math.max(0, 1 - Math.abs(at - i));
                int label = SPlayerStyle.mix(SPlayerStyle.mix(colors.muted(), palette.onSurface(), hot), palette.primary(), focus);
                SPlayerStyle.fill(left, mid - height * .5, step, height, height * .5,
                        SPlayerStyle.a(palette.onSurface(), .05 * hot, alpha));
                SPlayerStyle.textCentered(font(u(13), true), options[i], left, mid - u(hot * .7), step,
                        SPlayerStyle.a(label, 1, alpha));
            }
        }

        @Override
        double preferredWidth() {
            if (illustrated()) return u(samples.width());
            if (getParent() instanceof SearchResultRow) {
                double text = font(u(13.5), false).getStringWidthD(entry.getValueText());
                return Math.max(u(96), Math.min(u(170), text + u(38)));
            }
            // 受限选项需要下拉菜单的说明空间，搜索结果也走同一菜单。
            segmented = !entry.hasChoiceLimit() && options.length >= 2 && options.length <= 3 && index() >= 0;
            if (segmented) {
                var f = font(u(13), true);
                double slot = u(64);
                for (String option : options) slot = Math.max(slot, f.getStringWidthD(option) + u(25));
                double width = options.length * slot + u(6);
                if (width <= u(278)) return width;
                segmented = false;
            }
            return u(SPlayerSettingsGeometry.CONTROL_WIDTH);
        }
    }

    /** {@code SColor}：色块 + HEX 文本，点开本层内的取色器。 */
    private final class ColorControl extends Control {
        private final Tween arrow = new Tween(0, 190, SettingsMotion.EXPO);
        private final Tween glow = new Tween(0, 145, SettingsMotion.EASE_OUT);

        @Override
        double preferredWidth() { return u(131); }

        ColorControl(HudSettingsModel.Entry entry) {
            super(entry);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || !usable()) return false;
                if (blocked()) return false;
                editingColor = entry;
                loadEditingColor();
                colorClosing = false;
                colorOpacity.retarget(1, SPlayerSettingsMotion.now(), 180);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            float alpha = getAlpha();
            double h = u(SettingsMetrics.CONTROL_H);
            double y = getY() + (getHeight() - h) * .5;
            boolean editing = editingColor == entry;
            Color color = entry.getColor();
            double hot = glow.update(editing ? 1 : usable() && !blocked() && testHovered(mouseX, mouseY) ? .55 : 0,
                    SPlayerSettingsMotion.now());
            SettingsControlPaint.swatch(palette, unit, alpha, getX(), y, getWidth(), h, color.getRGB(), false);
            if (hot > .001) SPlayerStyle.stroke(getX(), y, getWidth(), h, u(8), u(1 + hot),
                    SPlayerStyle.a(palette.primary(), hot, alpha));
            SkijaGfx.pushMatrix();
            try {
                SkijaGfx.translate(getX() + getWidth() - u(13), y + h * .5 + u(hot));
                SkijaGfx.rotateZ((float) (arrow.update(editing ? 1 : 0, SPlayerSettingsMotion.now()) * 180));
                SPlayerIcons.draw(SPlayerIcons.CHEVRON_DOWN, 0, 0, u(13 + hot),
                        SPlayerStyle.a(colors.muted(), .7 + .3 * hot, alpha));
            } finally {
                SkijaGfx.popMatrix();
            }
            SPlayerStyle.text(font(u(SettingsMetrics.SMALL), false), String.format(Locale.ROOT, "#%06X", color.getRGB() & 0xFFFFFF),
                    getX() + u(36), y + h * .5, getWidth() - u(46),
                    SPlayerStyle.a(palette.onSurface(), 1.0, alpha));
        }
    }

    /** {@code SButton} secondary small：动作与无选项的 CHOICE。 */
    /** 两颗按钮的绘制与点击共用相同分界。平台行本身只打开表单。 */
    private final class PlatformControl extends Control {
        private final Tween sourceHover = new Tween(0, SettingsMotion.HOVER_MS, SettingsMotion.EASE_OUT);
        private final Tween loginHover = new Tween(0, SettingsMotion.HOVER_MS, SettingsMotion.EASE_OUT);
        private final Tween selected = new Tween(0, SettingsMotion.FIELD_MS, SettingsMotion.EASE_OUT);
        private final Press sourcePress = new Press();
        private final Press loginPress = new Press();

        PlatformControl(HudSettingsModel.Entry entry) {
            super(entry);
            selected.jump(current() ? 1 : 0);
            setShouldOverrideMouseCursor(true);
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || !usable() || blocked() || getWidgetAlpha() < .45) return true;
                long now = SPlayerSettingsMotion.now();
                if (x < sourceWidth()) {
                    sourcePress.trigger(now);
                    MusicSourceOverlay.selectOfficial(entry.platform());
                } else if (x >= loginLeft()) {
                    loginPress.trigger(now);
                    entry.activate();
                }
                return true;
            });
        }

        private boolean current() { return MusicServices.getCurrentPlatform() == entry.platform(); }
        private double loginLeft() {
            if (entry.platform() == MusicPlatform.GD) return 0;
            return getWidth() - Math.min(getWidth() * .5, u("登录".equals(entry.actionText()) ? 54 : 78));
        }
        private double sourceWidth() { return Math.max(0, loginLeft() - u(8)); }

        @Override double preferredWidth() { return u(entry.platform() == MusicPlatform.GD ? 98 : 166); }
        @Override double preferredHeight() { return u(32); }

        @Override
        public void onRender(double mouseX, double mouseY) {
            long now = SPlayerSettingsMotion.now();
            boolean over = usable() && !blocked() && testHovered(mouseX, mouseY);
            double x = mouseX - getX();
            double active = selected.update(current() ? 1 : 0, now);
            if (sourceWidth() > 0) {
                double hot = sourceHover.update(over && x < sourceWidth() ? 1 : 0, now);
                drawButton(getX(), sourceWidth(), current() ? "使用中" : "设为音源", hot,
                        sourcePress.value(now), active, current());
            }
            double hot = loginHover.update(over && x >= loginLeft() ? 1 : 0, now);
            drawButton(getX() + loginLeft(), getWidth() - loginLeft(), entry.actionText(),
                    hot, loginPress.value(now), 1, false);
        }

        private void drawButton(double x, double width, String text, double hot, double press, double active, boolean check) {
            double inset = u(1.5 * press);
            double cy = getY() + getHeight() * .5;
            int ink = SPlayerStyle.mix(palette.onSurfaceVariant(), palette.primary(), Math.max(active, hot));
            SPlayerStyle.fill(x + inset, getY() + inset, width - 2 * inset, getHeight() - 2 * inset,
                    u(8 + hot * 2), SPlayerStyle.a(ink, .13 * active + .08 * hot + .07 * press, getAlpha()));
            double mark = check ? u(15) : 0;
            if (check) SPlayerIcons.draw(SPlayerIcons.CHECK, x + width * .5 - u(21), cy, u(13 * active),
                    SPlayerStyle.a(ink, active, getAlpha()));
            SPlayerStyle.textCentered(font(u(13), true), text, x + mark, cy, width - mark,
                    SPlayerStyle.a(ink, 1, getAlpha()));
        }
    }

    private final class ButtonControl extends Control {
        private final Tween down = new Tween(0, 110, SettingsMotion.EASE_OUT);
        private long pressedAt = Long.MIN_VALUE;
        /** SButton secondary：{@code hover:bg-primary/22}，颜色过渡 200ms。 */
        private final Tween hover = new Tween(0, SettingsMotion.CHEVRON_MS, SettingsMotion.EASE_OUT);

        ButtonControl(HudSettingsModel.Entry entry) {
            super(entry);
            setClickable(true);
            setShouldOverrideMouseCursor(true);
            setOnClickCallback((x, y, button) -> {
                if (button != 0 || !usable()) return false;
                pressedAt = SPlayerSettingsMotion.now();
                // 安装、删除和检查等异步结果由各自业务报告。这里只确认按下。
                changePulse.trigger(pressedAt);
                changed(entry::activate);
                SPlayerSettingsSheet.this.commit(entry.kind == HudSettingsModel.Kind.CHOICE);
                return true;
            });
        }

        @Override
        public void onRender(double mouseX, double mouseY) {
            double hovered = hover.update(testHovered(mouseX, mouseY) && usable() && !blocked()
                    ? 1 : 0, SPlayerSettingsMotion.now());
            float alpha = getAlpha();
            String text = entry.actionText();
            // SButton small：h-8 px-2.5 rounded-lg；secondary：bg-primary/16，hover /22，active /28。
            double w = getWidth();
            double h = u(SettingsMetrics.BUTTON_H);
            double x = getX() + getWidth() - w, y = getY() + (getHeight() - h) * .5;
            long stamp = SPlayerSettingsMotion.now();
            double t = pressedAt == Long.MIN_VALUE ? 1 : Math.min(1, Math.max(0, (stamp - pressedAt) / 320_000_000.0));
            double squash = down.update(isHovering() && Mouse.isButtonDown(0) ? 1 : 0, stamp);
            double inset = u(1.6) * Math.max(squash, Math.sin(t * Math.PI) * (1 - t));
            y += inset;
            h -= 2 * inset;
            SettingsControlPaint.button(palette, unit, alpha, x, y, w, h, hovered);
            if (t < 1) {
                double glow = u(4) * t;
                SPlayerStyle.stroke(x - glow, y - glow, w + 2 * glow, h + 2 * glow,
                        u(9) + glow, u(1.4), SPlayerStyle.a(palette.primary(), .75 * (1 - t), alpha));
            }
            if (text.startsWith("确认") || text.startsWith("再次")) {
                SPlayerStyle.fill(x, y, w, h, u(8), SPlayerStyle.a(0xFFFFAB42, .17, alpha));
            }
            SPlayerStyle.textCentered(font(u(13.5), true), text, x, y + h * .5, w,
                    SPlayerStyle.a(palette.primary(), 1.0, alpha));
        }

        @Override
        double preferredWidth() {
            // 与 onRender 里的画法同一个公式：文字宽 + 左右各 10px 内边距。
            String text = entry.actionText();
            return Math.min(u(235), Math.max(u(75), font(u(SettingsMetrics.SMALL), true).getStringWidthD(text)
                    + u(2 * SettingsMetrics.BUTTON_PAD_X + 8)));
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
            if (entry.kind == HudSettingsModel.Kind.INFO) return; // wrapped by SettingRow
            String value = entry.getValueText();
            if (value.isEmpty()) return;
            SPlayerStyle.text(font(u(SettingsMetrics.SMALL), false), value, getX(), getY() + getHeight() * .5, getWidth(),
                    SPlayerStyle.a(palette.onSurfaceVariant(), 1.0, getAlpha()));
        }
    }

    // ──────────────────────────── 浮层：下拉与取色器 ────────────────────────────

    /** 下拉菜单与取色器画在整层最后，压过右栏与左栏。 */
    @Override
    protected void afterRenderChildren(double mouseX, double mouseY) {
        super.afterRenderChildren(mouseX, mouseY);
        if (accountOrigin != null && content != null && body != null) {
            SheetHeroRelay.render(accountOrigin, body.getX(), content.getY() + u(14), u(42), u(42),
                    u(13), presentation, presentation);
            if (presentation >= .999 || closing) accountOrigin = null;
        }
        long now = SPlayerSettingsMotion.now();
        if (choicePopup != null) {
            if (choicePopup.gone(now)) {
                choicePopup = null;
                choiceAnchor = null;
            } else {
                ChoiceMenuLayout menu = choicePopup.place(dialog, choiceAnchor, unit);
                float alpha = choicePopup.alpha(now, dialog.getAlpha());
                shadow(menu.x(), menu.y(), menu.width(), menu.height(), u(10), alpha);
                choicePopup.draw(palette, lastMouseX, lastMouseY, now, alpha);
            }
        }
        if (colorClosing && colorOpacity.settled(now)) {
            colorClosing = false;
            colorLayout = null;
        }
        if (editingColor != null || colorClosing) drawColorEditor();
    }

    private void closeChoice() {
        openChoice = null;
        if (choicePopup != null) choicePopup.close(SPlayerSettingsMotion.now());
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

    /** 弹层里三块可拖的东西：SV 面板、色相条、HEX 文本框。 */
    private static final int COLOR_DRAG_NONE = -1, COLOR_DRAG_SV = 0, COLOR_DRAG_HUE = 1;

    /** 命中范围留一点余量，手指/鼠标不必正好落在细条上。 */
    private ColorPickerLayout colorLayout;
    private final TextFieldWidget hexField = new TextFieldWidget(font(u(SettingsMetrics.SMALL), false));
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
        long now = SPlayerSettingsMotion.now();
        float alpha = dialog.getAlpha() * (float) colorOpacity.value(now);
        hexFocus.update(hexEditing ? 1 : 0, SPlayerSettingsMotion.now());
        ColorPickerLayout layout = colorClosing ? colorLayout : colorEditorLayout();
        if (layout == null) return;
        colorLayout = layout;

        shadow(layout.x, layout.y, layout.w, layout.h, u(SettingsMetrics.RADIUS_LG), alpha);
        SPlayerStyle.fill(layout.x, layout.y, layout.w, layout.h, u(SettingsMetrics.RADIUS_LG),
                SPlayerStyle.a(palette.bright(), 1.0, alpha));
        SPlayerStyle.stroke(layout.x, layout.y, layout.w, layout.h, u(SettingsMetrics.RADIUS_LG), u(1),
                SPlayerStyle.a(palette.outlineVariant(), .30, alpha));

        // ── SV 面板：底色 = 当前色相的纯色；横向叠白→透明，纵向叠透明→黑 ──
        double s = layout.svSize;
        int hueRgb = Color.HSBtoRGB(colorHue, 1f, 1f);
        // 第一层横向：白 → 当前色相；第二层纵向：透明 → 黑。两层叠出 SV 平面。
        SkijaShapes.roundedRectGradient(layout.svX, layout.svY, s, s, u(SettingsMetrics.RADIUS_MD),
                alpha(0xFFFFFF, alpha), alpha(hueRgb, alpha), true);
        SkijaShapes.roundedRectGradient(layout.svX, layout.svY, s, s, u(SettingsMetrics.RADIUS_MD),
                alpha(0x000000, 0f), alpha(0x000000, alpha), false);

        // 指示圈：白边、带阴影的小圆，钉在 (饱和度, 1 − 明度)。
        double cx = layout.svX + s * colorSaturation, cy = layout.svY + s * (1 - colorBrightness);
        double ring = u(6 + svHover.update(colorDragChannel == COLOR_DRAG_SV ? 3
                : layout.inSv(lastMouseX, lastMouseY) ? 1.5 : 0, now));
        SPlayerStyle.circle(cx + u(1), cy + u(1), ring, SPlayerStyle.a(0x000000, .35, alpha));
        SPlayerStyle.circle(cx, cy, ring, SPlayerStyle.a(0xFFFFFF, 1.0, alpha));
        SPlayerStyle.circle(cx, cy, ring - u(2), SPlayerStyle.a(currentColor(), 1.0, alpha));

        // ── 色相条：七段彩虹 + 白边圆钮 ──
        int segments = 24;
        double segW = layout.hueW / segments;
        for (int i = 0; i < segments; i++) {
            SkijaShapes.roundedRectGradient(layout.hueX + i * segW, layout.hueY, segW + .5, layout.hueH,
                    0,
                    alpha(Color.HSBtoRGB(i / (float) segments, 1f, 1f), alpha),
                    alpha(Color.HSBtoRGB((i + 1) / (float) segments, 1f, 1f), alpha), true);
        }
        double hx = layout.hueX + layout.hueW * colorHue, hy = layout.hueY + layout.hueH * .5;
        double radius = u(8 + hueHover.update(colorDragChannel == COLOR_DRAG_HUE ? 2.5
                : layout.inHue(lastMouseX, lastMouseY) ? 1.4 : 0, now));
        SPlayerStyle.circle(hx, hy, radius, SPlayerStyle.a(0xFFFFFF, 1.0, alpha));
        SPlayerStyle.circle(hx, hy, radius - u(2), SPlayerStyle.a(hueRgb, 1.0, alpha));

        // ── HEX 文本框（SInput 风格：34px 高、圆角、灰描边；聚焦时主色描边 + 光环）──
        double focus = hexFocus.value();
        int border = SPlayerStyle.mix(palette.onSurface(), palette.primary(), focus);
        SPlayerStyle.fill(layout.hexX, layout.hexY, layout.hexW, layout.hexH,
                u(SettingsMetrics.RADIUS_LG),
                SPlayerStyle.a(palette.onSurface(), .03 + .05 * focus, alpha));
        SPlayerStyle.stroke(layout.hexX, layout.hexY, layout.hexW, layout.hexH,
                u(SettingsMetrics.RADIUS_LG), u(1),
                SPlayerStyle.a(border, .15 + .85 * focus, alpha));
        if (focus > .001) {
            SPlayerStyle.stroke(layout.hexX, layout.hexY, layout.hexW, layout.hexH,
                    u(SettingsMetrics.RADIUS_LG) + u(2), u(2),
                    SPlayerStyle.a(palette.primary(), .20 * focus, alpha));
        }
        // 编辑中由 TextField 画光标与文字；平时画带 # 的当前值。
        if (!hexEditing) {
            SPlayerStyle.text(font(u(SettingsMetrics.SMALL), false), String.format(Locale.ROOT, "#%06X", currentColor() & 0xFFFFFF),
                    layout.hexX + u(10), layout.hexY + layout.hexH * .5, layout.hexW - u(20),
                    SPlayerStyle.a(palette.onSurface(), 1.0, alpha));
        }
        double invalid = hexError.value(now);
        if (invalid > .001) SPlayerStyle.stroke(layout.hexX, layout.hexY, layout.hexW, layout.hexH,
                u(8), u(2), SPlayerStyle.a(colors.error(), invalid, alpha));
        hexField.setHidden(!hexEditing);
        // hexField 挂在 dialog 下，要的是相对 dialog 的坐标；layout 里存的是绝对坐标。
        hexField.setBounds(layout.hexX - dialog.getX() + u(10), layout.hexY - dialog.getY(),
                Math.max(1.0, layout.hexW - u(20)), layout.hexH);
        hexField.getTextField().setFontRenderer(font(u(14), false));
        hexField.setColor(palette.onSurface());
        hexField.setAlpha((float) colorOpacity.value(now));
        // 输入与文字都由这一份 HEX 控件负责。
        if (hexEditing) hexField.renderWidget(lastMouseX, lastMouseY, 0);
    }

    /** HEX 框的聚焦过渡。 */
    private final Tween hexFocus = new Tween(0, SettingsMotion.FIELD_MS, SettingsMotion.EASE_OUT);

    /** 弹层几何：宽 176，高 = 内边距 + SV 正方形 + 间距 + 色相条 + 间距 + HEX 框 + 内边距。 */
    private ColorPickerLayout colorEditorLayout() {
        Control control = findControl(editingColor);
        ColorPickerLayout.Anchor anchor = control == null ? null : new ColorPickerLayout.Anchor(
                control.getX() + control.getWidth(), control.getY(), control.getY() + control.getHeight());
        double margin = u(12);
        return new ColorPickerLayout(unit, anchor, dialog.getX() + margin, dialog.getY() + margin,
                dialog.getX() + dialog.getWidth() - margin, dialog.getY() + dialog.getHeight() - margin);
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
        loadColor(editingColor.getColor().getRGB());
        resetColorEditorState();
    }

    private void loadColor(int rgb) {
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
        colorClosing = colorLayout != null;
        colorOpacity.retarget(0, SPlayerSettingsMotion.now(), 125);
        hexEditing = false;
        hexField.setFocused(false).setHidden(true);
        colorDragChannel = COLOR_DRAG_NONE;
        commit();
    }

    /** 取色器里当前指针按住的东西：{@link #COLOR_DRAG_NONE} / {@link #COLOR_DRAG_SV} / {@link #COLOR_DRAG_HUE}。 */
    private int colorDragChannel = COLOR_DRAG_NONE;

    private boolean handleColorClick(double mouseX, double mouseY, boolean press) {
        if (editingColor == null) return false;
        ColorPickerLayout layout = colorLayout == null ? colorEditorLayout() : colorLayout;
        colorLayout = layout;
        // 首次点击全选，后续点击交给同一输入框定位光标。
        if (layout.inHex(mouseX, mouseY)) {
            if (!hexEditing) {
                hexEditing = true;
                hexField.setText(String.format(Locale.ROOT, "%06X", currentColor() & 0xFFFFFF));
                hexField.setFocused(true);
                hexField.getTextField().selectAll();
            } else {
                hexField.onMouseClicked(mouseX - hexField.getX(), mouseY - hexField.getY(), 0);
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
        Integer rgb = SettingInput.hex(hexField.getText());
        if (rgb == null) {
            hexError.trigger(SPlayerSettingsMotion.now());
            return;
        }
        changed(() -> editingColor.setColor(new Color(rgb)));
        loadColor(rgb);
        commit();
    }

    private void choose(String choice) {
        HudSettingsModel.Entry entry = openChoice;
        if (choice != null && entry != null && !entry.isChoiceEnabled(choice)) return;
        closeChoice();
        if (choice == null || entry == null || !usable(entry) || entry.hasChoiceLimit()) return;
        choiceAnchor.press.trigger(SPlayerSettingsMotion.now());
        if (choice.equals(entry.getValueText())) return;
        choiceAnchor.changed(() -> entry.setChoice(choice));
        commit();
    }

    private void handleChoiceClick(double mouseX, double mouseY) {
        if (!choicePopup.pageButton(mouseX, mouseY, SPlayerSettingsMotion.now())) {
            choose(choicePopup.at(mouseX, mouseY));
        }
    }

    private static boolean inside(double px, double py, double x, double y, double w, double h) {
        return px >= x && py >= y && px < x + w && py < y + h;
    }

    private static boolean usable(HudSettingsModel.Entry entry) {
        return entry.isVisible() && !entry.isLocked();
    }

    /** 一圈柔和阴影，压在浮层底板之前。 */
    private void shadow(double x, double y, double width, double height, double radius, float alpha) {
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null) return;
        canvas.drawRRect(RRect.makeXYWH((float) x, (float) (y + u(3)),
                        (float) width, (float) height, (float) radius),
                SkijaGfx.fillBlurred(SPlayerStyle.a(0x000000, .30, alpha), (float) u(8)));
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
            // 把句末标点和前一个字一起换行，避免句号独占一行。
            while (next < text.length() && "。，、！？：；）」』】》".indexOf(text.charAt(next)) >= 0
                    && font.getStringWidthD(text.substring(i, next + 1)) <= width) {
                next++;
            }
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
        if (isDismissing()) return;
        if (sorting != null) {
            if (mouseButton == 1) cancelSort();
            return;
        }
        if (mouseButton != 0 && blocked()) return;
        if (mouseButton == 0 && openChoice != null) {
            handleChoiceClick(mouseX, mouseY);
            return;
        }
        if (mouseButton == 0 && editingColor != null) {
            if (!handleColorClick(mouseX, mouseY, true)) {
                closeColorEditor();
            }
            return;
        }
        // 有数值框正在输入时，点到别处就意味着「点到框外了」，先提交掉。被点的正是它自己的数值框时不算：
        // 那一下要交给它自己处理（定位光标、拖选），否则编辑中再点一下框就会被提交并重新全选，光标定不到位。
        mouseX = localX(mouseX);
        mouseY = localY(mouseY);
        if (editingSlider != null && !editingSlider.hitValueField(mouseX, mouseY)) {
            editingSlider.commitEdit();
        }
        if (search != null && !inside(mouseX, mouseY, sidebar.getX(), sidebar.getY(),
                sidebar.getWidth(), u(SPlayerSettingsGeometry.MENU_TOP))) search.setFocused(false);
        if (mouseButton == 0 && body != null
                && inside(mouseX, mouseY, body.getX(), body.getY(), body.getWidth(), body.getHeight())) {
            for (SettingRow row : rows) {
                if (row.expanded && row.entry.isLocked()
                        && inside(mouseX, mouseY, row.getX(), row.getY(), row.getWidth(), row.getHeight())) {
                    long now = SPlayerSettingsMotion.now();
                    row.feedback.trigger(now);
                    row.explaining = true;
                    row.hintUntil = now + 1_800_000_000L;
                    return;
                }
            }
        }
        super.onMouseClickReceived(mouseX, mouseY, mouseButton);
    }

    @Override
    public boolean onKeyTypedReceived(char character, int key) {
        if (isDismissing() || search == null) return false;
        if (key == Keyboard.KEY_ESCAPE) return false;
        if (sorting != null) return true;
        boolean enter = key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER;
        int direction = key == Keyboard.KEY_UP ? -1 : key == Keyboard.KEY_DOWN ? 1 : 0;
        if (openChoice != null) {
            if (direction != 0) choicePopup.move(direction, SPlayerSettingsMotion.now());
            if (enter) choose(choicePopup.choice());
            return true;
        }
        if (editingColor != null) return !hexEditing || hexField.onKeyTyped(character, key);
        if (key == Keyboard.KEY_F && KeyboardUtils.isCtrlKeyDown()) {
            if (editingSlider != null) editingSlider.commitEdit();
            search.setFocused(true);
            search.getTextField().selectAll();
            return true;
        }
        if (search.isFocused() && searchActive() && (direction != 0 || enter)) {
            syncRows();
            if (results.isEmpty()) return true;
            resultIndex = Math.floorMod(resultIndex + direction, results.size());
            SearchResultRow row = results.get(resultIndex);
            if (enter) return row.onMouseClicked(0, 0, 0);
            searchList.alignChildren();
            double top = row.getRelativeY() + searchList.actualScrollOffset;
            double bottom = top + row.getHeight();
            if (top < searchList.targetScrollOffset) searchList.targetScrollOffset = top;
            if (bottom > searchList.targetScrollOffset + searchList.getHeight()) {
                searchList.targetScrollOffset = bottom - searchList.getHeight();
            }
            return true;
        }
        return super.onKeyTypedReceived(character, key);
    }

    @Override
    public void onDWheelReceived(double mouseX, double mouseY, int dWheel) {
        if (isDismissing() || dialog == null) return;
        if (openChoice != null) {
            choicePopup.wheel(dWheel, SPlayerSettingsMotion.now());
            return;
        }
        if (editingColor != null) return;
        mouseX = localX(mouseX);
        mouseY = localY(mouseY);
        if (inside(mouseX, mouseY, tabs.getX(), tabs.getY(), tabs.getWidth(), tabs.getHeight())
                && tabs.wheel(dWheel)) return;
        if (inside(mouseX, mouseY, content.getX(), content.getY(), content.getWidth(), content.getHeight())) {
            body.forwardWheel(dWheel);
        } else if (inside(mouseX, mouseY, sidebar.getX(), sidebar.getY(), sidebar.getWidth(), sidebar.getHeight())) {
            (searchActive() ? searchList : menu).forwardWheel(dWheel);
        }
    }

}

