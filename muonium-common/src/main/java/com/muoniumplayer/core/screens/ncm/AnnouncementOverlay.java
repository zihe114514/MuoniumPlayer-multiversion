package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.ScissorClipManager;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.screens.ncm.effects.EffectsMotion;
import com.muoniumplayer.core.update.Announcement;
import com.muoniumplayer.core.update.AnnouncementChecker;
import com.muoniumplayer.core.update.AnnouncementImageCache;
import com.muoniumplayer.core.utils.KeyboardUtils;
import com.muoniumplayer.core.utils.other.BrowserUtils;

import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaShapes;
import io.github.humbleui.types.Rect;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.muoniumplayer.core.screens.ncm.AnnouncementButton.Style;
import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 播放器公告中心。宿主转交尺寸与输入，三个专栏共用同一个滚动视口。 */
public final class AnnouncementOverlay extends NCMPanel {
    private static final double WIDTH = 864;
    private static final double HEIGHT = 648;
    private static final double DESKTOP_ASPECT = 4.0 / 3.0;
    private static final int FOLDED_LINES = 3;
    private static final String[] TABS = {"公告", "赞助", "交流群"};
    private static final String[] GLYPHS = {SPlayerIcons.MEGAPHONE, SPlayerIcons.HEART, SPlayerIcons.USERS};
    private static final String[] TITLES = {"公告中心", "支持项目", "加入交流群"};
    private final SPlayerSettingsFonts fonts = new SPlayerSettingsFonts();
    private final AnnouncementButton[] tabHits = new AnnouncementButton[TABS.length];
    private final EffectsMotion.Spring leading = new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    private final EffectsMotion.Spring trailing = new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    private final Tween headerHover = new Tween(0, 175, SettingsMotion.CSS_EASE);
    private final SPlayerSettingsMotion.Press pulse = new SPlayerSettingsMotion.Press();
    private AnnouncementButton close, refresh, done;
    private Panel header, footer;
    private double inset, pad, spin;
    private long now, spinStart;
    private boolean spinning;
    private double spinUntil;
    private final Tween topShade = new Tween(0, 130, SettingsMotion.EASE_OUT);
    private final Tween bottomShade = new Tween(0, 130, SettingsMotion.EASE_OUT);
    private boolean compact;
    private int unread;

    private final NcmExpressiveLayout layout = new NcmExpressiveLayout();
    private final SheetClock clock = SheetClock.cascade();
    private final AnnouncementMotion motion = new AnnouncementMotion();
    private final AnnouncementImageCache images = new AnnouncementImageCache();
    private final Map<String, Boolean> expanded = new HashMap<>();
    private final List<CardView> cards = new ArrayList<>();
    private final double[] scrollMemory = new double[3];

    private AnnouncementChecker.Snapshot snapshot;
    private List<Announcement> entries = List.of();
    private Panel dialog;
    private Panel tabs;
    private Panel scrollRoot;
    private Panel content;
    private Panel empty;
    private ScrollPanel viewport;
    private double presentation;
    private boolean closing;
    private boolean released;
    private boolean refreshRequested;
    private String status = "";
    private long contentArrived;

    @Override
    protected boolean isDismissing() { return closing; }

    public boolean shouldClose() { return clock.isGone(); }

    /** 保留关闭整批已读；图片仍要画退场，直到宿主真正移除才释放。 */
    public void dispose() {
        if (closing) return;
        AnnouncementChecker.markAllRead();
        closing = true;
        clock.requestDismiss();
    }

    public void releaseResources() {
        if (released) return;
        released = true;
        images.close();
        fonts.close();
    }

    public void handleEscape() { dispose(); }

    @Override
    public void renderWidget(double mouseX, double mouseY, int dWheel) {
        layout.render(this, mouseX, mouseY, dWheel, (x, y, input) -> {
            super.renderWidget(x, y, 0);
            if (!closing && motion.acceptsInput() && input != 0) viewport.forwardWheel(input);
        });
    }

    @Override
    public void onMouseClickReceived(double mouseX, double mouseY, int button) {
        layout.dispatch(this, mouseX, mouseY, button, (x, y, input) -> super.onMouseClickReceived(x, y, input));
    }

    @Override
    public void onDWheelReceived(double mouseX, double mouseY, int dWheel) {
        if (closing || !motion.acceptsInput()) return;
        viewport.forwardWheel(dWheel);
    }

