package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.ncm.music.ListeningStats;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.render.skija.SkijaClip;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.skija.Shader;

import java.time.LocalDate;

import static com.muoniumplayer.core.screens.ncm.SPlayerStyle.*;
import static com.muoniumplayer.core.screens.ncm.panels.StatisticsGeometry.CalendarGrid;

/** Render-thread state for the three charts. All dates belong to the same history snapshot. */
final class StatisticsCharts {
    private static final String[] TITLES = {"聆听足迹", "播放时段", "近 7 天收听"};
    private static final String[] WEEK = {"日", "一", "二", "三", "四", "五", "六"};
    private static final String[] HOURS = {"00", "06", "12", "18", "23"};
    private static final double PAD = px(16);
    private final float[] hover = new float[3];
    private float[] cells = new float[0];
    private final float[] bars = new float[7];
    private final double[] curve = new double[24];
    private final String[] hourLabels = new String[24];
    private final long[] week = new long[7];
    private final String[] weekdays = new String[7];
    private final String[] weekLabels = new String[7];
    private ListeningStats.StatisticsSnapshot data;
    private LocalDate first;
    private long maxDay, maxWeek;
    private int peak;
    private String activeDays, weekTotal;
    private float hourHover;
    private float alpha;

    void update(ListeningStats.StatisticsSnapshot snapshot) {
        data = snapshot;
        if (cells.length != data.daily.size()) cells = new float[data.daily.size()];
        first = LocalDate.parse(data.daily.get(0).day);
        int active = 0;
        maxDay = 0;
        for (ListeningStats.DailyListen day : data.daily) {
            maxDay = Math.max(maxDay, day.listenedSeconds);
            if (day.listenedSeconds > 0) active++;
        }
        activeDays = "聆听 " + active + " 天";
        peak = 0;
        for (int i = 0; i < hourLabels.length; i++) {
            if (data.hourlyPlayCounts[i] > data.hourlyPlayCounts[peak]) peak = i;
            hourLabels[i] = (i < 10 ? "0" : "") + i + ":00 · " + data.hourlyPlayCounts[i] + " 次";
        }

        // 播放历史无可靠格式记录，第三张图只汇总快照末尾七天的真实收听时长。
        long total = 0;
        maxWeek = 0;
        for (int i = 0; i < week.length; i++) {
            int index = data.daily.size() - week.length + i;
            LocalDate day = first.plusDays(index);
            week[i] = Math.max(0, data.daily.get(index).listenedSeconds);
            total += week[i];
            maxWeek = Math.max(maxWeek, week[i]);
            weekdays[i] = i == 6 ? "今天" : "周" + WEEK[day.getDayOfWeek().getValue() % 7];
            weekLabels[i] = dayLabel(day, week[i]);
        }
        weekTotal = "共 " + duration(total);
    }

