package com.muoniumplayer.core.screens.ncm.effects;

import static com.muoniumplayer.api.OpenAPI.hasGameUi;

import com.muoniumplayer.automix.inference.PortablePlatform;
import com.muoniumplayer.compat.lwjgl2.Keyboard;

import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticsSettings;
import com.muoniumplayer.core.ncm.music.acoustics.AcousticRayDebug;
import com.muoniumplayer.compat.mc.SpeakerManager;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerLayout;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerPlacement;
import com.muoniumplayer.core.ncm.music.acoustics.SpeakerSession;
import com.muoniumplayer.core.ncm.music.acoustics.ConcertStage;
import com.muoniumplayer.core.ncm.music.acoustics.StageRack;
import com.muoniumplayer.core.ncm.music.acoustics.PortableTracks;
import com.muoniumplayer.core.ncm.music.acoustics.TrackField;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.ambient.AmbientMusicController;
import com.muoniumplayer.core.ncm.music.ambient.AmbientSettings;
import com.muoniumplayer.core.rendering.entities.impl.TextField;
import com.muoniumplayer.core.screens.ncm.NcmSheet;
import com.muoniumplayer.core.settings.NCMPlayerConfig;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SheetClock;
import com.muoniumplayer.core.screens.ncm.WindowAdaptiveScale;
import com.muoniumplayer.core.settings.TouchSettings;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;
import com.muoniumplayer.core.viper.ViperDynamicEqModel;
import com.muoniumplayer.core.viper.ViperEqPresets;
import com.muoniumplayer.core.viper.ViperEqualizerModel;
import com.muoniumplayer.core.viper.ViperFieldKind;
import com.muoniumplayer.core.viper.ViperPresetEditor;
import com.muoniumplayer.core.viper.ViperRuntime;
import com.muoniumplayer.core.viper.ViperWorkbenchCatalog;
import com.muoniumplayer.core.viper.ViperWorkbenchCatalog.Category;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;

import static com.muoniumplayer.core.screens.ncm.effects.EffectsLayout.Box;
import static com.muoniumplayer.core.screens.ncm.effects.EffectsPaint.*;

/**
 * 独立音效工作台。NcmSheet 仅提供整层进退场，不复用其他菜单的玻璃与页脚。
 *
 * <p>渲染线程拥有工作副本与交互，串行后台队列拥有磁盘操作。拖动只改内存，松手、
 * 换页、resize、交互权交接和关屏统一结算；提交深拷贝，完成回调不覆盖之后的编辑。
 * 宿主结束后只允许已交接的保存完成，导入选择器和 UI 回调均失效。</p>
 */
public class EffectsWorkbench extends NcmSheet {

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(action -> {
        Thread thread = new Thread(action, "MuoniumPlayer-EffectsIO");
        thread.setDaemon(true);
        return thread;
    });

    private enum Page {
        PRESETS("音效方案", "方案", Icon.PRESETS), EQ("均衡器", "EQ", Icon.EQ),
        EFFECTS("效果器", "音效", Icon.EFFECTS), LOUDNESS("响度均衡", "响度", Icon.LOUDNESS),
        TRACKS("多音轨", "分轨", Icon.TRACKS),
        ACOUSTICS("场景声学", "声学", Icon.ROOM),
        AMBIENT("环境选曲", "选曲", Icon.AMBIENT);
        final String title, compact;
        final Icon icon;
        Page(String title, String compact, Icon icon) { this.title = title; this.compact = compact; this.icon = icon; }
    }

    private record View(Page page, ViperPresetEditor editor, int group, ViperWorkbenchCatalog.Category category,
                        String query, boolean advanced, boolean faders, double scroll, double browserOffset,
                        int eqBand, int dynamicBand, int arrayBand) { }
    private record Departure(View view, EffectsMotion opacity, EffectsMotion.Spring offset) { }
    private record Popup(List<MenuItem> items, Box anchor, double scroll,
                         EffectsMotion opacity, EffectsMotion.Spring offset) { }
    private record Dialog(String title, String body, String value, String error, boolean form, boolean naming,
                          double scroll, EffectsMotion opacity, EffectsMotion.Spring offset) { }
    private record Loaded(ViperPresetEditor editor, List<String> presets, List<String> kernels, List<String> ddc,
                          boolean enabled, String active, boolean acoustics, boolean submersion, boolean enclosure,
                          boolean rainfall, int strength, boolean ambient, int stableMs, boolean loudness) { }
    private record Hit(String id, Box box, Box clip, Runnable click, DoubleConsumer drag, boolean vertical,
                       boolean graph, DoubleConsumer graphX) {
        boolean contains(double x, double y) { return inside(id, box, x, y) && clip.contains(x, y); }
    }
    private record MenuItem(String label, Icon icon, boolean danger, Runnable action) { }
    private record Numeric(String title, String unit, double min, double max, boolean integer,
                           DoubleSupplier value, DoubleConsumer write) { }
    private interface Job<T> { T run() throws Exception; }

    private EffectsPaint painter;
    private EffectsPalette palette = EffectsPalette.fallback();
    private int BACKGROUND, SURFACE, CONTAINER, HIGH, OUTLINE, TEXT, MUTED, PRIMARY, PRIMARY_CONTAINER, ON_PRIMARY, GREEN, AMBER, ERROR;
    private EffectsLayout layout;

    private enum NoticeTone { INFO, SUCCESS, WARNING, ERROR, WORKING }

    public EffectsWorkbench() { applyPalette(palette); }

    private void applyPalette(EffectsPalette next) {
        palette = next;
        BACKGROUND = next.background();
        SURFACE = next.surface();
        CONTAINER = next.container();
        HIGH = next.high();
        OUTLINE = next.outline();
        TEXT = next.text();
        MUTED = next.muted();
        PRIMARY = next.primary();
        PRIMARY_CONTAINER = next.primaryContainer();
        ON_PRIMARY = next.onPrimary();
        GREEN = next.success();
        AMBER = next.warning();
        ERROR = next.error();
        if (painter != null) painter.setPalette(next);
    }