    @Override
    public void onInit() {
        setBeforeRenderCallback(() -> {
            presentation = TransitionCurveCache.MOTION.at(clock.tick());
            now = SPlayerStyle.frameNanos();
        });
        dialog = NcmExpressive.shell(this, WIDTH, () -> HEIGHT, () -> presentation, this::dispose);
        useClickBounds();
        dialog.useClickBounds();
        dialog.setBeforeRenderCallback(this::measure);
        buildHeader();
        buildTabs();

        viewport = new ScrollPanel() {
            @Override protected boolean acceptsTouchInput() {
                return !closing && motion.acceptsInput();
            }
        };
        dialog.addChild(viewport);
        viewport.setAlignment(ScrollPanel.Alignment.VERTICAL).setSpacing(0).setScrollStrength(52)
                .setIndicatorInsideViewport().setIndexedVerticalLayout();
        scrollRoot = new Panel();
        viewport.addChild(scrollRoot);
        scrollRoot.setClickable(false);
        content = new Panel() {
            @Override protected boolean shouldClickChildren(double x, double y) {
                return !closing && motion.acceptsInput() && insideViewport(x, y);
            }
            @Override protected boolean shouldRenderChildren(AbstractWidget<?> child, double x, double y) {
                return child.getY() + child.getHeight() >= viewport.getY()
                        && child.getY() <= viewport.getY() + viewport.getHeight();
            }
        };
        scrollRoot.addChild(content);
        content.setClickable(false);
        content.useClickBounds();
        buildEmpty();
        buildFooter();
    }

    private void buildHeader() {
        header = new Panel() {
            @Override public void onRender(double x, double y) {
                drawHeading(this, x, y);
            }
        };
        dialog.addChild(header);
        header.setClickable(false);
        close = new AnnouncementButton(dialog, fonts, Style.CLOSE, SPlayerIcons.CLOSE, () -> "", this::dispose);
        close.setTooltip("关闭");
    }

    private void drawHeading(Panel host, double mx, double my) {
        var p = NcmExpressivePalette.live();
        double x = host.getX(), cy = host.getY() + host.getHeight() / 2;
        double edge = x + host.getWidth() - 52;
        float alpha = host.getAlpha();
        double rise = clock.layer(.02, .60);
        double hot = headerHover.update(host.isHovered(mx, my, x, cy - 22, 46, 44)
                || (!compact && host.isHovered(mx, my, edge - 116, cy - 20, 116, 40)) ? 1 : 0, now);
        double beat = pulse.value(now);
        double r = (compact ? 17 : 22) + hot * 1.5 + beat;
        double cx = x + (compact ? 17 : 22);
        fill(cx - r, cy - r, 2 * r, 2 * r, 13 + hot * 5, a(p.primary(), .14 + hot * .05, alpha));
        SkijaGfx.pushMatrix();
        try {
            SkijaGfx.translate(cx, cy);
            SkijaGfx.rotateZ((float) (-18 * (1 - rise) + 7 * hot - 8 * beat));
            SPlayerIcons.draw(GLYPHS[motion.visible()], 0, 0, r * 1.08,
                    a(p.primary(), rise * motion.alpha(), alpha));
        } finally {
            SkijaGfx.popMatrix();
        }
        double left = x + (compact ? 45 : 58);
        double limit = edge - left - (compact ? 0 : 135);
        if (fonts.get(14, false) != null) {
            double dy = 7 * (1 - rise) + motion.offset() * .22;
            text(fonts.get(compact ? 18 : 22, true), TITLES[motion.visible()], left,
                    cy + dy - (compact ? 0 : 10), limit, a(p.text(), motion.alpha(), alpha));
            if (!compact) text(fonts.get(13, false), sectionSummary(), left, cy + 14 + dy, limit,
                    a(p.muted(), motion.alpha(), alpha));
        }
        if (compact) return;
        for (int i = 0; i < 27; i++) {
            double band = Math.sin(Math.PI * (i + 1) / 28);
            double wave = Math.sin(i * .91 + (1 - rise) * 6 + hot * 2 + beat * 1.7 + spin * .025);
            double height = 3 + band * (2 + wave * wave * (12 + beat * 13 + hot * 12)) * rise;
            fill(edge - 114 + i * 4.2, cy - height / 2, 2.2, height, 1.1,
                    a(p.primary(), .23 + band * (.30 + .22 * beat), alpha));
        }
    }

    private String sectionSummary() {
        return switch (motion.visible()) {
            case 1 -> "自愿赞助，支持 MuoniumPlayer 的开发与维护";
            case 2 -> "分享歌单、交流使用体验与反馈问题";
            default -> "共 " + entries.size() + " 条公告  ·  " + (unread == 0 ? "全部已读" : unread + " 条未读");
        };
    }

