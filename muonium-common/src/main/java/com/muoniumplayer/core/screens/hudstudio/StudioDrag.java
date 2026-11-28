package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * HUD 工作室的交互状态机：点选、拖动、拖把手、滚轮缩放、吸附。
 *
 * <p>只做判定与数值。不画，也不读鼠标键盘 —— 界面层每帧把「左键是否按下、指针在哪、本帧滚轮
 * 增量」喂给 {@link #update}，它改 {@code HudConfig}，并在「松手/滚轮且有改动」的那一帧返回
 * {@code true}，界面层据此落一次盘。于是整台机器能在没有窗口、没有鼠标的单测里逐帧驱动。</p>
 *
 * <h2>为什么拖动按像素增量算</h2>
 * 位置在 {@code HudConfig} 里是归一化的（{@code x = left / (screenW − width)}）。组件越大余量越小，
 * 同样的归一化位移对应的像素就越多。所以拖动必须是
 * {@code 新左沿 = 按下时左沿 + (指针x − 按下时指针x)}，再由 {@link HudItem#place} 换算回去。
 * 灵动岛更直接：它的顶距基准随样式变（6 或 7），反推会差像素，所以只写「按下时挂高 + 纵向增量」。
 *
 * <h2>交互模型</h2>
 * <ul>
 *   <li>按下不动、位移不超过 {@link #SELECT_THRESHOLD} 再松开 = 点选（再点同一块取消选中）；</li>
 *   <li>按下即移动 = 拖动，顺带选中，不需要点两下；</li>
 *   <li>已选中的块四角（能改宽高的还有四边）出现把手，拖把手只改对应轴，对边固定；</li>
 *   <li>悬停时滚轮 = 缩放，以指针为锚。</li>
 * </ul>
 */
public final class StudioDrag {

    /** 指针位移超过这么多像素才算拖动；以内松开算点选。 */
    public static final double SELECT_THRESHOLD = 4;
    /** 吸附判定阈值（像素）。 */
    public static final double SNAP_THRESHOLD = 8;
    /** 每格滚轮带来的缩放增量（相对值，加在 scale 上）。 */
    public static final double WHEEL_STEP = .05;

    /** 取某块此刻在屏幕上的矩形；没有屏幕矩形的返回 null。 */
    public interface Bounds {
        Rect of(HudItem item);
    }

    /** 本帧要画的参考线：每条 {@code [x, y, w, h]}，横线 w = 屏宽，竖线 h = 屏高。 */
    private final List<double[]> guides = new ArrayList<>();
    /** 缩放期间跟随的读数（如 {@code 1.20×}）；不缩放时为 null。 */
    private String bubble;

    private HudItem selected;
    /** 本轮按住的是哪一块。 */
    private HudItem engaged;
    private StudioGeometry.Zone zone = StudioGeometry.Zone.MOVE;
    private boolean pressed;
    private boolean moved;
    private double pressX, pressY;
    /** 按下那一刻的矩形、缩放与灵动岛挂高：所有增量都从这份快照算，不逐帧累加（逐帧累加会漂移）。 */
    private Rect origin;
    private float originScale, originIslandY;
    /** 按下那一刻指针相对矩形左上角的偏移，拖动时保持不变。 */
    private double grabX, grabY;
    /** 自上次松手/滚轮之后是否有值得落盘的改动。 */
    private boolean dirty;
    private double screenW = 1, screenH = 1;

    public void viewport(double width, double height) {
        this.screenW = Math.max(1, width);
        this.screenH = Math.max(1, height);
    }

    public HudItem selected() {
        return selected;
    }

    /** 程序化选中（设置栏里点了某一项）。拖动中忽略。{@code null} 取消选中。 */
    public void select(HudItem item) {
        if (pressed) return;
        selected = item;
    }

    public boolean isDragging() {
        return pressed && moved;
    }

    /** 正在拖把手的话，是哪个方向；否则 {@code null}。 */
    public StudioGeometry.Zone dragZone() {
        return pressed && moved ? zone : null;
    }

    public List<double[]> guides() {
        return guides;
    }

    public String bubble() {
        return bubble;
    }

    /** 指针此刻悬停在已选中块的哪个把手上；不在把手上返回 {@link StudioGeometry.Zone#MOVE}。 */
    public StudioGeometry.Zone hoverZone(double x, double y, Bounds bounds) {
        if (selected == null) return StudioGeometry.Zone.MOVE;
        Rect r = bounds.of(selected);
        if (r == null) return StudioGeometry.Zone.MOVE;
        StudioGeometry.Zone z = StudioGeometry.zoneAt(r, x, y);
        return z == StudioGeometry.Zone.MOVE || canResize(selected) ? z : StudioGeometry.Zone.MOVE;
    }

    /** 这一块能不能拖把手改宽高。只有桌面歌词能；其余的把手只用于整体缩放。 */
    private static boolean canResize(HudItem item) {
        return item.resizable();
    }

    /**
     * 指针落在哪一块上。已选中的优先（叠在别的块上时不会被抢走），其次按声明序。
     *
     * <p>矩形用半开区间判「在里面」，所以恰落在右沿/下沿上的点不算在内 —— 而把手正好压在
     * 四条边和四个角上，只判内部的话，把手外侧那一半永远点不中。这里给命中范围补一圈
     * 把手带（{@link StudioGeometry#HANDLE_BAND}），让把手整块都可点。</p>
     */
    public HudItem hit(double x, double y, Bounds bounds) {
        if (selected != null) {
            Rect r = bounds.of(selected);
            if (r != null && near(r, x, y)) return selected;
        }
        for (HudItem item : HudItem.values()) {
            if (item == selected || !item.onScreen()) continue;
            Rect r = bounds.of(item);
            if (r != null && near(r, x, y)) return item;
        }
        return null;
    }

    /** 矩形内部，或离它任一条边不超过把手带。 */
    private static boolean near(Rect r, double x, double y) {
        double b = StudioGeometry.HANDLE_BAND;
        return x >= r.x - b && x <= r.right() + b && y >= r.y - b && y <= r.bottom() + b;
    }

    /**
     * 每帧推进一次。
     *
     * @param lmb   左键是否按下（且界面层允许操作舞台：指针不在工具条/设置栏上）
     * @param wheel 本帧滚轮增量（归一化到「一格 = ±1」）；界面层忙时传 0
     * @return 本帧是否「松手/滚轮且有改动」—— 调用方据此 {@code HudConfig.save()} 一次
     */
    public boolean update(boolean lmb, int wheel, double x, double y, Bounds bounds) {
        guides.clear();
        bubble = null;
        boolean release = dirty;
        dirty = false;

        if (!lmb) {
            if (pressed) {
                // 位移没过阈值就松开 = 点选：选中这一块（再点同一块 = 取消）。
                if (!moved) {
                    selected = selected == engaged ? null : engaged;
                }
                pressed = false;
                engaged = null;
                zone = StudioGeometry.Zone.MOVE;
            }
            applyWheel(wheel, x, y, bounds);
            return release || dirty;
        }

        if (!pressed) {
            HudItem hit = hit(x, y, bounds);
            if (hit == null) {
                selected = null;
                return release;
            }
            beginPress(hit, x, y, bounds);
            return release;
        }

        if (engaged == null || !engaged.draggable() && !canResize(engaged)) return release;

        // 按住中：过阈值才动手，纯粹的点按（哪怕按在把手上不动）不算拖动。
        if (!moved) {
            if (Math.abs(x - pressX) <= SELECT_THRESHOLD && Math.abs(y - pressY) <= SELECT_THRESHOLD) {
                return release;
            }
            moved = true;
            selected = engaged;
        }
        if (zone == StudioGeometry.Zone.MOVE) {
            applyMove(x, y, bounds);
        } else {
            applyResize(x, y, bounds);
        }
        return release;
    }

    private void beginPress(HudItem hit, double x, double y, Bounds bounds) {
        Rect r = bounds.of(hit);
        if (r == null) return;
        pressed = true;
        moved = false;
        engaged = hit;
        // 已选中的块：指针落在把手上就拉伸，落在本体上就移动。没选中的直接移动。
        zone = hit == selected ? hoverZone(x, y, bounds) : StudioGeometry.Zone.MOVE;
        // 不能动的（频谱）也允许选中，只是永远不会进入拖动分支。
        pressX = x;
        pressY = y;
        origin = r;
        originScale = hit.scale();
        originIslandY = hit.islandOffset();
    }

    /** 移动：按增量算新左沿，吸附后写回。 */
    private void applyMove(double x, double y, Bounds bounds) {
        Rect r = bounds.of(engaged);
        if (r == null) return;
        if (engaged == HudItem.ISLAND) {
            // 只吃纵向，直接按增量写挂高。
            engaged.place(0, originIslandY + (y - pressY), r.width, r.height, screenW, screenH);
            dirty = true;
            return;
        }
        double left = origin.x + (x - pressX);
        double top = origin.y + (y - pressY);
        // 吸附候选：水平中心线、屏幕左右沿、其它块的左沿/右沿/中心。
        List<Double> xs = new ArrayList<>();
        List<Double> ys = new ArrayList<>();
        double maxX = Math.max(0, screenW - r.width), maxY = Math.max(0, screenH - r.height);
        xs.add(maxX * .5);
        xs.add(0d);
        xs.add(maxX);
        ys.add(maxY * .5);
        ys.add(0d);
        ys.add(maxY);
        for (HudItem other : HudItem.values()) {
            if (other == engaged || !other.onScreen()) continue;
            Rect o = bounds.of(other);
            if (o == null) continue;
            xs.add(o.x);
            xs.add(o.right());
            xs.add(o.x + o.width * .5);
            ys.add(o.y);
            ys.add(o.bottom());
            ys.add(o.y + o.height * .5);
        }
        double[] sx = StudioGeometry.snap(left, toPrimitive(xs), SNAP_THRESHOLD, Double.NaN);
        double[] sy = StudioGeometry.snap(top, toPrimitive(ys), SNAP_THRESHOLD, Double.NaN);
        // 参考线格式：竖线 {x, 0, 线宽, 屏高}，横线 {0, y, 屏宽, 线宽}。线宽由绘制方按 1px 画。
        if (!Double.isNaN(sx[1])) guides.add(new double[] {sx[1], 0, 1, screenH});
        if (!Double.isNaN(sy[1])) guides.add(new double[] {0, sy[1], screenW, 1});
        engaged.place(sx[0], sy[0], r.width, r.height, screenW, screenH);
        dirty = true;
    }

    private static double[] toPrimitive(List<Double> values) {
        double[] out = new double[values.size()];
        for (int i = 0; i < out.length; i++) out[i] = values.get(i);
        return out;
    }

    /** 拖把手：只改对应轴，对边固定。钳制交给 {@link HudItem#setSize}（走滑条声明，不另写一套数字）。 */
    private void applyResize(double x, double y, Bounds bounds) {
        if (!canResize(engaged)) return;
        float scale = engaged.scale();
        // 这里全是屏幕像素（已含 scale）；除回未缩放单位再交给 setSize。
        double width = origin.width, height = origin.height;
        double left = origin.x, top = origin.y;
        if (StudioGeometry.stretchesWidth(zone)) {
            // 向东拖：左沿不动，宽跟着指针。向西拖：右沿不动，左沿跟着指针。
            width = StudioGeometry.anchorMovesLeft(zone) ? origin.right() - x : x - origin.x;
            if (StudioGeometry.anchorMovesLeft(zone)) left = origin.right() - width;
        }
        if (StudioGeometry.stretchesHeight(zone)) {
            height = StudioGeometry.anchorMovesTop(zone) ? origin.bottom() - y : y - origin.y;
            if (StudioGeometry.anchorMovesTop(zone)) top = origin.bottom() - height;
        }
        engaged.setSize((float) (width / scale), (float) (height / scale));
        // 尺寸可能被钳制：按钳制后的真实尺寸重算对边固定的那个沿，再摆位。
        double realW = engaged.sizeWidth() * scale, realH = engaged.sizeHeight() * scale;
        if (StudioGeometry.anchorMovesLeft(zone)) left = origin.right() - realW;
        if (StudioGeometry.anchorMovesTop(zone)) top = origin.bottom() - realH;
        engaged.place(left, top, realW, realH, screenW, screenH);
        bubble = Math.round(engaged.sizeWidth()) + " × " + Math.round(engaged.sizeHeight());
        dirty = true;
    }

    /** 滚轮缩放，以指针为锚。 */
    private void applyWheel(int wheel, double x, double y, Bounds bounds) {
        if (wheel == 0) return;
        HudItem over = hit(x, y, bounds);
        if (over == null || !over.scalable() && !over.wheelAdjustsHeight()) return;
        Rect r = bounds.of(over);
        if (r == null) return;
        float before = over.scale();
        over.setScale((float) (before + Math.signum(wheel) * WHEEL_STEP));
        float after = over.scale();
        if (after == before) return;
        if (over.wheelAdjustsHeight()) {
            bubble = String.format(java.util.Locale.ROOT, "%d%%", Math.round(after * 100));
        } else {
            // 锚在指针：缩放前指针在矩形内的相对位置，缩放后保持不变。
            Rect next = StudioGeometry.scaledAround(r, x, y, after / before);
            over.place(next.x, next.y, next.width, next.height, screenW, screenH);
            bubble = String.format(java.util.Locale.ROOT, "%.2f×", after);
        }
        selected = selected == null ? over : selected;
        dirty = true;
    }
}
