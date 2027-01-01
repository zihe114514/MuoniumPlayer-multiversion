package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;

import java.util.ArrayList;
import java.util.List;

/**
 * HUD 工作室的纯几何：把手判定、把手矩形、滚轮缩放的锚点换算。
 *
 * <p>全部是静态函数，不碰 {@code HudConfig}，不读鼠标。绘制与命中共用这里的同一份结果 ——
 * 「一份几何、两处消费」，否则画面上的把手和真正能拖中的地方会悄悄错开。</p>
 */
public final class StudioGeometry {

    /** 拖拽角色：移动，或某个方向的缩放。 */
    public enum Zone { MOVE, N, S, E, W, NE, NW, SE, SW }

    /** 把手的命中带：从矩形边线往内外各延这么多像素。 */
    public static final double HANDLE_BAND = 7;

    private StudioGeometry() {
    }

    /**
     * 已选中矩形上的把手判定：先四角后四边（角比边窄，优先命中角）。
     * 不在把手带内返回 {@link Zone#MOVE}。
     */
    public static Zone zoneAt(Rect r, double x, double y) {
        boolean nearL = Math.abs(x - r.x) <= HANDLE_BAND;
        boolean nearR = Math.abs(x - r.right()) <= HANDLE_BAND;
        boolean nearT = Math.abs(y - r.y) <= HANDLE_BAND;
        boolean nearB = Math.abs(y - r.bottom()) <= HANDLE_BAND;
        boolean inBox = x >= r.x - HANDLE_BAND && x <= r.right() + HANDLE_BAND
                && y >= r.y - HANDLE_BAND && y <= r.bottom() + HANDLE_BAND;
        if (!inBox) return Zone.MOVE;
        if (nearL && nearT) return Zone.NW;
        if (nearR && nearT) return Zone.NE;
        if (nearL && nearB) return Zone.SW;
        if (nearR && nearB) return Zone.SE;
        if (nearT) return Zone.N;
        if (nearB) return Zone.S;
        if (nearL) return Zone.W;
        if (nearR) return Zone.E;
        return Zone.MOVE;
    }

    static boolean corner(Zone zone) {
        return stretchesWidth(zone) && stretchesHeight(zone);
    }

    /** 能改宽高的块四边四角都有，只能整体缩放的块只给四角。 */
    public static boolean showsEdgeHandles(HudItem item) {
        return item.resizable();
    }

    /** 这个方向是否拉伸了横向（西/东两侧或两个上角/下角）。 */
    public static boolean stretchesWidth(Zone zone) {
        return zone == Zone.W || zone == Zone.E || zone == Zone.NW || zone == Zone.NE
                || zone == Zone.SW || zone == Zone.SE;
    }

    /** 这个方向是否拉伸了纵向。 */
    public static boolean stretchesHeight(Zone zone) {
        return zone == Zone.N || zone == Zone.S || zone == Zone.NW || zone == Zone.NE
                || zone == Zone.SW || zone == Zone.SE;
    }

    /** 拖西/北侧时，对边（东/南）固定，左/上沿要跟着收拢。 */
    public static boolean anchorMovesLeft(Zone zone) {
        return zone == Zone.W || zone == Zone.NW || zone == Zone.SW;
    }

    public static boolean anchorMovesTop(Zone zone) {
        return zone == Zone.N || zone == Zone.NW || zone == Zone.NE;
    }

    /**
     * 选中块上的把手矩形 {@code [x, y, w, h]}：四角各一个；能改宽高的块四边中点再各一个。
     *
     * @param size 把手边长（像素）
     */
    public static List<double[]> handleRects(Rect r, double size, HudItem item) {
        double g = size * .5;
        List<double[]> handles = new ArrayList<>(8);
        if (!item.onScreen() || !item.scalable()) return handles;
        handles.add(new double[] {r.x - g, r.y - g, size, size});
        handles.add(new double[] {r.right() - g, r.y - g, size, size});
        handles.add(new double[] {r.x - g, r.bottom() - g, size, size});
        handles.add(new double[] {r.right() - g, r.bottom() - g, size, size});
        if (!showsEdgeHandles(item)) return handles;
        double cx = (r.x + r.right()) * .5, cy = (r.y + r.bottom()) * .5;
        handles.add(new double[] {cx - g, r.y - g, size, size});
        handles.add(new double[] {cx - g, r.bottom() - g, size, size});
        handles.add(new double[] {r.x - g, cy - g, size, size});
        handles.add(new double[] {r.right() - g, cy - g, size, size});
        return handles;
    }

    /** 把手边长：随窗口缩放但夹在 8..14 之间，太小点不中、太大会盖住小块 HUD。 */
    public static double handleSize(double unit) {
        return Math.max(8, Math.min(14, 10 * unit));
    }

    /**
     * 滚轮缩放后的新矩形：以指针为锚，缩放前指针在矩形内的相对位置，缩放后保持不变。
     *
     * <p>锚在指针而不是中心 —— 用户盯着哪儿调，哪儿就不动；调角落里的小卡时整块不会飞走。
     * 指针在矩形外时相对位置会超出 0..1，这是允许的（悬停在把手带上滚轮也该 work）。</p>
     *
     * @param ratio 新尺寸 / 旧尺寸，必须 &gt; 0
     */
    public static Rect scaledAround(Rect r, double px, double py, double ratio) {
        double u = (px - r.x) / Math.max(1e-6, r.width);
        double v = (py - r.y) / Math.max(1e-6, r.height);
        double w = r.width * ratio, h = r.height * ratio;
        return new Rect(px - w * u, py - h * v, w, h);
    }

    /**
     * 单轴吸附：候选点集里有离 {@code value} 不到 {@code threshold} 的，就朝它拉过去。
     *
     * <p>弱磁吸而不是硬跳：越近拉得越满，但只要没贴到 1 像素以内就不会完全吸附，
     * 所以能无感地拖离。返回 {@code [吸附后的值, 命中的候选]；没命中时候选为 NaN}。</p>
     *
     * @param exclude 一个不该参与吸附的候选值（比如自己之前对齐的那条线），可为 NaN
     */
    public static double[] snap(double value, double[] candidates, double threshold, double exclude) {
        double best = Double.NaN;
        double bestDelta = threshold;
        for (double candidate : candidates) {
            if (Double.isNaN(candidate) || candidate == exclude) continue;
            double delta = Math.abs(value - candidate);
            if (delta < bestDelta) {
                best = candidate;
                bestDelta = delta;
            }
        }
        if (Double.isNaN(best)) return new double[] {value, Double.NaN};
        double softened = bestDelta <= 1 ? best : value + (best - value) * .35;
        return new double[] {softened, best};
    }

    public static double clamp(double v, double min, double max) {
        return v < min ? min : Math.min(v, max);
    }
}