    private void buildTabs() {
        tabs = new Panel() {
            @Override public void onRender(double mx, double my) {
                double rate = 2.3 / SheetClock.speed();
                boolean forward = motion.target() > leading.value(now);
                leading.retarget(motion.target(), now, rate * (forward ? 1.1 : .85));
                trailing.retarget(motion.target(), now, rate * (forward ? .85 : 1.1));
                double start = leading.value(now), end = trailing.value(now) + 1;
                fill(getX() + start * tabWidth(), getY(), (end - start) * tabWidth(), getHeight(),
                        getHeight() / 2, a(NcmExpressivePalette.live().primary(), .15, getAlpha()));
            }
        };
        dialog.addChild(tabs);
        tabs.setClickable(false);
        for (int i = 0; i < TABS.length; i++) {
            int tab = i;
            tabHits[i] = new AnnouncementButton(tabs, fonts, Style.TAB, GLYPHS[i],
                    () -> TABS[tab], () -> selectSection(tab));
            tabHits[i].active = i == 0;
        }
    }

    private double tabWidth() { return tabs.getWidth() / TABS.length; }

    private void buildEmpty() {
        empty = new Panel() {
            @Override public void onRender(double mx, double my) {
                boolean busy = AnnouncementChecker.isFetching();
                var p = NcmExpressivePalette.live();
                double cx = getX() + getWidth() / 2, cy = getY() + getHeight() / 2 - 18;
                circle(cx, cy, 28, a(p.primary(), .10, getAlpha()));
                SkijaGfx.pushMatrix();
                try {
                    SkijaGfx.translate(cx, cy);
                    if (busy) SkijaGfx.rotateZ((float) spin);
                    SPlayerIcons.draw(busy ? SPlayerIcons.LOADER : GLYPHS[motion.visible()],
                            0, 0, 26, a(p.primary(), 1, getAlpha()));
                } finally {
                    SkijaGfx.popMatrix();
                }
                if (fonts.get(16, true) != null) textCentered(fonts.get(16, true),
                        busy ? "正在获取内容…" : "暂无" + TABS[motion.visible()] + "消息",
                        getX(), cy + 52, getWidth(), a(p.muted(), 1, getAlpha()));
            }
        };
        content.addChild(empty);
        empty.setClickable(false);
    }

    private void shadeEdges(NcmExpressivePalette p, double overflow) {
        double scroll = viewport.actualScrollOffset;
        double top = topShade.update(scroll > 1 ? 1 : 0, now);
        double bottom = bottomShade.update(scroll < overflow - 1 ? 1 : 0, now);
        int clear = p.surface() & 0xFFFFFF;
        double x = viewport.getX(), y = viewport.getY();
        float alpha = content.getAlpha();
        if (top > .001) SkijaShapes.roundedRectGradient(x, y, contentWidth(), 16, 0,
                a(clear, .98 * top, alpha), clear, false);
        if (bottom > .001) SkijaShapes.roundedRectGradient(x, y + viewport.getHeight() - 24,
                contentWidth(), 24, 0, clear, a(clear, .98 * bottom, alpha), false);
    }

    private void buildFooter() {
        footer = new Panel() {
            @Override public void onRender(double mx, double my) {
                var p = NcmExpressivePalette.live();
                double overflow = content.getHeight() - viewport.getHeight();
                shadeEdges(p, overflow);
                fill(getX(), getY(), getWidth(), 1, 0, a(p.text(), .085, getAlpha()));
                if (overflow > 0) fill(getX(), getY(), getWidth() * viewport.actualScrollOffset / overflow,
                        2, 1, a(p.primary(), .72 * motion.alpha(), getAlpha()));
                double width = refresh.getX() - getX() - 12;
                if (width > 35 && fonts.get(13, false) != null) text(fonts.get(13, false), footerText(),
                        getX(), getY() + getHeight() / 2, width, a(p.muted(), 1, getAlpha()));
            }
        };
        dialog.addChild(footer);
        footer.setClickable(false).setTooltip(this::footerText);
        refresh = new AnnouncementButton(footer, fonts, Style.REFRESH, SPlayerIcons.REFRESH,
                () -> compact ? "" : AnnouncementChecker.isFetching() ? "同步中" : "刷新", this::beginRefresh);
        refresh.setTooltip("刷新");
        done = new AnnouncementButton(footer, fonts, Style.DONE, SPlayerIcons.CHECK, () -> "看完了", this::dispose);
    }