    private void refreshPalette() {
        applyPalette(EffectsPalette.fromColors(
                NCMScreen.getColor(NCMScreen.ColorType.GENERIC_BACKGROUND),
                NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_BACKGROUND),
                NCMScreen.getColor(NCMScreen.ColorType.ELEMENT_HOVER),
                NCMScreen.getColor(NCMScreen.ColorType.BORDER),
                NCMScreen.getColor(NCMScreen.ColorType.PRIMARY_TEXT),
                NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT),
                NCMScreen.getColor(NCMScreen.ColorType.ACCENT),
                NCMScreen.getColor(NCMScreen.ColorType.ACCENT_HOVER),
                NCMScreen.getColor(NCMScreen.ColorType.INPUT_BACKGROUND),
                NCMScreen.getColor(NCMScreen.ColorType.NAVIGATION_BACKGROUND)));
    }
    private EffectsLayout.Viewport viewport = new EffectsLayout.Viewport(0, 0, WindowAdaptiveScale.DESIGN_PER_LAYOUT);
    private final Page[] pages = hasGameUi() ? Page.values()
            : new Page[]{Page.PRESETS, Page.EQ, Page.EFFECTS, Page.LOUDNESS};
    private Page current = Page.PRESETS;
    private ViperPresetEditor editor;
    private int selectedGroup = -1;
    private ViperWorkbenchCatalog.Category category = ViperWorkbenchCatalog.Category.COMMON;
    private int selectedBand, dynamicBand, arrayBand;
    private boolean advanced;
    private boolean faders = true;
    private final TextField search = new TextField(0, 0, 0, 1, 1);
    private final TextField input = new TextField(1, 0, 0, 1, 1);
    private String query = "";
    private Box searchBox = new Box(0, 0, 0, 0), inputBox = new Box(0, 0, 0, 0);
    private String dialogTitle, dialogBody;
    private Runnable dialogAction;
    private Numeric numeric;
    private boolean naming;
    private String inputError = "";
    private List<MenuItem> menu;
    private Box menuAnchor;
    private final EffectsMotion menuProgress = new EffectsMotion(0);
    private final EffectsMotion.Spring menuOffset = new EffectsMotion.Spring(0, EffectsMotion.Scheme.FAST_SPATIAL);
    private Popup retiringMenu;
    private final EffectsMotion dialogProgress = new EffectsMotion(1);
    private final EffectsMotion.Spring dialogOffset = new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    private Dialog retiringDialog;

    private List<String> presets = List.of(), kernels = List.of(), ddc = List.of();
    private boolean enabled;
    private String active;
    private final PresetMotion presetMotion = new PresetMotion();
    private String pendingPreset;
    private long pendingSince;
    private boolean acoustics, submersion, enclosure, rainfall, ambient, loudnessEnabled;
    private AcousticRayDebug.Report lastRayReport;
    private boolean speakerDetails;
    private int stageBox;
    private SpeakerLayout describedLayout;
    private String seatDescription;
    private static final SpeakerPlacement.Preset[] SPEAKER_PRESETS = SpeakerPlacement.Preset.values();
    private String rayTiming, firstRayStats, secondRayStats;
    private int strength = 100, stableMs = 15_000;
    private String notice = "正在读取音效配置…";
    private final EffectsMotion statusReveal = EffectsMotion.fade(1);
    private String shownStatus, priorStatus;
    private NoticeTone shownTone, priorTone;
    private long noticeSequence, shownSequence, feedbackAt;
    private Page noticePage;
    private final java.util.EnumMap<AcousticSwitch, Long> pendingAcoustics = new java.util.EnumMap<>(AcousticSwitch.class);
    private long acousticSequence, acousticStarted;
    private NoticeTone noticeTone = NoticeTone.INFO;
    private boolean loading = true, busy, importing;
    private volatile boolean hostAlive = true;
    private boolean ownsInput = true;
    private long operation;
    private final EffectsEdits edits = new EffectsEdits();
    private final List<Hit> hits = new ArrayList<>();
    private final Map<String, EffectsMotion> hover = new HashMap<>(), selection = new HashMap<>();
    private final Map<String, EffectsMotion.Spring> shape = new HashMap<>(), press = new HashMap<>();
    private final Map<String, EffectsMotion> values = new HashMap<>();
    private final EffectsMotion refreshTurn = new EffectsMotion(1);
    private String rotating;
    private boolean drawingPage, drawingEditor;
    private final EffectsMotion.Spring navigationIndicator = new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    private EffectsMotion.Spring pageOffset = new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    private EffectsMotion pageOpacity = EffectsMotion.fade(1);
    private final EffectsHeading heading = new EffectsHeading();
    private final List<Departure> departing = new ArrayList<>();
    private final EffectsMotion.Scroll scroll = new EffectsMotion.Scroll(), menuScroll = new EffectsMotion.Scroll(), dialogScroll = new EffectsMotion.Scroll();
    private Box dialogViewport = new Box(0, 0, 0, 0);
    private Box pageClip = new Box(0, 0, 0, 0);
    private long now, previousFrame;
    private final EffectsMotion.Scroll browserScroll = new EffectsMotion.Scroll();
    private final EffectsMotion detailProgress = EffectsMotion.fade(1);
    private final EffectsMotion resultProgress = EffectsMotion.fade(1);
    private final EffectsMotion.Spring detailOffset = new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    private final List<Departure> oldDetails = new ArrayList<>(2);
    private final EffectGridMotion gridMotion = new EffectGridMotion();
    private final EffectsIllustrations.Wave wave = new EffectsIllustrations.Wave();
    private final EffectsMotion.Spring tabCenter = new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    private final EffectsMotion.Spring tabWidth = new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    private boolean tabMeasured;
    private long filterAt;
    private final EffectsMotion pagerOpacity = EffectsMotion.fade(0);
    private String pagerLabel;
    private int visibleGroup = -1;
    private double effectDetailY;
    private EffectsMotion.Scroll touchScroll;
    private boolean reducedMotion;
    private boolean paintingLive = true;
    private Hit pressedTarget;
    private boolean wasDown;
    private long suppressClickUntil;
    private Hit releasedTouch;
    private Hit drag;
    private ViperPresetEditor dragBaseline;
    private int dragStrength, dragStable;
    private boolean dragChanged, touchingScroll, touchGraphOwned;
    private double mouseX, mouseY, thumbOrigin, thumbScroll;

    @Override
    public void onInit() {
        search.setFontRenderer(EffectsTypography.body());
        search.setMaxStringLength(80);
        search.setCanLoseFocus(false);
        search.setPlaceholder("搜索音效方案");
        search.setCallback(text -> {
            if (query.equals(text)) return;
            query = text;
            if (current == Page.EFFECTS) {
                hits.clear();
                category = Category.COMMON;
                selectedGroup = -1;
                resetBrowser();
            } else {
                scroll.reset();
                revealResults();
            }
        });
        input.setFontRenderer(EffectsTypography.body());
        input.setMaxStringLength(80);
        input.setCanLoseFocus(false);
        requestLoad();
    }

    /** 由宿主明确交接，不以“有任意模态”判断，否则工作台自己也会永远被禁用。 */
    public void setInteractionOwned(boolean owned) {
        if (ownsInput && !owned) {
            endPointerInteraction();
            search.setFocused(false);
            input.setFocused(false);
            wasDown = Mouse.isButtonDown(0);
        }
        ownsInput = owned;
    }

    @Override
    public void onRender(double absoluteX, double absoluteY) {
        super.onRender(absoluteX, absoluteY);
        long wall = System.nanoTime();
        now = EffectsMotion.frameTime(now, previousFrame, wall);
        refreshPalette();
        EffectsLayout.Viewport next = new EffectsLayout.Viewport(getWidth(), getHeight(), WindowAdaptiveScale.DESIGN_PER_LAYOUT);
        if (!next.equals(viewport)) {
            endPointerInteraction();
            search.setFocused(false);
            hits.clear();
            presetMotion.clear();
            heading.clear();
            clearEffectTransitions();
            viewport = next;
            closeMenu();
            retiringMenu = null;
        }
        mouseX = viewport.toDesign(absoluteX - getX());
        mouseY = viewport.toDesign(absoluteY - getY());
        if (previousFrame != 0 && wall - previousFrame > 250_000_000L) endPointerInteraction();
        previousFrame = wall;
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null || !hostAlive) return;
        if (painter == null) painter = new EffectsPaint();
        painter.setPalette(palette);
        layout = EffectsLayout.calculate(viewport.width(), viewport.height(),
                reducedMotion ? 0 : (1 - EffectsMotion.spatial(pageFade, EffectsMotion.Scheme.DEFAULT_SPATIAL)) * 22);
        // 按上一帧用户看到的位置抓取，本帧先应用指针再绘制。
        samplePress(Mouse.isButtonDown(0));
        advancePointer();
        hits.clear();
        drawInHost(canvas, getAlpha() * presentation);
    }

    /** 继承宿主的窗口/GUI 缩放，只在本页将设计轴折回播放器布局轴。 */
    private void drawInHost(Canvas canvas, double opacity) {
        int saved = canvas.save();
        canvas.translate((float) getX(), (float) getY());
        canvas.scale((float) viewport.renderScale(), (float) viewport.renderScale());
        try { draw(canvas, opacity); }
        finally { canvas.restoreToCount(saved); }
    }

    private void draw(Canvas canvas, double opacity) {
        painter.rect(canvas, new Box(0, 0, viewport.width(), viewport.height()), alpha(0xFF000000, opacity * .48));
        double entrance = reducedMotion ? 1 : EffectsMotion.spatial(pageFade, EffectsMotion.Scheme.DEFAULT_SPATIAL);
        layout = layout.toolbarRows(hasTools(current, selectedGroup));
        pageClip = layout.viewport;
        double radius = 18 + Math.max(0, 1 - entrance) * 6;
        painter.round(canvas, layout.surface.offset(0, 7).inset(2), radius, alpha(0xFF000000, opacity * .12));
        int saved = canvas.saveLayerAlpha(EffectsPaint.rect(layout.surface), (int) Math.round(opacity * 255));
        try {
            painter.round(canvas, layout.surface, radius, BACKGROUND);
            painter.outline(canvas, layout.surface.inset(.5), radius - .5, 1, alpha(OUTLINE, .48));
            canvas.clipRRect(io.github.humbleui.types.RRect.makeXYWH((float) layout.surface.x(),
                    (float) layout.surface.y(), (float) layout.surface.width(), (float) layout.surface.height(), (float) radius), true);
            if (!layout.usable) {
                painter.centered(canvas, EffectsTypography.section(), "请放大播放器后调音", layout.surface, TEXT);
                return;
            }
            drawShell(canvas);
            departing.removeIf(layer -> layer.opacity.settled(now));
            for (Departure layer : departing) drawPageLayer(canvas, layer.view,
                    layer.opacity.value(now), layer.offset.value(now), false);
            View active = view();
            double incoming = pageOpacity.value(now);
            Box headingBox;
            if (incoming < 1) {
                int controls = canvas.saveLayerAlpha(EffectsPaint.rect(layout.toolbar), (int) (255 * incoming));
                try { headingBox = drawToolbar(canvas, active, true, incoming); }
                finally { canvas.restoreToCount(controls); }
            } else headingBox = drawToolbar(canvas, active, true, incoming);
            double textAlpha = reducedMotion ? incoming : 1;
            heading.draw(canvas, painter, headingBox, current.title, subtitle(),
                    alpha(TEXT, textAlpha), alpha(MUTED, textAlpha), now);
            drawPageLayer(canvas, active, incoming, pageOffset.value(now), true);
            drawStatus(canvas);
            if (retiringMenu != null) {
                if (retiringMenu.opacity.settled(now)) retiringMenu = null;
                else drawPopup(canvas, retiringMenu.items, retiringMenu.anchor, retiringMenu.scroll,
                        retiringMenu.opacity.value(now), retiringMenu.offset.value(now), false);
            }
            if (menu != null) drawMenu(canvas);
            if (retiringDialog != null) {
                if (retiringDialog.opacity.settled(now)) retiringDialog = null;
                else drawDialogContent(canvas, retiringDialog, false);
            }
            if (dialogTitle != null) drawDialog(canvas);
        } finally { canvas.restoreToCount(saved); }
    }

    private boolean hasTools(Page page, int group) {
        return page == Page.PRESETS || page == Page.EFFECTS && !layout.splitEffects() && group < 0
                || page == Page.TRACKS && PortablePlatform.SUPPORTED;
    }

    private void drawPageLayer(Canvas canvas, View state, double opacity, double offset, boolean interactive) {
        if (opacity <= .003) return;
        EffectsLayout incoming = layout;
        if (!interactive) layout = layout.toolbarRows(hasTools(state.page, state.group));
        Box area = layout.scrollArea(layout.viewport);
        // 退场的搜索栏、分轨选项和正文一起淡出，裁剪使用各自换页前的几何。
        Box layer = interactive ? area : new Box(area.x(), layout.toolbar.y(), area.width(), area.bottom() - layout.toolbar.y());
        int saved = opacity >= 1 ? canvas.save() : canvas.saveLayerAlpha(EffectsPaint.rect(layer), (int) Math.round(opacity * 255));
        boolean wasLive = paintingLive;
        paintingLive = interactive;
        try {
            if (!interactive) drawToolbar(canvas, state, false, opacity);
            drawingPage = true;
            canvas.clipRect(EffectsPaint.rect(area), true);
            canvas.translate((float) offset, 0);
            pageClip = area.offset(-offset, 0);
            drawPage(canvas, state, interactive);
        } finally {
            layout = incoming;
            pageClip = layout.viewport;
            drawingPage = false;
            paintingLive = wasLive;
            canvas.restoreToCount(saved);
        }
    }

    private View view() {
        return new View(current, editor, selectedGroup, category, query, advanced, faders, scroll.value(now),
                browserScroll.value(now), selectedBand, dynamicBand, arrayBand);
    }

    private void navigate(Page page, int group) {
        if (current == page && selectedGroup == group) return;
        hits.clear();
        endPointerInteraction();
        closeMenu();
        search.setFocused(false);
        int direction = page.ordinal() < current.ordinal() || group < 0 && selectedGroup >= 0 ? -1 : 1;
        Departure returning = null;
        for (int i = departing.size() - 1; i >= 0; i--) {
            Departure layer = departing.get(i);
            if (layer.view.page == page && layer.view.group == group && !layer.opacity.settled(now)) {
                returning = departing.remove(i);
                break;
            }
        }
        View before = view();
        EffectsMotion fading = pageOpacity.copy();
        EffectsMotion.Spring sliding = pageOffset.copy();
        fading.retarget(0, now, reducedMotion ? 90 : motionMs(154));
        sliding.retarget(reducedMotion ? 0 : -12 * direction, now, spatialTime());
        departing.add(new Departure(new View(before.page, before.editor == null ? null : before.editor.copy(),
                before.group, before.category, before.query, before.advanced, before.faders, before.scroll, before.browserOffset,
                before.eqBand, before.dynamicBand, before.arrayBand), fading, sliding));
        if (departing.size() > 2) departing.remove(0);
        current = page;
        navigationIndicator.retarget(page.ordinal(), now, spatialTime());
        selectedGroup = group;
        clearEffectTransitions();
        resultProgress.snap(1);
        if (before.page != page) {
            presetMotion.clear();
            heading.change(now, spatialTime());
            browserScroll.reset();
            visibleGroup = -1;
        }
        advanced = false;
        arrayBand = dynamicBand = 0;
        if (before.page != Page.EFFECTS || page != Page.EFFECTS) {
            query = "";
            search.setText("");
        }
        search.setPlaceholder(page == Page.PRESETS ? "搜索音效方案" : "搜索效果器");
        scroll.reset();
        if (returning != null) {
            // 往返切栏从仍可见的上一层折回，不从透明度零和固定起点重放。
            pageOffset = returning.offset;
            pageOpacity = returning.opacity;
        } else {
            pageOffset.snap(reducedMotion ? 0 : 17 * direction);
            pageOpacity.snap(0);
        }
        pageOffset.retarget(0, now, spatialTime());
        long delay = reducedMotion || returning != null ? 0 : Math.round(motionMs(46) * 1_000_000);
        pageOpacity.retarget(1, now + delay, reducedMotion ? 90 : motionMs(218 - 90 * pageOpacity.value(now)));
        hover.clear();
    }

    private void drawShell(Canvas canvas) {
        Box surface = layout.surface, nav = layout.navigation;
        if (layout.rail) {
            painter.rect(canvas, new Box(surface.x(), surface.y(), EffectsLayout.NAVIGATION_WIDTH, surface.height()), SURFACE);
            painter.text(canvas, EffectsTypography.caption(), "调音", nav.x() + 11, nav.y() - 19, 66, MUTED);
            toggle(canvas, "rail.master", new Box(nav.right() - 113, nav.y() - 35, 107, 32),
                    enabled, this::flipViper, !loading && !busy, surface);
            painter.text(canvas, EffectsTypography.caption(), "播放", nav.x() + 11,
                    nav.y() + 3 * railStep() + 14, nav.width() - 22, MUTED);
        }
        painter.text(canvas, EffectsTypography.title(), "音效工作台", surface.x() + 20,
                surface.y() + (layout.rail ? 35 : 26), Math.min(180, surface.width() - 160), TEXT);
        Box motion = layout.rail ? new Box(nav.x(), surface.bottom() - 46, nav.width(), 32)
                : new Box(surface.right() - 132, surface.y() + 11, 76, 30);
        chip(canvas, "motion.reduce", motion, "轻动效", reducedMotion, this::flipReducedMotion, true, surface);
        iconButton(canvas, "close", new Box(surface.right() - 45, surface.y() + (layout.rail ? 23 : 10), 32, 32),
                Icon.CLOSE, this::dispose, true, false, surface);
        drawNavigation(canvas);
    }

    private double railStep() {
        return Math.min(41, (layout.navigation.height() - 30) / pages.length);
    }

    private Box navBox(double index) {
        Box nav = layout.navigation;
        if (!layout.rail) {
            double width = nav.width() / pages.length;
            return new Box(nav.x() + index * width, nav.y() + 3, width, 36);
        }
        double breakSpace = Math.max(0, Math.min(1, index - 2)) * 30;
        return new Box(nav.x(), nav.y() + index * railStep() + breakSpace, nav.width(), railStep() - 2);
    }

    private void drawNavigation(Canvas canvas) {
        navigationIndicator.retarget(current.ordinal(), now, spatialTime());
        double indicator = Math.max(0, Math.min(pages.length - 1, navigationIndicator.value(now)));
        double travel = reducedMotion ? 0 : Math.min(1, Math.abs(navigationIndicator.velocity(now)) * .035);
        Box mark = navBox(indicator);
        painter.round(canvas, mark.inset(1), 10 + 3 * travel, PRIMARY_CONTAINER);
        if (layout.rail) {
            double length = 19 + travel * 9;
            painter.round(canvas, new Box(mark.x() + 1, mark.centerY() - length / 2, 3, length), 2, TEXT);
        }
        for (Page page : pages) {
            String id = "nav." + page;
            Box target = navBox(page.ordinal());
            double h = hover(id, target, true), p = press(id, true);
            double state = selected("nav.color." + page, current == page);
            int color = EffectsPaint.mix(MUTED, TEXT, state + h * .7);
            painter.round(canvas, target.inset(1 + Math.max(0, p)), 10, alpha(TEXT, h * .055 + p * .08));
            if (layout.rail) {
                painter.symbol(canvas, page.icon, new Box(target.x() + 14 + h * 2, target.centerY() - 10, 20, 20).inset(p),
                        color, EffectsPaint.mix(color, PRIMARY, state + h * .6), reducedMotion ? 0 : state * .56 + h * .44 - p * .16);
                painter.text(canvas, EffectsTypography.label(), page.title, target.x() + 46 + h * 2,
                        target.centerY(), target.width() - 76, color);
                if (page == Page.EFFECTS) {
                    int count = EffectBrowser.enabledCount(editor);
                    if (count > 0) painter.centered(canvas, EffectsTypography.caption(), Integer.toString(count),
                            new Box(target.right() - 32, target.y(), 28, target.height()), color);
                }
            } else {
                painter.buttonLabel(canvas, target.width() < 48 ? EffectsTypography.captionStrong() : EffectsTypography.label(),
                        page.compact, target.width() >= 93 ? page.icon : null, target, color);
            }
            addHit(id, target, layout.navigation, () -> navigate(page, -1), null, false, false, null, true);
        }
    }

    private void flipReducedMotion() {
        reducedMotion = !reducedMotion;
        pressedTarget = null;
        if (reducedMotion) {
            presetMotion.clear();
            heading.clear();
            navigationIndicator.snap(current.ordinal());
            pageOffset.snap(0);
            pageOpacity.snap(1);
            departing.clear();
            retiringMenu = null;
            retiringDialog = null;
            clearEffectTransitions();
            resultProgress.snap(1);
            values.clear();
            shape.clear();
            press.clear();
            menuOffset.snap(0);
            dialogOffset.snap(0);
        }
        message(reducedMotion ? "轻动效：保留淡入反馈，关闭位移与形状回弹" : "灵动反馈：形状与位置使用弹性动效", NoticeTone.INFO);
    }

    private Box drawToolbar(Canvas canvas, View state, boolean live, double opacity) {
        Page page = state.page;
        Box bar = layout.toolbar;
        boolean browser = page == Page.EFFECTS && layout.splitEffects();
        boolean detail = !browser && page == Page.EFFECTS && state.group >= 0 && editor != null;
        boolean tuning = page == Page.PRESETS || page == Page.EQ || page == Page.EFFECTS;
        boolean compact = bar.width() < 410;
        double right = bar.right() - (layout.rail ? 34 : 0);
        double cy = bar.y() + 27;
        boolean on = switch (page) {
            case TRACKS -> tracks.enabled();
            case ACOUSTICS -> acoustics;
            case AMBIENT -> ambient;
            case LOUDNESS -> loudnessEnabled;
            default -> enabled;
        };
        if (!tuning || !layout.rail) {
            double switchWidth = compact ? 54 : 107;
            Box power = new Box(right - switchWidth, cy - 16, switchWidth, 32);
            master(canvas, power, on, tuning, !loading && !busy && (page != Page.TRACKS || tracks.configured()));
            right = power.x() - 6;
        }
        if (tuning) {
            if (page != Page.PRESETS && !compact) {
                iconButton(canvas, "copy.quick", new Box(right - 30, cy - 15, 30, 30), Icon.COPY, this::openSaveAs,
                        editor != null && !loading && !busy, false, bar);
                right -= 36;
            }
            iconButton(canvas, "undo", new Box(right - 66, cy - 15, 30, 30), Icon.UNDO, this::undo,
                    editor != null && edits.canUndo() && !busy, false, bar);
            iconButton(canvas, "redo", new Box(right - 32, cy - 15, 30, 30), Icon.REDO, this::redo,
                    editor != null && edits.canRedo() && !busy, false, bar);
            right -= 70;
        }
        double x = bar.x();
        if (detail) {
            iconButton(canvas, "group.back", new Box(x, cy - 16, 32, 32), Icon.BACK,
                    () -> navigate(Page.EFFECTS, -1), true, false, bar);
            x += 38;
        } else if (!compact) {
            double reveal = reducedMotion ? 1 : opacity;
            painter.emblem(canvas, page.icon, new Box(x, cy - 20, 40, 40).inset((1 - reveal) * 4),
                    reveal, HIGH, TEXT);
            x += 53;
        }
        if (live) searchBox = new Box(0, 0, 0, 0);
        if (page == Page.PRESETS || page == Page.EFFECTS && !detail && !browser) {
            boolean quickImport = page == Page.PRESETS && bar.width() >= 450;
            Box field = new Box(bar.x(), bar.bottom() - 40, bar.width() - (quickImport ? 160 : 0), 35);
            if (live) {
                searchBox = field;
                drawInput(canvas, "search", search, field, bar);
                addHit("search", field, bar, () -> focus(search, field), null, false, false, null, true);
            } else drawRetiringSearch(canvas, state, field);
            if (quickImport) button(canvas, "import.quick", new Box(bar.right() - 148, field.y(), 148, 35),
                    importing ? "选择文件中…" : "导入方案", Icon.IMPORT, this::browseForPreset,
                    !loading && !busy && !importing, true, bar);
        } else if (page == Page.TRACKS && PortablePlatform.SUPPORTED) drawTrackTools(canvas, bar);
        return new Box(x, cy - 26, Math.max(0, right - x - 6), 52);
    }

    private void drawRetiringSearch(Canvas canvas, View view, Box box) {
        painter.round(canvas, box, 10, palette.input());
        String label = view.page == Page.PRESETS ? "搜索音效方案" : "搜索效果器";
        painter.text(canvas, EffectsTypography.body(), view.query.isEmpty() ? label : view.query, box.x() + 12, box.centerY(),
                box.width() - 34, view.query.isEmpty() ? MUTED : TEXT);
        if (view.query.isEmpty()) painter.icon(canvas, Icon.SEARCH, new Box(box.right() - 28, box.centerY() - 8, 16, 16), MUTED);
    }

    private String subtitle() {
        return switch (current) {
            case PRESETS -> enabled ? "ViPER · 选择并管理音效方案" : "ViPER 已关闭 · 仍可编辑方案";
            case EQ, EFFECTS -> "正在编辑 · " + targetName() + (enabled ? "  ·  自动保存" : "  ·  调音已关闭");
            case LOUDNESS -> "自动平衡不同曲目的音量";
            case ACOUSTICS -> "让音乐随周围环境变化";
            case TRACKS -> PortablePlatform.SUPPORTED ? tracks.status() : "仅支持 Windows x64 桌面端";
            case AMBIENT -> "根据游戏环境调整接下来的歌曲";
        };
    }

    private void master(Canvas canvas, Box box, boolean on, boolean tuning, boolean available) {
        Page page = current;
        toggle(canvas, tuning ? "viper.master" : "page.master", box, on,
                tuning ? this::flipViper : () -> flipEnvironment(page), available, layout.toolbar);
    }

    private void drawTrackTools(Canvas canvas, Box bar) {
        double width = Math.min(152, bar.width() * .52);
        double y = bar.bottom() - 40;
        Box options = new Box(bar.x(), y, Math.min(196, bar.width() - width - 10), 35);
        double step = (options.width() - 6) / 2;
        painter.round(canvas, options, 18, controlColor());
        double position = shape("tracks.profile", tracks.six());
        painter.round(canvas, new Box(options.x() + 3 + step * position, y + 3, step, 29), 15, PRIMARY_CONTAINER);
        for (int i = 0; i < 2; i++) {
            boolean six = i == 1;
            String id = six ? "tracks.six" : "tracks.four";
            String label = six ? step < 80 ? "六轨" : "乐器六轨" : step < 80 ? "四轨" : "标准四轨";
            Box part = new Box(options.x() + 3 + i * step, y + 3, step, 29);
            double h = hover(id, part, tracks.canSelect()), p = press(id, tracks.canSelect());
            painter.round(canvas, part.inset(p), 15, alpha(TEXT, .06 * h + .08 * p));
            painter.centered(canvas, EffectsTypography.label(), label, part, EffectsPaint.mix(MUTED, TEXT, selected(id, tracks.six() == six)));
            addHit(id, part, bar, () -> tracks.select(six), null, false, false, null, tracks.canSelect());
        }
        button(canvas, "tracks.prepare", new Box(bar.right() - width, y, width, 35),
                tracks.action(), null, tracks::act, tracks.available(), true, bar);
    }

    private void drawPage(Canvas canvas, View view, boolean interactive) {
        if (loading || view.page != Page.TRACKS && view.page != Page.LOUDNESS && view.editor == null) {
            if (!loading && !busy && view.editor == null) {
                section(canvas, "音效配置无法读取", notice, layout.viewport.y() + 14, layout.viewport.width());
                button(canvas, "load.retry", new Box(layout.viewport.x(), layout.viewport.y() + 76, 148, 33), "重新读取", Icon.REFRESH,
                        this::requestLoad, interactive, false, pageClip);
                return;
            }
            for (int i = 0; i < 3; i++) {
                painter.round(canvas, new Box(layout.viewport.x(), layout.viewport.y() + 8 + i * 88, layout.viewport.width(), 74), 18, CONTAINER);
                painter.round(canvas, new Box(layout.viewport.x() + 20, layout.viewport.y() + 28 + i * 88,
                        Math.min(180, Math.max(1, layout.viewport.width() - 40)), 10), 5, HIGH);
            }
            return;
        }
        switch (view.page) {
            case PRESETS -> drawPresets(canvas, view, interactive);
            case EQ -> drawEqualizer(canvas, view, interactive);
            case LOUDNESS -> drawLoudness(canvas, view, interactive);
            case EFFECTS -> {
                if (layout.splitEffects()) drawEffectBrowser(canvas, view, interactive);
                else if (view.group < 0) drawGroups(canvas, view, interactive);
                else drawDetailTransition(canvas, layout.viewport, view, interactive);
            }
            case ACOUSTICS -> drawAcoustics(canvas, view, interactive);
            case TRACKS -> drawTracks(canvas, view, interactive);
            case AMBIENT -> drawAmbient(canvas, view, interactive);
        }
    }

    private void drawStatus(Canvas canvas) {
        Box status = layout.status;
        painter.line(canvas, status.x(), status.y(), status.right(), status.y(), 1, alpha(TEXT, .09));
        NoticeTone tone = noticeTone;
        String text = notice;
        if (noticePage != null && noticePage != current && tone != NoticeTone.ERROR) {
            text = switch (current) {
                case PRESETS -> "选用方案后自动保存";
                case EFFECTS, EQ -> "参数修改后自动保存";
                case ACOUSTICS -> "场景声学设置自动保存";
                case AMBIENT -> "环境选曲设置自动保存";
                case LOUDNESS -> loudnessEnabled ? "响度均衡已开启" : "响度均衡已关闭";
                case TRACKS -> tracks.detail();
            };
            tone = NoticeTone.INFO;
        }
        if (current == Page.TRACKS && tone != NoticeTone.ERROR) {
            text = PortablePlatform.SUPPORTED ? tracks.detail() : "当前平台不支持随身多音轨";
            tone = NoticeTone.INFO;
        }
        if (edits.error() != null) {
            text = "保存失败：" + edits.error();
            tone = NoticeTone.ERROR;
        } else if (loading || edits.saving() || busy && now - pendingSince > 110_000_000L
                || current == Page.ACOUSTICS && !pendingAcoustics.isEmpty() && now - acousticStarted > 110_000_000L) {
            tone = NoticeTone.WORKING;
            text = loading ? "正在读取音效配置…" : pendingPreset != null ? (pendingPreset.isEmpty() ? "正在解除当前选择…" : "正在选用「" + pendingPreset + "」") :
                    edits.saving() || !pendingAcoustics.isEmpty() ? "正在保存…" : "正在应用设置…";
        }
        if (!text.equals(shownStatus) || tone != shownTone || shownSequence != noticeSequence) {
            boolean repeat = text.equals(shownStatus) && tone == shownTone;
            priorStatus = repeat ? null : shownStatus;
            priorTone = shownTone;
            if (priorStatus != null) {
                statusReveal.snap(0);
                statusReveal.retarget(1, now, reducedMotion ? 90 : motionMs(225));
            } else statusReveal.snap(1);
            shownStatus = text;
            shownTone = tone;
            shownSequence = noticeSequence;
            feedbackAt = now;
        }
        double reveal = statusReveal.value(now);
        double width = Math.max(1, status.width() - (edits.error() == null ? 38 : 94));
        int color = tipColor(tone);
        double cx = status.x() + 12, cy = status.centerY();
        double age = Math.min(1, (now - feedbackAt) / (motionMs(360) * 1_000_000));
        double grow = reducedMotion ? 1 : EffectsMotion.smooth(age * 1.55);
        double pulse = reducedMotion ? 0 : Math.sin(Math.PI * age);
        painter.circle(canvas, cx, cy, 10 + pulse * 2, alpha(color, .1 + .075 * pulse));
        if (tone == NoticeTone.WORKING) drawLevels(canvas, cx, cy, color);
        else if (tone == NoticeTone.SUCCESS) drawCheck(canvas, cx, cy, grow, color);
        else painter.icon(canvas, tone == NoticeTone.ERROR ? Icon.CLOSE : Icon.INFO,
                    new Box(cx - 8, cy - 8, 16, 16).inset(2 * (1 - grow)), alpha(color, .5 + .5 * grow));
        if (priorStatus != null && reveal < 1) {
            painter.text(canvas, EffectsTypography.caption(), priorStatus, cx + 18, cy - (reducedMotion ? 0 : 7 * reveal),
                    width, alpha(tipColor(priorTone), (1 - reveal) * (1 - reveal)));
        } else priorStatus = null;
        painter.text(canvas, EffectsTypography.caption(), text, cx + 18, cy + (reducedMotion ? 0 : 6 * (1 - reveal)),
                width, alpha(color, reveal * reveal));
        if (edits.error() != null) button(canvas, "save.retry", new Box(status.right() - 56, status.y() + 5, 56, 27), "重试", null,
                this::commitEditor, !busy && !edits.saving(), false, status);
    }

    private int tipColor(NoticeTone tone) {
        return switch (tone) {
            case INFO -> MUTED;
            case WORKING -> PRIMARY;
            case SUCCESS -> GREEN;
            case WARNING -> AMBER;
            case ERROR -> ERROR;
        };
    }

    private void drawLevels(Canvas canvas, double x, double y, int color) {
        for (int i = -1; i <= 1; i++) {
            double r = reducedMotion ? 5 - 2 * Math.abs(i) : 3.6 + 2.1 * Math.sin(now / 105_000_000.0 - i * 1.5);
            painter.line(canvas, x + i * 4, y - r, x + i * 4, y + r, 2, color);
        }
    }

    private void drawCheck(Canvas canvas, double x, double y, double progress, int color) {
        double a = Math.min(1, progress * 3), b = Math.max(0, (progress * 3 - 1) / 2);
        if (a > 0) painter.line(canvas, x - 5.5, y, x - 5.5 + 4 * a, y + 4 * a, 2, color);
        if (b > 0) painter.line(canvas, x - 1.5, y + 4, x - 1.5 + 8 * b, y + 4 - 8 * b, 2, color);
    }

    private double hover(String id, Box box, boolean available) {
        if (!paintingLive) return 0;
        EffectsMotion state = hover.computeIfAbsent(id, ignored -> new EffectsMotion(0));
        boolean menuItem = id.startsWith("menu."), dialogItem = id.startsWith("dialog.");
        boolean permitted = dialogTitle != null ? dialogItem : menu != null ? menuItem : true;
        Box clip = drawingPage ? pageClip : menuItem && menu != null ? menuBox()
                : id.equals("dialog.input") ? dialogViewport : layout.surface;
        double x = drawingPage ? mouseX - pageOffset.value(now) : mouseX;
        boolean over = clip.contains(x, mouseY) && inside(id, box, x, mouseY);
        state.retarget(available && ownsInput && permitted && over ? 1 : 0,
                now, reducedMotion ? 90 : motionMs(140));
        return state.value(now);
    }

    private static boolean inside(String id, Box box, double x, double y) {
        if (!box.contains(x, y)) return false;
        if (id.equals("tracks.space") || id.startsWith("tracks.node.")) {
            return Math.hypot(x - box.centerX(), y - box.centerY()) <= box.width() / 2;
        }
        return true;
    }

    private double display(String id, double target, boolean direct) {
        if (!paintingLive || !Double.isFinite(target)) return target;
        EffectsMotion state = values.computeIfAbsent(id, ignored -> new EffectsMotion(target));
        if (reducedMotion || direct) state.snap(target);
        else state.retarget(target, now, motionMs(280));
        return state.value(now);
    }

    private double selected(String id, boolean on) {
        if (!paintingLive) return on ? 1 : 0;
        EffectsMotion state = selection.computeIfAbsent(id, ignored -> new EffectsMotion(on ? 1 : 0));
        state.retarget(on ? 1 : 0, now, reducedMotion ? 90 : motionMs(170));
        return state.value(now);
    }

    private double shape(String id, boolean on) {
        if (!paintingLive || reducedMotion) return on ? 1 : 0;
        EffectsMotion.Spring state = shape.computeIfAbsent(id, ignored -> new EffectsMotion.Spring(on ? 1 : 0, EffectsMotion.Scheme.FAST_SPATIAL));
        state.retarget(on ? 1 : 0, now, spatialTime());
        return state.value(now);
    }

    private double press(String id, boolean available) {
        if (!paintingLive || reducedMotion) return 0;
        EffectsMotion.Spring state = press.computeIfAbsent(id, ignored -> new EffectsMotion.Spring(0, EffectsMotion.Scheme.FAST_SPATIAL));
        boolean held = available && ownsInput && pressedTarget != null && id.equals(pressedTarget.id)
                && pressedTarget.contains(mouseX, mouseY);
        state.retarget(held ? 1 : 0, now, spatialTime());
        return Math.max(-.12, Math.min(1, state.value(now)));
    }

    private void samplePress(boolean down) {
        if (!down || !ownsInput || closing || !hostAlive || layout == null || presentation < .98) {
            pressedTarget = null;
            return;
        }
        if (!wasDown && pressedTarget == null) pressedTarget = findHit(mouseX, mouseY);
    }

    private double spatialTime() { return reducedMotion ? 0 : 3 / SheetClock.speed(); }

    private void addHit(String id, Box box, Box clip, Runnable click, DoubleConsumer drag,
                        boolean vertical, boolean graph, DoubleConsumer graphX, boolean available) {
        if (!hostAlive) return;
        if (!available || !paintingLive || closing || !ownsInput || presentation < .98
                || retiringDialog != null && dialogTitle == null || retiringMenu != null && menu == null) return;
        if ((drawingPage || clip == layout.toolbar) && pageOpacity.value(now) <= .9) return;
        if (drawingEditor && detailProgress.value(now) <= .9) return;
        if (drawingPage) {
            double offset = pageOffset.value(now);
            box = box.offset(offset, 0);
            clip = clip.offset(offset, 0);
        }
        hits.add(new Hit(id, box, clip, click, drag, vertical, graph, graphX));
    }

    private int controlColor() {
        return EffectsPaint.mix(CONTAINER, TEXT, .038);
    }

    private double iconAngle(String id, Icon icon, double h, double p) {
        if (reducedMotion) return 0;
        if (icon == Icon.REFRESH) return h * 25 + (id.equals(rotating) && !refreshTurn.settled(now) ? 360 * refreshTurn.value(now) : 0);
        if (icon == Icon.CLOSE) return 12 * h - 6 * p;
        if (icon == Icon.UNDO || icon == Icon.REDO) return (h + p) * (icon == Icon.UNDO ? -12 : 12);
        if (id.equals("detail.advanced")) return 90 * shape(id, advanced);
        if (id.equals("acoustics.speakers")) return 90 * shape(id, speakerDetails);
        return 0;
    }

    private void drawInput(Canvas canvas, String id, TextField field, Box box, Box clip) {
        double h = hover(id, box.intersect(clip), true);
        double focus = selected(id + ".focus", field.isFocused());
        painter.input(canvas, field, EffectsTypography.body(), box, now, h, focus);
        if (field == search && field.getText().isEmpty() && !field.isFocused()) {
            painter.icon(canvas, Icon.SEARCH, new Box(box.right() - 28, box.centerY() - 8, 16, 16), EffectsPaint.mix(MUTED, TEXT, h));
        }
    }

    private void button(Canvas canvas, String id, Box box, String label, Icon icon, Runnable action,
                        boolean available, boolean primary, Box clip) {
        double h = hover(id, box, available), p = Math.max(0, press(id, available));
        Box face = box.inset(p * 1.25);
        int base = primary ? TEXT : controlColor(), ink = primary ? BACKGROUND : TEXT;
        int fill = EffectsPaint.mix(base, primary ? palette.primaryHover() : PRIMARY_CONTAINER, h * .72 + p * .45);
        boolean enabledInk = available || drawingEditor && !paintingLive
                || pendingPreset != null && (id.startsWith("preset.") || id.equals("import.quick"));
        painter.round(canvas, face, 10 + h - p * 2, alpha(fill, enabledInk ? 1 : .48));
        painter.buttonLabel(canvas, EffectsTypography.label(), label, icon, face, alpha(ink, enabledInk ? 1 : .52),
                iconAngle(id, icon, h, p));
        addHit(id, box, clip, action, null, false, false, null, available);
    }

    private void iconButton(Canvas canvas, String id, Box box, Icon icon, Runnable action,
                            boolean available, boolean danger, Box clip) {
        double h = hover(id, box, available), p = Math.max(0, press(id, available));
        Box face = box.inset(p);
        painter.round(canvas, face, 9, alpha(danger ? ERROR : TEXT, h * .075 + p * .1));
        int color = danger ? ERROR : EffectsPaint.mix(MUTED, TEXT, h + p);
        painter.icon(canvas, icon, face.inset(7 - h), alpha(color, available || drawingEditor && !paintingLive || pendingPreset != null && (id.startsWith("preset.menu.")
                || id.equals("undo") && edits.canUndo() || id.equals("redo") && edits.canRedo()) ? 1 : .35), iconAngle(id, icon, h, p));
        addHit(id, box, clip, action, null, false, false, null, available);
    }

    private void chip(Canvas canvas, String id, Box box, String label, boolean on, Runnable action,
                      boolean available, Box clip) {
        double state = selected(id, on), morph = shape(id, on), h = hover(id, box, available), p = press(id, available);
        Box face = box.inset(Math.max(0, p));
        double radius = 10 + morph * 1.5 - p * 2;
        int fill = EffectsPaint.mix(EffectsPaint.mix(controlColor(), HIGH, h), PRIMARY_CONTAINER, state);
        painter.round(canvas, face, radius, alpha(EffectsPaint.mix(fill, TEXT, .055 * h + .05 * p), available ? 1 : .5));
        Icon icon = id.equals("motion.reduce") && box.width() > 110 ? Icon.MOTION : null;
        painter.buttonLabel(canvas, EffectsTypography.label(), label, icon, face,
                alpha(EffectsPaint.mix(EffectsPaint.mix(MUTED, TEXT, .62), TEXT, state + h), available ? 1 : .5));
        addHit(id, box, clip, action, null, false, false, null, available);
    }

    private void toggle(Canvas canvas, String id, Box box, boolean on, Runnable action, boolean available, Box clip) {
        String key = id.equals("page.master") ? id + "." + current : id.startsWith("detail.enable.") ? "cover.switch" : id;
        double state = selected(key, on);
        double position = shape(key, on);
        double h = hover(id, box, available), p = Math.max(0, press(id, available));
        boolean label = box.width() >= 98;
        boolean enabledInk = available || drawingEditor && !paintingLive
                || pendingPreset != null && (id.equals("rail.master") || id.equals("viper.master"));
        Box control = label ? new Box(box.right() - 53, box.y(), 53, box.height()) : box;
        if (label) {
            Box text = new Box(box.x(), box.y(), box.width() - 56, box.height());
            int ink = EffectsPaint.mix(MUTED, TEXT, state + h * .6);
            if (state < 1) painter.centered(canvas, EffectsTypography.caption(), "已关闭",
                    text.offset(0, reducedMotion ? 0 : -4 * state), alpha(ink, (1 - state) * (enabledInk ? 1 : .65)));
            if (state > 0) painter.centered(canvas, EffectsTypography.caption(), "已开启",
                    text.offset(0, reducedMotion ? 0 : 4 * (1 - state)), alpha(ink, state * (enabledInk ? 1 : .65)));
        }
        painter.audioSwitch(canvas, control, label, state, position, h, p, enabledInk);
        addHit(id, box, clip, action, null, false, false, null, available);
    }

    private void section(Canvas canvas, String title, String note, double y, double width) {
        painter.text(canvas, EffectsTypography.section(), title, layout.viewport.x(), y + 13, width, TEXT);
        if (note != null) painter.text(canvas, EffectsTypography.caption(), note, layout.viewport.x(), y + 31, width, MUTED);
    }

    private double contentTop(View view) { return layout.viewport.y() + 8 - view.scroll; }
    private void contentBounds(Canvas canvas, double height, boolean live) {
        if (!live) return;
        scroll.bounds(height + 16, layout.viewport.height(), now);
        scrollThumb(canvas, "content.scroll", layout.scrollArea(layout.viewport), scroll);
    }

    private void scrollThumb(Canvas canvas, String id, Box area, EffectsMotion.Scroll position) {
        double max = position.max();
        if (max <= 0 || area.height() < 32) return;
        double height = Math.max(26, area.height() * area.height() / (area.height() + max));
        double travel = area.height() - height;
        double y = area.y() + travel * position.value(now) / max;
        Box target = new Box(area.right() - 8, y, 8, height);
        boolean held = drag != null && drag.id.equals(id);
        double h = hover(id, target, true), engaged = shape(id, held);
        double width = 3 + h * 1.5 + engaged;
        painter.round(canvas, new Box(area.right() - width, y, width, height), width * .5, alpha(MUTED, .28 + h * .28 + engaged * .28));
        addHit(id, target, pageClip, () -> {
            thumbOrigin = mouseY;
            thumbScroll = position.value(now);
        }, pointerY -> {
            double next = thumbScroll + (pointerY - thumbOrigin) * max / travel;
            position.drag(next - position.target(), now);
        }, true, false, null, true);
    }

    private EffectsMotion.Scroll scrollAt(double x, double y) {
        if (current == Page.EFFECTS && layout.splitEffects()) {
            EffectsLayout.Browser panes = layout.browser();
            if (y < effectDetailY && panes.overList(x - pageOffset.value(now), y)) return browserScroll;
        }
        return scroll;
    }

    private void drawPresets(Canvas canvas, View view, boolean interactive) {
        double top = contentTop(view), width = layout.viewport.width();
        drawPlanSummary(canvas, view, top, width, interactive);
        top += 100;
        int columns = width >= 670 ? 2 : 1, tools = width >= 450 ? 3 : 2;
        double toolWidth = (width - (tools - 1) * 8) / tools;
        button(canvas, "preset.create", new Box(layout.viewport.x(), top, toolWidth, 32), "新建方案", Icon.PLUS,
                this::newPreset, interactive && !busy, false, pageClip);
        button(canvas, "preset.copy", new Box(layout.viewport.x() + toolWidth + 8, top, toolWidth, 32), "保存副本", Icon.COPY,
                this::openSaveAs, interactive && !busy, false, pageClip);
        if (tools == 3) button(canvas, "preset.refresh", new Box(layout.viewport.x() + (toolWidth + 8) * 2, top, toolWidth, 32),
                "刷新文件", Icon.REFRESH, this::reloadPresets, interactive && !busy, false, pageClip);
        else {
            top += 40;
            button(canvas, "preset.import", new Box(layout.viewport.x(), top, toolWidth, 32), "导入文件", Icon.IMPORT,
                    this::browseForPreset, interactive && !busy && !importing, false, pageClip);
            button(canvas, "preset.refresh", new Box(layout.viewport.x() + toolWidth + 8, top, toolWidth, 32), "刷新文件", Icon.REFRESH,
                    this::reloadPresets, interactive && !busy, false, pageClip);
        }
        top += 50;
        String filter = view.query.toLowerCase(Locale.ROOT).trim();
        List<String> shown = presets.stream().filter(name -> name.toLowerCase(Locale.ROOT).contains(filter)).toList();
        String label = filter.isBlank() ? "所有方案" : "搜索结果";
        painter.text(canvas, EffectsTypography.label(), label + "  ·  " + shown.size(), layout.viewport.x(), top + 13, width, TEXT);
        top += 35 + (1 - resultProgress.value(now)) * 8;
        if (shown.isEmpty()) {
            Box empty = new Box(layout.viewport.x(), top, width, 94);
            painter.round(canvas, empty, 14, CONTAINER);
            painter.centered(canvas, EffectsTypography.label(), presets.isEmpty() ? "导入文件或新建一个方案" : "没有匹配的方案", empty, MUTED);
            top += 106;
        } else {
            double cardWidth = (width - (columns - 1) * 10) / columns;
            for (int i = 0; i < shown.size(); i++) {
                Box card = new Box(layout.viewport.x() + (cardWidth + 10) * (i % columns), top + (i / columns) * 72, cardWidth, 64);
                if (card.bottom() < pageClip.y() || card.y() > pageClip.bottom()) continue;
                drawPlan(canvas, shown.get(i), card, interactive);
            }
            top += ((shown.size() + columns - 1) / columns) * 72;
        }
        contentBounds(canvas, top - contentTop(view), interactive);
    }

    private void drawPlanSummary(Canvas canvas, View view, double top, double width, boolean live) {
        Box card = new Box(layout.viewport.x(), top, width, 88);
        double powered = selected("plan.master", enabled && active != null);
        String title = active == null ? "还没有选用方案" : active;
        if (live) presetMotion.select(title, now, spatialTime());
        double pulse = live ? presetMotion.pulse(now, spatialTime()) : 0;
        painter.round(canvas, card, 14, EffectsPaint.mix(CONTAINER, PRIMARY, pulse * .08));
        painter.emblem(canvas, Icon.PRESETS, new Box(card.x() + 16, top + 22 - 3 * pulse, 44, 44),
                powered, EffectsPaint.mix(HIGH, PRIMARY, pulse * .25), TEXT);
        double titleWidth = width - 128;
        if (width >= 590) {
            double graphWidth = Math.min(260, width * .31);
            Box chart = new Box(card.right() - graphWidth - 64, top + 8, graphWidth, 72);
            try {
                ViperEqualizerModel eq = new ViperEqualizerModel(view.editor);
                painter.line(canvas, chart.x(), chart.centerY(), chart.right(), chart.centerY(), 1, alpha(MUTED, .15));
                int ink = EffectsPaint.mix(MUTED, PRIMARY, powered);
                if (live) presetMotion.curve(canvas, painter, eq, chart, ink, now, spatialTime());
                else painter.equalizerCurve(canvas, eq.frequencies(), eq.gains(), chart, ink);
                titleWidth -= graphWidth + 16;
            } catch (IllegalArgumentException invalid) {
                // 导入文件的段数可能无效，仍要允许进入均衡器恢复。
                painter.icon(canvas, Icon.INFO, new Box(card.right() - 88, top + 34, 20, 20), AMBER);
                titleWidth -= 40;
            }
        }
        painter.text(canvas, EffectsTypography.caption(), active == null ? "新建或导入一份方案" :
                enabled ? "当前方案 · 调音已开启" : "当前方案 · 开启调音后生效",
                card.x() + 74, top + 29, titleWidth, EffectsPaint.mix(MUTED, PRIMARY, powered));
        if (live) presetMotion.title(canvas, painter, new Box(card.x() + 74, top + 41, titleWidth, 28), TEXT, now, spatialTime());
        else painter.text(canvas, EffectsTypography.heading(), title, card.x() + 74, top + 55, titleWidth, TEXT);
        iconButton(canvas, "preset.active.eq", new Box(card.right() - 50, top + 26, 36, 36), Icon.EQ,
                () -> navigate(Page.EQ, -1), live, false, pageClip);
    }

    private void drawPlan(Canvas canvas, String name, Box card, boolean live) {
        boolean picked = name.equals(active);
        String use = "preset.use." + name, options = "preset.menu." + name;
        double state = planFade("preset." + name, picked, live, 265);
        boolean pending = name.equals(pendingPreset);
        double wait = planFade("pending." + name, pending && now - pendingSince > 110_000_000L, live, picked ? 265 : 110);
        double push = Math.max(0, press(use, live));
        double pulse = picked && live ? presetMotion.pulse(now, spatialTime()) : 0;
        boolean small = card.width() < 335;
        Box choose = new Box(card.right() - 127, card.centerY() - 15, 82, 30);
        Box more = new Box(card.right() - 39, card.centerY() - 15, 30, 30);
        Box body = new Box(card.x(), card.y(), choose.x() - card.x(), card.height());
        double glow = hover("plan.glow." + name, new Box(card.x(), card.y(), more.x() - card.x(), card.height()), live && !picked);
        if (!picked) addHit("preset.body." + name, body, pageClip, () -> selectPreset(name), null, false, false, null, live && !busy);
        int base = EffectsPaint.mix(CONTAINER, PRIMARY_CONTAINER, state * .64 + glow * .3);
        painter.round(canvas, card, 12, EffectsPaint.mix(base, PRIMARY, .09 * pulse + .08 * wait));
        painter.outline(canvas, card.inset(.75), 11.25, 1.4, alpha(PRIMARY, .36 * state + .38 * pulse + .28 * wait));
        double left = card.x() + 15;
        if (!small) {
            painter.symbol(canvas, Icon.PRESETS, new Box(left, card.centerY() - 10, 20, 20),
                    EffectsPaint.mix(MUTED, TEXT, state), PRIMARY, reducedMotion ? 0 : state * .5 + glow * .5);
            left += 32;
        }
        double textWidth = choose.x() - left - 8;
        String[] lines = painter.lines(EffectsTypography.label(), name, textWidth);
        if (lines.length > 1) {
            painter.text(canvas, EffectsTypography.label(), lines[0], left, card.centerY() - 10, textWidth, TEXT);
            painter.text(canvas, EffectsTypography.label(), name.substring(lines[0].length()), left, card.centerY() + 10, textWidth, TEXT);
        } else painter.text(canvas, EffectsTypography.label(), name, left, card.centerY(), textWidth, TEXT);
        // 命中盒固定，只有按钮表面、文字和勾选笔画参与交接。
        double h = hover(use, choose, live && !picked);
        // 慢加载完成时让电平条直接过渡到勾选，不能在两者之间闪回“选用”。
        double normal = Math.max(0, 1 - state - wait);
        Box face = choose.inset(1.6 * push);
        painter.round(canvas, face, 10 + 4 * state, alpha(EffectsPaint.mix(controlColor(), PRIMARY_CONTAINER, h), normal));
        if (normal > .001) painter.centered(canvas, EffectsTypography.label(), "选用",
                face.offset(0, reducedMotion ? 0 : -5 * (1 - normal)), alpha(TEXT, normal * normal));
        if (wait > .001) drawLevels(canvas, choose.centerX(), choose.centerY(), alpha(PRIMARY, wait * (1 - state)));
        if (state > .001) {
            double cy = choose.centerY() + (reducedMotion ? 0 : (1 - state) * 5);
            int tint = alpha(PRIMARY, state);
            drawCheck(canvas, choose.centerX() - 25, cy, reducedMotion ? 1 : state, tint);
            painter.text(canvas, EffectsTypography.captionStrong(), "已选用", choose.centerX() - 12, cy, 50, alpha(PRIMARY, state * state));
        }
        addHit(use, choose, pageClip, () -> selectPreset(name), null, false, false, null, live && !busy && !picked);
        iconButton(canvas, options, more, Icon.MORE, () -> openPresetMenu(name, card), live && !busy, false, pageClip);
    }

    private double planFade(String key, boolean on, boolean live, int duration) {
        if (!live) return on ? 1 : 0;
        EffectsMotion fade = selection.computeIfAbsent(key, ignored -> EffectsMotion.fade(on ? 1 : 0));
        fade.retarget(on ? 1 : 0, now, reducedMotion ? 90 : motionMs(duration));
        return fade.value(now);
    }

    private void newPreset() {
        stateJob(() -> {
            ViperPresetEditor next = ViperPresetEditor.newScratch();
            next.useCheckedRuntimeHooks();
            return next;
        }, value -> { replaceEditor(value); navigate(Page.EQ, -1); },
                "新建空白方案 · 第一次调整后保存为独立方案");
    }

    private void reloadPresets() {
        Runnable reload = () -> stateJob(() -> { ViperRuntime.reload(); return load(); },
                value -> applyLoaded(value, true), "已从磁盘重新读取音效配置");
        if (edits.error() != null) confirm("重新读取配置", "将用磁盘版本替换当前工作副本。未成功保存的修改会丢弃。", reload);
        else reload.run();
    }

    private void openPresetMenu(String name, Box anchor) {
        menu = new ArrayList<>();
        if (!name.equals(active)) menu.add(new MenuItem("选用这个方案", Icon.CHECK, false, () -> selectPreset(name)));
        else menu.add(new MenuItem("解除当前选择", Icon.POWER, false, () -> selectPreset(null)));
        menu.add(new MenuItem("复制为新方案", Icon.COPY, false, () -> duplicatePreset(name)));
        menu.add(new MenuItem("删除文件…", Icon.DELETE, true, () -> confirm("删除方案", "将删除「" + name + "」的方案文件。卷积核和 DDC 系数不删除，恢复需要重新导入。", () -> {
            boolean replace = name.equals(active);
            stateJob(() -> {
                ViperRuntime.removePreset(name);
                if (ViperRuntime.hasPreset(name)) throw new IllegalStateException("方案文件未成功删除");
                return load();
            }, value -> applyLoaded(value, replace), "已删除「" + name + "」");
        })));
        openMenu(new Box(anchor.right() - 30, anchor.centerY() + 14, 1, 1));
    }

    private void duplicatePreset(String name) {
        stateJob(() -> {
            com.google.gson.JsonObject source = ViperRuntime.exportPresetJson(name);
            if (source == null) throw new IllegalArgumentException("方案不可读取：" + name);
            source.addProperty("name", name + " 副本");
            ViperRuntime.importPresetJson(source, name + " 副本");
            return ViperRuntime.listPresetNames();
        }, result -> presets = List.copyOf(result), "已创建独立副本，原方案保持不变");
    }

    private void drawEqualizer(Canvas canvas, View view, boolean interactive) {
        ViperEqualizerModel eq;
        try { eq = new ViperEqualizerModel(view.editor); }
        catch (IllegalArgumentException invalid) {
            double top = contentTop(view);
            section(canvas, "导入的 EQ 布局无法识别", "明确恢复默认值后再编辑，不猜测非法段数的频率", top, layout.viewport.width());
            button(canvas, "eq.recover", new Box(layout.viewport.x(), top + 52, 180, 34), "恢复 EQ 默认值", Icon.REFRESH,
                    () -> edit(() -> editor.resetGroupQuiet(editor.groupIndex("equalizer"))), interactive && !busy, true, pageClip);
            contentBounds(canvas, 100, interactive);
            return;
        }
        double top = contentTop(view), width = layout.viewport.width();
        String matching = eq.matchingPresetId();
        top = drawEqTools(canvas, view, eq, matching, top, interactive);
        top = drawBandEditor(canvas, view, eq, top, true, interactive);
        section(canvas, "音色", "仅调整均衡器，保留其他效果", top, width);
        top += 47;
        int presetColumns = Math.max(2, Math.min(4, (int) (width / 135)));
        List<ViperEqPresets.Preset> eqPresets = ViperEqPresets.all();
        double cell = (width - (presetColumns - 1) * 8) / presetColumns;
        for (int i = 0; i < eqPresets.size(); i++) {
            ViperEqPresets.Preset preset = eqPresets.get(i);
            Box card = new Box(layout.viewport.x() + (i % presetColumns) * (cell + 8), top + (i / presetColumns) * 78, cell, 70);
            String id = "eq.preset." + preset.id;
            double state = selected(id, preset.id.equals(matching));
            double h = hover(id, card, interactive && !busy), p = press(id, interactive && !busy);
            int line = EffectsPaint.mix(MUTED, PRIMARY, state + h * .7);
            painter.round(canvas, card.inset(Math.max(0, p)), 12 - p, EffectsPaint.mix(CONTAINER, PRIMARY_CONTAINER, state + .45 * h));
            painter.text(canvas, EffectsTypography.label(), preset.name, card.x() + 12, card.y() + 19, card.width() - 24,
                    EffectsPaint.mix(TEXT, PRIMARY, state));
            painter.text(canvas, EffectsTypography.caption(), eqPresetNote(preset.id), card.x() + 12, card.y() + 36, card.width() - 24, MUTED);
            double[] points = preset.gains();
            double amplitude = reducedMotion ? 1.5 : 1.5 + h * .5 - p * .3;
            for (int k = 0; k < points.length - 1; k++) painter.line(canvas,
                    card.x() + 12 + k * (cell - 24) / 9, card.bottom() - 15 - points[k] * amplitude,
                    card.x() + 12 + (k + 1) * (cell - 24) / 9, card.bottom() - 15 - points[k + 1] * amplitude, 1.55, line);
            addHit("eq.preset." + preset.id, card, pageClip,
                    () -> edit(() -> new ViperEqualizerModel(editor).applyPresetQuiet(preset.id)), null, false, false, null, interactive && !busy);
        }
        top += ((eqPresets.size() + presetColumns - 1) / presetColumns) * 78 + 9;
        int outputGroup = view.editor.groupIndex("masterLimiter"), outputField = view.editor.fieldIndex(outputGroup, "outputVolume");
        top = numberRow(canvas, view.editor, "eq.output", "链尾输出补偿", "手动降低输出电平 · 不是 EQ preamp",
                new Box(layout.viewport.x(), top, width, 76), outputGroup, outputField, -1, interactive);
        top += 11;
        double half = (width - 8) / 2;
        button(canvas, "eq.flatten", new Box(layout.viewport.x(), top, half, 32), "全部频段归零", Icon.REFRESH,
                () -> edit(() -> new ViperEqualizerModel(editor).flattenQuiet()), interactive && !busy, false, pageClip);
        button(canvas, "eq.saveAs", new Box(layout.viewport.x() + half + 8, top, half, 32), "保存为新方案", Icon.COPY,
                this::openSaveAs, interactive && !busy, false, pageClip);
        top += 45;
        painter.text(canvas, EffectsTypography.caption(), "目标曲线非实测频响。松手后重配现有链路，不逐帧重载音频引擎。", layout.viewport.x(), top + 12, width, MUTED);
        contentBounds(canvas, top + 26 - contentTop(view), interactive);
    }

    private double drawBandEditor(Canvas canvas, View view, ViperEqualizerModel eq, double top,
                                  boolean includeFaders, boolean interactive) {
        double width = layout.viewport.width();
        int count = eq.bandCount();
        Box chart = new Box(layout.viewport.x(), top, width, width < 400 ? 186 : 214);
        double[] frequencies = eq.frequencies(), gains = eq.gains();
        int shownBand = Math.max(0, Math.min(count - 1, view.eqBand));
        if (interactive) selectedBand = shownBand;
        // 曲线、推子与读数共用同一帧的显示值。写入动作只用编辑器中的真实参数。
        for (int i = 0; i < count; i++) {
            boolean captured = drag != null && (drag.id.equals("eq.graph") || drag.id.equals("eq.fader." + i));
            gains[i] = display("eq.gain." + frequencies[i], gains[i], captured && i == shownBand);
        }
        drawGainChart(canvas, eq, chart, frequencies, gains, shownBand, interactive);
        top = chart.bottom() + 9;
        double detailHeight = width < 440 ? 90 : 46;
        Box detail = new Box(layout.viewport.x(), top, width, detailHeight);
        painter.round(canvas, detail, 12, CONTAINER);
        final int band = shownBand;
        painter.text(canvas, EffectsTypography.section(), frequencyText(frequencies[band]) + " Hz", detail.x() + 16, detail.y() + 22,
                width < 440 ? width - 118 : width - 258, PRIMARY);
        Numeric bandValue = new Numeric("频段增益 · " + frequencyText(frequencies[band]) + " Hz", "dB", -12, 12, false,
                () -> new ViperEqualizerModel(editor).gains()[band], value -> new ViperEqualizerModel(editor).setBandGainQuiet(band, value));
        if (width >= 440) {
            button(canvas, "eq.value", new Box(detail.right() - 220, detail.y() + 8, 91, 30), signed(gains[band]) + " dB", null,
                    () -> openNumber(bandValue), interactive && !busy, false, pageClip);
            button(canvas, "eq.zero", new Box(detail.right() - 120, detail.y() + 8, 106, 30), "此频段归零", null,
                    () -> edit(() -> new ViperEqualizerModel(editor).setBandGainQuiet(band, 0)), interactive && !busy, false, pageClip);
        } else {
            painter.text(canvas, EffectsTypography.section(), signed(gains[band]) + " dB", detail.right() - 88, detail.y() + 22, 74, TEXT);
            double bw = (width - 38) / 3;
            button(canvas, "eq.band.prev", new Box(detail.x() + 12, detail.y() + 50, bw, 29), "上一段", null,
                    () -> selectedBand = (selectedBand + count - 1) % count, interactive, false, pageClip);
            button(canvas, "eq.band.edit", new Box(detail.x() + 19 + bw, detail.y() + 50, bw, 29), "精确数值", null,
                    () -> openNumber(bandValue), interactive && !busy, false, pageClip);
            button(canvas, "eq.band.next", new Box(detail.x() + 26 + bw * 2, detail.y() + 50, bw, 29), "下一段", null,
                    () -> selectedBand = (selectedBand + 1) % count, interactive, false, pageClip);
        }
        top += detailHeight + 12;
        return includeFaders ? drawFaders(canvas, frequencies, gains, top, shownBand, view.faders, interactive) : top;
    }

    private double drawEqTools(Canvas canvas, View view, ViperEqualizerModel eq, String matching, double top, boolean live) {
        double x = layout.viewport.x(), width = layout.viewport.width();
        boolean wide = width >= 670;
        Box bar = new Box(x, top, width, 50);
        painter.round(canvas, bar, 13, CONTAINER);
        painter.text(canvas, EffectsTypography.label(), "图形均衡", x + 15, top + 25, 72, TEXT);
        toggle(canvas, "eq.enable", new Box(bar.right() - 58, top + 10, 46, 30), eq.enabled(),
                () -> edit(() -> new ViperEqualizerModel(editor).setEnabledQuiet(!eq.enabled())), live && !busy, pageClip);
        double left = wide ? x + 116 : x;
        double selectorWidth = wide ? 307 : width >= 520 ? 340 : width;
        if (!wide && width > 372) painter.text(canvas, EffectsTypography.caption(),
                eq.enabled() ? "与调音总开关相互独立" : "已旁路，保留当前曲线", x + 98, top + 25, width - 170, MUTED);
        double y = wide ? top + 9 : bar.bottom() + 9;
        int[] counts = ViperEqualizerModel.supportedBandCounts();
        for (int i = 0; i < counts.length; i++) {
            int next = counts[i];
            double step = selectorWidth / counts.length;
            chip(canvas, "eq.count." + next, new Box(left + i * step, y, step - 5, 32), next + " 段",
                    eq.bandCount() == next, () -> edit(() -> new ViperEqualizerModel(editor).setBandCountQuiet(next)),
                    live && !busy, pageClip);
        }
        boolean compact = width < 520;
        double xView = wide ? bar.right() - 186 : compact ? x : bar.right() - 129;
        double yView = compact ? y + 40 : y;
        chip(canvas, compact ? "eq.view.compact" : "eq.view", new Box(xView, yView, compact ? width : 118, 32),
                view.faders ? "隐藏推子" : "展开推子", view.faders, () -> { finishDrag(true); faders = !faders; }, live, pageClip);
        top = wide ? bar.bottom() + 10 : yView + 42;
        String presetName = ViperEqPresets.all().stream().filter(preset -> preset.id.equals(matching))
                .map(preset -> preset.name).findFirst().orElse("自定义曲线");
        double resetWidth = Math.min(115, width * .38);
        Box quick = new Box(x, top, Math.min(250, width - resetWidth - 8), 32);
        button(canvas, "eq.preset.quick", quick, "音色 · " + presetName, Icon.CHEVRON,
                () -> openEqPresets(quick), live && !busy, false, pageClip);
        button(canvas, "eq.flatten.quick", new Box(bar.right() - resetWidth, top, resetWidth, 32), "全部归零",
                resetWidth > 95 ? Icon.REFRESH : null, () -> edit(() -> new ViperEqualizerModel(editor).flattenQuiet()),
                live && !busy, false, pageClip);
        return top + 42;
    }

    private void drawGainChart(Canvas canvas, ViperEqualizerModel eq, Box chart, double[] frequencies, double[] gains,
                               int selected, boolean live) {
        Box plot = EffectsLayout.chart(chart);
        painter.round(canvas, chart, 14, CONTAINER);
        painter.text(canvas, EffectsTypography.label(), "目标增益曲线", chart.x() + 16, chart.y() + 19, chart.width() - 138, TEXT);
        painter.text(canvas, EffectsTypography.caption(), "dB", chart.right() - 31, chart.y() + 19, 28, MUTED);
        for (int db = -12; db <= 12; db += 6) {
            double y = EffectsLayout.gainY(db, plot);
            painter.line(canvas, plot.x(), y, plot.right(), y, db == 0 ? 1.2 : .7, alpha(TEXT, db == 0 ? .26 : .1));
            painter.text(canvas, EffectsTypography.caption(), (db > 0 ? "+" : "") + db, chart.x() + 9, y, 28, MUTED);
        }
        double[] ticks = chart.width() < 460 ? new double[]{62, 250, 1000, 4000, 16000}
                : chart.width() < 660 ? new double[]{31, 125, 500, 2000, 8000, 16000}
                : new double[]{31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
        for (double hz : ticks) {
            double x = EffectsLayout.frequencyX(hz, plot);
            painter.line(canvas, x, plot.y(), x, plot.bottom(), .7, alpha(TEXT, .085));
            painter.centered(canvas, EffectsTypography.caption(), frequencyText(hz), new Box(x - 21, plot.bottom() + 9, 42, 19), MUTED);
        }
        int color = EffectsPaint.mix(MUTED, PRIMARY, selected("eq.curve", eq.enabled()));
        painter.equalizerCurve(canvas, frequencies, gains, plot, color);
        boolean dragging = drag != null && drag.id.startsWith("eq.");
        double hover = hover("eq.graph", plot, live && !busy && !dragging);
        double focus = Math.max(0, Math.min(1, shape("eq.focus", dragging)));
        int nearest = nearestBand(frequencies, plot, mouseX - pageOffset.value(now));
        for (int i = 0; i < frequencies.length; i++) {
            double x = EffectsLayout.frequencyX(frequencies[i], plot), y = EffectsLayout.gainY(gains[i], plot);
            double picked = selected("eq.point." + i, i == selected);
            double over = selected("eq.over." + i, i == nearest) * hover;
            double lit = Math.max(over, picked);
            if (lit > .002) {
                painter.line(canvas, x, plot.y(), x, plot.bottom(), 1, alpha(color, .3 * lit));
                painter.circle(canvas, x, y, 8 + focus * 3, alpha(color, lit * .16));
            }
            painter.circle(canvas, x, y, (frequencies.length > 15 ? 2.65 : 3.4) + lit * 1.35, color);
            if (lit > .01) painter.circle(canvas, x, y, 2, alpha(CONTAINER, lit));
        }
        if (hover > .01 && chart.width() >= 360) {
            String preview = frequencyText(frequencies[nearest]) + " Hz  ·  " + signed(gains[nearest]) + " dB";
            painter.centered(canvas, EffectsTypography.captionStrong(), preview,
                    new Box(chart.centerX() - 74, chart.y() + 7, 148, 24), alpha(color, hover));
        }
        addHit("eq.graph", plot, pageClip, () -> { }, value -> new ViperEqualizerModel(editor)
                .setBandGainQuiet(selectedBand, Math.round(value * 10) / 10.0), true, true,
                x -> selectedBand = nearestBand(frequencies, plot, x - pageOffset.value(now)), live && !busy);
    }

    private static int nearestBand(double[] frequencies, Box plot, double x) {
        int nearest = 0;
        double distance = Double.MAX_VALUE;
        for (int i = 0; i < frequencies.length; i++) {
            double d = Math.abs(EffectsLayout.frequencyX(frequencies[i], plot) - x);
            if (d < distance) { distance = d; nearest = i; }
        }
        return nearest;
    }

    private void openEqPresets(Box anchor) {
        finishDrag(true);
        menu = new ArrayList<>();
        String matching = new ViperEqualizerModel(editor).matchingPresetId();
        for (ViperEqPresets.Preset preset : ViperEqPresets.all()) {
            menu.add(new MenuItem(preset.name + " · " + eqPresetNote(preset.id), preset.id.equals(matching) ? Icon.CHECK : null, false,
                    () -> edit(() -> new ViperEqualizerModel(editor).applyPresetQuiet(preset.id))));
        }
        openMenu(anchor);
    }

    private static String eqPresetNote(String id) {
        return switch (id) {
            case "flat" -> "所有频段归零";
            case "bass" -> "低频厚度";
            case "vocal" -> "中频存在感";
            case "pop" -> "均衡明亮";
            case "rock" -> "节奏与力度";
            case "jazz" -> "细节与温暖";
            case "classical" -> "轻微开阔";
            case "electronic" -> "低频与空气感";
            default -> "手动曲线";
        };
    }

    private double drawFaders(Canvas canvas, double[] frequencies, double[] gains, double top, int band,
                              boolean open, boolean live) {
        double reveal = reducedMotion ? (open ? 1 : 0) : selected("eq.faders", open);
        if (reveal < .002) return top;
        double width = layout.viewport.width();
        int perRow = Math.min(gains.length, Math.max(4, (int) (width / 58)));
        int rows = (gains.length + perRow - 1) / perRow;
        double height = (rows * 150 + 6) * reveal;
        Box clip = pageClip;
        Box viewport = new Box(layout.viewport.x(), top, width, height);
        int saved = reveal >= 1 ? canvas.save() : canvas.saveLayerAlpha(EffectsPaint.rect(viewport), (int) (255 * reveal));
        try {
            pageClip = clip.intersect(viewport);
            canvas.clipRect(EffectsPaint.rect(pageClip), true);
            double step = width / perRow;
            for (int i = 0; i < gains.length; i++) {
                Box cell = new Box(viewport.x() + (i % perRow) * step, top + (i / perRow) * 150, step - 4, 143);
                drawFader(canvas, cell, frequencies[i], gains[i], i, i == band, live && open && reveal > .98 && !busy);
            }
        } finally {
            pageClip = clip;
            canvas.restoreToCount(saved);
        }
        return top + height;
    }

    private void drawFader(Canvas canvas, Box cell, double frequency, double gain, int band, boolean picked, boolean live) {
        String id = "eq.fader." + band;
        Box track = new Box(cell.x() + 6, cell.y() + 32, Math.max(1, cell.width() - 12), 76);
        double h = hover(id, track, live);
        double state = selected("eq.fader.focus." + band, picked);
        double engagement = Math.max(0, shape(id, drag != null && drag.id.equals(id)));
        painter.round(canvas, cell, 11, EffectsPaint.mix(CONTAINER, PRIMARY_CONTAINER, state * .8 + h * .45));
        painter.centered(canvas, EffectsTypography.caption(), frequencyText(frequency),
                new Box(cell.x(), cell.y() + 5, cell.width(), 21), EffectsPaint.mix(MUTED, TEXT, state + h));
        double pos = EffectsLayout.gainY(gain, track), center = track.centerY();
        int tint = EffectsPaint.mix(TEXT, PRIMARY, state + engagement);
        painter.round(canvas, new Box(track.centerX() - 2, track.y(), 4, track.height()), 2, EffectsPaint.mix(HIGH, TEXT, .095));
        painter.round(canvas, new Box(track.centerX() - 2, Math.min(center, pos), 4, Math.abs(center - pos)), 2, tint);
        painter.circle(canvas, track.centerX(), pos, 10 + engagement * 2, alpha(tint, h * .12 + engagement * .06));
        double thumbWidth = 16 + h * 2 + engagement * 4;
        painter.round(canvas, new Box(track.centerX() - thumbWidth * .5, pos - 3.5, thumbWidth, 7), 3.5, tint);
        addHit(id, track, pageClip, () -> selectedBand = band,
                value -> { selectedBand = band; new ViperEqualizerModel(editor).setBandGainQuiet(band, Math.round(value * 10) / 10.0); },
                true, true, null, live);
        Box value = new Box(cell.x() + 3, cell.bottom() - 28, cell.width() - 6, 23);
        valueLabel(canvas, "eq.fader.value." + band, value, signed(gain), live);
        addHit("eq.fader.value." + band, value, pageClip, () -> openNumber(new Numeric("增益 · " + frequencyText(frequency) + " Hz", "dB", -12, 12,
                false, () -> new ViperEqualizerModel(editor).gains()[band], v -> new ViperEqualizerModel(editor).setBandGainQuiet(band, v))),
                null, false, false, null, live);
    }

    private static String frequencyText(double hz) {
        if (hz >= 1000) return String.format(Locale.ROOT, hz % 1000 == 0 ? "%.0fk" : "%.1fk", hz / 1000);
        return String.format(Locale.ROOT, hz % 1 == 0 ? "%.0f" : "%.1f", hz);
    }
    private static String signed(double value) { return String.format(Locale.ROOT, "%+.1f", value == 0 ? 0 : value); }

    private void revealResults() {
        resultProgress.snap(reducedMotion ? 1 : 0);
        resultProgress.retarget(1, now, motionMs(275));
    }

    private void clearEffectTransitions() {
        oldDetails.clear();
        detailProgress.snap(1);
        detailOffset.snap(0);
        gridMotion.clear();
        wave.clear();
        tabMeasured = false;
        filterAt = 0;
        pagerLabel = null;
    }

    private void resetBrowser() {
        finishDrag(true);
        hits.clear();
        if (visibleGroup >= 0 && editor != null && layout != null && layout.splitEffects()) {
            List<EffectBrowser.Entry> rows = EffectBrowser.rows(editor, category, query);
            if (advanced || rows.isEmpty() || rows.get(0).group() != visibleGroup) beginDetailTransition(visibleGroup);
        }
        gridMotion.changed(now);
        filterAt = now;
        browserScroll.reset();
        scroll.reset();
        visibleGroup = -1;
        advanced = false;
        arrayBand = dynamicBand = 0;
        revealResults();
    }

    private void filterEffects(Category next) {
        if (next == category && query.isEmpty()) {
            EffectsMotion.Scroll list = layout.splitEffects() ? browserScroll : scroll;
            list.move(-list.target(), now, reducedMotion ? 0 : motionMs(280));
            return;
        }
        query = "";
        search.setText("");
        category = next;
        selectedGroup = -1;
        resetBrowser();
    }

    private void chooseEffect(int group) {
        if ("equalizer".equals(editor.groupKey(group)) && !layout.splitEffects()) {
            navigate(Page.EQ, -1);
        } else if (!layout.splitEffects()) {
            navigate(Page.EFFECTS, group);
        } else if (visibleGroup != group) {
            finishDrag(true);
            if (visibleGroup >= 0) beginDetailTransition(visibleGroup);
            gridMotion.changed(now);
            hits.clear();
            selectedGroup = group;
            search.setFocused(false);
            advanced = false;
            arrayBand = dynamicBand = 0;
            scroll.reset();
        }
    }

    private void beginDetailTransition(int from) {
        if (detailProgress.value(now) > .002) {
            View before = new View(current, editor.copy(), from, category, query, advanced, faders, scroll.value(now),
                    browserScroll.value(now), selectedBand, dynamicBand, arrayBand);
            EffectsMotion fading = detailProgress.copy();
            EffectsMotion.Spring shift = detailOffset.copy();
            fading.retarget(0, now, reducedMotion ? 90 : motionMs(130));
            shift.retarget(-7, now, spatialTime());
            if (oldDetails.size() == 2) oldDetails.remove(0);
            oldDetails.add(new Departure(before, fading, shift));
        }
        detailProgress.snap(0);
        long delay = reducedMotion ? 0 : Math.round(motionMs(68) * 1_000_000);
        detailProgress.retarget(1, now + delay, reducedMotion ? 90 : motionMs(199));
        detailOffset.snap(reducedMotion ? 0 : 12);
        detailOffset.retarget(0, now, spatialTime());
    }

    private void drawEditor(Canvas canvas, View view, boolean live, boolean hasCover) {
        if ("dynamicEq".equals(view.editor.groupKey(view.group))) drawDynamicEq(canvas, view, live, hasCover);
        else drawGroup(canvas, view, live, hasCover);
    }

    private void drawEffectBrowser(Canvas canvas, View view, boolean live) {
        EffectsLayout.Browser panes = layout.browser();
        if (live) {
            searchBox = panes.search().offset(pageOffset.value(now), 0);
            drawInput(canvas, "search", search, panes.search(), pageClip);
            addHit("search", panes.search(), pageClip, () -> focus(search, searchBox), null, false, false, null, true);
        } else drawRetiringSearch(canvas, view, panes.search());
        drawFilters(canvas, view, panes.filters(), live);
        List<EffectBrowser.Entry> rows = EffectBrowser.rows(view.editor, view.category, view.query);
        int group = view.group;
        if (group < 0 && !rows.isEmpty()) group = rows.get(0).group();
        double extra = panes.rows() > 1 && rows.size() <= panes.columns() ? EffectsLayout.Browser.PITCH : 0;
        if (live) extra = gridMotion.begin(rows, browserScroll.value(now), extra, now, spatialTime());
        drawBrowserList(canvas, panes, view, rows, group, extra, live);
        if (group < 0) {
            drawEmptyBrowser(canvas, panes, view, live);
            return;
        }
        if (live) visibleGroup = group;
        View next = new View(view.page, view.editor, group, view.category, view.query, view.advanced, view.faders,
                view.scroll, view.browserOffset, view.eqBand, view.dynamicBand, view.arrayBand);
        Box detail = panes.detail();
        // 剩余一行搜索结果时，把多出来的高度还给参数；重新展开时让出下一行的命中区。
        if (extra > 0) detail = new Box(detail.x(), detail.y() - extra, detail.width(), detail.height() + extra);
        if (live) effectDetailY = detail.y();
        drawDetailTransition(canvas, detail, next, live);
    }

    private void drawEmptyBrowser(Canvas canvas, EffectsLayout.Browser panes, View view, boolean live) {
        if (live) {
            visibleGroup = -1;
            effectDetailY = 0;
            scroll.bounds(0, panes.detail().height(), now);
            oldDetails.removeIf(layer -> layer.opacity.settled(now));
            for (Departure old : oldDetails) {
                int saved = canvas.saveLayerAlpha(EffectsPaint.rect(panes.detail()), (int) (255 * old.opacity.value(now)));
                boolean wasLive = paintingLive;
                try {
                    paintingLive = false;
                    drawDetailTransition(canvas, panes.detail(), old.view, false);
                } finally {
                    paintingLive = wasLive;
                    canvas.restoreToCount(saved);
                }
            }
        }
        double fade = live ? resultProgress.value(now) : 1;
        if (fade < .005) return;
        Box empty = new Box(panes.filters().x(), panes.list().y(), panes.detail().width(),
                panes.detail().bottom() - panes.list().y()).offset(0, reducedMotion ? 0 : 8 * (1 - fade));
        String text = !view.query.isBlank() ? "没有匹配的效果器" : view.category == Category.ENABLED ? "还没有开启效果器" : "这个分类暂无效果器";
        int saved = fade < 1 ? canvas.saveLayerAlpha(EffectsPaint.rect(empty), (int) Math.round(255 * fade)) : -1;
        try {
            painter.symbol(canvas, Icon.EFFECTS, new Box(empty.centerX() - 17, empty.centerY() - 53, 34, 34),
                    TEXT, PRIMARY, reducedMotion ? 0 : fade);
            painter.centered(canvas, EffectsTypography.label(), text, new Box(empty.x(), empty.centerY() - 11, empty.width(), 22), MUTED);
            button(canvas, "effects.all", new Box(empty.centerX() - 70, empty.centerY() + 25, 140, 32), "查看全部效果器",
                    null, () -> filterEffects(Category.COMMON), live && fade > .8, false, pageClip);
        } finally {
            if (saved >= 0) canvas.restoreToCount(saved);
        }
    }

    private void drawDetailTransition(Canvas canvas, Box pane, View next, boolean live) {
        if (live) oldDetails.removeIf(layer -> layer.opacity.settled(now));
        double progress = live ? detailProgress.value(now) : 1;
        double shift = live ? detailOffset.value(now) : 0;
        EffectsLayout.Editor editor = EffectsLayout.Editor.fit(pane);
        Cover cover = editor.cover() == null ? null : measureCover(next, editor.cover());
        if (cover != null) drawEffectCover(canvas, cover, progress, shift, live);
        Box controls = cover != null ? editor.controls() : pane;
        if (live) {
            for (Departure layer : oldDetails) {
                drawEditorPane(canvas, controls, layer.view, layer.opacity.value(now), layer.offset.value(now), false, cover != null);
            }
        }
        drawEditorPane(canvas, controls, next, progress, shift, live, cover != null);
    }

    private void drawEditorPane(Canvas canvas, Box pane, View view, double opacity, double offset, boolean live, boolean hasCover) {
        if (opacity <= .002) return;
        Box clip = pageClip;
        EffectsLayout full = layout;
        boolean wasLive = paintingLive;
        Box area = layout.scrollArea(pane);
        int saved = opacity >= 1 ? canvas.save() : canvas.saveLayerAlpha(EffectsPaint.rect(area), (int) Math.round(255 * opacity));
        try {
            pageClip = area.intersect(clip);
            canvas.clipRect(EffectsPaint.rect(pageClip), true);
            paintingLive = live;
            drawingEditor = true;
            layout = full.inPane(pane.offset(0, reducedMotion ? 0 : offset));
            if ("equalizer".equals(view.editor.groupKey(view.group))) {
                double top = hasCover ? contentTop(view) : groupIntro(canvas, view, contentTop(view), paintingLive);
                drawEmbeddedEq(canvas, view, top, paintingLive);
            } else drawEditor(canvas, view, paintingLive, hasCover);
        } finally {
            drawingEditor = false;
            paintingLive = wasLive;
            pageClip = clip;
            layout = full;
            canvas.restoreToCount(saved);
        }
    }

    private void drawEmbeddedEq(Canvas canvas, View view, double top, boolean live) {
        Box controls = layout.viewport;
        button(canvas, "group.eq.editor", new Box(controls.right() - 146, top, 146, 33), "完整均衡器",
                Icon.EQ, () -> navigate(Page.EQ, -1), live, false, pageClip);
        ViperEqualizerModel eq;
        try {
            eq = new ViperEqualizerModel(view.editor);
        } catch (IllegalArgumentException invalid) {
            painter.text(canvas, EffectsTypography.label(), "请进入均衡器修复此方案", controls.x(), top + 16,
                    controls.width() - 156, AMBER);
            contentBounds(canvas, top + 44 - contentTop(view), live);
            return;
        }
        painter.text(canvas, EffectsTypography.label(), eq.bandCount() + " 段 · 拖动曲线调整增益",
                controls.x(), top + 16, controls.width() - 156, TEXT);
        top = drawBandEditor(canvas, view, eq, top + 45, false, live);
        contentBounds(canvas, top - contentTop(view), live);
    }

    private static final Category[] EFFECT_CATEGORIES = Category.values();

    private void drawFilters(Canvas canvas, View view, Box box, boolean live) {
        boolean compact = box.width() < 420;
        int count = compact ? 3 : EFFECT_CATEGORIES.length;
        double unit = Math.min(85, box.width() / (compact ? 4.2 : 8.2));
        double left = box.x(), marker = 0, length = 0;
        for (int i = 0; i < count; i++) {
            Category category = EFFECT_CATEGORIES[i];
            boolean more = compact && i == 2;
            boolean chosen = more ? view.category.ordinal() >= 2 : view.category == category;
            String label = more ? chosen ? view.category.title : "分类" : switch (category) {
                case ENABLED -> "已开启 " + EffectBrowser.enabledCount(view.editor);
                case COMMON -> "全部";
                default -> category.title;
            };
            String id = more ? "effects.filters" : "category." + category;
            double weight = more || category == Category.ENABLED || category == Category.DEVICE ? 1.6 : 1;
            Box part = new Box(left, box.y(), weight * unit, box.height());
            double h = hover(id, part, live), p = Math.max(0, press(id, live)), pick = selected(id, chosen);
            int ink = EffectsPaint.mix(MUTED, TEXT, pick + h * .9);
            painter.round(canvas, part.inset(1 + p), 9, alpha(TEXT, .06 * h + .08 * p));
            painter.buttonLabel(canvas, EffectsTypography.label(), label, more ? Icon.MULTIBAND : null,
                    part.offset(0, reducedMotion ? 0 : -1.5 * pick - h + p), ink);
            if (chosen) {
                marker = (part.centerX() - box.x()) / box.width();
                length = Math.min(part.width() - 16, EffectsTypography.label().getStringWidthD(label) + 1);
            }
            Runnable action = more ? () -> openCategories(part) : () -> filterEffects(category);
            addHit(id, part, pageClip, action, null, false, false, null, live);
            left = part.right();
        }
        if (live) {
            if (!tabMeasured) {
                tabCenter.snap(marker);
                tabWidth.snap(length);
                tabMeasured = true;
            }
            long at = filterAt == 0 ? now : filterAt;
            tabCenter.retarget(marker, at, spatialTime());
            tabWidth.retarget(length, at, spatialTime());
        }
        double center = box.x() + box.width() * (live ? tabCenter.value(now) : marker);
        double size = live ? tabWidth.value(now) : length;
        painter.round(canvas, new Box(center - size / 2, box.bottom() - 2, size, 2.5), 2, PRIMARY);
    }

    private void openCategories(Box anchor) {
        menu = new ArrayList<>();
        for (Category option : EFFECT_CATEGORIES) {
            String label = option == Category.COMMON ? "全部效果器" : option.title;
            menu.add(new MenuItem(label, category == option ? Icon.CHECK : categoryIcon(option), false, () -> filterEffects(option)));
        }
        openMenu(anchor);
    }

    private void drawBrowserList(Canvas canvas, EffectsLayout.Browser panes, View view,
                                 List<EffectBrowser.Entry> rows, int group, double lift, boolean live) {
        Box list = panes.list();
        int count = rows.size();
        boolean scrolling = panes.scrollable(count);
        if (live) browserScroll.bounds(panes.lines(count) * EffectsLayout.Browser.PITCH, list.height(), now);
        double offset = live ? browserScroll.value(now) : view.browserOffset;
        Box area = layout.scrollArea(new Box(list.x(), list.y(), panes.detail().width(), list.height() - lift));
        int saved = canvas.save();
        Box clip = pageClip;
        try {
            pageClip = area.intersect(clip);
            canvas.clipRect(EffectsPaint.rect(pageClip), true);
            List<EffectGridMotion.Tile> targets = new ArrayList<>(panes.columns() * (panes.rows() + 1));
            Box mark = null;
            for (int i = 0; i < count; i++) {
                Box slot = panes.cell(i, count, offset);
                if (rows.get(i).group() == group) mark = slot;
                if (slot.bottom() > list.y() && slot.y() < list.bottom()) {
                    targets.add(new EffectGridMotion.Tile(rows.get(i), slot));
                }
            }
            drawEffectTiles(canvas, view, targets, group, mark, live);
            if (live && scrolling) scrollThumb(canvas, "effects.list", layout.scrollArea(list), browserScroll);
        } finally {
            pageClip = clip;
            canvas.restoreToCount(saved);
        }
        if (panes.rows() > 1) drawBrowserPager(canvas, panes, count, offset, lift, live);
    }

    private void drawBrowserPager(Canvas canvas, EffectsLayout.Browser panes, int count, double offset, double lift, boolean live) {
        boolean show = panes.scrollable(count);
        String label = (1 + panes.page(offset, count)) + "/" + panes.pages(count);
        double opacity = show ? 1 : 0;
        if (live) {
            if (pagerLabel == null) pagerOpacity.snap(opacity);
            if (show || pagerLabel == null) pagerLabel = label;
            pagerOpacity.retarget(opacity, now, reducedMotion ? 90 : motionMs(show ? 260 : 125));
            opacity = pagerOpacity.value(now);
            label = pagerLabel;
        }
        opacity *= 1 - lift / EffectsLayout.Browser.PITCH;
        if (opacity < .01) return;
        Box pager = panes.pager();
        int saved = opacity < 1 ? canvas.saveLayerAlpha(EffectsPaint.rect(new Box(pager.x() - 5, pager.y(),
                pager.width() + 10, pager.height())), (int) Math.round(255 * opacity)) : -1;
        try {
            painter.centered(canvas, EffectsTypography.caption(), label,
                    new Box(pager.x() - 4, pager.centerY() - 11, pager.width() + 8, 22), MUTED);
            boolean interactive = live && show && opacity > .8;
            browserArrow(canvas, new Box(pager.x(), pager.y(), 30, 30), -1, panes, count, interactive);
            browserArrow(canvas, new Box(pager.x(), pager.bottom() - 30, 30, 30), 1, panes, count, interactive);
        } finally {
            if (saved >= 0) canvas.restoreToCount(saved);
        }
    }

    private void drawEffectTiles(Canvas canvas, View view, List<EffectGridMotion.Tile> targets,
                                 int group, Box mark, boolean live) {
        List<EffectGridMotion.Tile> tiles = live ? gridMotion.compose(targets, now, spatialTime()) : targets;
        for (var tile : tiles) {
            Box box = tile.box();
            if (box.bottom() < pageClip.y() || box.y() > pageClip.bottom()) continue;
            boolean wasLive = paintingLive;
            int saved = tile.alpha() < .999
                    ? canvas.saveLayerAlpha(EffectsPaint.rect(box), (int) Math.round(255 * tile.alpha())) : -1;
            try {
                paintingLive = wasLive && tile.interactive();
                drawBrowserRow(canvas, view.editor, tile.row(), box, live, group == tile.row().group());
            } finally {
                paintingLive = wasLive;
                if (saved >= 0) canvas.restoreToCount(saved);
            }
        }
        Box ring = live ? gridMotion.marker(mark, now, spatialTime()) : mark;
        if (ring != null) {
            double travel = live ? gridMotion.travel(now, spatialTime(), ring) : 0;
            painter.outline(canvas, ring.inset(.65), 13.4 + 5 * travel, 1.3, alpha(PRIMARY, .62 * (1 - travel)));
            if (travel > .01) {
                // 长距离移动时把高亮收成一段短线，避免整圈边框扫过中间效果的名称。
                double length = Math.min(58, ring.width() * .28) * (.56 + .44 * travel);
                painter.round(canvas, new Box(ring.centerX() - length / 2, ring.bottom() - 2.5, length, 2.5),
                        2, alpha(PRIMARY, travel * .93));
            }
        }
    }

    private void browserArrow(Canvas canvas, Box box, int direction, EffectsLayout.Browser panes, int count, boolean live) {
        double target = panes.pageTarget(browserScroll.target(), direction, count);
        boolean available = live && Math.abs(target - browserScroll.target()) > .1;
        String id = direction < 0 ? "effects.previous" : "effects.next";
        double h = hover(id, box, available), p = Math.max(0, press(id, available));
        painter.round(canvas, box.inset(p), 9, alpha(TEXT, .04 + .05 * h + .07 * p));
        Box arrow = box.inset(7 - h + p).offset(0, reducedMotion ? 0 : direction * h);
        painter.icon(canvas, Icon.CHEVRON, arrow, alpha(EffectsPaint.mix(MUTED, TEXT, h), available ? 1 : .34), 90 * direction);
        addHit(id, box, pageClip, () -> browserScroll.move(target - browserScroll.target(), now, reducedMotion ? 0 : motionMs(265)),
                null, false, false, null, available);
    }

    private void drawBrowserRow(Canvas canvas, ViperPresetEditor draft, EffectBrowser.Entry row, Box box, boolean live, boolean chosen) {
        String id = "group.title." + row.key();
        Box name = new Box(box.x(), box.y(), box.width() - (row.enable() < 0 ? 0 : 55), box.height());
        double h = hover(id, name, live), p = Math.max(0, press(id, live));
        double pick = selected("group.pick." + row.key(), chosen);
        double on = selected("group.state." + row.key(), row.on());
        int ink = EffectsPaint.mix(MUTED, TEXT, .68 + h + pick);
        int tint = EffectsPaint.mix(MUTED, PRIMARY, on * .85 + pick + h * .55);
        Box face = box.inset(1.4 * p);
        double radius = 12 + 2 * pick - 2 * p;
        int base = EffectsPaint.mix(CONTAINER, PRIMARY, .135 * pick + .045 * on);
        painter.round(canvas, face, radius, EffectsPaint.mix(base, TEXT, .05 * h + .04 * p));
        if (h > 0) painter.outline(canvas, face.inset(.65), radius, 1.3, alpha(PRIMARY, .15 * h));
        double size = 21 + (reducedMotion ? 0 : h * 2 + pick - p);
        painter.symbol(canvas, EffectsIcons.group(row.key()), new Box(box.x() + 23 - size / 2, box.centerY() - size / 2, size, size),
                EffectsPaint.mix(ink, PRIMARY, .84 * pick), tint, reducedMotion ? 0 : h * .45 + pick * .3 + on * .25);
        double textX = name.x() + 42 + (reducedMotion ? 0 : 1.5 * h);
        double space = name.right() - textX - 4;
        var font = EffectsTypography.label().getStringWidthD(row.title()) <= space ? EffectsTypography.label() : EffectsTypography.captionStrong();
        boolean caption = box.height() > 54;
        painter.text(canvas, font, row.title(), textX, name.centerY() - (caption ? 10 : 0), space, ink);
        if (caption) {
            EffectState state = effectState(draft, row.group(), row.on());
            String text = "已关闭".equals(state.label()) ? ViperWorkbenchCatalog.category(row.key()).title : state.label();
            painter.text(canvas, EffectsTypography.caption(), text, textX, name.centerY() + 11, space, state.color());
        }
        addHit(id, name, pageClip, () -> chooseEffect(row.group()), null, false, false, null, live);
        if (row.enable() >= 0) {
            Box track = new Box(box.right() - 55, box.y(), 49, box.height());
            groupToggle(canvas, "group.toggle." + row.key(), track, row.group(), row.key(), row.enable(), row.on(), live);
        }
    }

    private void groupToggle(Canvas canvas, String id, Box box, int gi, String key, int enable, boolean on, boolean live) {
        if ("dynamicEq".equals(key)) menuSafeDynamicEnable(canvas, id, box, on, live);
        else toggle(canvas, id, box, on, () -> toggleEffect(gi, enable, box), live && !busy, pageClip);
    }

    private void drawGroups(Canvas canvas, View view, boolean live) {
        Box pane = layout.viewport;
        drawFilters(canvas, view, new Box(pane.x(), pane.y() + 5, pane.width(), 34), live);
        Box list = new Box(pane.x(), pane.y() + 51, pane.width(), Math.max(1, pane.height() - 51));
        List<EffectBrowser.Entry> rows = EffectBrowser.rows(view.editor, view.category, view.query);
        int columns = list.width() >= 420 ? 2 : 1;
        int lines = (rows.size() + columns - 1) / columns;
        double step = (list.width() + 8) / columns, pitch = 72;
        double top = list.y() - view.scroll;
        if (live) gridMotion.begin(rows, view.scroll, 0, now, spatialTime());
        Box clip = pageClip;
        int saved = canvas.save();
        try {
            pageClip = layout.scrollArea(list).intersect(clip);
            canvas.clipRect(EffectsPaint.rect(pageClip), true);
            List<EffectGridMotion.Tile> targets = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                double y = top + (i / columns) * pitch;
                if (y >= list.bottom()) break;
                if (y + pitch <= list.y()) continue;
                Box cell = new Box(list.x() + (i % columns) * step, y, step - 8, pitch - 8);
                targets.add(new EffectGridMotion.Tile(rows.get(i), cell));
            }
            drawEffectTiles(canvas, view, targets, -1, null, live);
            if (rows.isEmpty()) painter.centered(canvas, EffectsTypography.label(),
                    view.query.isBlank() ? "这个分类暂无效果器" : "没有匹配的效果器", list, MUTED);
            if (live) {
                scroll.bounds(lines * pitch, list.height(), now);
                scrollThumb(canvas, "content.scroll", layout.scrollArea(list), scroll);
            }
        } finally {
            pageClip = clip;
            canvas.restoreToCount(saved);
        }
    }

    private static Icon categoryIcon(ViperWorkbenchCatalog.Category category) {
        return switch (category) {
            case TONE -> Icon.EQ;
            case COMMON -> Icon.EFFECTS;
            case BASS -> Icon.BASS;
            case SPACE -> Icon.ROOM;
            case ENABLED -> Icon.POWER;
            case DYNAMICS -> Icon.COMPRESSOR;
            case DEVICE -> Icon.SPEAKER;
        };
    }

    private EffectState effectState(ViperPresetEditor draft, int group, boolean on) {
        return EffectState.describe(draft, group, on, enabled, active != null, edits, palette);
    }

    private void toggleEffect(int group, int enable, Box anchor) {
        String key = editor.groupKey(group);
        boolean next = !editor.getBoolean(group, enable, false);
        String field = EffectState.resourceField(key);
        if (next && field != null) {
            int index = editor.fieldIndex(group, field);
            if (editor.getString(group, index, "").isBlank()) {
                List<String> options = "kernelFile".equals(field) ? kernels : ddc;
                if (options.isEmpty()) {
                    chooseEffect(group);
                    message("请先添加资源文件，再刷新列表", NoticeTone.INFO);
                } else {
                    openFileOptions(group, index, options, anchor);
                }
                return;
            }
        }
        if (next && "reverb".equals(key) && EffectState.silentMix(editor, group)) {
            confirm("使用轻混响？", "当前原声和回响都是 0%，直接开启会静音。将干声设为 50%、湿声设为 10% 并开启混响。",
                    () -> edit(() -> {
                        editor.setNumberQuiet(group, editor.fieldIndex(group, "dry"), 0.5);
                        editor.setNumberQuiet(group, editor.fieldIndex(group, "wet"), 0.1);
                        editor.setBooleanQuiet(group, enable, true);
                    }));
            return;
        }
        edit(() -> editor.setBooleanQuiet(group, enable, next));
    }

    private record Cover(View view, Box box, Box plot, int enable, boolean on, EffectState state,
                         String key, String title, String note, double noteY, double statusY) {}

    /** 长提示放不下时使用可滚动的横幅，不能裁掉警告。 */
    private Cover measureCover(View view, Box box) {
        ViperPresetEditor draft = view.editor;
        int group = view.group, enable = draft.fieldIndex(group, "enable");
        String key = draft.groupKey(group);
        boolean on = enable < 0 || draft.getBoolean(group, enable, false);
        EffectState state = effectState(draft, group, on);
        String title = draft.groupDisplayName(group), note = ViperWorkbenchCatalog.description(key);
        double width = box.width() - 38;
        var headingFont = EffectsTypography.heading();
        var caption = EffectsTypography.caption();
        double titleH = painter.lines(headingFont, title, width).length * painter.lineHeight(headingFont);
        double statusH = painter.lines(caption, state.label(), width - 15).length * painter.lineHeight(caption);
        double statusY = box.bottom() - statusH - 19;
        double noteH = painter.lines(caption, note, width).length * painter.lineHeight(caption);
        double noteY = statusY - 31 - noteH, chartY = box.y() + 73 + titleH;
        double chartH = noteY - chartY - 22;
        if (chartH < 48) return null;
        return new Cover(view, box, new Box(box.x() + 19, chartY, width, chartH),
                enable, on, state, key, title, note, noteY, statusY);
    }

    /** 固定封面与开关只绘制一次，字和参数交接时波形直接从上帧的轮廓继续。 */
    private void drawEffectCover(Canvas canvas, Cover cover, double progress, double shift, boolean live) {
        Box box = cover.box;
        double amount = selected("cover.enabled", cover.on);
        double enter = reducedMotion || !live ? 1 : pageOpacity.value(now);
        int base = EffectsPaint.mix(CONTAINER, PRIMARY, .066 + .048 * amount);
        painter.round(canvas, box, 17, base);
        painter.outline(canvas, box.inset(.5), 16.5, 1, alpha(PRIMARY, .13 + .09 * amount));
        drawProcessorArt(canvas, cover.view, cover.plot, box.y(), amount, enter, live);
        boolean same = false;
        if (live) {
            for (Departure layer : oldDetails) {
                if (layer.view.group == cover.view.group) { same = true; continue; }
                Cover old = measureCover(layer.view, box);
                if (old != null) drawCoverLabels(canvas, old, layer.opacity.value(now), layer.offset.value(now));
            }
        }
        drawCoverLabels(canvas, cover, same ? 1 : progress, same ? 0 : shift);
        if (cover.enable >= 0) groupToggle(canvas, "detail.enable." + cover.key,
                new Box(box.right() - 64, box.y() + 12, 49, 34),
                cover.view.group, cover.key, cover.enable, cover.on, live);
    }

    private void drawCoverLabels(Canvas canvas, Cover cover, double opacity, double offset) {
        if (opacity <= .002) return;
        double dy = reducedMotion ? 0 : offset * .66;
        double left = cover.plot.x(), width = cover.plot.width(), y = cover.box.y() + dy;
        var caption = EffectsTypography.caption();
        painter.symbol(canvas, EffectsIcons.group(cover.key), new Box(left, y + 18, 22, 22),
                alpha(TEXT, opacity), alpha(PRIMARY, opacity), reducedMotion ? 0 : opacity * (cover.on ? 1 : .45));
        painter.text(canvas, EffectsTypography.captionStrong(), ViperWorkbenchCatalog.category(cover.key).title,
                left + 30, y + 29, width - 84, alpha(PRIMARY, opacity));
        painter.paragraph(canvas, EffectsTypography.heading(), cover.title, left, y + 55, width, alpha(TEXT, opacity));
        painter.paragraph(canvas, caption, cover.note, left, cover.noteY + dy, width,
                alpha(EffectsPaint.mix(MUTED, TEXT, .34), opacity));
        double line = cover.statusY + dy - 15;
        painter.line(canvas, left, line, left + width, line, 1, alpha(TEXT, .11 * opacity));
        int ink = alpha(cover.state.color(), opacity);
        painter.circle(canvas, left + 3, cover.statusY + dy + painter.lineHeight(caption) / 2, cover.on ? 3.25 : 2.8, ink);
        painter.paragraph(canvas, caption, cover.state.label(), left + 15, cover.statusY + dy, width - 15, ink);
    }

    private void drawProcessorArt(Canvas canvas, View view, Box plot, double origin, double amount, double enter, boolean live) {
        ViperPresetEditor draft = view.editor;
        int group = view.group;
        String key = draft.groupKey(group);
        Category category = ViperWorkbenchCatalog.category(key);
        double first = .62, second = .33;
        int found = 0;
        for (int i = 0; i < draft.fieldCount(group) && found < 2; i++) {
            ViperFieldKind kind = draft.fieldKind(group, i);
            if ((kind != ViperFieldKind.INT && kind != ViperFieldKind.FLOAT)
                    || !draft.fieldRanged(group, i) || draft.fieldUnused(group, i)) continue;
            double min = draft.fieldMin(group, i), range = draft.fieldMax(group, i) - min;
            if (!(range > 0)) continue;
            double value = (draft.getNumber(group, i, min) - min) / range;
            if (!Double.isFinite(value)) continue;
            String id = "field." + key + "." + draft.fieldKey(group, i);
            double level = display(id + ".art", Math.min(1, Math.max(0, value)), drag != null && drag.id.equals(id + ".slider"));
            if (found++ == 0) first = level;
            else second = level;
        }
        boolean adjusting = drag != null && (drag.id.startsWith("field.") || drag.id.startsWith("deq.") || drag.id.equals("eq.graph"));
        double lift = shape("cover.touch." + key, adjusting);
        if (live) {
            wave.begin(now, spatialTime(), adjusting);
            plot = wave.plot(plot, origin);
        }
        EffectsIllustrations.processor(canvas, painter, plot, palette,
                category, first, second + .23 * lift, amount, enter, live ? wave : null);
    }

    /** 单栏状态将图形压成横幅，把下方整行宽度留给滑条。 */
    private double groupIntro(Canvas canvas, View view, double top, boolean interactive) {
        ViperPresetEditor draft = view.editor;
        int group = view.group, enable = draft.fieldIndex(group, "enable");
        boolean on = enable < 0 || draft.getBoolean(group, enable, false);
        String key = draft.groupKey(group), title = draft.groupDisplayName(group);
        String hint = ViperWorkbenchCatalog.description(key);
        EffectState state = effectState(draft, group, on);
        var font = EffectsTypography.section();
        var caption = EffectsTypography.caption();
        double x = layout.viewport.x(), width = layout.viewport.width(), left = x + 16;
        double art = width >= 370 ? Math.min(180, width * .28) : 0;
        double titleWidth = width - 66 - (enable < 0 ? 0 : 54);
        double bodyWidth = width - 32 - art;
        double titleH = painter.lines(font, title, titleWidth).length * painter.lineHeight(font);
        double hintH = painter.lines(caption, hint, bodyWidth).length * painter.lineHeight(caption);
        double statusH = painter.lines(caption, state.label(), bodyWidth - 14).length * painter.lineHeight(caption);
        double amount = selected("group.state." + key, on);
        double hintY = top + Math.max(49, titleH + 25), statusY = hintY + hintH + 7;
        Box banner = new Box(x, top, width, statusY - top + statusH + 15);
        painter.round(canvas, banner, 15, EffectsPaint.mix(CONTAINER, PRIMARY, .06 + .045 * amount));
        painter.symbol(canvas, EffectsIcons.group(key), new Box(left, top + 14, 22, 22),
                TEXT, PRIMARY, reducedMotion ? 0 : amount);
        painter.paragraph(canvas, font, title, left + 31, top + 14, titleWidth, TEXT);
        if (enable >= 0) groupToggle(canvas, "detail.enable." + key,
                new Box(banner.right() - 61, top + 9, 48, 32), group, key, enable, on, interactive);
        painter.paragraph(canvas, caption, hint, left, hintY, bodyWidth, EffectsPaint.mix(MUTED, TEXT, .35));
        painter.circle(canvas, left + 3, statusY + painter.lineHeight(caption) * .5, 2.6, state.color());
        painter.paragraph(canvas, caption, state.label(), left + 14, statusY, bodyWidth - 14, state.color());
        if (art > 0) {
            Box plot = new Box(banner.right() - art, hintY, art - 18, banner.bottom() - hintY - 16);
            drawProcessorArt(canvas, view, plot, top, amount, reducedMotion ? 1 : detailProgress.value(now), interactive);
        }
        return banner.bottom() + 15;
    }

    private void drawGroup(Canvas canvas, View view, boolean interactive, boolean hasCover) {
        ViperPresetEditor draft = view.editor;
        int gi = view.group;
        String key = draft.groupKey(gi);
        double top = hasCover ? contentTop(view) : groupIntro(canvas, view, contentTop(view), interactive);
        double width = layout.viewport.width();
        boolean multiband = "multibandCompressor".equals(key);
        if (multiband) {
            int bandEnables = draft.fieldIndex(gi, "bandEnables");
            int bands = Math.max(1, Math.min(5, draft.getBooleanArray(gi, bandEnables).length));
            int activeArrayBand = Math.max(0, Math.min(bands - 1, view.arrayBand));
            if (interactive) arrayBand = activeArrayBand;
            painter.text(canvas, EffectsTypography.label(), "选择动态频段", layout.viewport.x(), top + 13, width, TEXT);
            top += 31;
            double cell = width / bands;
            for (int i = 0; i < bands; i++) {
                int next = i;
                chip(canvas, "mbc.band." + i, new Box(layout.viewport.x() + i * cell, top, cell - 7, 29), "频段 " + (i + 1), activeArrayBand == i,
                        () -> { finishDrag(true); arrayBand = next; }, interactive, pageClip);
            }
            top += 41;
        }
        int hidden = 0;
        boolean room = "jdspReverb".equals(key);
        boolean custom = room && draft.getBoolean(gi, draft.fieldIndex(gi, "custom"), false);
        for (int fi = 0; fi < draft.fieldCount(gi); fi++) {
            String field = draft.fieldKey(gi, fi);
            if ("enable".equals(field)) continue;
            // DSP 二选一读取。切换模式不丢弃另一套参数。
            if (room && custom && "preset".equals(field)) continue;
            if (room && !custom && !"preset".equals(field) && !"custom".equals(field)) continue;
            if (ViperWorkbenchCatalog.advanced(key, field) && !view.advanced) { hidden++; continue; }
            ViperFieldKind kind = draft.fieldKind(gi, fi);
            String id = "field." + key + "." + field;
            if (draft.fieldUnused(gi, fi) || kind == ViperFieldKind.NULLABLE_LONG) {
                top = readonly(canvas, draft.fieldDisplayName(gi, fi), ViperWorkbenchCatalog.fieldHint(key, field),
                        new Box(layout.viewport.x(), top, width, 55)) + 10;
            } else if (kind == ViperFieldKind.BOOL) {
                int f = fi;
                top = booleanRow(canvas, id, draft.fieldDisplayName(gi, fi), ViperWorkbenchCatalog.fieldHint(key, field),
                        new Box(layout.viewport.x(), top, width, 64), draft.getBoolean(gi, fi, false),
                        () -> {
                            if (room && "custom".equals(field)) beginDetailTransition(gi);
                            edit(() -> editor.setBooleanQuiet(gi, f, !editor.getBoolean(gi, f, false)));
                        }, interactive);
                top += 10;
            } else if (kind == ViperFieldKind.INT && draft.fieldIntChoices(gi, fi) != null) {
                top = choiceRow(canvas, draft, id, new Box(layout.viewport.x(), top, width, 67), gi, fi, interactive) + 10;
            } else if (kind == ViperFieldKind.INT || kind == ViperFieldKind.FLOAT) {
                if (!draft.fieldRanged(gi, fi)) {
                    top = readonly(canvas, draft.fieldDisplayName(gi, fi), "原始配置字段，未确认可用的调节范围",
                            new Box(layout.viewport.x(), top, width, 55)) + 10;
                } else top = numberRow(canvas, draft, id, draft.fieldDisplayName(gi, fi), ViperWorkbenchCatalog.fieldHint(key, field),
                        new Box(layout.viewport.x(), top, width, 80), gi, fi, -1, interactive) + 10;
            } else if (kind == ViperFieldKind.STRING) {
                int f = fi;
                List<String> options = "kernelFile".equals(field) ? kernels : "device".equals(field) ? ddc : List.of();
                String value = draft.getString(gi, fi, "");
                top = resourceRow(canvas, draft, gi, f, value, id, options, top, interactive);
                if (options.isEmpty()) {
                    String help = "kernelFile".equals(field) ? "将 .irs 或 .wav 文件放入 config/muonium/viper/kernels/ 后刷新。"
                            : "将 .vdc 文件放入 config/muonium/viper/ddc/ 后刷新。";
                    top = readonly(canvas, "目录中暂无文件", help, new Box(layout.viewport.x(), top, width, 55)) + 10;
                }
            } else if (kind.isArray()) {
                if (multiband && !"crossovers".equals(field)) {
                    int f = fi, band = view.arrayBand;
                    if (kind == ViperFieldKind.BOOL_ARRAY) {
                        boolean[] values = draft.getBooleanArray(gi, fi);
                        if (band >= values.length) {
                            top = readonly(canvas, draft.fieldDisplayName(gi, fi), "此方案未提供该频段的值，恢复字段默认可补齐",
                                    new Box(layout.viewport.x(), top, width, 55)) + 10;
                        } else {
                            top = booleanRow(canvas, id, draft.fieldDisplayName(gi, fi) + " · 频段 " + (band + 1), ViperWorkbenchCatalog.fieldHint(key, field),
                                    new Box(layout.viewport.x(), top, width, 64), values[band],
                                    () -> edit(() -> editor.setBooleanArrayElementQuiet(gi, f, band, !editor.getBooleanArray(gi, f)[band])), interactive) + 10;
                        }
                    } else {
                        double[] values = draft.getArray(gi, fi);
                        if (band >= values.length) {
                            top = readonly(canvas, draft.fieldDisplayName(gi, fi), "此方案未提供该频段的值，恢复字段默认可补齐",
                                    new Box(layout.viewport.x(), top, width, 55)) + 10;
                        } else top = numberRow(canvas, draft, id, draft.fieldDisplayName(gi, fi) + " · 频段 " + (band + 1), ViperWorkbenchCatalog.fieldHint(key, field),
                                new Box(layout.viewport.x(), top, width, 80), gi, fi, band, interactive) + 10;
                    }
                } else {
                    double[] values = draft.getArray(gi, fi);
                    for (int index = 0; index < values.length; index++) top = numberRow(canvas, draft, id + "." + index,
                            draft.fieldDisplayName(gi, fi) + " " + (index + 1), ViperWorkbenchCatalog.fieldHint(key, field),
                            new Box(layout.viewport.x(), top, width, 80), gi, fi, index, interactive) + 10;
                }
            }
        }
        if (hidden > 0 || (view.advanced && (!room || custom))) {
            button(canvas, "detail.advanced", new Box(layout.viewport.x(), top, width, 33), view.advanced ? "收起高级参数" : "展开高级参数（" + hidden + "）", Icon.CHEVRON,
                    () -> {
                        finishDrag(true);
                        beginDetailTransition(gi);
                        advanced = !advanced;
                        hits.clear();
                    }, interactive, false, pageClip);
            top += 46;
        }
        double half = Math.min(hasCover ? 146 : width, (width - 8) / 2);
        double start = hasCover ? layout.viewport.right() - 2 * half - 8 : layout.viewport.x();
        button(canvas, "detail.reset", new Box(start, top, half, 33), "恢复本组默认", Icon.REFRESH,
                () -> confirm("恢复效果器默认", "仅重置「" + draft.groupDisplayName(gi) + "」的已知字段，其他效果和未知扩展字段保留。", () -> edit(() -> editor.resetGroupQuiet(gi))), interactive && !busy, false, pageClip);
        button(canvas, "detail.saveAs", new Box(start + half + 8, top, half, 33), "保存副本", Icon.COPY,
                this::openSaveAs, interactive && !busy, false, pageClip);
        contentBounds(canvas, top + (hasCover ? 33 : 44) - contentTop(view), interactive);
    }

    private double resourceRow(Canvas canvas, ViperPresetEditor draft, int group, int field, String value,
                               String id, List<String> options, double top, boolean live) {
        double width = layout.viewport.width(), x = layout.viewport.x();
        String hint = ViperWorkbenchCatalog.fieldHint(draft.groupKey(group), draft.fieldKey(group, field));
        boolean wide = wideParameters(width);
        double chooseWidth = wide ? Math.min(282, width * .56) : width - 64;
        double textWidth = wide ? width - chooseWidth - 56 : width - 32;
        double hintWidth = wide ? width - 4 : width - 32;
        double textHeight = 36 + painter.lines(EffectsTypography.caption(), hint, hintWidth).length
                * painter.lineHeight(EffectsTypography.caption());
        double height = textHeight + (wide ? 16 : 51);
        Box row = new Box(x, top, width, height);
        if (!wide) painter.round(canvas, row, 12, CONTAINER);
        double left = x + (wide ? 2 : 15);
        painter.text(canvas, EffectsTypography.label(), draft.fieldDisplayName(group, field), left, top + 18, textWidth, TEXT);
        painter.paragraph(canvas, EffectsTypography.caption(), hint, left, top + 35, hintWidth, MUTED);
        double cy = wide ? top + 17 : row.bottom() - 27;
        Box choose = new Box(wide ? row.right() - 37 - chooseWidth : left, cy - 16, chooseWidth, 32);
        button(canvas, id, choose, value.isBlank() ? "选择文件并开启" : value, value.isBlank() ? Icon.IMPORT : Icon.CHEVRON,
                () -> openFileOptions(group, field, options, choose), live && !busy && (!options.isEmpty() || !value.isBlank()), false, pageClip);
        iconButton(canvas, id + ".refresh", new Box(row.right() - (wide ? 32 : 43), cy - 16, 32, 32), Icon.REFRESH,
                this::refreshResources, live && !busy && edits.error() == null, false, pageClip);
        if (wide) parameterRule(canvas, row);
        return row.bottom() + (wide ? 11 : 7);
    }

    private static boolean wideParameters(double width) { return width >= 396; }

    private void parameterRule(Canvas canvas, Box row) {
        painter.line(canvas, row.x() + 2, row.bottom(), row.right() - 2, row.bottom(), 1, alpha(TEXT, .1));
    }

    private double booleanRow(Canvas canvas, String id, String title, String hint, Box row, boolean value, Runnable action, boolean interactive) {
        double titleHeight = painter.lines(EffectsTypography.label(), title, row.width() - 90).length
                * painter.lineHeight(EffectsTypography.label());
        double hintHeight = painter.lines(EffectsTypography.caption(), hint, row.width() - 90).length
                * painter.lineHeight(EffectsTypography.caption());
        boolean wide = wideParameters(row.width());
        boolean tight = wide && layout.viewport.height() < 420;
        double height = tight ? 15 + titleHeight + hintHeight : Math.max(row.height(), 29 + titleHeight + hintHeight);
        Box actual = new Box(row.x(), row.y(), row.width(), height);
        if (wide) parameterRule(canvas, actual);
        else painter.round(canvas, actual, 16, CONTAINER);
        double left = actual.x() + (wide ? 2 : 16);
        painter.paragraph(canvas, EffectsTypography.label(), title, left, actual.y() + (tight ? 5 : 12), actual.width() - 90, TEXT);
        painter.paragraph(canvas, EffectsTypography.caption(), hint, left, actual.y() + (tight ? 8 : 17) + titleHeight, actual.width() - 90, MUTED);
        toggle(canvas, id, new Box(actual.right() - (wide ? 48 : 63), actual.centerY() - 15, 45, 30), value, action, interactive && !busy, pageClip);
        return actual.bottom();
    }

    private double readonly(Canvas canvas, String title, String hint, Box row) {
        double titleHeight = painter.lines(EffectsTypography.label(), title, row.width() - 32).length
                * painter.lineHeight(EffectsTypography.label());
        double hintHeight = painter.lines(EffectsTypography.caption(), hint, row.width() - 32).length
                * painter.lineHeight(EffectsTypography.caption());
        Box actual = new Box(row.x(), row.y(), row.width(), Math.max(row.height(), 26 + titleHeight + hintHeight));
        painter.round(canvas, actual, 16, SURFACE);
        painter.paragraph(canvas, EffectsTypography.label(), title, actual.x() + 16, actual.y() + 12, actual.width() - 32, TEXT);
        painter.paragraph(canvas, EffectsTypography.caption(), hint, actual.x() + 16, actual.y() + 17 + titleHeight, actual.width() - 32, MUTED);
        return actual.bottom();
    }

    private double choiceRow(Canvas canvas, ViperPresetEditor draft, String id, Box row, int gi, int fi, boolean interactive) {
        String group = draft.groupKey(gi), key = draft.fieldKey(gi, fi);
        String title = draft.fieldDisplayName(gi, fi);
        int value = draft.getInt(gi, fi, 0);
        String name = draft.fieldIntChoiceName(gi, fi, value);
        if (name == null) name = switch (group + "." + key) {
            case "bass.mode", "bassMono.mode" -> value == 0 ? "自然低音" : value == 1 ? "Pure Bass+" : "低音炮";
            case "clarity.mode" -> value == 0 ? "自然" : value == 1 ? "Ozone" : "XHiFi";
            case "analogX.mode" -> value == 0 ? "轻度染色" : value == 1 ? "中度染色" : "强烈染色";
            default -> "档位 " + value;
        };
        if (wideParameters(row.width())) {
            double width = Math.min(266, row.width() * .53);
            double titleW = row.width() - width - 17;
            double height = Math.max(47, 21 + painter.lines(EffectsTypography.label(), title, titleW).length
                    * painter.lineHeight(EffectsTypography.label()));
            Box control = new Box(row.right() - width, row.y(), width, 32);
            painter.paragraph(canvas, EffectsTypography.label(), title, row.x() + 2, row.y() + 7, titleW, TEXT);
            button(canvas, id, control, name, Icon.CHEVRON, () -> openChoices(draft, gi, fi, control),
                    interactive && !busy, false, pageClip);
            parameterRule(canvas, new Box(row.x(), row.y(), row.width(), height));
            return row.y() + height;
        }
        painter.round(canvas, row, 16, CONTAINER);
        painter.text(canvas, EffectsTypography.label(), title, row.x() + 16, row.y() + 19, row.width() - 32, TEXT);
        button(canvas, id, new Box(row.x() + 14, row.y() + 32, row.width() - 28, 27), name, Icon.CHEVRON,
                () -> openChoices(draft, gi, fi, row), interactive && !busy, false, pageClip);
        return row.bottom();
    }

    private void openChoices(ViperPresetEditor draft, int gi, int fi, Box anchor) {
        finishDrag(true);
        menu = new ArrayList<>();
        int current = draft.getInt(gi, fi, 0);
        for (int value : draft.fieldIntChoices(gi, fi)) {
            String name = draft.fieldIntChoiceName(gi, fi, value);
            if (name == null) name = "档位 " + value;
            menu.add(new MenuItem(name, value == current ? Icon.CHECK : null, false, () -> edit(() -> editor.setNumberQuiet(gi, fi, value))));
        }
        openMenu(anchor);
    }

    private void refreshResources() {
        ViperPresetEditor snapshot = editor.copy();
        stateJob(() -> {
            ViperRuntime.refreshResources();
            return List.of(snapshot.kernelFiles(), snapshot.ddcDevices());
        }, files -> {
            kernels = List.copyOf(files.get(0));
            ddc = List.copyOf(files.get(1));
        }, "资源列表已刷新");
    }

    private void openFileOptions(int gi, int fi, List<String> options, Box anchor) {
        finishDrag(true);
        menu = new ArrayList<>();
        String current = editor.getString(gi, fi, "");
        int enable = editor.fieldIndex(gi, "enable");
        boolean on = editor.getBoolean(gi, enable, false);
        if (!current.isBlank()) menu.add(new MenuItem("清除文件并关闭效果", null, false, () -> edit(() -> {
            editor.setStringQuiet(gi, fi, "");
            editor.setBooleanQuiet(gi, enable, false);
        })));
        for (String file : options) menu.add(new MenuItem(on ? file : "选用并开启 · " + file,
                file.equals(current) ? Icon.CHECK : null, false, () -> edit(() -> {
                    editor.setStringQuiet(gi, fi, file);
                    editor.setBooleanQuiet(gi, enable, true);
                })));
        openMenu(anchor);
    }

    private double numberRow(Canvas canvas, ViperPresetEditor draft, String id, String title, String hint, Box row,
                             int gi, int fi, int index, boolean interactive) {
        String group = draft.groupKey(gi), field = draft.fieldKey(gi, fi), unit = ViperWorkbenchCatalog.unit(group, field);
        double raw = index < 0 ? draft.getNumber(gi, fi, 0) : draft.getArray(gi, fi)[index];
        double minRaw = draft.fieldMin(gi, fi), maxRaw = draft.fieldMax(gi, fi);
        if (index >= 0 && "multibandCompressor".equals(group) && "crossovers".equals(field)) {
            double[] frequencies = draft.getArray(gi, fi);
            if (index > 0) minRaw = Math.max(minRaw, frequencies[index - 1] + 1);
            if (index + 1 < frequencies.length) maxRaw = Math.min(maxRaw, frequencies[index + 1] - 1);
        }
        if (!Double.isFinite(raw) || minRaw > maxRaw) {
            return readonly(canvas, title, "参数布局无效，恢复字段或本组默认值后再编辑", row);
        }
        double a = ViperWorkbenchCatalog.toDisplay(group, field, minRaw), b = ViperWorkbenchCatalog.toDisplay(group, field, maxRaw);
        double min = Math.min(a, b), max = Math.max(a, b), value = ViperWorkbenchCatalog.toDisplay(group, field, raw);
        boolean integer = draft.fieldKind(gi, fi) == ViperFieldKind.INT || draft.fieldKind(gi, fi) == ViperFieldKind.INT_ARRAY;
        DoubleConsumer write = display -> {
            double stored = ViperWorkbenchCatalog.fromDisplay(group, field, display);
            if (index < 0) editor.setNumberQuiet(gi, fi, stored);
            else {
                if ("multibandCompressor".equals(group) && "crossovers".equals(field)) {
                    double[] values = editor.getArray(gi, fi);
                    if (index > 0 && stored <= values[index - 1] || index + 1 < values.length && stored >= values[index + 1]) throw new IllegalArgumentException("分频点必须严格递增");
                }
                editor.setArrayElementQuiet(gi, fi, index, stored);
            }
        };
        Numeric number = new Numeric(title, unit, min, max, integer, () -> {
            double stored = index < 0 ? editor.getNumber(gi, fi, 0) : editor.getArray(gi, fi)[index];
            return ViperWorkbenchCatalog.toDisplay(group, field, stored);
        }, write);
        final boolean editable = interactive && !busy;
        boolean adjusting = drag != null && drag.id.equals(id + ".slider");
        double shown = display(id + ".readout", value, adjusting);
        String displayValue = format(shown, integer) + (unit.isBlank() ? "" : " " + unit);
        if (wideParameters(row.width())) {
            return parameterNumber(canvas, id, title, hint, row, displayValue, value, number,
                    ViperWorkbenchCatalog.logarithmic(group, field), () -> edit(() -> editor.resetFieldQuiet(gi, fi)), editable);
        }
        double valueWidth = Math.max(102, EffectsTypography.label().getStringWidthD(displayValue) + 30);
        double titleWidth = EffectsTypography.label().getStringWidthD(title);
        boolean stacked = row.width() < 420 || titleWidth + valueWidth + 62 > row.width();
        valueWidth = Math.min(valueWidth, Math.max(1, row.width() - 56));
        double titleSpace = stacked ? row.width() - 60 : row.width() - valueWidth - 62;
        double titleHeight = painter.lines(EffectsTypography.label(), title, titleSpace).length
                * painter.lineHeight(EffectsTypography.label());
        double hintTop = 16 + titleHeight;
        double hintHeight = painter.lines(EffectsTypography.caption(), hint, row.width() - 32).length
                * painter.lineHeight(EffectsTypography.caption());
        double valueTop = stacked ? hintTop + hintHeight + 7 : 5;
        double trackTop = stacked ? valueTop + 35 : Math.max(52, hintTop + hintHeight + 9);
        double height = Math.max(row.height(), trackTop + 32);
        Box actual = new Box(row.x(), row.y(), row.width(), height);
        painter.round(canvas, actual, 16, CONTAINER);
        painter.paragraph(canvas, EffectsTypography.label(), title, actual.x() + 16, actual.y() + 10, titleSpace, TEXT);
        Box valueBox = new Box(actual.right() - valueWidth - 39, actual.y() + valueTop, valueWidth, 27);
        button(canvas, id + ".value", valueBox, displayValue, null,
                () -> openNumber(number), editable, false, pageClip);
        iconButton(canvas, id + ".reset", new Box(actual.right() - 34, actual.y() + 4, 27, 27), Icon.REFRESH,
                () -> edit(() -> editor.resetFieldQuiet(gi, fi)), editable, false, pageClip);
        painter.paragraph(canvas, EffectsTypography.caption(), hint, actual.x() + 16, actual.y() + hintTop, actual.width() - 32, MUTED);
        Box track = new Box(actual.x() + 16, actual.y() + trackTop, actual.width() - 32, 23);
        slider(canvas, id + ".slider", track, value, min, max, ViperWorkbenchCatalog.logarithmic(group, field), write, editable);
        return actual.bottom();
    }

    private double parameterNumber(Canvas canvas, String id, String title, String hint, Box row, String text,
                                double value, Numeric number, boolean log, Runnable reset, boolean live) {
        double width = row.width();
        double valueWidth = Math.min(width * .42, Math.max(84, EffectsTypography.label().getStringWidthD(text) + 24));
        double valueX = row.right() - valueWidth - (reset == null ? 0 : 35);
        double labelWidth = valueX - row.x() - 14;
        double titleHeight = painter.paragraph(canvas, EffectsTypography.label(), title,
                row.x() + 2, row.y() + 7, labelWidth, TEXT);
        Box valueBox = new Box(valueX, row.y() + 1, valueWidth, 30);
        button(canvas, id + ".value", valueBox, text, null, () -> openNumber(number), live, false, pageClip);
        if (reset != null) iconButton(canvas, id + ".reset", new Box(row.right() - 31, row.y() + 1, 31, 30),
                Icon.REFRESH, reset, live, false, pageClip);
        boolean tight = layout.viewport.height() < 420;
        double hintTop = row.y() + Math.max(tight ? 32 : 34, titleHeight + (tight ? 9 : 12));
        double hintHeight = painter.paragraph(canvas, EffectsTypography.caption(), hint, row.x() + 2, hintTop, width - 4, MUTED);
        Box track = new Box(row.x() + 9, hintTop + hintHeight + (tight ? 3 : 6), width - 18, tight ? 27 : 29);
        slider(canvas, reset == null ? id : id + ".slider", track, value, number.min, number.max, log, number.write, live);
        double bottom = track.bottom() + (tight ? 7 : 11);
        parameterRule(canvas, new Box(row.x(), row.y(), width, bottom - row.y()));
        return bottom;
    }

    private void slider(Canvas canvas, String id, Box box, double value, double min, double max, boolean logarithmic,
                        DoubleConsumer write, boolean interactive) {
        boolean log = logarithmic && min > 0 && max > min;
        double t = log ? Math.log(Math.max(min, value) / min) / Math.log(max / min) : (value - min) / Math.max(1e-9, max - min);
        t = Math.max(0, Math.min(1, t));
        boolean adjusting = drag != null && id.equals(drag.id);
        double h = hover(id, box, interactive && !busy);
        double active = Math.max(0, Math.min(1, shape(id + ".engaged", adjusting)));
        double x = box.x() + display(id, t, adjusting) * box.width();
        double cy = box.centerY(), thickness = 4.5 + h + active;
        if (id.startsWith("field.") || id.startsWith("deq.")) {
            painter.parameterTrack(canvas, box, x, h, active);
        } else {
            painter.round(canvas, new Box(box.x(), cy - thickness * .5, box.width(), thickness), 4, EffectsPaint.mix(HIGH, TEXT, .09));
            painter.round(canvas, new Box(box.x(), cy - thickness * .5, x - box.x(), thickness), 4, TEXT);
            painter.circle(canvas, x, cy, 10 + active * 2, alpha(TEXT, h * .09 + active * .075));
            painter.circle(canvas, x, cy, 5.5 + h + active, TEXT);
        }
        addHit(id, box, pageClip, () -> { }, pct -> write.accept(log ? min * Math.pow(max / min, pct) : min + (max - min) * pct),
                false, false, null, interactive && !busy);
    }

    private static String format(double value, boolean integer) {
        if (integer) return Long.toString(Math.round(value));
        return String.format(Locale.ROOT, Math.abs(value) >= 100 ? "%.0f" : Math.abs(value) >= 10 ? "%.1f" : "%.2f", value);
    }

    private void menuSafeDynamicEnable(Canvas canvas, String id, Box box, boolean on, boolean interactive) {
        toggle(canvas, id, box, on, () -> edit(() -> new ViperDynamicEqModel(editor).setEnabledQuiet(!on)), interactive && !busy, pageClip);
    }

    private void drawDynamicEq(Canvas canvas, View view, boolean interactive, boolean hasCover) {
        ViperDynamicEqModel model;
        try { model = new ViperDynamicEqModel(view.editor); }
        catch (IllegalArgumentException invalid) {
            double top = contentTop(view);
            section(canvas, "动态 EQ 参数布局无法安全编辑", errorMessage(invalid), top, layout.viewport.width());
            button(canvas, "deq.recover", new Box(layout.viewport.x(), top + 55, 200, 34), "恢复动态 EQ 默认值", Icon.REFRESH,
                    () -> confirm("恢复动态 EQ", "将恢复频段数和完整参数数组。仅修改此效果器，其他效果保留。", () -> edit(() -> editor.resetGroupQuiet(view.group))), interactive && !busy, false, pageClip);
            contentBounds(canvas, 112, interactive);
            return;
        }
        int count = model.bandCount();
        double top = hasCover ? contentTop(view) : groupIntro(canvas, view, contentTop(view), interactive);
        double width = layout.viewport.width();
        painter.text(canvas, EffectsTypography.label(), "动态频段 · " + count + " 段", layout.viewport.x(), top + 14, width - 110, TEXT);
        button(canvas, "deq.count", new Box(layout.viewport.right() - 103, top, 103, 28), "修改段数", Icon.CHEVRON,
                () -> {
                    menu = new ArrayList<>();
                    for (int i = 1; i <= 10; i++) {
                        int next = i;
                        menu.add(new MenuItem(i + " 个频段", i == count ? Icon.CHECK : null, false,
                                () -> edit(() -> new ViperDynamicEqModel(editor).setBandCountQuiet(next))));
                    }
                    openMenu(new Box(layout.viewport.right() - 103, layout.viewport.y(), 103, 28));
                }, interactive && !busy, false, pageClip);
        top += 40;
        int activeDynamicBand = Math.max(0, Math.min(Math.max(0, count - 1), view.dynamicBand));
        if (interactive) dynamicBand = activeDynamicBand;
        int columns = Math.max(3, Math.min(10, (int) (width / 61)));
        for (int i = 0; i < count; i++) {
            int band = i;
            chip(canvas, "deq.band." + i, new Box(layout.viewport.x() + (i % columns) * width / columns, top + (i / columns) * 37, width / columns - 7, 29),
                    "段 " + (i + 1), i == activeDynamicBand, () -> { finishDrag(true); dynamicBand = band; }, interactive, pageClip);
        }
        top += ((count + columns - 1) / columns) * 37 + 12;
        if (count <= 0) {
            readonly(canvas, "此方案没有活动动态频段", "选择 1–10 段后生成完整的安全参数数组", new Box(layout.viewport.x(), top, width, 68));
            contentBounds(canvas, top + 80 - contentTop(view), interactive);
            return;
        }
        int band = activeDynamicBand;
        String[] fields = {"freqs", "qs", "gains", "thresholds", "attacks", "releases"};
        String[] titles = {"中心频率", "Q / Shelf 坡度", "目标增益", "输入 RMS 门限", "启动时间", "释放时间"};
        double[] mins = {20, .5, -12, -80, 1, 10}, maxs = {20000, model.filterType(band) == 0 ? 8 : 1, 12, 0, 100, 500};
        Box types = new Box(layout.viewport.x(), top, width, 66);
        painter.round(canvas, types, 16, CONTAINER);
        painter.text(canvas, EffectsTypography.label(), "滤波类型", types.x() + 16, types.y() + 18, width - 32, TEXT);
        String[] labels = {"Peak", "Low shelf", "High shelf"};
        for (int i = 0; i < 3; i++) {
            int next = i;
            chip(canvas, "deq.type." + i, new Box(types.x() + 12 + i * (width - 24) / 3, types.y() + 31, (width - 24) / 3 - 6, 27),
                    labels[i], model.filterType(band) == i, () -> edit(() -> new ViperDynamicEqModel(editor).setFilterTypeQuiet(band, next)), interactive && !busy, pageClip);
        }
        top += 77;
        for (int i = 0; i < fields.length; i++) {
            String field = fields[i], title = titles[i], unit = ViperWorkbenchCatalog.unit("dynamicEq", field);
            double min = mins[i], max = maxs[i], value = model.value(field, band);
            DoubleConsumer write = v -> new ViperDynamicEqModel(editor).setValueQuiet(field, band, v);
            Numeric number = new Numeric(title, unit, min, max, "freqs".equals(field), () -> new ViperDynamicEqModel(editor).value(field, band), write);
            String hint = ViperWorkbenchCatalog.fieldHint("dynamicEq", field);
            boolean adjusting = drag != null && drag.id.equals("deq." + field);
            double shown = display("deq." + field + ".readout", value, adjusting);
            String valueText = format(shown, "freqs".equals(field)) + (unit.isBlank() ? "" : " " + unit);
            if (wideParameters(width)) {
                top = parameterNumber(canvas, "deq." + field, title, hint, new Box(layout.viewport.x(), top, width, 0),
                        valueText, value, number, "freqs".equals(field), null, interactive && !busy) + 8;
                continue;
            }
            double valueWidth = Math.min(width - 32, Math.max(112, EffectsTypography.label().getStringWidthD(valueText) + 30));
            boolean stacked = width < 420 || EffectsTypography.label().getStringWidthD(title) + valueWidth + 48 > width;
            double hintHeight = painter.lines(EffectsTypography.caption(), hint, width - 32).length
                    * painter.lineHeight(EffectsTypography.caption());
            double valueTop = stacked ? 39 + hintHeight : 5;
            double trackTop = stacked ? valueTop + 36 : Math.max(55, 42 + hintHeight);
            Box row = new Box(layout.viewport.x(), top, width, Math.max(79, trackTop + 32));
            painter.round(canvas, row, 16, CONTAINER);
            painter.text(canvas, EffectsTypography.label(), title, row.x() + 16, row.y() + 19,
                    stacked ? width - 32 : width - valueWidth - 48, TEXT);
            button(canvas, "deq." + field + ".value", new Box(row.right() - valueWidth - 16, row.y() + valueTop, valueWidth, 27), valueText, null,
                    () -> openNumber(number), interactive && !busy, false, pageClip);
            painter.paragraph(canvas, EffectsTypography.caption(), hint, row.x() + 16, row.y() + 32, width - 32, MUTED);
            slider(canvas, "deq." + field, new Box(row.x() + 16, row.y() + trackTop, width - 32, 22), value, min, max, "freqs".equals(field), write, interactive);
            top = row.bottom() + 10;
        }
        button(canvas, "deq.reset", new Box(layout.viewport.x(), top, width, 33), "恢复动态 EQ 默认值", Icon.REFRESH,
                () -> confirm("恢复动态 EQ", "将恢复频段数、所有频段数组及开关，其他效果保留。", () -> edit(() -> editor.resetGroupQuiet(view.group))), interactive && !busy, false, pageClip);
        contentBounds(canvas, top + 44 - contentTop(view), interactive);
    }

    private final PortableTracks tracks = PortableTracks.INSTANCE;
    private static final int[] TRACK_COLORS = {0xFF68D3C4, 0xFF91B8FF, 0xFFFF9FC6, 0xFFFFCA80, 0xFFBBA3FF, 0xFFA6E594};
    private final TrackMotion trackMotion = new TrackMotion();
    private int trackSelected;
    private TrackGesture trackGesture;

    private void drawTracks(Canvas canvas, View view, boolean live) {
        if (!PortablePlatform.SUPPORTED) {
            section(canvas, "此设备已禁用随身多音轨", "模型不会下载。ViPER 与场景声学仍可使用。", contentTop(view) + 14, layout.viewport.width());
            contentBounds(canvas, 110, live);
            return;
        }
        TrackField field = tracks.field();
        double y = contentTop(view), x = layout.viewport.x(), w = layout.viewport.width() - 6;
        boolean split = w >= 652;
        double column = split ? Math.min(494, w * .47) : w;
        double orbitWidth = split ? w - column - 16 : w;
        double height = split ? Math.min(558, Math.max(352, Math.min(orbitWidth + 46, layout.viewport.height() - 62)))
                : Math.max(278, Math.min(392, orbitWidth + 24));
        Box orbit = new Box(x, y, orbitWidth, height);
        drawOrbit(canvas, orbit, field, live);
        double left = x + w - column, top = split ? y : orbit.bottom() + 12;
        painter.text(canvas, EffectsTypography.label(), "空间预设", left, top + 13, column - 92, TEXT);
        button(canvas, "tracks.reset", new Box(left + column - 76, top, 76, 28),
                "重置", Icon.REFRESH, tracks::reset, live, false, pageClip);
        top += 36;
        int cell = 0;
        for (TrackField.Preset preset : TrackField.Preset.values()) {
            if (preset == TrackField.Preset.CUSTOM || !field.ai() && preset == TrackField.Preset.VOCAL) continue;
            double pitch = (column + 6) / 3;
            Box box = new Box(left + cell % 3 * pitch, top + cell / 3 * 37, pitch - 6, 31);
            chip(canvas, "tracks.preset." + preset, box, preset.label, field.preset == preset,
                    () -> tracks.preset(preset), live, pageClip);
            cell++;
        }
        top += 81;
        top = drawTrackSpeed(canvas, field, live, left, top, column);
        painter.text(canvas, EffectsTypography.label(), field.count() == 6 ? "六轨混音" : field.ai() ? "四轨混音" : "双声道预听",
                left, top + 12, column * .5, TEXT);
        painter.text(canvas, EffectsTypography.caption(), "点击分贝值归零", left + column - 96, top + 12, 96, MUTED);
        top = drawMixer(canvas, field, live, left, top + 30, column);
        if (!field.ai()) {
            String tip = tracks.six() ? "六轨会从伴奏中再分离吉他和钢琴。乐器较弱时会有串音，建议先独听。"
                    : "四轨包含人声、鼓组、贝斯和伴奏。无需下载即可试摆左右声道。";
            top += 10;
            top += painter.paragraph(canvas, EffectsTypography.caption(), tip, left, top, column, MUTED);
        }
        top = Math.max(orbit.bottom(), top) + 14;
        top = trackOption(canvas, "tracks.auto", "播放时自动分轨", "从当前歌曲开始，切歌和重启后继续生效。取消分轨只跳过本曲。",
                new Box(x, top, w, 56), tracks.automatic(), tracks::toggleAutomatic, live, true);
        top = trackOption(canvas, "tracks.next", "智能预分下一首", "自动分轨或世界舞台使用中，在曲尾提前处理下一首开头，缩短切歌等待。",
                new Box(x, top, w, 56), tracks.prefetchNext(), tracks::togglePrefetch, live, false) + 14;
        String hint = "六轨模型约 130 MiB · 智能混音和世界舞台共用。四轨可合并吉他与钢琴，兼容旧模型。"
                + "运行组件约 34 MiB，音频只在本机处理。";
        if (tracks.canClean()) {
            button(canvas, "tracks.clean", new Box(x, top, 186, 30), "清理旧四轨模型", Icon.DELETE,
                    () -> confirm("清理旧四轨模型？", "校验通过后将删除旧四轨权重，释放约 104 MiB。保留六轨、节拍模型和歌曲缓存。",
                            () -> stateJob(() -> { tracks.removeLegacy(); return true; }, ok -> tracks.cleaned(), "已清理旧四轨模型")),
                    live && !busy, false, pageClip);
            top += 38;
        }
        painter.paragraph(canvas, EffectsTypography.caption(), hint, x, top, w, MUTED);
        contentBounds(canvas, top - contentTop(view) + painter.lines(EffectsTypography.caption(), hint, w).length
                * painter.lineHeight(EffectsTypography.caption()) + 8, live);
    }

    private double trackOption(Canvas canvas, String id, String title, String hint, Box row, boolean on,
                               Runnable action, boolean live, boolean first) {
        double width = row.width() - 92;
        double height = Math.max(row.height(), 37 + painter.lines(EffectsTypography.caption(), hint, width).length
                * painter.lineHeight(EffectsTypography.caption()));
        Box face = new Box(row.x(), row.y(), row.width(), height);
        painter.round(canvas, face, 13, CONTAINER);
        painter.rect(canvas, new Box(row.x(), first ? face.bottom() - 13 : row.y(), row.width(), 13), CONTAINER);
        if (!first) painter.line(canvas, row.x() + 16, row.y(), row.right() - 16, row.y(), 1, alpha(TEXT, .065));
        painter.text(canvas, EffectsTypography.label(), title, row.x() + 16, row.y() + 19, width, TEXT);
        painter.paragraph(canvas, EffectsTypography.caption(), hint, row.x() + 16, row.y() + 28, width, MUTED);
        toggle(canvas, id, new Box(row.right() - 58, face.centerY() - 15, 48, 30), on, action,
                tracks.configured() && live && !busy, pageClip);
        return face.bottom();
    }

    private double drawTrackSpeed(Canvas canvas, TrackField field, boolean live, double left, double top, double width) {
        double reveal = reducedMotion ? field.moving() ? 1 : 0 : selected("tracks.motion", field.moving());
        if (reveal <= .001) return top;
        Box clip = new Box(left, top, width, 40 * reveal);
        int saved = canvas.saveLayerAlpha(EffectsPaint.rect(clip), (int) Math.round(255 * reveal));
        try {
            canvas.clipRect(EffectsPaint.rect(clip), true);
            painter.text(canvas, EffectsTypography.captionStrong(), "运动速度", left, top + 14, 72, MUTED);
            double step = (width - 74) / 3;
            for (int k = 0; k < 3; k++) {
                double speed = k == 0 ? .5 : k == 1 ? 1 : 2;
                chip(canvas, "tracks.speed." + k, new Box(left + 74 + k * step, top, step - 4, 28),
                        k == 0 ? "慢" : k == 1 ? "标准" : "快", field.speed == speed,
                        () -> tracks.speed(speed), live && field.moving() && reveal > .9, pageClip);
            }
        } finally { canvas.restoreToCount(saved); }
        return top + 40 * reveal;
    }

    private double drawMixer(Canvas canvas, TrackField field, boolean live, double left, double top, double width) {
        boolean tight = width < 303;
        double height = tight ? 76 : 48;
        Box mixer = new Box(left, top, width, field.count() * height + 2);
        painter.round(canvas, mixer, 13, CONTAINER);
        for (int i = 0; i < field.count(); i++) {
            int index = i;
            int tint = TRACK_COLORS[i];
            Box row = new Box(left + 4, top + i * height + 4, width - 8, height - 6);
            double cy = row.y() + 21;
            Box name = new Box(row.x(), row.y(), 58, 42);
            String selectId = "tracks.select." + i;
            double active = selected(selectId, i == trackSelected);
            double h = hover(selectId, name, live), p = press(selectId, live);
            double audible = selected("tracks.audible." + i, field.audible(i));
            if (i > 0) painter.line(canvas, left + 14, row.y() - 3, mixer.right() - 14, row.y() - 3, 1, alpha(TEXT, .055));
            painter.round(canvas, row.inset(p), 10, alpha(tint, active * .125 + h * .055 + p * .05));
            double level = reducedMotion ? 0 : Math.sqrt(tracks.meter(i)) * audible;
            painter.round(canvas, new Box(left + 12, cy - 11, 4, 22), 2, alpha(tint, .28));
            painter.round(canvas, new Box(left + 12, cy + 6 - level * 17, 4, 5 + level * 17), 2, EffectsPaint.mix(OUTLINE, tint, audible));
            painter.text(canvas, EffectsTypography.label(), field.name(i), left + 24 + h, cy, 38, EffectsPaint.mix(MUTED, TEXT, audible));
            addHit(selectId, name, pageClip, () -> trackSelected = index, null, false, false, null, live);
            double actionWidth = width >= 410 ? 76 : 54;
            double buttons = row.right() - 2 * (actionWidth + 4);
            double end = tight ? row.right() - 10 : buttons - 6;
            Box db = new Box(end - 55, cy - 15, 55, 30);
            String levelId = "tracks.level." + i;
            double length = (tight ? end : db.x() - 9) - (left + 70);
            Box slider = new Box(tight ? left + 15 : left + 70, tight ? row.bottom() - 29 : cy - 15,
                    tight ? width - 30 : length, 30);
            slider(canvas, levelId, slider, field.gain(i), -24, 6, false,
                    v -> { if (field.count() == tracks.field().count()) tracks.gain(index, v); }, live);
            String unity = "tracks.unity." + i;
            double gain = display(unity, field.gain(i), drag != null && drag.id.equals(levelId));
            valueLabel(canvas, unity, db, Math.round(gain) + " dB", live);
            addHit(unity, db, pageClip, () -> tracks.gain(index, 0), null, false, false, null, live);
            double start = tight ? left + 69 : buttons;
            mixButton(canvas, "tracks.solo." + i, new Box(start, cy - 14, actionWidth, 28), "独听", Icon.SOLO,
                    field.solo == i, () -> tracks.solo(index), tint, live);
            mixButton(canvas, "tracks.mute." + i, new Box(start + actionWidth + 4, cy - 14, actionWidth, 28), "静音", Icon.MUTE,
                    field.muted(i), () -> tracks.mute(index), tint, live);
        }
        return mixer.bottom();
    }

    private void mixButton(Canvas canvas, String id, Box box, String label, Icon icon, boolean on,
                           Runnable action, int tint, boolean live) {
        double h = hover(id, box, live), p = press(id, live), state = selected(id, on);
        Box face = box.inset(Math.max(0, p));
        painter.round(canvas, face, 9 + shape(id, on) * 2, EffectsPaint.mix(alpha(TEXT, .06 + h * .07), tint, state));
        painter.buttonLabel(canvas, EffectsTypography.captionStrong(), label, box.width() > 60 ? icon : null,
                face, EffectsPaint.mix(TEXT, 0xFF111218, state));
        addHit(id, box, pageClip, action, null, false, false, null, live);
    }

    private void valueLabel(Canvas canvas, String id, Box box, String text, boolean live) {
        double h = hover(id, box, live), p = press(id, live);
        painter.round(canvas, box.inset(Math.max(0, p)), 7, alpha(TEXT, h * .085 + p * .09));
        painter.centered(canvas, EffectsTypography.captionStrong(), text, box, EffectsPaint.mix(TEXT, PRIMARY, h));
    }

    private void drawOrbit(Canvas canvas, Box box, TrackField field, boolean live) {
        if (trackSelected >= field.count()) trackSelected = 0;
        double cx = box.centerX(), cy = box.centerY();
        double radius = Math.max(1, Math.min(box.width() - 94, box.height() - 112) / 2);
        int captured = trackGesture != null && trackGesture.start() == field ? trackGesture.index() : -1;
        trackMotion.sample(field, tracks.phase(), now, reducedMotion ? 0 : motionMs(410), captured);
        painter.round(canvas, box, 14, CONTAINER);
        double halo = radius + 28;
        for (int k = 10; k > 0; k--)
            painter.circle(canvas, cx, cy, halo * k / 10, alpha(TEXT, .007));
        for (int k = 0; k < 56; k++) {
            double angle = k * 2.399963;
            double distance = radius * Math.sqrt((k + 1) / 56.0);
            painter.circle(canvas, cx + Math.cos(angle) * distance, cy + Math.sin(angle) * distance,
                    k % 5 == 0 ? 1.3 : .75, alpha(TEXT, .14));
        }
        int light = TEXT;
        painter.circle(canvas, box.x() + 21, box.y() + 23, 3.6, EffectsPaint.mix(MUTED, GREEN, selected("tracks.live", tracks.enabled())));
        painter.text(canvas, EffectsTypography.captionStrong(), field.preset.label, box.x() + 33, box.y() + 23, 88, light);
        painter.text(canvas, EffectsTypography.captionStrong(), field.ai() ? "AI  /  0" + field.count() : "STEREO", box.right() - 76, box.y() + 23, 66, light);
        for (int j = 4; j > 0; j--) {
            double r = radius * j / 4;
            painter.circle(canvas, cx, cy, r, alpha(TEXT, .014));
            painter.outline(canvas, new Box(cx - r, cy - r, 2*r, 2*r), r, 1, alpha(light, .12));
        }
        for (int k = 0; k < 48; k++) {
            double angle = k * Math.PI / 24;
            double dx = Math.cos(angle), dy = Math.sin(angle), tick = k % 6 == 0 ? 10 : 5;
            painter.line(canvas, cx + dx * (radius + 2), cy + dy * (radius + 2),
                    cx + dx * (radius + tick), cy + dy * (radius + tick), 1.4, alpha(light, k % 6 == 0 ? .7 : .24));
        }
        painter.centered(canvas, EffectsTypography.caption(), "前", new Box(cx - 18, box.y() + 4, 36, 24), light);
        painter.centered(canvas, EffectsTypography.caption(), "后", new Box(cx - 18, box.bottom() - 23, 36, 20), light);
        painter.centered(canvas, EffectsTypography.caption(), "左", new Box(box.x(), cy - 12, 24, 24), light);
        painter.centered(canvas, EffectsTypography.caption(), "右", new Box(box.right() - 24, cy - 12, 24, 24), light);
        for (int i = 0; i < field.count(); i++) {
            double audible = selected("tracks.audible." + i, field.audible(i));
            painter.line(canvas, cx, cy, cx + trackMotion.x(i) * radius,
                    cy - trackMotion.y(i) * radius, 1, alpha(TRACK_COLORS[i], .35 * audible));
        }
        int focusColor = TRACK_COLORS[0];
        for (int i = 1; i < field.count(); i++) {
            focusColor = EffectsPaint.mix(focusColor, TRACK_COLORS[i], selected("tracks.focus." + i, trackSelected == i));
        }
        double fx = trackMotion.x(trackSelected), fy = trackMotion.y(trackSelected);
        double angle = Math.atan2(fx, fy);
        if (Math.hypot(fx, fy) > .05) {
            for (int k = -5; k <= 5; k++) {
                double dx = Math.sin(angle + k * .025), dy = -Math.cos(angle + k * .025);
                painter.line(canvas, cx + dx * (radius + 1), cy + dy * (radius + 1),
                        cx + dx * (radius + 10 - Math.abs(k)), cy + dy * (radius + 10 - Math.abs(k)),
                        1.6, alpha(focusColor, 1 - Math.abs(k) * .14));
            }
        }
        painter.circle(canvas, cx, cy, 26, alpha(focusColor, .11));
        painter.circle(canvas, cx, cy, 21, BACKGROUND);
        painter.outline(canvas, new Box(cx - 21, cy - 21, 42, 42), 21, 1.6, alpha(focusColor, .75));
        for (int side : new int[]{-1, 1})
            painter.round(canvas, new Box(cx + 13 * side - 1.6, cy - 5, 3.2, 10), 2, light);
        int focused = trackSelected;
        Box space = new Box(cx - radius, cy - radius, radius * 2, radius * 2);
        boolean empty = drag == null;
        double mx = mouseX - pageOffset.value(now);
        for (int i = 0; i < field.count(); i++) {
            if (Math.hypot(mx - cx - trackMotion.x(i) * radius, mouseY - cy + trackMotion.y(i) * radius) < 25) empty = false;
        }
        double preview = hover("tracks.space", space, live && empty);
        if (preview > .01 && empty && inside("tracks.space", space, mx, mouseY)) {
            painter.circle(canvas, mx, mouseY, 6 + 3 * preview, alpha(focusColor, .18 * preview));
            painter.circle(canvas, mx, mouseY, 2, alpha(focusColor, .9 * preview));
        }
        addHit("tracks.space", space, pageClip, () -> {
            if (tracks.field() == field) tracks.move(focused,
                    (mouseX - pageOffset.value(now) - cx) / radius, (cy - mouseY) / radius);
        }, null, false, false, null, live);
        painter.circle(canvas, cx, cy - 2, 7, light);
        painter.round(canvas, new Box(cx - 9, cy + 6, 18, 5), 3, light);
        painter.line(canvas, cx - 4, cy - 12, cx, cy - 16, 1.8, light);
        painter.line(canvas, cx, cy - 16, cx + 4, cy - 12, 1.8, light);
        for (int n = 0; n <= field.count(); n++) {
            if (n == trackSelected) continue;
            int i = n == field.count() ? trackSelected : n;
            String id = "tracks.node." + i;
            double right = trackMotion.x(i), front = trackMotion.y(i);
            double px = cx + right * radius, py = cy - front * radius;
            Box target = new Box(px - 25, py - 25, 50, 50);
            drawNode(canvas, id, field, i, target, live);
            addHit(id, target, pageClip, () -> {
                trackSelected = i;
                trackGesture = new TrackGesture(field, i, mouseX, mouseY, radius, right, front);
            }, ignored -> {}, false, true, null, live);
        }
        double right = fx, front = fy;
        String bearing = Math.max(Math.abs(right), Math.abs(front)) <= .12 ? "中心" : (right < -.12 ? "左" : right > .12 ? "右" : "")
                + (front > .12 ? "前" : front < -.12 ? "后" : "");
        int azimuth = (int) Math.round(Math.toDegrees(angle));
        String state = !field.audible(trackSelected) ? "静音" : field.solo == trackSelected ? "独听" : bearing;
        painter.text(canvas, EffectsTypography.captionStrong(), field.name(trackSelected) + "  /  " + state + "  "
                + (Math.abs(azimuth) > 0 && !bearing.equals("中心") ? Math.abs(azimuth) + "°" : ""),
                box.x() + 16, box.bottom() - 19, box.width() * .45, palette.trackLabel(focusColor));
        painter.text(canvas, EffectsTypography.caption(), "距离  " + Math.round(100 * Math.hypot(right, front)) + "%",
                box.right() - 88, box.bottom() - 19, 80, light);
    }

    private void drawNode(Canvas canvas, String id, TrackField field, int i, Box box, boolean live) {
        double px = box.centerX(), py = box.centerY();
        double active = selected("tracks.select." + i, trackSelected == i);
        double audible = selected("tracks.audible." + i, field.audible(i));
        double beat = reducedMotion ? 0 : tracks.meter(i);
        double held = shape(id, drag != null && id.equals(drag.id));
        double h = hover(id, box, live);
        double reveal = trackMotion.reveal(i, now);
        double size = (22 + 2 * h + 2 * held - 2 * press(id, live)) * (.65 + .35 * reveal);
        int tint = EffectsPaint.mix(EffectsPaint.mix(HIGH, TEXT, .12), TRACK_COLORS[i], audible);
        painter.circle(canvas, px, py, size + 8 + beat * 11 + held * 5, alpha(tint, (.09 + h * .04) * audible * reveal));
        painter.circle(canvas, px, py, size + 4 + beat * 6, alpha(tint, .16 * audible * reveal));
        double ring = size + 3 + 2 * held;
        painter.outline(canvas, new Box(px - ring, py - ring, 2 * ring, 2 * ring), ring, 1.5, alpha(TEXT, active * reveal));
        painter.circle(canvas, px, py + 2, size, alpha(0xFF070A12, .35 * reveal));
        painter.circle(canvas, px, py, size, alpha(tint, reveal));
        painter.circle(canvas, px - 2, py - 4, size - 4, alpha(0xFFFFFFFF, .1 * audible * reveal));
        painter.outline(canvas, new Box(px - size, py - size, 2 * size, 2 * size), size, 1, alpha(TEXT, .32 * reveal));
        painter.centered(canvas, EffectsTypography.label(), field.name(i), box, alpha(EffectsPaint.mix(TEXT, 0xFF111218, audible), reveal));
        double badge = selected(id + ".badge", !field.audible(i) || field.solo == i);
        if (badge > .005) {
            double bx = px + size * .74, by = py - size * .74;
            painter.circle(canvas, bx, by, 9 * badge, alpha(BACKGROUND, badge));
            painter.icon(canvas, field.solo == i ? Icon.SOLO : Icon.MUTE, new Box(bx - 6, by - 6, 12, 12), alpha(TEXT, badge));
        }
    }

    private void drawAcoustics(Canvas canvas, View view, boolean interactive) {
        double top = contentTop(view), width = layout.viewport.width();
        top = environmentIntro(canvas, top, true);
        top = environmentRow(canvas, "acoustics.water", "水面之下", "浸入水中时让音乐变得低沉、朦胧", Icon.WATER,
                new Box(layout.viewport.x(), top, width, 76), submersion, () -> flipAcousticsPart(AcousticSwitch.WATER), interactive) + 10;
        top = environmentRow(canvas, "acoustics.enclosure", "封闭空间", "根据墙面距离、材质和开口调整回声与余音", Icon.ROOM,
                new Box(layout.viewport.x(), top, width, 76), enclosure, () -> flipAcousticsPart(AcousticSwitch.ROOM), interactive) + 10;
        top = environmentRow(canvas, "acoustics.rain", "降水天气", "雨雪与雷暴时降低音乐存在感，给环境声留空间", Icon.RAIN,
                new Box(layout.viewport.x(), top, width, 76), rainfall, () -> flipAcousticsPart(AcousticSwitch.RAIN), interactive) + 18;
        top = environmentSlider(canvas, top, true, interactive) + 14;
        top = drawSpeakers(canvas, top, width, interactive && !busy);
        boolean tracing = AcousticRayDebug.enabled();
        String hint = !acoustics || !enclosure
                ? "开启场景声学和封闭空间后，回到世界查看声音路径。"
                : "蓝线为随身或左箱，红线为右箱，黄点标记反射，绿线返回耳边，橙线穿过开口。仅本次启动有效。";
        top = environmentRow(canvas, "acoustics.rays", "声音射线 · Debug", hint, Icon.EFFECTS,
                new Box(layout.viewport.x(), top, width, 76), tracing,
                () -> {
                    boolean next = !AcousticRayDebug.enabled();
                    AcousticRayDebug.setEnabled(next);
                    message(next ? "声音射线已开启 · 仅本次启动有效" : "声音射线已关闭", NoticeTone.INFO);
                }, interactive);
        double reveal = selected("acoustics.report", tracing && acoustics && enclosure);
        if (reveal >= 1) top = drawRayReport(canvas, top + 10, width, interactive && tracing && acoustics && enclosure);
        else if (reveal > .002) {
            int saved = canvas.saveLayerAlpha(EffectsPaint.rect(pageClip), (int) (255 * reveal));
            try {
                double bottom = drawRayReport(canvas, top + 10, width, false);
                top += (bottom - top) * reveal;
            } finally { canvas.restoreToCount(saved); }
        }
        contentBounds(canvas, top + 12 - contentTop(view), interactive);
    }

    private double drawSpeakers(Canvas canvas, double top, double width, boolean interactive) {
        double x = layout.viewport.x();
        SpeakerSession session = SpeakerManager.controls();
        boolean ready = session != null && session.ready();
        String label = !ready ? "进入世界后可布置音响" : speakerDetails ? "收起音响布置与校准"
                : session.preset() != null ? session.preset().title + "双箱 · 正在预览"
                : session.worldOutput() ? "世界音响 · 布置与校准" : "随身播放 · 布置音响";
        button(canvas, "acoustics.speakers", new Box(x, top, width, 36), label, Icon.CHEVRON,
                () -> speakerDetails = !speakerDetails, ready && interactive, false, pageClip);
        top += 48;
        if (!ready) return top;
        double reveal = selected("acoustics.speakerBody", speakerDetails);
        if (reveal < .002) return top;
        if (reveal >= 1) return drawSpeakerControls(canvas, session, top, width, interactive && speakerDetails);
        // 折叠时同一个区域同步裁剪与淡出，隐去的控件不能继续响应输入。
        double visible = Math.max(0, pageClip.bottom() - top) * reveal;
        Box clip = new Box(x, top, width, visible).intersect(pageClip);
        if (clip.height() <= 0) return top;
        int saved = canvas.saveLayerAlpha(EffectsPaint.rect(clip), (int) (255 * reveal));
        boolean wasLive = paintingLive;
        try {
            paintingLive = false;
            canvas.clipRect(EffectsPaint.rect(clip), true);
            double bottom = drawSpeakerControls(canvas, session, top, width, false);
            return top + Math.min(visible, bottom - top);
        } finally {
            paintingLive = wasLive;
            canvas.restoreToCount(saved);
        }
    }

    private double drawSpeakerControls(Canvas canvas, SpeakerSession session, double top, double width, boolean interactive) {
        double x = layout.viewport.x();
        SpeakerLayout boxes = session.layout();
        var preset = session.preset();
        if (session.hasLayout()) {
            String output = !acoustics ? "开启场景声学后可切换播放位置。"
                    : boxes.first() == null ? "音响在其他维度。关闭可切回随身播放。"
                    : boxes.paired() ? "蓝色为左箱，红色为右箱。关闭后保留布局，切回随身播放。"
                    : "单箱播放整首歌。潜行瞄准另一处按音响键可添加右箱。";
            top = environmentRow(canvas, "speaker.output", "使用世界音响", output, Icon.SPEAKER,
                    new Box(x, top, width, 72), session.worldOutput(),
                    () -> speakerAction(session, boxes, SpeakerSession.Action.OUTPUT), interactive && acoustics) + 10;
            top = environmentRow(canvas, "speaker.hide", "隐藏音响标记", "只隐藏本世界的箱体与箭头。预览和调试射线仍可见。",
                    Icon.MUTE, new Box(x, top, width, 72), session.hidden(),
                    () -> speakerAction(session, boxes, SpeakerSession.Action.HIDE), interactive) + 12;
        }
        top = rayText(canvas, top, width, preset == null
                ? "选一组双箱回到世界预览。也可以直接瞄准方块按音响键，逐台摆放。"
                : "瞄准两箱中点，按音响键放置并替换本维度布局，朝空处按键取消。潜行朝空处按键可撤销。");
        int columns = width < 315 ? 1 : 3;
        double w = (width - 8 * (columns - 1)) / columns;
        for (int i = 0; i < SPEAKER_PRESETS.length; i++) {
            var choice = SPEAKER_PRESETS[i];
            chip(canvas, "speaker.preset." + choice.name(), new Box(x + (i % columns) * (w + 8), top, w, 32),
                    choice.title + " " + choice.spacing + " 格", preset == choice,
                    () -> session.preview(boxes, preset == choice ? null : choice), interactive, pageClip);
            if ((i + 1) % columns == 0) top += 40;
        }
        if (preset != null) {
            button(canvas, "speaker.cancel", new Box(x, top, width, 32), "取消预览", null,
                    () -> session.preview(boxes, null), interactive, false, pageClip);
            top += 42;
        }
        if (!boxes.paired()) return top + 8;
        top = drawConcert(canvas, top + 4, width, session, boxes, interactive);
        if (describedLayout != boxes) {
            describedLayout = boxes;
            seatDescription = boxes.seat() == null ? null : boxes.seat().describe(boxes);
        }
        top = rayText(canvas, top + 6, width, "按座位距离对齐两箱的声音。走开后补偿固定。"
                + (acoustics && session.worldOutput() ? "" : "\n开启场景声学和世界音响后可试听。"));
        if (boxes.seat() != null) {
            top = environmentRow(canvas, "speaker.compare", "听音位校准", "关闭即可对比原始物理声场，保留听音位。",
                    Icon.SOLO, new Box(x, top, width, 72), boxes.seat().enabled(),
                    () -> speakerAction(session, boxes, SpeakerSession.Action.COMPARE), interactive) + 10;
            top = rayText(canvas, top, width, seatDescription);
        }
        boolean split = boxes.seat() != null && width >= 315;
        double actionWidth = split ? (width - 8) * .5 : width;
        button(canvas, "speaker.calibrate", new Box(x, top, actionWidth, 34),
                boxes.seat() == null ? "在此校准双箱" : "改用当前位置", null,
                () -> speakerAction(session, boxes, SpeakerSession.Action.CALIBRATE), interactive, true, pageClip);
        if (boxes.seat() != null) {
            if (!split) top += 42;
            button(canvas, "speaker.reset", new Box(split ? x + actionWidth + 8 : x, top, actionWidth, 34),
                    "清除校准", null, () -> speakerAction(session, boxes, SpeakerSession.Action.RESET),
                    interactive, false, pageClip);
        }
        return top + 50;
    }

    private static final ConcertStage.Mode[] STAGE_MODES = ConcertStage.Mode.values();
    private static final String[] STAGE_LABELS = {"原曲", "四箱", "双箱"};

    private double drawConcert(Canvas canvas, double top, double width, SpeakerSession session,
                               SpeakerLayout boxes, boolean interactive) {
        ConcertStage stage = session.concert();
        double x = layout.viewport.x();
        boolean occupied = stage.occupied();
        if (!occupied) {
            if (PortablePlatform.SUPPORTED) {
                boolean install = tracks.stageDownload();
                button(canvas, "stage.six", new Box(x, top, width, 36), stage.aiAction(), Icon.TRACKS,
                        () -> {
                            if (session.layout() == boxes && tracks.stageDownload() == install) stage.prepareSix(boxes);
                        }, interactive && !importing, true, pageClip);
                top = rayText(canvas, top + 42, width, "主箱定舞台宽度，紫箱吉他、黄箱钢琴。六轨与随身听、智能混音共用一份模型。");
            }
            button(canvas, "stage.stereo", new Box(x, top, width, 34), "用当前立体声歌曲搭台", null,
                    () -> { if (session.layout() == boxes) stage.stereo(boxes); },
                    interactive && !importing, false, pageClip);
            top += 42;
        }
        button(canvas, "stage.material", new Box(x, top, width, 34),
                stage.loaded() ? "卸载本曲舞台" : occupied ? "取消搭台" : "导入本曲分轨或多声道",
                null, () -> {
                    if (session.layout() != boxes) return;
                    if (occupied) session.clearStage();
                    else browseForStage(session, boxes);
                }, interactive && !importing, false, pageClip);
        top += 42;
        String status = stage.status();
        if (!status.isEmpty()) top = rayText(canvas, top, width, status);
        if (!stage.loaded()) {
            return rayText(canvas, top, width, "选同目录同格式的 vocals、drums、bass、other 中的 vocals 文件，"
                    + "或四声道、5.1 文件。支持 WAV / FLAC / AIFF，起点和长度须与原曲一致。");
        }
        var state = stage.controls();
        double w = (width - 12) / 3;
        for (int i = 0; i < STAGE_MODES.length; i++) {
            var mode = STAGE_MODES[i];
            chip(canvas, "stage.mode." + mode, new Box(x + i * (w + 6), top, w, 30),
                    stage.six() && mode == ConcertStage.Mode.FOUR ? "六箱" : STAGE_LABELS[i], state.mode() == mode, () -> stage.mode(mode), interactive, pageClip);
        }
        top += 38;
        w = (width - 6) / 2;
        for (int i = 0; i < (stage.six() ? 6 : 4); i++) {
            int track = i;
            String title = stage.label(i);
            boolean on = interactive && state.mode() != ConcertStage.Mode.ORIGINAL;
            chip(canvas, "stage.solo." + i, new Box(x, top, w, 30), title + "独听",
                    state.solo() == i, () -> stage.solo(track), on, pageClip);
            chip(canvas, "stage.mute." + i, new Box(x + w + 6, top, w, 30), title + "静音",
                    state.solo() < 0 && (state.muted() & (1 << i)) != 0, () -> stage.mute(track), on, pageClip);
            top += 36;
        }
        top = rayText(canvas, top, width, "独听优先，再按恢复。切歌或整组重建时卸载舞台。");
        if (state.mode() != ConcertStage.Mode.FOUR) return top;
        return drawStageBox(canvas, top, width, session, boxes, interactive);
    }

    private double drawStageBox(Canvas canvas, double top, double width, SpeakerSession session,
                                SpeakerLayout boxes, boolean interactive) {
        ConcertStage stage = session.concert();
        StageRack rack = stage.rack();
        double x = layout.viewport.x();
        var grid = EffectsLayout.StageGrid.fit(x, top, width, rack.six());
        int slot = stageBox;
        for (int i = 0; i < 6; i++) {
            int index = i;
            chip(canvas, "stage.box." + i, grid.cell(i),
                    rack.six() ? rack.label(i) + " · " + stage.label(rack.source(i)) : rack.label(i), slot == i, () -> stageBox = index, interactive, pageClip);
        }
        top = grid.nextTop();
        var box = rack.box(boxes, slot);
        boolean sub = slot == StageRack.SUB && !rack.six();
        boolean armed = stage.armed() == slot;
        if (stage.armed() >= 0) top = rayText(canvas, top, width, "正在摆放" + rack.label(stage.armed())
                + "，回到世界瞄准方块按音响键，朝空处取消。");
        if (box != null) {
            top = rayText(canvas, top, width, String.format(Locale.ROOT, "%s  (%.1f, %.1f, %.1f)  ·  %s",
                    rack.label(slot), box.x(), box.y(), box.z(), slot < 2 ? "主箱位置随世界保存" : "本曲有效"));
        }
        boolean face = box != null && !sub;
        double half = (width - 6) * .5;
        button(canvas, "stage.place", new Box(x, top, face ? half : width, 32),
                armed ? "取消摆位" : box == null ? "放置" + rack.label(slot) : "移动此箱", null,
                () -> message(session.armStage(boxes, slot), NoticeTone.INFO), interactive, false, pageClip);
        if (face) button(canvas, "stage.face", new Box(x + half + 6, top, half, 32), "朝向我", null,
                () -> message(session.faceStage(boxes, slot), NoticeTone.INFO), interactive, false, pageClip);
        top += 40;
        if (!rack.six() && slot >= StageRack.FILL) {
            top = rayText(canvas, top, width, sub ? "黄色低音炮 · 全向，90 Hz 分频。静音或移除后各箱恢复全频。"
                    : "紫色补声箱 · 可给后排补全混音或单独一路。放好后请在听音位校准。");
            if (box == null) return top;
        }
        if (!sub) {
            boolean fill = slot == StageRack.FILL && !rack.six();
            top = rayText(canvas, top, width, fill ? "补声信号" : "选择信号，与原箱交换");
            int count = rack.six() ? 6 : fill ? 5 : 4;
            var routes = EffectsLayout.StageGrid.routing(x, top, width, count);
            for (int i = 0; i < count; i++) {
                int track = fill && i == 4 ? -1 : i;
                chip(canvas, "stage.route." + slot + "." + i, routes.cell(i),
                        track < 0 ? "全混" : stage.label(track), rack.source(slot) == track,
                        () -> stage.route(slot, track), interactive, pageClip);
            }
            top = routes.nextTop();
        }
        String gain = rack.db(slot) == StageRack.MUTE_DB ? "静音" : rack.db(slot) + " dB";
        top = rayText(canvas, top, width, "音量  " + gain);
        slider(canvas, "stage.gain." + slot, new Box(x + 12, top, width - 24, 22), rack.db(slot),
                StageRack.MUTE_DB, 6, false, v -> stage.adjust(slot, (int) Math.round(v), rack.ms(slot)), interactive);
        top = rayText(canvas, top + 30, width, String.format(Locale.ROOT, "附加延时  %.1f ms", rack.ms(slot)));
        slider(canvas, "stage.delay." + slot, new Box(x + 12, top, width - 24, 22), rack.ms(slot), 0,
                StageRack.MAX_MS, false, v -> stage.adjust(slot, rack.db(slot), Math.round(v * 10) / 10.0), interactive);
        top += 32;
        if (!rack.six() && slot >= StageRack.FILL) {
            button(canvas, "stage.remove", new Box(x, top, width, 32), "移除" + rack.label(slot), null,
                    () -> stage.removeAux(slot), interactive, false, pageClip);
            top += 40;
        }
        button(canvas, "stage.align", new Box(x, top, half, 32), "在此对齐全场", null,
                () -> message(session.alignStage(boxes), NoticeTone.INFO), interactive, true, pageClip);
        button(canvas, "stage.resetDelay", new Box(x + half + 6, top, half, 32), "清空全场延时", null,
                stage::resetDelays, interactive, false, pageClip);
        return rayText(canvas, top + 40, width, "按当前座位对齐直达声，移动箱体后重置。多箱舞台使用上方延时，下方校准仅作用于双箱。");
    }

    private void speakerAction(SpeakerSession session, SpeakerLayout boxes, SpeakerSession.Action action) {
        session.control(boxes, action, text -> message(text.replace("§a", "").replace("§e", ""), NoticeTone.INFO));
    }

    private double drawRayReport(Canvas canvas, double top, double width, boolean interactive) {
        AcousticRayDebug.Report report = AcousticRayDebug.report();
        if (report == null) return rayText(canvas, top, width, "等待世界中的下一次声学采样…");
        if (report != lastRayReport) {
            lastRayReport = report;
            String dsp = report.dspNs() == 0 ? "等待播放" : String.format(Locale.ROOT, "%.3f ms", report.dspNs() / 1e6);
            rayTiming = String.format(Locale.ROOT, "快照 %.2f ms  ·  后台采样 %.2f ms  ·  音频块 %s",
                    report.snapshotNs() / 1e6, report.totalNs() / 1e6, dsp);
            firstRayStats = rayStats(report.paired() ? "左箱" : "声场", report.left());
            secondRayStats = report.paired() ? rayStats("右箱", report.right()) : null;
        }
        double x = layout.viewport.x();
        if (report.paired()) {
            double w = (width - 16) / 3;
            var scope = AcousticRayDebug.scope();
            chip(canvas, "acoustics.rays.all", new Box(x, top, w, 32), "全部", scope == AcousticRayDebug.Scope.ALL,
                    () -> AcousticRayDebug.select(AcousticRayDebug.Scope.ALL), interactive, pageClip);
            chip(canvas, "acoustics.rays.left", new Box(x + w + 8, top, w, 32), "左箱", scope == AcousticRayDebug.Scope.LEFT,
                    () -> AcousticRayDebug.select(AcousticRayDebug.Scope.LEFT), interactive, pageClip);
            chip(canvas, "acoustics.rays.right", new Box(x + 2 * w + 16, top, w, 32), "右箱", scope == AcousticRayDebug.Scope.RIGHT,
                    () -> AcousticRayDebug.select(AcousticRayDebug.Scope.RIGHT), interactive, pageClip);
            top += 42;
        }
        top = environmentRow(canvas, "acoustics.rays.freeze", "冻结当前采样", "固定射线和统计，音乐继续跟随你的位置。",
                Icon.CLOCK, new Box(x, top, width, 72), AcousticRayDebug.frozen(), AcousticRayDebug::toggleFreeze, interactive);
        top = rayText(canvas, top + 12, width, rayTiming);
        top = rayText(canvas, top, width, firstRayStats);
        if (secondRayStats != null) top = rayText(canvas, top, width, secondRayStats);
        return top;
    }

    private static String rayStats(String name, AcousticRayDebug.Channel data) {
        if (data == null) return name + " · 暂不可听";
        String rays = data.rays() == 0 ? "复用上次射线" : data.rays() + " 条射线";
        return String.format(Locale.ROOT, "%s · %s · %d 条早反射 · 邻室回传 %.1f%% · %d 条绕回 · %.2f ms",
                name, rays, data.taps(), data.coupling() * 100, data.returns(), data.nanos() / 1e6);
    }

    private double rayText(Canvas canvas, double top, double width, String text) {
        double wrap = Math.max(1, width - 32);
        painter.paragraph(canvas, EffectsTypography.body(), text, layout.viewport.x() + 16, top, wrap, MUTED);
        return top + painter.lines(EffectsTypography.body(), text, wrap).length * painter.lineHeight(EffectsTypography.body()) + 8;
    }

    private void drawLoudness(Canvas canvas, View view, boolean interactive) {
        double top = contentTop(view), width = layout.viewport.width();
        String summary = "只调整曲目间的平均响度，不改变单曲内部的强弱变化。";
        double textWidth = width - 72;
        double textHeight = painter.lines(EffectsTypography.body(), summary, textWidth).length * painter.lineHeight(EffectsTypography.body());
        double plotHeight = Math.max(90, Math.min(214, layout.viewport.height() * .37));
        Box card = new Box(layout.viewport.x(), top, width, plotHeight + textHeight + 98);
        painter.round(canvas, card, 14, CONTAINER);
        painter.text(canvas, EffectsTypography.caption(), "曲目响度示意", card.x() + 18, card.y() + 23, width - 36, MUTED);
        double amount = display("loudness.art", loudnessEnabled ? 1 : 0, false);
        Box plot = new Box(card.x() + 8, top + 45, width - 16, plotHeight);
        EffectsIllustrations.loudness(canvas, painter, plot, palette, amount);
        painter.line(canvas, card.x() + 18, plot.bottom() + 16, card.right() - 18, plot.bottom() + 16, 1, alpha(TEXT, .08));
        painter.icon(canvas, Icon.INFO, new Box(card.x() + 19, plot.bottom() + 25 + textHeight * .5, 18, 18), MUTED);
        painter.paragraph(canvas, EffectsTypography.body(), summary, card.x() + 48, plot.bottom() + 34, textWidth, TEXT);
        contentBounds(canvas, card.height(), interactive);
    }

    private double environmentIntro(Canvas canvas, double top, boolean acoustic) {
        double x = layout.viewport.x(), width = layout.viewport.width();
        double artWidth = width > 575 ? Math.min(222, width * .31) : 0;
        double textWidth = width - artWidth - 44;
        String title = acoustic ? "空间响应" : "跟随世界选曲";
        String note = acoustic ? "在山洞里听见回响，走到露天时余音散去。关闭调音也能使用。"
                : "根据生物群系、天气、周围敌情和所处深度选择音乐。";
        String warning = acoustic ? "" : "会在当前音乐平台搜索，可能替换播放列表。";
        double lines = painter.lines(EffectsTypography.caption(), note, textWidth).length
                + painter.lines(EffectsTypography.caption(), warning, textWidth).length;
        double height = Math.max(artWidth == 0 ? 76 : 105, 59 + lines * painter.lineHeight(EffectsTypography.caption()));
        Box card = new Box(x, top, width, height);
        painter.round(canvas, card, 14, CONTAINER);
        double y = card.centerY() - (lines * painter.lineHeight(EffectsTypography.caption()) + 28) * .5;
        painter.text(canvas, EffectsTypography.section(), title, x + 18, y + 10, textWidth, TEXT);
        y += 29;
        y += painter.paragraph(canvas, EffectsTypography.caption(), note, x + 18, y, textWidth, MUTED);
        if (!warning.isEmpty()) painter.paragraph(canvas, EffectsTypography.caption(), warning, x + 18, y + 2, textWidth, AMBER);
        if (artWidth > 0) {
            Box art = new Box(card.right() - artWidth - 20, card.centerY() - 42, artWidth, 84);
            if (acoustic) {
                boolean adjusting = drag != null && drag.id.equals("acoustics.strength");
                double level = display("acoustics.art", acoustics ? .24 + strength * .0076 : 0, adjusting);
                EffectsIllustrations.echoes(canvas, painter, art, palette, level);
            } else EffectsIllustrations.landscape(canvas, painter, art, palette, display("ambient.art", ambient ? 1 : 0, false));
        }
        return card.bottom() + 12;
    }

    private double environmentSlider(Canvas canvas, double top, boolean acoustic, boolean live) {
        Box panel = new Box(layout.viewport.x(), top, layout.viewport.width(), 92);
        String id = acoustic ? "acoustics.strength" : "ambient.stable";
        String title = acoustic ? "整体强度" : "环境稳定期";
        String hint = acoustic ? "0% 为最弱，100% 为完整场景响应" : "持续一段时间后再选曲，避免频繁打断播放";
        Numeric number = acoustic ? new Numeric("场景声学强度", "%", 0, 100, true, () -> strength, v -> strength = (int) Math.round(v))
                : new Numeric("环境稳定多久才切歌", "秒", 5, 120, true, () -> stableMs / 1000.0, v -> stableMs = (int) Math.round(v) * 1000);
        double value = number.value.getAsDouble();
        long shown = Math.round(display(id + ".number", value, drag != null && id.equals(drag.id)));
        painter.round(canvas, panel, 13, CONTAINER);
        painter.icon(canvas, acoustic ? Icon.SURROUND : Icon.CLOCK, new Box(panel.x() + 16, top + 12, 18, 18), MUTED);
        painter.text(canvas, EffectsTypography.label(), title, panel.x() + 42, top + 21, panel.width() - 160, TEXT);
        button(canvas, id + ".value", new Box(panel.right() - 96, top + 8, 80, 28), shown + (acoustic ? "%" : " 秒"), null,
                () -> openNumber(number), live && !busy, false, pageClip);
        painter.text(canvas, EffectsTypography.caption(), hint, panel.x() + 16, top + 45, panel.width() - 32, MUTED);
        slider(canvas, id, new Box(panel.x() + 20, top + 57, panel.width() - 40, 26),
                value, number.min, number.max, false, number.write, live);
        return panel.bottom();
    }

    private double environmentRow(Canvas canvas, String id, String title, String description, Icon icon, Box row,
                                  boolean on, Runnable action, boolean interactive) {
        double textWidth = Math.max(1, row.width() - 129);
        double titleHeight = painter.lines(EffectsTypography.label(), title, textWidth).length * painter.lineHeight(EffectsTypography.label());
        double descriptionHeight = painter.lines(EffectsTypography.caption(), description, textWidth).length * painter.lineHeight(EffectsTypography.caption());
        double height = Math.max(64, 25 + titleHeight + descriptionHeight);
        Box actual = new Box(row.x(), row.y(), row.width(), height);
        Box control = new Box(actual.right() - 61, actual.centerY() - 15, 46, 30);
        double enabled = selected(id + ".emblem", on);
        double h = hover(id + ".row", control, interactive && !busy);
        double pulse = reducedMotion ? 0 : 4 * enabled * (1 - enabled);
        int rowColor = EffectsPaint.mix(CONTAINER, HIGH, h * .55);
        painter.round(canvas, actual, 13, EffectsPaint.mix(rowColor, PRIMARY, .085 * pulse));
        painter.emblem(canvas, icon, new Box(actual.x() + 14, actual.centerY() - 17, 34, 34).inset(1.6 * pulse), enabled,
                EffectsPaint.mix(controlColor(), PRIMARY_CONTAINER, enabled), EffectsPaint.mix(MUTED, TEXT, enabled));
        double y = actual.centerY() - (titleHeight + 4 + descriptionHeight) * .5;
        painter.paragraph(canvas, EffectsTypography.label(), title, actual.x() + 60, y, textWidth, TEXT);
        painter.paragraph(canvas, EffectsTypography.caption(), description, actual.x() + 60, y + 4 + titleHeight, textWidth, MUTED);
        toggle(canvas, id, control, on, action, interactive && !busy, pageClip);
        return actual.bottom();
    }

    private enum AcousticSwitch {
        MASTER("场景声学", AcousticsSettings::isEnabled, AcousticsSettings::setEnabled),
        WATER("水面之下", AcousticsSettings::isSubmersion, AcousticsSettings::setSubmersion),
        ROOM("封闭空间", AcousticsSettings::isEnclosure, AcousticsSettings::setEnclosure),
        RAIN("降水天气", AcousticsSettings::isRainfall, AcousticsSettings::setRainfall);

        final String title;
        final java.util.function.BooleanSupplier read;
        final Consumer<Boolean> write;

        AcousticSwitch(String title, java.util.function.BooleanSupplier read, Consumer<Boolean> write) {
            this.title = title;
            this.read = read;
            this.write = write;
        }
    }

    private void setAcousticSwitch(AcousticSwitch part, boolean value) {
        switch (part) {
            case MASTER -> acoustics = value;
            case WATER -> submersion = value;
            case ROOM -> enclosure = value;
            case RAIN -> rainfall = value;
        }
    }

    private void flipAcousticsPart(AcousticSwitch part) {
        boolean next = switch (part) {
            case MASTER -> !acoustics;
            case WATER -> !submersion;
            case ROOM -> !enclosure;
            case RAIN -> !rainfall;
        };
        long ticket = ++acousticSequence;
        if (pendingAcoustics.isEmpty()) acousticStarted = now;
        pendingAcoustics.put(part, ticket);
        setAcousticSwitch(part, next);
        IO.execute(() -> {
            boolean before = part.read.getAsBoolean();
            try {
                part.write.accept(next);
                AcousticsSettings.verifyPresetPersistence();
                MultiThreadingUtil.runOnMainThread(() -> finishAcousticSwitch(part, ticket, next, null));
            } catch (Exception failure) {
                // 设置层先更新运行值再写盘。失败时恢复该项，不覆盖其他分项。
                try {
                    part.write.accept(before);
                    AcousticsSettings.verifyPresetPersistence();
                } catch (Exception rollback) { failure.addSuppressed(rollback); }
                boolean actual = part.read.getAsBoolean();
                MultiThreadingUtil.runOnMainThread(() -> finishAcousticSwitch(part, ticket, actual, failure));
            }
        });
    }

    private void finishAcousticSwitch(AcousticSwitch part, long ticket, boolean value, Exception failure) {
        if (!hostAlive || !pendingAcoustics.remove(part, ticket)) return;
        setAcousticSwitch(part, value);
        if (failure != null) {
            String detail = failure.getSuppressed().length == 0 ? errorMessage(failure) : "恢复原设置时写入失败";
            message(part.title + "保存失败：" + detail, NoticeTone.ERROR);
        } else if (current == Page.ACOUSTICS) {
            message(part.title + (value ? "已开启" : "已关闭") + " · 已保存", NoticeTone.SUCCESS);
        }
    }

    private void drawAmbient(Canvas canvas, View view, boolean interactive) {
        double top = contentTop(view), width = layout.viewport.width();
        top = environmentIntro(canvas, top, false);
        top = environmentSlider(canvas, top, false, interactive) + 15;
        painter.text(canvas, EffectsTypography.label(), "快速选择", layout.viewport.x(), top + 12, width, TEXT);
        top += 29;
        int[] times = {5, 15, 30, 60};
        for (int i = 0; i < times.length; i++) {
            int seconds = times[i];
            chip(canvas, "ambient.quick." + seconds, new Box(layout.viewport.x() + i * width / 4, top, width / 4 - 7, 29), seconds + " 秒", stableMs == seconds * 1000,
                    () -> { stableMs = seconds * 1000; saveEnvironment(Page.AMBIENT); }, interactive && !busy, pageClip);
        }
        top += 49;
        top = readonly(canvas, "房间播放优先", "一起听、派对、直播与外部播放镜像使用期间，暂停自动选曲。",
                new Box(layout.viewport.x(), top, width, 62)) + 12;
        top = readonly(canvas, "独立开关", "环境选曲负责选歌，场景声学负责声音的空间感，两项可以单独开启。",
                new Box(layout.viewport.x(), top, width, 62));
        contentBounds(canvas, top + 12 - contentTop(view), interactive);
    }

    private String targetName() { return editor == null ? "读取中" : editor.targetName(); }
    private static double motionMs(double milliseconds) { return milliseconds * 3 / SheetClock.speed(); }
    private void message(String text, NoticeTone tone) {
        notice = text;
        noticeTone = tone;
        noticeSequence++;
        noticePage = current;
    }

    private void requestLoad() {
        long ticket = ++operation;
        busy = true;
        IO.execute(() -> {
            boolean loudness = NCMPlayerConfig.isTrackLoudnessNormalizationEnabled();
            try {
                ViperRuntime.syncFromDisk();
                Loaded loaded = load(loudness);
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!hostAlive || ticket != operation) return;
                    applyLoaded(loaded, true);
                    busy = loading = false;
                    message("配置已就绪 · 修改后自动保存", NoticeTone.INFO);
                });
            } catch (Exception failure) {
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!hostAlive || ticket != operation) return;
                    loudnessEnabled = loudness;
                    busy = loading = importing = false;
                    message("操作失败：" + errorMessage(failure), NoticeTone.ERROR);
                });
            }
        });
    }

    private static Loaded load() {
        return load(NCMPlayerConfig.isTrackLoudnessNormalizationEnabled());
    }

    private static Loaded load(boolean loudness) {
        String selected = ViperRuntime.activePresetName();
        if (selected != null && ViperRuntime.exportPresetJson(selected) == null) {
            throw new IllegalStateException("当前选用方案无法读取：" + selected + "；不会用空白方案覆盖它");
        }
        ViperPresetEditor draft = selected == null ? ViperPresetEditor.newScratch() : ViperPresetEditor.overActive();
        draft.useCheckedRuntimeHooks();
        return new Loaded(draft, ViperRuntime.listPresetNames(), draft.kernelFiles(), draft.ddcDevices(),
                ViperRuntime.isEnabled(), ViperRuntime.activePresetName(), AcousticsSettings.isEnabled(), AcousticsSettings.isSubmersion(),
                AcousticsSettings.isEnclosure(), AcousticsSettings.isRainfall(), AcousticsSettings.strengthPercent(),
                AmbientSettings.isEnabled(), AmbientSettings.stableMs(), loudness);
    }

    private void applyLoaded(Loaded loaded, boolean replaceEditor) {
        presets = List.copyOf(loaded.presets);
        kernels = List.copyOf(loaded.kernels);
        ddc = List.copyOf(loaded.ddc);
        enabled = loaded.enabled;
        active = loaded.active;
        if (!pendingAcoustics.containsKey(AcousticSwitch.MASTER)) acoustics = loaded.acoustics;
        if (!pendingAcoustics.containsKey(AcousticSwitch.WATER)) submersion = loaded.submersion;
        if (!pendingAcoustics.containsKey(AcousticSwitch.ROOM)) enclosure = loaded.enclosure;
        if (!pendingAcoustics.containsKey(AcousticSwitch.RAIN)) rainfall = loaded.rainfall;
        strength = loaded.strength;
        ambient = loaded.ambient;
        stableMs = loaded.stableMs;
        loudnessEnabled = loaded.loudness;
        if (replaceEditor) replaceEditor(loaded.editor);
    }

    private void replaceEditor(ViperPresetEditor next) {
        editor = next;
        edits.reset();
        selectedBand = dynamicBand = arrayBand = 0;
    }

    private <T> void stateJob(Job<T> action, Consumer<T> accept, String success) {
        if (busy || loading) return;
        finishDrag(true);
        if (edits.saving()) { message("正在保存上一项修改，请稍候…", NoticeTone.INFO); return; }
        long ticket = ++operation;
        Page source = current;
        pendingSince = now;
        busy = true;
        IO.execute(() -> {
            try {
                T result = action.run();
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!hostAlive || ticket != operation) return;
                    busy = false;
                    accept.accept(result);
                    if (source == current) message(success, NoticeTone.SUCCESS);
                });
            } catch (Exception failure) { postFailure(ticket, failure); }
        });
    }

    private void postFailure(long ticket, Exception failure) {
        MultiThreadingUtil.runOnMainThread(() -> {
            if (!hostAlive || ticket != operation) return;
            busy = loading = importing = false;
            pendingPreset = null;
            message("操作失败：" + errorMessage(failure), NoticeTone.ERROR);
        });
    }

    private static String errorMessage(Throwable failure) { return failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage(); }

    private void edit(Runnable action) {
        if (editor == null || busy || loading) return;
        finishDrag(true);
        ViperPresetEditor before = editor.copy();
        try {
            action.run();
            if (edits.finish(before, editor)) commitEditor();
        } catch (IllegalArgumentException failure) {
            editor = before;
            message(errorMessage(failure), NoticeTone.ERROR);
        }
    }

    private void commitEditor() {
        EffectsEdits.Save save = edits.submit(editor);
        if (save == null) return;
        final ViperPresetEditor snapshot = save.snapshot();
        IO.execute(() -> {
            try {
                snapshot.persistChecked();
                List<String> names = ViperRuntime.listPresetNames();
                String selected = ViperRuntime.activePresetName();
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!hostAlive) return;
                    EffectsEdits.Result result = edits.complete(save, null);
                    if (result == EffectsEdits.Result.STALE) return;
                    editor.acknowledgeCommit(snapshot);
                    presets = List.copyOf(names);
                    active = selected;
                    if (result == EffectsEdits.Result.CURRENT) {
                        message(enabled ? "已保存 ·「" + targetName() + "」" : "已保存 · 开启调音后生效", enabled ? NoticeTone.SUCCESS : NoticeTone.INFO);
                    }
                });
            } catch (Exception failure) {
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!hostAlive) return;
                    edits.complete(save, errorMessage(failure));
                });
            }
        });
    }

    private void undo() {
        finishDrag(true);
        if (!edits.canUndo() || busy || editor == null) return;
        editor = edits.undo(editor);
        commitEditor();
    }

    private void redo() {
        finishDrag(true);
        if (!edits.canRedo() || busy || editor == null) return;
        editor = edits.redo(editor);
        commitEditor();
    }

    private void flipViper() {
        final boolean next = !enabled;
        final String preset = active;
        stateJob(() -> { ViperRuntime.applyState(next, preset); return ViperRuntime.isEnabled(); },
                value -> enabled = value, next ? "调音已开启" : "调音已关闭 · 参数保留");
    }

    private void selectPreset(String name) {
        closeMenu();
        if (busy || loading || java.util.Objects.equals(active, name)) return;
        final boolean on = enabled;
        stateJob(() -> {
            if (name != null && ViperRuntime.exportPresetJson(name) == null) throw new IllegalArgumentException("方案不可读取：" + name);
            ViperRuntime.applyState(on, name);
            return load();
        }, value -> {
            pendingPreset = null;
            applyLoaded(value, true);
        }, name == null ? "已解除当前选择" : "已选用「" + name + "」" + (on ? " · 已应用" : " · 开启调音后生效"));
        if (busy) {
            pendingPreset = name == null ? "" : name;
        }
    }

    private void flipEnvironment(Page page) {
        if (page == Page.TRACKS) {
            tracks.toggle();
            return;
        }
        if (page == Page.ACOUSTICS) {
            flipAcousticsPart(AcousticSwitch.MASTER);
        } else if (page == Page.AMBIENT) {
            final boolean next = !ambient;
            stateJob(() -> { AmbientSettings.setEnabled(next); verifyAmbientPersistence(); return AmbientSettings.isEnabled(); },
                    value -> { ambient = value; if (value) AmbientMusicController.reset(); }, next ? "环境选曲已开启 · 开始等待环境稳定" : "环境选曲已关闭");
        } else {
            final boolean next = !loudnessEnabled;
            stateJob(() -> {
                NCMPlayerConfig.setTrackLoudnessNormalizationEnabled(next);
                return NCMPlayerConfig.isTrackLoudnessNormalizationEnabled();
            }, value -> loudnessEnabled = value,
                    next ? "响度均衡已开启" : "响度均衡已关闭");
        }
    }

    private static void verifyAmbientPersistence() throws java.io.IOException {
        com.google.gson.JsonObject stored = com.muoniumplayer.core.settings.JsonConfigStorage.readObject(
                com.muoniumplayer.core.settings.ConfigPaths.AMBIENT_DJ, new com.google.gson.Gson());
        if (stored == null || !stored.has("enabled") || !stored.has("stableMs")
                || stored.get("enabled").getAsBoolean() != AmbientSettings.isEnabled()
                || stored.get("stableMs").getAsInt() != AmbientSettings.stableMs()) {
            throw new java.io.IOException("环境选曲配置未成功落盘");
        }
    }

    private void saveEnvironment(Page page) {
        final int value = page == Page.ACOUSTICS ? strength : stableMs;
        IO.execute(() -> {
            try {
                if (page == Page.ACOUSTICS) { AcousticsSettings.setStrengthPercent(value); AcousticsSettings.verifyPresetPersistence(); }
                else { AmbientSettings.setStableMs(value); verifyAmbientPersistence(); }
                MultiThreadingUtil.runOnMainThread(() -> { if (hostAlive && current == page) message("设置已更新 · 环境采样按新参数响应", NoticeTone.SUCCESS); });
            } catch (Exception failure) {
                MultiThreadingUtil.runOnMainThread(() -> { if (hostAlive) message("设置保存失败：" + errorMessage(failure), NoticeTone.ERROR); });
            }
        });
    }

    private static String selectFile(String title) throws ReflectiveOperationException {
        Class<?> dialogs = Class.forName("org.lwjgl.util.tinyfd.TinyFileDialogs");
        Class<?> pointers = Class.forName("org.lwjgl.PointerBuffer");
        Object result = dialogs.getMethod("tinyfd_openFileDialog", CharSequence.class, CharSequence.class,
                pointers, CharSequence.class, boolean.class).invoke(null, title, "", null, null, Boolean.FALSE);
        return result == null ? null : result.toString();
    }

    private void browseForStage(SpeakerSession session, SpeakerLayout boxes) {
        if (importing || busy || loading) return;
        var deck = CloudMusic.player;
        if (deck == null || deck.getSourceFile() == null) {
            message("请先播放已完整解码的本地或缓存歌曲", NoticeTone.INFO);
            return;
        }
        finishDrag(true);
        importing = true;
        Thread picker = new Thread(() -> {
            try {
                String path = selectFile("选择 vocals 分轨或多声道文件");
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!hostAlive) return;
                    importing = false;
                    if (path == null || path.isBlank()) return;
                    if (session.layout() != boxes || deck != CloudMusic.player) {
                        message("歌曲或音响布局已变化，请重新选择", NoticeTone.INFO);
                        return;
                    }
                    session.concert().load(new File(path).toPath(), deck, boxes);
                });
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!hostAlive) return;
                    importing = false;
                    message("文件选择器不可用", NoticeTone.ERROR);
                });
            }
        }, "MuoniumPlayer-StagePicker");
        picker.setDaemon(true);
        picker.start();
    }

    private void browseForPreset() {
        if (importing || busy || loading) return;
        finishDrag(true);
        importing = true;
        message("选择 ViPER 方案文件 · .json / .xml", NoticeTone.INFO);
        Thread picker = new Thread(() -> {
            final String path;
            try {
                path = selectFile("选择 ViPER 方案文件");
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                MultiThreadingUtil.runOnMainThread(() -> {
                    if (!hostAlive) return;
                    importing = false;
                    message("文件选择器不可用 · 放入 config/muonium/viper/presets 后刷新", NoticeTone.ERROR);
                });
                return;
            }
            if (!hostAlive) return;
            if (path == null || path.isBlank()) {
                MultiThreadingUtil.runOnMainThread(() -> { if (hostAlive) { importing = false; message("已取消导入", NoticeTone.INFO); } });
                return;
            }
            IO.execute(() -> {
                if (!hostAlive) return;
                try {
                    com.muoniumplayer.core.viper.ViperPreset imported = EffectsPresetFiles.read(new File(path.trim()));
                    String name = ViperRuntime.importPresetJson(imported.json(), imported.name());
                    List<String> names = ViperRuntime.listPresetNames();
                    MultiThreadingUtil.runOnMainThread(() -> {
                        if (!hostAlive) return;
                        importing = false;
                        presets = List.copyOf(names);
                        message("已导入「" + name + "」 · 选用后生效，不中断当前编辑", NoticeTone.SUCCESS);
                    });
                } catch (Exception failure) {
                    MultiThreadingUtil.runOnMainThread(() -> { if (hostAlive) { importing = false; message("导入失败：" + errorMessage(failure), NoticeTone.ERROR); } });
                }
            });
        }, "MuoniumPlayer-ViperPresetPicker");
        picker.setDaemon(true);
        picker.start();
    }

    private void focus(TextField field, Box box) {
        finishDrag(true);
        if (field == search) input.setFocused(false); else search.setFocused(false);
        field.setFocused(true);
        field.setPosition(box.x() + 12, box.y());
        field.setBounds(Math.max(1, box.width() - 24), box.height());
        field.mouseClicked(mouseX, mouseY, 0);
    }

    private void openMenu(Box anchor) {
        finishDrag(true);
        search.setFocused(false);
        pressedTarget = null;
        retiringMenu = null;
        menuAnchor = anchor;
        menuScroll.reset();
        menuProgress.snap(0);
        menuProgress.retarget(1, now, reducedMotion ? 90 : motionMs(150));
        menuOffset.snap(reducedMotion ? 0 : -10);
        menuOffset.retarget(0, now, spatialTime());
    }

    private void closeMenu() {
        if (menu == null) return;
        EffectsMotion opacity = menuProgress.copy();
        EffectsMotion.Spring offset = menuOffset.copy();
        opacity.retarget(0, now, reducedMotion ? 90 : motionMs(120));
        offset.retarget(reducedMotion ? 0 : -6, now, spatialTime());
        retiringMenu = new Popup(List.copyOf(menu), menuAnchor, menuScroll.value(now), opacity, offset);
        menu = null;
        pressedTarget = null;
        hits.clear();
    }

    private Box menuBox() { return menuBox(menu, menuAnchor).offset(0, menuOffset.value(now)); }

    private Box menuBox(List<MenuItem> items, Box anchor) {
        double width = Math.min(400, Math.max(1, layout.surface.width() - 32));
        double height = Math.min(items.size() * 41 + 12, Math.max(40, layout.surface.height() - 48));
        double x = Math.max(layout.surface.x() + 16, Math.min(anchor.x(), layout.surface.right() - width - 16));
        double y = Math.max(layout.surface.y() + 16, Math.min(anchor.bottom() + 4, layout.surface.bottom() - height - 16));
        return new Box(x, y, width, height);
    }

    private void drawMenu(Canvas canvas) {
        hits.clear();
        menuScroll.bounds(menu.size() * 41 + 12, menuBox().height(), now);
        drawPopup(canvas, menu, menuAnchor, menuScroll.value(now), menuProgress.value(now), menuOffset.value(now), true);
    }

    private void drawPopup(Canvas canvas, List<MenuItem> items, Box anchor, double scroll,
                           double opacity, double offset, boolean interactive) {
        if (opacity <= .003) return;
        Box box = menuBox(items, anchor).offset(0, offset);
        painter.round(canvas, box.offset(0, 4), 14, alpha(0xFF000000, opacity * .18));
        int saved = canvas.saveLayerAlpha(EffectsPaint.rect(box), (int) Math.round(opacity * 255));
        boolean wasLive = paintingLive;
        paintingLive = interactive;
        canvas.clipRRect(io.github.humbleui.types.RRect.makeXYWH((float) box.x(), (float) box.y(),
                (float) box.width(), (float) box.height(), 14), true);
        try {
            painter.round(canvas, box, 14, CONTAINER);
            painter.outline(canvas, box.inset(.5), 13.5, 1, alpha(OUTLINE, .24));
            for (int i = 0; i < items.size(); i++) {
                MenuItem item = items.get(i);
                Box row = new Box(box.x() + 6, box.y() + 6 + i * 41 - scroll, box.width() - 12, 38);
                double h = hover("menu." + i, row, interactive), p = press("menu." + i, interactive);
                if (h + p > .01) painter.round(canvas, row.inset(Math.max(0, p)), 9,
                        alpha(item.danger ? ERROR : PRIMARY, h * .08 + Math.max(0, p) * .08));
                if (item.icon != null) painter.icon(canvas, item.icon, new Box(row.x() + 10 + 2 * h, row.centerY() - 9, 18, 18), item.danger ? ERROR : PRIMARY);
                painter.text(canvas, EffectsTypography.body(), item.label, row.x() + 38, row.centerY(), row.width() - 50, item.danger ? ERROR : TEXT);
                addHit("menu." + i, row, box, () -> { closeMenu(); item.action.run(); }, null, false, false, null, interactive && opacity > .9);
            }
        } finally {
            paintingLive = wasLive;
            canvas.restoreToCount(saved);
        }
    }

    private void confirm(String title, String body, Runnable action) {
        finishDrag(true);
        closeMenu();
        search.setFocused(false);
        dialogTitle = title;
        dialogBody = body;
        dialogAction = action;
        numeric = null;
        naming = false;
        inputError = "";
        dialogScroll.reset();
        revealDialog();
    }

    private void openNumber(Numeric value) {
        if (busy || editor == null) return;
        finishDrag(true);
        closeMenu();
        search.setFocused(false);
        dialogTitle = value.title;
        dialogBody = "允许范围：" + format(value.min, value.integer) + " – " + format(value.max, value.integer) + " " + value.unit;
        numeric = value;
        naming = false;
        dialogAction = null;
        inputError = "";
        input.setText(format(value.value.getAsDouble(), value.integer));
        input.setFocused(true);
        input.selectAll();
        dialogScroll.reset();
        revealDialog();
    }

    private void openSaveAs() {
        if (busy || editor == null) return;
        finishDrag(true);
        closeMenu();
        search.setFocused(false);
        dialogTitle = "保存为独立方案";
        dialogBody = "保存全部效果参数并选用新方案。原文件保留，不覆盖同名文件。";
        numeric = null;
        naming = true;
        dialogAction = null;
        inputError = "";
        input.setText(targetName() + " 副本");
        input.setFocused(true);
        input.selectAll();
        dialogScroll.reset();
        revealDialog();
    }

    private void revealDialog() {
        pressedTarget = null;
        retiringDialog = null;
        dialogProgress.snap(0);
        dialogProgress.retarget(1, now, reducedMotion ? 90 : motionMs(170));
        dialogOffset.snap(reducedMotion ? 0 : 14);
        dialogOffset.retarget(0, now, spatialTime());
    }

    private double dialogBodyHeight(double width, String body) {
        return painter.lines(EffectsTypography.body(), body, Math.max(1, width - 48)).length
                * painter.lineHeight(EffectsTypography.body());
    }

    private Box dialogBox() {
        return dialogBox(dialogTitle, dialogBody, inputError, numeric != null || naming);
    }

    private Box dialogBox(String title, String body, String error, boolean form) {
        double width = Math.min(500, Math.max(1, layout.surface.width() - 32));
        double titleHeight = painter.lines(EffectsTypography.heading(), title, width - 48).length * painter.lineHeight(EffectsTypography.heading());
        double bodyHeight = dialogBodyHeight(width, body), formHeight = form ? 50 : 0;
        double errorHeight = error.isBlank() ? 0 : painter.lines(EffectsTypography.caption(), error, width - 48).length
                * painter.lineHeight(EffectsTypography.caption()) + 8;
        double height = Math.min(32 + titleHeight + bodyHeight + 18 + formHeight + errorHeight + 65,
                Math.max(1, layout.surface.height() - 24));
        return new Box(layout.surface.centerX() - width * .5, layout.surface.centerY() - height * .5, width, height);
    }

    private void drawDialog(Canvas canvas) {
        hits.clear();
        drawDialogContent(canvas, new Dialog(dialogTitle, dialogBody, input.getText(), inputError, numeric != null || naming,
                naming, dialogScroll.value(now), dialogProgress, dialogOffset), true);
    }

    private void drawDialogContent(Canvas canvas, Dialog state, boolean interactive) {
        double opacity = state.opacity.value(now), offset = state.offset.value(now);
        painter.round(canvas, layout.surface, 18, alpha(0xFF000000, opacity * .38));
        Box box = dialogBox(state.title, state.body, state.error, state.form).offset(0, offset);
        int layer = canvas.saveLayerAlpha(EffectsPaint.rect(box), (int) Math.round(opacity * 255));
        boolean wasLive = paintingLive;
        paintingLive = interactive;
        try {
            painter.round(canvas, box, 17, CONTAINER);
            painter.outline(canvas, box.inset(.5), 16.5, 1, alpha(OUTLINE, .24));
            double titleHeight = painter.lines(EffectsTypography.heading(), state.title, box.width() - 48).length * painter.lineHeight(EffectsTypography.heading());
            painter.paragraph(canvas, EffectsTypography.heading(), state.title, box.x() + 24, box.y() + 20, box.width() - 48, TEXT);
            double bodyHeight = dialogBodyHeight(box.width(), state.body), formHeight = state.form ? 50 : 0;
            double errorHeight = state.error.isBlank() ? 0 : painter.lines(EffectsTypography.caption(), state.error, box.width() - 48).length
                    * painter.lineHeight(EffectsTypography.caption()) + 8;
            Box bodyClip = new Box(box.x() + 16, box.y() + 28 + titleHeight, box.width() - 32,
                    Math.max(1, box.height() - titleHeight - 88));
            if (interactive) {
                dialogViewport = bodyClip;
                dialogScroll.bounds(bodyHeight + 12 + formHeight + errorHeight, bodyClip.height(), now);
            }
            double scrollPosition = interactive ? dialogScroll.value(now) : state.scroll;
            double contentTop = bodyClip.y() - scrollPosition;
            int saved = canvas.save();
            canvas.clipRect(EffectsPaint.rect(bodyClip), true);
            try {
                painter.paragraph(canvas, EffectsTypography.body(), state.body, box.x() + 24, contentTop, box.width() - 48, MUTED);
                double formTop = contentTop + bodyHeight + 12;
                if (state.form) {
                    Box field = new Box(box.x() + 24, formTop, box.width() - 48, 38);
                    if (interactive) {
                        inputBox = field;
                        drawInput(canvas, "dialog.input", input, field, bodyClip);
                        addHit("dialog.input", field, bodyClip, () -> focus(input, inputBox), null, false, false, null, opacity > .9);
                    } else {
                        painter.round(canvas, field, 12, palette.input());
                        painter.text(canvas, EffectsTypography.body(), state.value, field.x() + 12, field.centerY(), field.width() - 24, TEXT);
                    }
                    if (!state.error.isBlank()) painter.paragraph(canvas, EffectsTypography.caption(), state.error,
                            box.x() + 24, field.bottom() + 8, box.width() - 48, ERROR);
                }
            } finally { canvas.restoreToCount(saved); }
            double max = Math.max(0, bodyHeight + 12 + formHeight + errorHeight - bodyClip.height());
            if (max > 0) {
                double thumb = Math.max(18, bodyClip.height() * bodyClip.height() / (bodyHeight + 12 + formHeight + errorHeight));
                double y = bodyClip.y() + scrollPosition / max * (bodyClip.height() - thumb);
                painter.round(canvas, new Box(box.right() - 12, y, 3, thumb), 1.5, alpha(MUTED, .45));
            }
            double width = Math.min(110, (box.width() - 56) * .5);
            button(canvas, "dialog.cancel", new Box(box.right() - width * 2 - 32, box.bottom() - 49, width, 33), "取消", null,
                    this::closeDialog, interactive && opacity > .9, false, box);
            button(canvas, "dialog.accept", new Box(box.right() - width - 24, box.bottom() - 49, width, 33), state.naming ? "保存副本" : state.form ? "应用" : "确认", null,
                    this::acceptDialog, interactive && opacity > .9 && !busy, true, box);
        } finally {
            paintingLive = wasLive;
            canvas.restoreToCount(layer);
        }
    }

    private void acceptDialog() {
        if (naming) {
            String name = input.getText().trim();
            String sanitized = com.muoniumplayer.core.viper.ViperPresetStore.sanitizeName(name);
            if (name.isBlank() || !sanitized.equals(name)) { inputError = "请输入有效名称，避免路径分隔符与非法字符"; return; }
            if (presets.stream().anyMatch(existing -> existing.equalsIgnoreCase(name))) { inputError = "已有同名方案，请换一个名称"; return; }
            ViperPresetEditor snapshot = editor.copy();
            closeDialog();
            stateJob(() -> { snapshot.saveAsNewChecked(name); return load(); }, value -> applyLoaded(value, true), "已保存并选用独立方案");
            return;
        }
        if (numeric != null) {
            Numeric target = numeric;
            final double value;
            try {
                value = Double.parseDouble(input.getText().trim());
                if (!Double.isFinite(value)) throw new NumberFormatException();
                if (value < target.min || value > target.max) { inputError = "数值超出允许范围"; return; }
                if (target.integer && value != Math.rint(value)) { inputError = "这个参数需要整数"; return; }
            } catch (NumberFormatException invalid) { inputError = "请输入有限数值，例如 2.5；不接受 NaN 或 Infinity"; return; }
            closeDialog();
            if (current == Page.ACOUSTICS || current == Page.AMBIENT) {
                target.write.accept(value);
                saveEnvironment(current);
            } else edit(() -> target.write.accept(value));
            return;
        }
        Runnable action = dialogAction;
        closeDialog();
        if (action != null) action.run();
    }

    private void closeDialog() {
        if (dialogTitle != null) {
            EffectsMotion opacity = dialogProgress.copy();
            EffectsMotion.Spring offset = dialogOffset.copy();
            opacity.retarget(0, now, reducedMotion ? 90 : motionMs(130));
            offset.retarget(reducedMotion ? 0 : 10, now, spatialTime());
            retiringDialog = new Dialog(dialogTitle, dialogBody, input.getText(), inputError, numeric != null || naming,
                    naming, dialogScroll.value(now), opacity, offset);
        }
        pressedTarget = null;
        hits.clear();
        input.setFocused(false);
        dialogTitle = dialogBody = null;
        dialogAction = null;
        numeric = null;
        naming = false;
        inputError = "";
    }

    @Override
    public boolean onMouseClicked(double relativeX, double relativeY, int button) {
        if (!ownsInput || closing || !hostAlive || layout == null) return true;
        mouseX = viewport.toDesign(relativeX);
        mouseY = viewport.toDesign(relativeY);
        if (TouchSettings.ENABLED && button == 0 && releasedTouch != null && System.nanoTime() < suppressClickUntil
                && releasedTouch.contains(mouseX, mouseY)) {
            releasedTouch = null;
            return true;
        }
        if (button == 1 && dialogTitle == null && menu == null) {
            for (int i = hits.size() - 1; i >= 0; i--) {
                Hit hit = hits.get(i);
                if (hit.contains(mouseX, mouseY) && (hit.id.startsWith("preset.use.") || hit.id.startsWith("preset.body."))) {
                    openPresetMenu(hit.id.substring(hit.id.indexOf('.', 7) + 1), hit.box);
                    return true;
                }
            }
            return true;
        }
        if (button != 0) return true;
        if (retiringDialog != null && dialogTitle == null || retiringMenu != null && menu == null) return true;
        if (dialogTitle != null) {
            dispatchClick(mouseX, mouseY);
            return true;
        }
        if (menu != null) {
            if (!menuBox().contains(mouseX, mouseY)) closeMenu();
            else dispatchClick(mouseX, mouseY);
            return true;
        }
        if (!layout.surface.contains(mouseX, mouseY)) { dispose(); return true; }
        if (!searchBox.contains(mouseX, mouseY)) search.setFocused(false);
        dispatchClick(mouseX, mouseY);
        return true;
    }

    private void dispatchClick(double x, double y) {
        Hit found = findHit(x, y);
        if (drag != null && !Mouse.isButtonDown(0)) {
            // 触屏抬手可能比下一次轮询更早，按捕获对象结算，不能让移动后的音球穿透到空白区域。
            if (TouchSettings.ENABLED && !dragChanged && drag.graph && trackGesture == null) applyDrag(x, y);
            finishDrag(true);
            return;
        }
        if (found == null) return;
        if (found.id.endsWith(".reset") || found.id.endsWith(".refresh") || found.id.startsWith("eq.flatten")) {
            rotating = found.id;
            refreshTurn.snap(0);
            refreshTurn.retarget(1, now, motionMs(390));
        }
        if (found.drag == null) {
            EffectsMotion.Spring state = press.computeIfAbsent(found.id, ignored -> new EffectsMotion.Spring(0, EffectsMotion.Scheme.FAST_SPATIAL));
            state.retarget(1, now, spatialTime());
            if (Mouse.isButtonDown(0)) pressedTarget = found;
            else {
                state.snap(.6);
                state.retarget(0, now, spatialTime());
            }
        }
        if (found.drag != null) {
            beginDrag(found);
            applyDrag(x, y);
            if (!Mouse.isButtonDown(0)) finishDrag(true);
        } else if (found.click != null) found.click.run();
    }

    private Hit findHit(double x, double y) {
        for (int i = hits.size() - 1; i >= 0; i--) if (hits.get(i).contains(x, y)) return hits.get(i);
        return null;
    }

    private void beginDrag(Hit hit) {
        if (drag != null || busy || loading || dialogTitle != null || menu != null) return;
        search.setFocused(false);
        drag = hit;
        boolean editing = hit.id.startsWith("field.") || hit.id.startsWith("eq.") || hit.id.startsWith("deq.");
        dragBaseline = editing && editor != null ? editor.copy() : null;
        dragStrength = strength;
        dragStable = stableMs;
        dragChanged = false;
        touchGraphOwned = false;
        if (hit.click != null) hit.click.run();
        if (hit.graphX != null) hit.graphX.accept(mouseX);
    }

    private void applyDrag(double x, double y) {
        if (drag == null) return;
        if (drag.id.startsWith("tracks.node.")) {
            if (trackGesture.start().count() != tracks.field().count()) {
                finishDrag(false);
                return;
            }
            if (!trackGesture.moving(tracks.field(), x, y, dragChanged)) return;
            tracks.move(trackGesture.index(), trackGesture.right(x), trackGesture.front(y));
            trackMotion.drag(tracks.field(), trackGesture.index());
            dragChanged = true;
            return;
        }
        double value = drag.graph ? EffectsLayout.gainAtY(y, drag.box) : drag.vertical ? y
                : Math.max(0, Math.min(1, (x - drag.box.x()) / Math.max(1, drag.box.width())));
        try {
            drag.drag.accept(value);
            dragChanged = true;
        } catch (IllegalArgumentException invalid) {
            message(errorMessage(invalid), NoticeTone.ERROR);
            finishDrag(false);
        }
    }

    private void advancePointer() {
        boolean down = Mouse.isButtonDown(0);
        if (!ownsInput || closing || !hostAlive || layout == null) { endPointerInteraction(); wasDown = down; return; }
        if (menu != null || dialogTitle != null || retiringMenu != null || retiringDialog != null) {
            if (drag != null || touchingScroll) endPointerInteraction();
            wasDown = down;
            return;
        }
        TouchGestures gestures = TouchGestures.get();
        if (down && !wasDown && presentation > .9) {
            releasedTouch = null;
            Hit hit = findHit(mouseX, mouseY);
            if (hit != null && hit.drag != null) beginDrag(hit);
        }
        if (drag != null) {
            boolean verticalScroll = TouchSettings.ENABLED && gestures.isVerticalDrag();
            if (TouchSettings.ENABLED && drag.graph && gestures.longPressElapsed()) touchGraphOwned = true;
            // 横向滑条让位纵向滚动；图形/竖推子触屏长按后才拥有纵向编辑权。
            if (verticalScroll && (drag.graph ? !touchGraphOwned : !drag.vertical)) finishDrag(false);
            else if (!down) {
                if (trackGesture != null && (!TouchSettings.ENABLED || touchGraphOwned)) applyDrag(mouseX, mouseY);
                finishDrag(true);
            }
            else if (!TouchSettings.ENABLED || !drag.graph || touchGraphOwned) applyDrag(mouseX, mouseY);
        }
        if (TouchSettings.ENABLED && gestures.isVerticalDrag() && drag == null
                && pageClip.contains(viewport.toDesign(gestures.startX() - getX()), viewport.toDesign(gestures.startY() - getY()))) {
            if (gestures.claimedBy() == null) gestures.claim(this);
            if (gestures.claimedBy() == this) {
                if (!touchingScroll) touchScroll = scrollAt(viewport.toDesign(gestures.startX() - getX()),
                        viewport.toDesign(gestures.startY() - getY()));
                touchScroll.drag(-viewport.toDesign(gestures.dy()), now);
                touchingScroll = true;
            }
        } else if (touchingScroll && !down) {
            double velocity = gestures.velocityY();
            double distance = Math.min(500, velocity * velocity / (2 * Math.max(.001, TouchSettings.FLING_DECEL)));
            if (!reducedMotion) touchScroll.move(-Math.signum(velocity) * viewport.toDesign(distance), now, motionMs(450));
            touchingScroll = false;
        }
        wasDown = down;
    }

    private void endPointerInteraction() {
        // 失焦、切页和关闭并非点按。拖过的声场已经发布，未移动的抓取不能误切静音。
        finishDrag(trackGesture == null);
        pressedTarget = releasedTouch = null;
        touchingScroll = false;
        touchScroll = null;
    }

    private void finishDrag(boolean commit) {
        if (drag == null) return;
        Hit ended = drag;
        drag = null;
        touchGraphOwned = false;
        if (ended.id.startsWith("tracks.node.")) {
            if (commit && trackGesture.click(tracks.field(), dragChanged)) tracks.mute(trackGesture.index());
            trackGesture = null;
        } else if (!commit) {
            if (dragBaseline != null) editor = dragBaseline;
            strength = dragStrength;
            stableMs = dragStable;
        } else if (dragChanged) {
            if (ended.id.startsWith("acoustics.")) saveEnvironment(Page.ACOUSTICS);
            else if (ended.id.startsWith("ambient.")) saveEnvironment(Page.AMBIENT);
            else if (dragBaseline != null && edits.finish(dragBaseline, editor)) commitEditor();
        }
        dragBaseline = null;
        dragChanged = false;
        if (TouchSettings.ENABLED) {
            releasedTouch = ended;
            suppressClickUntil = System.nanoTime() + 100_000_000L;
        }
    }

    /** 空控件树只收到一次 wheel；不调用父类的递归派发，也不重新读取原生滚轮。 */
    @Override
    public void onDWheelReceived(double absoluteX, double absoluteY, int amount) {
        if (!ownsInput || closing || !hostAlive || amount == 0 || layout == null
                || retiringDialog != null && dialogTitle == null || retiringMenu != null && menu == null) return;
        double x = viewport.toDesign(absoluteX - getX()), y = viewport.toDesign(absoluteY - getY());
        if (dialogTitle != null) {
            if (dialogViewport.contains(x, y)) dialogScroll.move(-amount / 120.0 * 40, now, motionMs(210));
            return;
        }
        if (menu != null) {
            if (menuBox().contains(x, y)) menuScroll.move(-amount / 120.0 * 40, now, motionMs(210));
            return;
        }
        if (drag != null || !layout.surface.contains(x, y)) return;
        search.setFocused(false);
        scrollAt(x, y).move(-amount / 120.0 * 54, now, reducedMotion ? 0 : motionMs(230));
    }

    @Override
    public boolean onKeyTyped(char character, int keyCode) {
        if (!ownsInput || closing || !hostAlive) return false;
        boolean enter = keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER;
        if (keyCode == Keyboard.KEY_ESCAPE) {
            if (dialogTitle != null) { closeDialog(); return true; }
            if (menu != null) { closeMenu(); return true; }
            if (search.isFocused()) { search.setFocused(false); return true; }
            if (selectedGroup >= 0 && !layout.splitEffects()) { navigate(Page.EFFECTS, -1); return true; }
            return false;
        }
        if (dialogTitle != null) {
            if (enter) { acceptDialog(); return true; }
            if (numeric != null || naming) input.textboxKeyTyped(character, keyCode);
            return true;
        }
        if (menu != null) return true;
        if (search.isFocused()) {
            if (enter || keyCode == Keyboard.KEY_TAB) search.setFocused(false);
            else search.textboxKeyTyped(character, keyCode);
            return true;
        }
        boolean ctrl = Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL);
        boolean shift = Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT);
        if (ctrl && keyCode == Keyboard.KEY_Z) { if (shift) redo(); else undo(); return true; }
        if (ctrl && keyCode == Keyboard.KEY_Y) { redo(); return true; }
        if (keyCode == Keyboard.KEY_TAB) {
            int pageCount = pages.length;
            navigate(pages[(current.ordinal() + (shift ? pageCount - 1 : 1)) % pageCount], -1);
            return true;
        }
        boolean bandEditor = current == Page.EQ || (current == Page.EFFECTS && layout != null && layout.splitEffects()
                && editor != null && visibleGroup >= 0 && "equalizer".equals(editor.groupKey(visibleGroup)));
        if (bandEditor && editor != null && !busy) {
            try {
                ViperEqualizerModel model = new ViperEqualizerModel(editor);
                selectedBand = Math.max(0, Math.min(model.bandCount() - 1, selectedBand));
                if (keyCode == Keyboard.KEY_LEFT) selectedBand = (selectedBand + model.bandCount() - 1) % model.bandCount();
                else if (keyCode == Keyboard.KEY_RIGHT) selectedBand = (selectedBand + 1) % model.bandCount();
                else if (keyCode == Keyboard.KEY_UP || keyCode == Keyboard.KEY_DOWN) {
                    int band = selectedBand;
                    double next = model.gains()[band] + (keyCode == Keyboard.KEY_UP ? 1 : -1) * (shift ? .1 : .5);
                    edit(() -> new ViperEqualizerModel(editor).setBandGainQuiet(band, next));
                }
            } catch (IllegalArgumentException invalid) { message("请先恢复有效的 EQ 布局：" + errorMessage(invalid), NoticeTone.ERROR); }
        }
        return true;
    }

    public void handleEscape() { dispose(); }

    @Override
    public void dispose() {
        if (closing) return;
        endPointerInteraction();
        search.setFocused(false);
        input.setFocused(false);
        closeMenu();
        closeDialog();
        super.dispose();
    }

    /** 宿主已经结束时不再等待退场时钟；释放页面 Paint，但不释放借用的 Canvas/字体。 */
    public void onHostClosed() {
        if (!hostAlive) return;
        endPointerInteraction();
        hostAlive = false;
        pendingAcoustics.clear();
        pendingPreset = null;
        presetMotion.clear();
        heading.clear();
        operation++;
        search.setFocused(false);
        input.setFocused(false);
        closeMenu();
        closeDialog();
        hits.clear();
        hover.clear();
        values.clear();
        selection.clear();
        shape.clear();
        press.clear();
        pressedTarget = null;
        departing.clear();
        clearEffectTransitions();
        retiringMenu = null;
        retiringDialog = null;
        edits.reset();
        if (painter != null) { painter.close(); painter = null; }
    }
}
