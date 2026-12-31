package com.muoniumplayer.core.screens.ncm;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.motion.SettingsMotion;
import com.muoniumplayer.core.rendering.ui.motion.Tween;
import com.muoniumplayer.core.rendering.ui.theme.SettingsPalette;
import com.muoniumplayer.core.screens.ncm.effects.EffectsMotion;
import com.muoniumplayer.render.skija.SkijaClip;
import com.muoniumplayer.render.skija.SkijaShapes;

import java.util.ArrayList;
import java.util.List;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;

/** 固定在页眉的分组索引。滚轮、点击、手势和滚动条都沿用正文自己的滚动位置。 */
final class SPlayerSettingsTabs extends AbstractWidget<SPlayerSettingsTabs> {
    private final SPlayerSettingsFonts fonts;
    private static final double ARROW = 30;
    private static final class Tab {
        final String group, title;
        AbstractWidget<?> head;
        final Tween hover = new Tween(0, 130, SettingsMotion.EASE_OUT);
        final Tween ink = new Tween(0, 150, SettingsMotion.CSS_EASE);
        double left, width;

        Tab(String title, AbstractWidget<?> head) {
            group = title;
            int note = title.indexOf(" · ");
            this.title = note < 0 ? title : title.substring(0, note);
            this.head = head;
        }
    }

    private final List<Tab> tabs = new ArrayList<>();
    private List<Tab> outgoing = List.of();
    private double oldOffset;
    private final ScrollPanel body;
    private final EffectsMotion.Spring start = spring(), end = spring();
    private final EffectsMotion scroll = new EffectsMotion(0);
    private final Tween prev = new Tween(0, 140, SettingsMotion.EASE_OUT);
    private final Tween next = new Tween(0, 140, SettingsMotion.EASE_OUT);
    private final Tween prevEnabled = new Tween(0, 155, SettingsMotion.EASE_OUT);
    private final Tween nextEnabled = new Tween(0, 155, SettingsMotion.EASE_OUT);
    private final SPlayerSettingsMotion.Press press = new SPlayerSettingsMotion.Press();
    private int selected = -1, requested = -1, pressed = -1;
    private double offset, goal, maximum, window, unit, padding, total;
    private long enteredAt;
    private SettingsPalette palette;
    private boolean active;

    SPlayerSettingsTabs(SPlayerSettingsFonts fonts, ScrollPanel body) {
        this.fonts = fonts;
        this.body = body;
        useClickBounds();
        setClickable(true);
        setShouldOverrideMouseCursor(true);
    }

    private static EffectsMotion.Spring spring() {
        return new EffectsMotion.Spring(0, EffectsMotion.Scheme.DEFAULT_SPATIAL);
    }

    private int written;

    void begin(long pageTime, boolean navigate) {
        written = 0;
        requested = -1;
        if (!navigate) return;
        outgoing = List.copyOf(tabs);
        oldOffset = padding - offset;
        tabs.clear();
        selected = pressed = -1;
        offset = goal = 0;
        enteredAt = pageTime;
        scroll.snap(0);
    }

    /** 搜索和联动项刷新只替换分组锚点，保留指示器速度、横向位置和悬停状态。 */
    void add(String title, AbstractWidget<?> head) {
        for (int i = written; i < tabs.size(); i++) {
            Tab tab = tabs.get(i);
            if (!tab.group.equals(title)) continue;
            if (i != written) tabs.add(written, tabs.remove(i));
            tab.head = head;
            written++;
            return;
        }
        tabs.add(written++, new Tab(title, head));
    }

    void finish() {
        if (tabs.size() > written) tabs.subList(written, tabs.size()).clear();
    }

    void frame(double unit, SettingsPalette palette, boolean active) {
        this.unit = unit;
        this.palette = palette;
        this.active = active;
    }

    private void layout() {
        var font = fonts.get(13.5 * unit, false);
        double x = 0;
        for (Tab tab : tabs) {
            tab.left = x;
            tab.width = font.getStringWidthD(tab.title) + 25 * unit;
            x += tab.width + 4 * unit;
        }
        total = x - 4 * unit;
        padding = total > getWidth() ? ARROW * unit : 0;
        window = getWidth() - 2 * padding;
        maximum = Math.max(0, total - window);
    }

    private void pan(double target, long now) {
        goal = Math.max(0, Math.min(maximum, target));
        scroll.retarget(goal, now, 235);
    }

    private double anchor(int i) {
        return Math.max(0, tabs.get(i).head.getRelativeY() + body.actualScrollOffset);
    }

    int sections() { return tabs.size(); }

    String title(int index) { return tabs.get(index).title; }

    double sectionOffset(int index) { return anchor(index); }

    /** 右侧滚动提示按视口真实位置取标题，点击标签的途中不提前切到终点。 */
    int visibleSection() {
        if (tabs.isEmpty()) return -1;
        if (body.actualScrollOffset > unit && body.isScrolledToEnd()
                && Math.abs(body.actualScrollOffset - body.targetScrollOffset) < unit) return tabs.size() - 1;
        for (int i = tabs.size() - 1; i > 0; i--) {
            if (anchor(i) <= body.actualScrollOffset + unit * 9) return i;
        }
        return 0;
    }

    private int current() {
        if (requested >= 0) {
            if (Math.abs(body.targetScrollOffset - requestedOffset) < .5) return requested;
            requested = -1;
        }
        return visibleSection();
    }

    private double requestedOffset;

    private void select(int index, long now) {
        Tab tab = tabs.get(index);
        if (selected < 0) {
            start.snap(tab.left);
            end.snap(tab.left + tab.width);
            tab.ink.jump(1);
        }
        start.retarget(tab.left, now, .78);
        end.retarget(tab.left + tab.width, now, .84);
        if (selected != index) {
            selected = index;
            if (tab.left < goal || tab.left + tab.width > goal + window) {
                pan(tab.left + (tab.width - window) * .5, now);
            }
        }
        if (goal > maximum) pan(maximum, now);
    }