    /** 所有尺寸在 ScrollPanel 排版之前提交；异步内容用不可变快照一次取齐。 */
    private void measure() {
        double maxWidth = Math.max(1, getWidth() - 32);
        double maxHeight = Math.max(1, getHeight() - 28);
        double aspect = Math.min(DESKTOP_ASPECT, maxWidth / maxHeight);
        double width = Math.max(1, Math.min(WIDTH, Math.min(maxWidth, maxHeight * aspect)));
        double height = Math.max(1, Math.min(HEIGHT, Math.min(maxHeight, width / aspect)));
        dialog.setBounds(width, height);
        dialog.center();
        dialog.setPosition(dialog.getRelativeX(), dialog.getRelativeY() + (1 - presentation) * 22);
        dialog.setAlpha((float) presentation);
        layoutControls(width, height);

        boolean switched = !closing && motion.tick(now, SheetClock.speed());
        AnnouncementChecker.Snapshot current = AnnouncementChecker.snapshot();
        if (snapshot == null || (!closing && (switched || snapshot != current))) {
            snapshot = current;
            entries = entriesFor(motion.visible());
            contentArrived = now;
            if (switched) viewport.targetScrollOffset = viewport.actualScrollOffset = scrollMemory[motion.visible()];
        }
        if (!closing) unread = AnnouncementChecker.unreadCount();
        content.setAlpha((float) motion.alpha());
        content.setPosition(motion.offset(), 0);
        content.setClickable(motion.acceptsInput());
        ensureCards(entries.size());
        double y = 5;
        boolean changed = switched;
        for (int i = 0; i < cards.size(); i++) {
            CardView view = cards.get(i);
            boolean shown = i < entries.size();
            if (view.row.isHidden() == shown) changed = true;
            view.row.setHidden(!shown);
            if (!shown) continue;
            double oldHeight = view.row.getHeight();
            measureCard(view, entries.get(i), now);
            view.row.setPosition(0, y);
            if (view.anchor) {
                // 从长文底部收起时让读者看见同一条公告，不跌落到后面的内容。
                double shift = Math.min(Math.max(0, viewport.actualScrollOffset - y + 5),
                        Math.max(0, oldHeight - view.row.getHeight()));
                viewport.actualScrollOffset -= shift;
                viewport.targetScrollOffset = Math.max(0, viewport.targetScrollOffset - shift);
                if (view.open.value() == 0 || viewport.actualScrollOffset <= y - 5) view.anchor = false;
            }
            double delay = Math.min(i, 4) * .06;
            double reveal = clock.layer(.10 + delay, .70 + delay);
            double arrival = NcmPromptMotion.reveal(contentArrived, now, 480 / SheetClock.speed());
            view.row.setAlpha((float) (reveal * arrival));
            view.plate.setPosition(0, (1 - reveal) * 16 + (1 - arrival) * 5);
            y += view.row.getHeight() + 12;
            changed |= oldHeight != view.row.getHeight();
        }
        empty.setHidden(!entries.isEmpty());
        empty.setBounds(0, 0, contentWidth(), Math.max(120, viewport.getHeight()));
        double contentHeight = entries.isEmpty() ? empty.getHeight() : y;
        changed |= content.getWidth() != contentWidth() || content.getHeight() != contentHeight;
        content.setBounds(contentWidth(), contentHeight);
        scrollRoot.setBounds(contentWidth(), contentHeight);
        if (changed) viewport.invalidateLayout();
        if (refreshRequested && !AnnouncementChecker.isFetching()) {
            refreshRequested = false;
            status = "当前内容 · " + snapshot.announcements().size() + " 条公告 / "
                    + snapshot.sponsorships().size() + " 项赞助 / " + snapshot.communities().size() + " 个交流群";
            pulse.trigger(now);
        }
    }

    private void layoutControls(double width, double height) {
        compact = width < 540 || height < 395;
        inset = compact ? 14 : 26;
        pad = compact ? 14 : 22;
        double heading = compact ? 54 : 76;
        double bar = compact ? 52 : 68;
        double top = heading + (compact ? 39 : 50);
        header.setBounds(inset, 0, contentWidth(), heading);
        close.place(now, width - inset - 34, heading / 2 - 17, 34, 34);
        tabs.setBounds(inset, heading, Math.min(contentWidth(), 326), compact ? 31 : 36);
        tabs.setAlpha((float) clock.layer(.04, .52));
        for (int i = 0; i < TABS.length; i++) {
            tabHits[i].active = i == motion.target();
            tabHits[i].place(now, i * tabWidth(), 0, tabWidth(), tabs.getHeight());
        }
        viewport.setBounds(inset, top, contentWidth() + 8, Math.max(1, height - top - bar));
        footer.setBounds(inset, height - bar, contentWidth(), bar);
        footer.setAlpha((float) clock.layer(.16, .74));
        double button = compact ? 34 : 38;
        double right = contentWidth() - (compact ? 92 : 108);
        double refreshWidth = compact ? button : 100;
        done.place(now, right, (bar - button) / 2, contentWidth() - right, button);
        refresh.place(now, right - 10 - refreshWidth, (bar - button) / 2, refreshWidth, button);
        if (!spinning && AnnouncementChecker.isFetching()) startSpin();
        if (spinning) {
            double rotations = (now - spinStart) / 840_000_000.0;
            if (AnnouncementChecker.isFetching()) spinUntil = Math.floor(rotations) + 1;
            if (rotations >= spinUntil) spinning = false;
            spin = spinning ? 360 * rotations : 0;
        }
        refresh.angle = spin;
    }