    static String duration(long seconds) {
        if (seconds < 60) return Math.max(0, seconds) + " 秒";
        long minutes = seconds / 60;
        if (minutes < 60) return minutes + " 分";
        return minutes / 60 + " 小时" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " 分");
    }

    private static String dayLabel(LocalDate date, long seconds) {
        return date.getMonthValue() + "月" + date.getDayOfMonth() + "日 · " + duration(seconds);
    }

    void draw(int index, double x, double y, double w, double h, double mx, double my,
              float alpha, StatisticsMotion motion) {
        this.alpha = alpha;
        boolean over = mx >= x && mx <= x + w && my >= y && my <= y + h;
        hover[index] = approach(hover[index], over ? 1 : 0);
        card(x, y, w, h, RADIUS_XL, hover[index], alpha);
        text(sectionHeading(), TITLES[index], x + PAD, y + px(24), w - 2 * PAD, a(onSurface(), 1, alpha));
        if (data == null) {
            empty(x, y, w, h, "正在读取本机记录");
            return;
        }
        switch (index) {
            case 0 -> calendar(x, y, w, h, mx, my, motion);
            case 1 -> hours(x, y, w, h, mx, my, motion);
            case 2 -> recent(x, y, w, h, mx, my, motion);
        }
    }

    private void empty(double x, double y, double w, double h, String message) {
        textCentered(textSm(false), message, x + PAD, y + h * .56, w - 2 * PAD, muted());
    }

    private int muted() {
        return a(onSurfaceVariant(), .90, alpha);
    }

    private void detail(double x, double y, double w, String label, boolean selected) {
        CFontRenderer font = textXs(true);
        double width = Math.min(w - px(136), font.getStringWidthD(label) + px(1));
        if (width > 0) text(font, label, x + w - PAD - width, y + px(24), width,
                selected ? a(primary(), 1, alpha) : muted());
    }

    private void calendar(double x, double y, double w, double h, double mx, double my, StatisticsMotion motion) {
        double left = x + px(36), top = y + px(62);
        CalendarGrid grid = new CalendarGrid(first.getDayOfWeek().getValue() % 7, data.daily.size(),
                w - PAD - px(36), h - px(100));
        int selected = grid.dayAt(mx - left, my - top);
        String label = selected < 0 ? "近 90 天" : dayLabel(first.plusDays(selected), data.daily.get(selected).listenedSeconds);
        detail(x, y, w, label, selected >= 0);
        double dx = grid.stepX(), dy = grid.stepY();
        CFontRenderer tiny = textXs(false);
        for (int row = 1; row <= 5; row += 2) {
            text(tiny, WEEK[row], x + PAD, top + (row + .5) * dy, px(18), muted());
        }

        double lastEnd = left;
        double gap = px(3);
        for (int col = 0; col < grid.columns(); col++) {
            int start = col * 7 - grid.leading();
            int end = Math.min(start + 6, grid.days() - 1);
            LocalDate date = first.plusDays(end);
            double cx = left + col * dx + gap / 2;
            boolean newMonth = date.getDayOfMonth() <= end - start + 1;
            // A short first month may share a week with the next label. Prefer the fuller month.
            if (newMonth || (col == 0 && date.plusDays(7).getMonth() == date.getMonth())) {
                String month = date.getMonthValue() + "月";
                double width = tiny.getStringWidthD(month) + px(1);
                double anchor = Math.min(cx, x + w - PAD - width);
                if (anchor >= lastEnd) {
                    text(tiny, month, anchor, top - px(12), width, muted());
                    lastEnd = anchor + width + px(6);
                }
            }
            double reveal = motion.enter(45 + col * 18, 295);
            for (int index = Math.max(0, start); index <= end; index++) {
                long seconds = data.daily.get(index).listenedSeconds;
                double intensity = seconds <= 0 ? .075 : .22 + .74 * Math.sqrt(seconds / (double) maxDay);
                double cy = top + (index - start) * dy + gap / 2;
                fill(cx, cy, dx - gap, dy - gap, px(2.5), a(primary(), intensity * reveal, alpha));
                float focus = cells[index] = approach(cells[index], index == selected ? 1 : 0);
                if (focus > 0) {
                    double grow = px(1.2 * focus);
                    stroke(cx - grow, cy - grow, dx - gap + 2 * grow, dy - gap + 2 * grow,
                            px(3), px(1.5), a(onSurface(), .9 * focus, alpha));
                }
            }
        }

        double legendY = y + h - px(19);
        text(tiny, activeDays, x + PAD, legendY, w - px(158), muted());
        double lx = x + w - PAD - px(112);
        text(tiny, "少", lx, legendY, px(16), muted());
        for (int i = 0; i < 5; i++) {
            fill(lx + px(21 + i * 15), legendY - px(5), px(10), px(10), px(2),
                    a(primary(), i == 0 ? .075 : .22 + .74 * i / 4, alpha));
        }
        text(tiny, "多", lx + px(99), legendY, px(16), muted());
    }

    private void grid(double left, double top, double width, double bottom) {
        for (int i = 0; i <= 3; i++) {
            double y = top + (bottom - top) * i / 3;
            line(left, y, left + width, y, px(1), a(onSurface(), i == 3 ? .14 : .065, alpha));
        }
    }

    private void hours(double x, double y, double w, double h, double mx, double my, StatisticsMotion motion) {
        int max = data.hourlyPlayCounts[peak];
        if (max == 0) {
            empty(x, y, w, h, "播放后可查看时段分布");
            return;
        }
        double left = x + px(23), top = y + px(56), bottom = y + h - px(38);
        double width = w - px(46), step = width / 23;
        boolean over = mx >= left - step / 2 && mx <= left + width + step / 2 && my >= top - px(8) && my <= bottom + px(8);
        int selected = over ? Math.max(0, Math.min(23, (int) Math.round((mx - left) / step))) : peak;
        hourHover = approach(hourHover, over ? 1 : 0);
        detail(x, y, w, over ? hourLabels[selected] : "高峰 " + hourLabels[peak], over);
        grid(left, top, width, bottom);
        for (int i = 0; i < curve.length; i++) {
            double ratio = data.hourlyPlayCounts[i] / (double) max;
            curve[i] = bottom - ratio * (bottom - top) * motion.enter(55 + i * 8, 380);
        }
        drawCurve(left, top, bottom, step);
        double cx = left + step * selected, cy = curve[selected];
        double reveal = motion.enter(210, 260);
        line(cx, cy, cx, bottom, px(1), a(primary(), .40 * reveal, alpha));
        circle(cx, cy, px(8 + 3 * hourHover), a(primary(), .16 * reveal, alpha));
        circle(cx, cy, px(4.8 + hourHover), a(card(), reveal, alpha));
        circle(cx, cy, px(3.4 + hourHover), a(primary(), reveal, alpha));
        for (int i = 0; i < HOURS.length; i++) {
            double center = left + Math.min(23, i * 6) * step;
            textCentered(textXs(false), HOURS[i], center - px(12), y + h - px(19), px(24), muted());
        }
    }

    private void drawCurve(double left, double top, double bottom, double step) {
        Canvas canvas = SkijaGfx.canvas();
        if (canvas == null || SkijaClip.recording()) return;
        try (PathBuilder builder = new PathBuilder()) {
            builder.moveTo((float) left, (float) curve[0]);
            for (int i = 0; i < curve.length - 1; i++) {
                double x = left + i * step;
                // Keep the controls between the adjacent samples, including zero-count hours.
                double min = Math.min(curve[i], curve[i + 1]), max = Math.max(curve[i], curve[i + 1]);
                double c1 = curve[i] + (curve[i + 1] - curve[Math.max(0, i - 1)]) / 6;
                double c2 = curve[i + 1] - (curve[Math.min(23, i + 2)] - curve[i]) / 6;
                builder.cubicTo((float) (x + step / 3), (float) Math.max(min, Math.min(max, c1)),
                        (float) (x + 2 * step / 3), (float) Math.max(min, Math.min(max, c2)),
                        (float) (x + step), (float) curve[i + 1]);
            }
            try (Path path = builder.snapshot()) {
                builder.lineTo((float) (left + 23 * step), (float) bottom).lineTo((float) left, (float) bottom).closePath();
                try (Path area = builder.detach();
                     Shader shade = Shader.makeLinearGradient(0, (float) top, 0, (float) bottom,
                             new int[]{a(primary(), .28, alpha), a(primary(), .015, alpha)})) {
                    canvas.drawPath(area, SkijaGfx.fillShader(shade));
                }
                canvas.drawPath(path, SkijaGfx.stroke(a(primary(), 1, alpha), px(2.2)));
            }
        }
    }

    private void recent(double x, double y, double w, double h, double mx, double my, StatisticsMotion motion) {
        double left = x + PAD, top = y + px(56), bottom = y + h - px(38);
        double step = (w - 2 * PAD) / 7;
        int selected = mx >= left && mx < x + w - PAD && my >= top - px(8) && my <= y + h - px(5)
                ? Math.min(6, (int) ((mx - left) / step)) : -1;
        detail(x, y, w, selected < 0 ? weekTotal : weekLabels[selected], selected >= 0);
        if (maxWeek == 0) {
            empty(x, y, w, h, "近 7 天暂无收听记录");
            return;
        }
        grid(left, top, w - 2 * PAD, bottom);
        for (int i = 0; i < 7; i++) {
            float hover = bars[i] = approach(bars[i], selected == i ? 1 : 0);
            double center = left + (i + .5) * step;
            double width = Math.min(px(36), step * (.5 + .09 * hover));
            if (hover > 0) {
                fill(center - step * .4, top - px(6), step * .8, bottom - top + px(12),
                        RADIUS_MD, a(primary(), .08 * hover, alpha));
            }
            double reveal = motion.enter(85 + i * 32, 325);
            double height = (bottom - top) * (week[i] / (double) maxWeek) * reveal;
            double opacity = i == 6 ? 1 : .58 + .36 * hover;
            if (height > 0) {
                fill(center - width / 2, bottom - height, width, height, px(5), a(primary(), opacity, alpha));
            }
            textCentered(textXs(i == 6), weekdays[i], center - step / 2, y + h - px(19), step,
                    i == 6 || i == selected ? a(primary(), 1, alpha) : muted());
        }
    }
}