    private int hit(double x) {
        if (x < padding || x >= padding + window) return -1;
        double pos = x - padding + offset;
        for (int i = 0; i < tabs.size(); i++) {
            Tab tab = tabs.get(i);
            if (pos >= tab.left && pos < tab.left + tab.width) return i;
        }
        return -1;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        if (tabs.isEmpty()) return;
        layout();
        long now = SPlayerSettingsMotion.now();
        select(current(), now);
        offset = scroll.value(now);
        double x = mouseX - getX();
        boolean over = active && testHovered(mouseX, mouseY);
        int hovered = over ? hit(x) : -1;
        double enter = SettingsMotion.enter(enteredAt, now, 0, 165, SettingsMotion.EASE_OUT);
        if (!outgoing.isEmpty()) drawPrevious(now);
        float alpha = getAlpha() * (float) enter;
        double cy = getY() + getHeight() * .5 + unit * 3 * (1 - enter);
        if (padding > 0) {
            arrow(true, over && x < padding, cy, alpha, now);
            arrow(false, over && x >= padding + window, cy, alpha, now);
        }
        double base = getX() + padding - offset;
        if (padding > 0) SkijaClip.beginClip(() -> SkijaShapes.roundedRect(
                getX() + padding, getY(), window, getHeight(), 0, 0xFF000000));
        try {
            double a = start.value(now), b = end.value(now);
            double squash = Math.min(1, Math.abs(start.velocity(now)) * unit / 820);
            double markH = unit * (30 - 2.5 * press.value(now) - 2 * squash);
            double stretch = Math.min(7 * unit, Math.abs(b - a) * .13) * squash;
            fill(base + a - stretch, cy - markH * .5, Math.max(unit, b - a + stretch * 2), markH, markH * .5,
                    a(palette.primary(), .15 + .055 * squash, alpha));
            for (int i = 0; i < tabs.size(); i++) {
                Tab tab = tabs.get(i);
                double h = tab.hover.update(i == hovered ? 1 : 0, now);
                double lit = tab.ink.update(i == selected ? 1 : 0, now);
                double down = i == pressed ? press.value(now) : 0;
                double height = (30 - down * 3) * unit;
                double left = base + tab.left;
                if (h > .001 || down > .001) {
                    fill(left, cy - height * .5, tab.width, height, height * .5,
                            a(palette.onSurface(), .06 * h + .06 * down, alpha));
                }
                int color = mix(mix(palette.onSurfaceVariant(), palette.onSurface(), h), palette.primary(), lit);
                double reveal = SettingsMotion.enter(enteredAt, now, i, 160, SettingsMotion.EASE_OUT);
                textCentered(fonts.get(unit * 13.5, false), tab.title,
                        left, cy + unit * (down - h + 4 * (1 - reveal)), tab.width,
                        a(color, reveal, getAlpha()));
            }
        } finally {
            if (padding > 0) SkijaClip.endClip();
        }
    }

    private void drawPrevious(long now) {
        double remaining = Math.max(0, 1 - (now - enteredAt) / 100_000_000.0);
        if (remaining <= 0) {
            outgoing = List.of();
            return;
        }
        float opacity = getAlpha() * (float) (remaining * remaining);
        double cy = getY() + getHeight() * .5 - unit * 5 * (1 - remaining);
        for (Tab tab : outgoing) {
            double left = tab.left + oldOffset;
            if (left < 0 || left + tab.width > getWidth()) continue;
            double active = tab.ink.value();
            fill(getX() + left, cy - 15 * unit, tab.width, 30 * unit, 15 * unit,
                    a(palette.primary(), .15 * active, opacity));
            textCentered(fonts.get(unit * 13.5, false), tab.title, getX() + left, cy, tab.width,
                    a(mix(palette.onSurfaceVariant(), palette.primary(), active), 1, opacity));
        }
    }

    private void arrow(boolean left, boolean hover, double cy, float alpha, long now) {
        boolean enabled = left ? goal > 0 : goal < maximum;
        double available = (left ? prevEnabled : nextEnabled).update(enabled ? 1 : 0, now);
        double amount = (left ? prev : next).update(enabled && hover ? 1 : 0, now);
        double cx = getX() + (left ? padding * .45 : getWidth() - padding * .45);
        circle(cx, cy, unit * 12, a(palette.onSurface(), .08 * amount, alpha));
        SPlayerIcons.draw(left ? SPlayerIcons.CHEVRON_LEFT : SPlayerIcons.CHEVRON_RIGHT,
                cx + (left ? -1 : 1) * unit * amount, cy, 16 * unit,
                a(palette.onSurface(), .25 + .55 * available, alpha));
    }

    boolean wheel(int delta) {
        if (maximum <= 0 || delta == 0) return false;
        pan(goal - Math.signum(delta) * window * .55, SPlayerSettingsMotion.now());
        return true;
    }

    @Override
    public boolean onMouseClicked(double x, double y, int button) {
        if (!active || button != 0) return false;
        if (x < padding || x > getWidth() - padding) return wheel(x < padding ? 1 : -1);
        int i = hit(x);
        if (i < 0) return true;
        press.trigger(SPlayerSettingsMotion.now());
        requested = pressed = i;
        double bottom = 0;
        for (var child : body.getChildren()) {
            bottom = Math.max(bottom, child.getRelativeY() + body.actualScrollOffset + child.getHeight());
        }
        requestedOffset = Math.min(anchor(i), Math.max(0, bottom - body.getHeight()));
        body.targetScrollOffset = requestedOffset;
        return true;
    }
}