    private void startSpin() {
        if (spinning) return;
        spinUntil = 1;
        spinStart = now;
        spinning = true;
    }

    private List<Announcement> entriesFor(int section) {
        return section == 1 ? snapshot.sponsorships() : section == 2 ? snapshot.communities() : snapshot.announcements();
    }

    private boolean insideViewport(double x, double y) {
        return x >= viewport.getX() && x <= viewport.getX() + viewport.getWidth()
                && y >= viewport.getY() && y <= viewport.getY() + viewport.getHeight();
    }

    private double contentWidth() { return Math.max(1, dialog.getWidth() - inset * 2); }

    private void selectSection(int section) {
        if (closing || section == motion.target()) return;
        scrollMemory[motion.visible()] = viewport.targetScrollOffset;
        motion.select(section);
        pulse.trigger(frameNanos());
        status = "";
    }

    private String footerText() {
        if (AnnouncementChecker.isFetching()) return "正在同步…";
        if (!status.isEmpty()) return status;
        if (motion.visible() != 0) return entries.size() + (motion.visible() == 1 ? " 项赞助方式" : " 个交流群");
        if (entries.isEmpty()) return "";
        if (unread == 0) return "全部已读";
        return compact ? unread + " 条未读" : "关闭后将全部公告标为已读";
    }

    private void beginRefresh() {
        if (AnnouncementChecker.refresh()) {
            startSpin();
            refreshRequested = true;
            status = "";
        }
    }

    private void ensureCards(int count) {
        while (cards.size() < count) cards.add(buildCard());
    }

    private void toggle(CardView view) {
        if (closing || !motion.acceptsInput() || view.full.length <= FOLDED_LINES) return;
        view.anchor = view.expanded;
        view.expanded = !view.expanded;
        expanded.put(cardKey(view.data), view.expanded);
        view.press.trigger(frameNanos());
        pulse.trigger(frameNanos());
    }

    private CardView buildCard() {
        CardView view = new CardView();
        view.row = new Panel();
        content.addChild(view.row);
        view.row.setClickable(false);
        view.plate = new Panel() {
            @Override protected boolean shouldClickChildren(double x, double y) {
                return !closing && motion.acceptsInput() && testHovered(x, y) && insideViewport(x, y);
            }
            @Override public void onRender(double x, double y) {
                double hot = view.hover.update(shouldClickChildren(x, y) ? 1 : 0, now);
                double press = view.press.value(now);
                var p = NcmExpressivePalette.live();
                int tone = view.tone(p);
                double d = 1.5 * press;
                fill(getX() + d, getY(), getWidth() - 2 * d, getHeight(), 16,
                        a(mix(p.container(), tone, .04 * hot + .045 * press), .96, getAlpha()));
                stroke(getX() + d, getY(), getWidth() - 2 * d, getHeight(), 16, 1,
                        a(tone, (view.unread ? .19 : .04) + .20 * hot + .14 * press, getAlpha()));
                view.drawHeading(tone);
            }
            @Override protected void beforeRenderChildren(double x, double y) {
                ScissorClipManager.begin(getX(), getY(), getWidth(), getHeight());
            }
            @Override protected void afterRenderChildren(double x, double y) { ScissorClipManager.end(); }
        };
        view.row.addChild(view.plate);
        view.plate.useClickBounds();
        view.plate.setOnClickCallback((x, y, button) -> {
            if (button == 0) toggle(view);
            return true;
        });
        view.textRail = NcmExpressive.surface(view.plate, () -> 0, () -> 19, () -> 3,
                () -> 16 + 9 * view.hover.value(), 1.5, () -> view.tone(NcmExpressivePalette.live()));
        buildCardArtwork(view);
        view.body = new Panel() {
            // 排版滚动之后才有本帧真实的屏幕位置，长文仅借用视口所需的行控件。
            @Override public void onRender(double x, double y) {
                int count = view.open.value() > 0 ? view.full.length : view.lines.length;
                view.firstLine = view.paragraphs.firstLine(viewport.getY() - getY());
                int visible = (int) Math.ceil(viewport.getHeight() / lineHeight()) + 1;
                ensureLines(view, Math.max(0, Math.min(visible, count - view.firstLine)));
            }
            @Override protected void beforeRenderChildren(double x, double y) {
                ScissorClipManager.begin(getX(), getY(), getWidth(), getHeight());
            }
            @Override protected void afterRenderChildren(double x, double y) { ScissorClipManager.end(); }
            @Override protected boolean shouldRenderChildren(AbstractWidget<?> child, double x, double y) {
                return child.getRelativeY() < getHeight();
            }
        };
        view.plate.addChild(view.body);
        view.body.setClickable(false);
        for (int i = 0; i < 3; i++) {
            int action = i;
            AnnouncementButton button = new AnnouncementButton(view.plate, fonts,
                    i == 0 ? Style.LINK : Style.SECONDARY, SPlayerIcons.EXTERNAL,
                    () -> view.actions.get(action).text(),
                    () -> openLink(view.actions.get(action).url()));
            button.setTooltip(() -> action < view.actions.size() ? view.actions.get(action).text() : "");
            view.buttons.add(button);
        }
        view.fold = new AnnouncementButton(view.plate, fonts, Style.FOLD, SPlayerIcons.CHEVRON_DOWN,
                () -> view.expanded ? "收起正文" : "展开全文", () -> toggle(view));
        return view;
    }

    private void buildCardArtwork(CardView view) {
        view.art = new Panel() {
            @Override public void onRender(double x, double y) {
                if (view.data == null || getWidth() <= 1) return;
                String url = view.data.image();
                images.request(url);
                AnnouncementImageCache.State state = images.state(url);
                view.imageState = state;
                if (state == AnnouncementImageCache.State.READY && !view.imageReady) {
                    view.imageReady = true;
                    view.imageArrived = now;
                }
                view.imageLoading.setHidden(state != AnnouncementImageCache.State.LOADING);
                view.imageHint.setHidden(state == AnnouncementImageCache.State.READY);
            }
        };
        view.plate.addChild(view.art);
        view.art.setClickable(false);
        NcmExpressive.surface(view.art, 0, 0, view.art::getWidth, view.art::getHeight, 12,
                () -> NcmExpressivePalette.live().input());
        // 背板先画，图片后画；否则子组件的填色会把异步图片盖住。
        Panel imageInk = new Panel() {
            @Override public void onRender(double x, double y) {
                if (view.imageState != AnnouncementImageCache.State.READY || view.data == null) return;
                float alpha = (float) NcmPromptMotion.reveal(view.imageArrived, now, 260);
                images.draw(view.data.image(), SkijaGfx.canvas(), Rect.makeXYWH((float) getX(), (float) getY(),
                        (float) getWidth(), (float) getHeight()), 12, "contain".equals(view.data.imageFit()), getAlpha() * alpha);
            }
        };
        view.art.addChild(imageInk);
        imageInk.setClickable(false).setBeforeRenderCallback(() -> imageInk.setBounds(0, 0, view.art.getWidth(), view.art.getHeight()));
        view.imageLoading = NcmExpressive.loading(view.art, () -> view.art.getWidth() * .5,
                () -> view.art.getHeight() * .5 - 12, () -> 36, () -> NcmExpressivePalette.live().primary());
        view.imageHint = NcmExpressive.centered(view.art, () -> view.imageState == AnnouncementImageCache.State.FAILED
                        ? "图片暂不可用 · 文字和链接仍可使用" : "正在加载图片…",
                () -> fonts.get(14, false), () -> view.art.getWidth() * .5, () -> view.art.getHeight() * .5 + 32,
                () -> view.art.getWidth() - 32, () -> NcmExpressivePalette.live().muted());
    }

    private void measureCard(CardView view, Announcement data, long now) {
        boolean rebound = view.data != data;
        if (rebound) {
            view.data = data;
            view.actions = AnnouncementCardContent.actionsFor(data);
            view.meta = AnnouncementCardContent.cardMeta(data, motion.visible());
            view.imageReady = view.anchor = false;
            view.imageState = AnnouncementImageCache.State.EMPTY;
            view.hover.jump(0);
            view.fold.reset();
            for (AnnouncementButton button : view.buttons) button.reset();
            view.art.setTooltip(data.imageAlt());
        }
        if (!closing) view.unread = motion.visible() == 0 && !AnnouncementChecker.isRead(data.id());
        view.textWidth = Math.max(1, contentWidth() - pad * 2);
        CFontRenderer font = fonts.get(15.5, false);
        CFontRenderer title = fonts.get(compact ? 17 : 19, true);
        long revision = font == null ? -1 : font.metricsRevision();
        boolean ready = font != null && font.areGlyphsLoaded(data.body());
        CFontRenderer strong = fonts.get(16, true);
        boolean wrapped = rebound || !ready || font != view.font || strong != view.strong
                || revision != view.revision || !data.body().equals(view.source)
                || view.wrappedWidth != view.textWidth;
        if (wrapped) {
            view.strong = strong;
            view.paragraphs = data.body().contains("\n")
                    ? AnnouncementParagraphs.layout(data.body(), (paragraph, heading) ->
                            NcmExpressive.wrap(heading ? strong : font, paragraph, view.textWidth))
                    : new AnnouncementParagraphs(data.body().isEmpty() ? new String[0]
                            : NcmExpressive.wrap(font, data.body(), view.textWidth));
            view.full = view.paragraphs.lines();
            view.font = font;
            view.revision = revision;
            view.source = data.body();
            view.wrappedWidth = view.textWidth;
        }
        if (wrapped || title != view.titleFont || title == null || !title.areGlyphsLoaded(data.title())) {
            view.titles = data.title().isEmpty() ? new String[0] : NcmExpressive.wrap(title, data.title(), view.textWidth);
            view.titleFont = title;
        }
        if (!closing) view.expanded = expanded.getOrDefault(cardKey(data), motion.visible() != 0 || view.unread);
        int count = view.expanded ? view.full.length : Math.min(FOLDED_LINES, view.full.length);
        if (wrapped || view.lines.length != count) {
            view.lines = new String[count];
            System.arraycopy(view.full, 0, view.lines, 0, count);
            if (count < view.full.length && count > 0 && font != null) {
                view.lines[count - 1] = font.trim(view.lines[count - 1],
                        Math.max(1, view.textWidth - font.getStringWidthD("…"))) + "…";
            }
        }
        boolean art = rebound ? !data.image().isEmpty() && AnnouncementChecker.isLinkAllowed(data.image()) : view.hasImage;
        view.hasImage = art;
        view.textRail.setHidden(art);
        view.art.setHidden(!art);
        double artHeight = art ? ("contain".equals(data.imageFit())
                ? Math.max(180, Math.min(280, view.textWidth * .38))
                : Math.max(140, Math.min(250, view.textWidth * .34))) : 0;
        double top = 46 + view.titles.length * titleHeight() + (view.titles.length == 0 ? 0 : 6);
        view.art.setBounds(pad, top, view.textWidth, artHeight);
        view.bodyTop = art ? top + artHeight + (count == 0 ? 0 : 12) : top;
        boolean fold = view.full.length > FOLDED_LINES;
        if (rebound || !fold) view.open.jump(view.expanded ? 1 : 0);
        double openness = view.open.update(view.expanded ? 1 : 0, now);
        int folded = Math.min(FOLDED_LINES, view.full.length);
        double preview = view.paragraphs.height(folded);
        double bodyHeight = preview + (view.paragraphs.height(view.full.length) - preview) * openness;
        view.body.setBounds(pad, view.bodyTop, view.textWidth, bodyHeight);
        view.body.setHidden(count == 0);
        view.plate.setShouldOverrideMouseCursor(fold);
        double bottom = layoutActions(view, fold, view.bodyTop + bodyHeight);
        double height = bottom + pad - 2;
        view.row.setBounds(contentWidth(), height);
        view.plate.setBounds(contentWidth(), height);
    }

    private double layoutActions(CardView view, boolean fold, double bottom) {
        double available = view.textWidth - (fold ? 116 : 0);
        int count = view.actions.size();
        boolean stack = available < count * 108;
        double x = pad, top = bottom + 12;
        var font = fonts.get(14, true);
        for (int i = 0; i < view.buttons.size(); i++) {
            AnnouncementButton button = view.buttons.get(i);
            button.setHidden(i >= count);
            if (i >= count) continue;
            double natural = font == null ? 120 : font.getStringWidthD(view.actions.get(i).text()) + 54;
            double width = stack ? view.textWidth : Math.min(Math.max(104, natural),
                    (available - 8 * (count - 1)) / count);
            button.place(now, x, top, width, 35);
            if (stack) top += 42;
            else x += width + 8;
        }
        view.fold.setHidden(!fold);
        view.fold.angle = 180 * view.open.value();
        view.fold.place(now, stack ? pad : pad + available + 8, top, stack ? view.textWidth : 108, 35);
        if (count == 0 && !fold) return bottom;
        return stack && !fold ? top - 7 : top + 35;
    }

    private void ensureLines(CardView view, int count) {
        while (view.labels.size() < count) {
            int index = view.labels.size();
            LabelWidget label = NcmExpressive.label(view.body,
                    () -> view.open.value() > 0 ? view.full[view.firstLine + index] : view.lines[view.firstLine + index],
                    () -> view.paragraphs.heading(view.firstLine + index) ? view.strong : view.font,
                    () -> 0, () -> view.paragraphs.top(view.firstLine + index) + lineHeight() * .5,
                    () -> view.textWidth, () -> {
                        var p = NcmExpressivePalette.live();
                        return view.paragraphs.heading(view.firstLine + index)
                                ? p.containerInk() : mix(p.containerInk(), p.muted(), .38);
                    });
            view.labels.add(label);
        }
        for (int i = 0; i < view.labels.size(); i++) {
            LabelWidget label = view.labels.get(i);
            label.setHidden(i >= count);
            if (i >= count) continue;
            int line = view.firstLine + i;
            label.setPosition(0, view.paragraphs.top(line));
            label.setAlpha(line < FOLDED_LINES ? 1 : (float) Math.min(1, view.open.value() * 3));
        }
    }

    private double titleHeight() { return compact ? 24 : 27; }
    private double lineHeight() { return AnnouncementParagraphs.LINE_HEIGHT; }

    private String cardKey(Announcement data) { return motion.visible() + ":" + data.id(); }

    private void openLink(String link) {
        if (closing || !motion.acceptsInput() || !AnnouncementChecker.isLinkAllowed(link)) return;
        if (BrowserUtils.open(link)) {
            status = "已在浏览器打开";
        } else {
            KeyboardUtils.setClipboardString(link);
            status = "地址已复制到剪贴板：" + link;
        }
    }

    private final class CardView {
        private Panel row, plate, art, body;
        private AbstractWidget<?> textRail, imageLoading;
        private LabelWidget imageHint;
        private AnnouncementButton fold;
        private final List<AnnouncementButton> buttons = new ArrayList<>();
        private final List<LabelWidget> labels = new ArrayList<>();
        private final Tween open = new Tween(0, 275, SettingsMotion.CSS_EASE);
        private final Tween hover = new Tween(0, 160, SettingsMotion.EASE_OUT);
        private final SPlayerSettingsMotion.Press press = new SPlayerSettingsMotion.Press();
        private Announcement data;
        private List<Announcement.Action> actions = List.of();
        private String[] full = new String[0], lines = new String[0], titles = new String[0];
        private String source = "", meta;
        private CFontRenderer font, titleFont, strong;
        private AnnouncementParagraphs paragraphs;
        private int firstLine;
        private long revision = -1;
        private double wrappedWidth = -1, textWidth, bodyTop;
        private boolean expanded, anchor, hasImage, imageReady, unread;
        private long imageArrived;
        private AnnouncementImageCache.State imageState = AnnouncementImageCache.State.EMPTY;

        int tone(NcmExpressivePalette p) {
            if (motion.visible() != 0) return p.primary();
            return switch (data.kind()) {
                case "warning" -> p.error();
                case "event" -> p.warning();
                case "fix" -> p.success();
                default -> p.primary();
            };
        }

        private String glyph() {
            if (motion.visible() != 0) return GLYPHS[motion.visible()];
            return switch (data.kind()) {
                case "warning" -> SPlayerIcons.TRIANGLE_ALERT;
                case "event" -> SPlayerIcons.RADIO;
                case "fix" -> SPlayerIcons.CHECK;
                case "feature" -> SPlayerIcons.SPARKLES;
                default -> SPlayerIcons.INFO;
            };
        }

        void drawHeading(int tone) {
            var small = fonts.get(13, false);
            if (small == null || titleFont == null) return;
            var p = NcmExpressivePalette.live();
            float alpha = plate.getAlpha();
            double x = plate.getX() + pad, y = plate.getY(), cy = y + 27;
            double right = x + textWidth;
            double dateWidth = Math.min(textWidth * .38, small.getStringWidthD(data.date()));
            SPlayerIcons.draw(glyph(), x + 8, cy, 16 + hover.value(), a(tone, 1, alpha));
            text(fonts.get(13, true), meta, x + 23, cy,
                    Math.max(1, textWidth - dateWidth - 42 - (unread ? 16 : 0)), a(tone, 1, alpha));
            if (unread) {
                double dot = right - dateWidth - 12;
                circle(dot, cy, 6 + hover.value() * 2, a(p.primary(), .14, alpha));
                circle(dot, cy, 3.5, a(p.primary(), 1, alpha));
            }
            if (dateWidth > 0) text(small, data.date(), right - dateWidth, cy, dateWidth, a(p.muted(), 1, alpha));
            for (int i = 0; i < titles.length; i++) {
                text(titleFont, titles[i], x, y + 46 + (i + .5) * titleHeight(), textWidth, a(p.text(), 1, alpha));
            }
        }
    }
}
