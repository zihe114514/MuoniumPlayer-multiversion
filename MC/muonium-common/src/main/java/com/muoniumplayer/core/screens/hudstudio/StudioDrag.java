package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;

import java.util.ArrayList;
import java.util.List;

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
    private static final HudItem[] ITEMS = HudItem.values();
    private final StudioSnap snapX = new StudioSnap(), snapY = new StudioSnap();
    private final double[] vertical = new double[4], horizontal = new double[4];
    private boolean free;
    private HudItem previousSelection;
    private float originX, originY, originWidth, originHeight;

    boolean lockedX() { return snapX.locked(); }
    boolean lockedY() { return snapY.locked(); }
    boolean isPressed() { return pressed; }
    Rect origin() { return origin; }

    void freeMove(boolean enabled) {
        free = enabled;
        if (free) clearSnap();
    }

    private void clearSnap() {
        snapX.clear();
        snapY.clear();
        guides.clear();
    }

    /** 只回退本次指针手势，不消耗历史中的上一次编辑。 */
    boolean cancel() {
        if (!pressed) return false;
        if (moved) {
            if (engaged == HudItem.ISLAND) engaged.place(0, originIslandY, 0, 0, screenW, screenH);
            else if (engaged == HudItem.INFO || engaged == HudItem.LYRICS) {
                engaged.setSize(originWidth, originHeight);
                engaged.restorePosition(originX, originY);
            }
            engaged.setScale(originScale);
        }
        selected = previousSelection;
        pressed = moved = dirty = false;
        engaged = null;
        bubble = null;
        zone = StudioGeometry.Zone.MOVE;
        clearSnap();
        return true;
    }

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
    /** 自上次松手/滚轮之后是否有值得落盘的改动。 */
    private boolean dirty;
    private double screenW = 1, screenH = 1;

    public void viewport(double width, double height) {
        this.screenW = Math.max(1, width);
        this.screenH = Math.max(1, height);
    }

    /** 工具条前六个位置依次为左中右、上中下。位置均以屏幕可用空间计算。 */
    boolean align(int index, Bounds bounds) {
        if (pressed || selected == null || index < 0 || index >= 6 || !selected.draggable()) return false;
        Rect r = bounds.of(selected);
        if (r == null) return false;
        double fraction = (index % 3) * .5;
        if (selected == HudItem.ISLAND) {
            if (index < 3) return false;
            float before = selected.islandOffset();
            selected.place(0, before + fraction * (screenH - r.height) - r.y, r.width, r.height, screenW, screenH);
            return before != selected.islandOffset();
        }
        float x = selected.posX(), y = selected.posY();
        selected.restorePosition(index < 3 ? (float) fraction : x, index < 3 ? y : (float) fraction);
        return x != selected.posX() || y != selected.posY();
    }

    boolean nudge(double dx, double dy, Bounds bounds) {
        if (pressed || selected == null || !selected.draggable()) return false;
        Rect r = bounds.of(selected);
        if (r == null) return false;
        float x = selected.posX(), y = selected.posY(), offset = selected.islandOffset();
        double top = selected == HudItem.ISLAND ? offset : r.y;
        selected.place(r.x + dx, top + dy, r.width, r.height, screenW, screenH);
        return x != selected.posX() || y != selected.posY() || offset != selected.islandOffset();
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
        return canResize(selected) || selected.scalable() && StudioGeometry.corner(z)
                ? z : StudioGeometry.Zone.MOVE;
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
        for (HudItem item : ITEMS) {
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
        return update(lmb, (double) wheel, x, y, bounds);
    }

    /** 高分辨率滚轮可提交不足一格的增量。 */
    boolean update(boolean lmb, double wheel, double x, double y, Bounds bounds) {
        guides.clear();
        bubble = null;
        if (!lmb) {
            if (pressed) {
                // 两个输入事件之间可能没有绘制帧，最后一个位移仍由按下时的组件接收。
                if (engaged != null && (!moved && engaged.draggable()
                        && (Math.abs(x - pressX) > SELECT_THRESHOLD || Math.abs(y - pressY) > SELECT_THRESHOLD))) {
                    moved = true;
                    selected = engaged;
                }
                if (moved && engaged != null) applyPointer(x, y, bounds);
                // 位移没过阈值就松开 = 点选：选中这一块（再点同一块 = 取消）。
                if (!moved) {
                    selected = selected == engaged ? null : engaged;
                }
                clearSnap();
                pressed = false;
                engaged = null;
                zone = StudioGeometry.Zone.MOVE;
            }
            applyWheel(wheel, x, y, bounds);
            boolean changed = dirty;
            dirty = false;
            return changed;
        }

        if (!pressed) {
            HudItem hit = hit(x, y, bounds);
            if (hit == null) {
                selected = null;
                return false;
            }
            beginPress(hit, x, y, bounds);
            return false;
        }

        if (engaged == null || !engaged.draggable() && !canResize(engaged)) return false;

        // 按住中：过阈值才动手，纯粹的点按（哪怕按在把手上不动）不算拖动。
        if (!moved) {
            if (Math.abs(x - pressX) <= SELECT_THRESHOLD && Math.abs(y - pressY) <= SELECT_THRESHOLD) {
                return false;
            }
            moved = true;
            selected = engaged;
        }
        applyPointer(x, y, bounds);
        return false;
    }

    private void applyPointer(double x, double y, Bounds bounds) {
        if (zone == StudioGeometry.Zone.MOVE) {
            applyMove(x, y, bounds);
        } else if (canResize(engaged)) {
            applyResize(x, y);
        } else {
            scaleCorner(x, y);
        }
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
        clearSnap();
        previousSelection = selected;
        originX = hit.posX();
        originY = hit.posY();
        originWidth = hit.sizeWidth();
        originHeight = hit.sizeHeight();
        origin = r;
        originScale = hit.scale();
        originIslandY = hit.islandOffset();
    }

    /** 移动：按增量算新左沿，吸附后写回。 */
    private void applyMove(double x, double y, Bounds bounds) {
        Rect r = bounds.of(engaged);
        if (r == null) return;
        boolean island = engaged == HudItem.ISLAND;
        double left = origin.x + (x - pressX);
        double top = origin.y + (y - pressY);
        if (!free) {
            if (!island) snapX.begin(left, r.width, screenW);
            snapY.begin(top, r.height, screenH);
            for (HudItem other : ITEMS) {
                if (other == engaged || !other.onScreen()) continue;
                Rect o = bounds.of(other);
                if (o == null) continue;
                if (!island) snapX.align(o.x, o.width);
                snapY.align(o.y, o.height);
            }
            if (!island) left = snapX.resolve();
            top = snapY.resolve();
            if (island && (originIslandY + top - origin.y < HudItem.ISLAND_Y_MIN
                    || originIslandY + top - origin.y > HudItem.ISLAND_Y_MAX)) snapY.clear();
            if (!Double.isNaN(snapX.guide())) {
                vertical[0] = snapX.guide();
                vertical[2] = 1;
                vertical[3] = screenH;
                guides.add(vertical);
            }
            if (!Double.isNaN(snapY.guide())) {
                horizontal[1] = snapY.guide();
                horizontal[2] = screenW;
                horizontal[3] = 1;
                guides.add(horizontal);
            }
        }
        engaged.place(left, island ? originIslandY + top - origin.y : top, r.width, r.height, screenW, screenH);
        dirty = changed();
    }

    /** 拖把手：只改对应轴，对边固定。钳制交给 {@link HudItem#setSize}（走滑条声明，不另写一套数字）。 */
    private void applyResize(double x, double y) {
        float scale = originScale;
        // 以实际抓取点的增量拉伸，在把手边缘抓住也不会跳到指针中心。
        double width = origin.width, height = origin.height;
        double left = origin.x, top = origin.y;
        if (StudioGeometry.stretchesWidth(zone))
            width += (x - pressX) * (StudioGeometry.anchorMovesLeft(zone) ? -1 : 1);
        if (StudioGeometry.stretchesHeight(zone))
            height += (y - pressY) * (StudioGeometry.anchorMovesTop(zone) ? -1 : 1);
        engaged.setSize((float) (width / scale), (float) (height / scale));
        // 尺寸可能被钳制：按钳制后的真实尺寸重算对边固定的那个沿，再摆位。
        double realW = engaged.sizeWidth() * scale, realH = engaged.sizeHeight() * scale;
        if (StudioGeometry.anchorMovesLeft(zone)) left = origin.right() - realW;
        if (StudioGeometry.anchorMovesTop(zone)) top = origin.bottom() - realH;
        engaged.place(left, top, realW, realH, screenW, screenH);
        bubble = Math.round(engaged.sizeWidth()) + " × " + Math.round(engaged.sizeHeight());
        dirty = changed();
    }

    /** 投影到按下时的对角线。信息卡固定对角，灵动岛仍按屏幕中线展开。 */
    private void scaleCorner(double x, double y) {
        boolean west = StudioGeometry.anchorMovesLeft(zone), north = StudioGeometry.anchorMovesTop(zone);
        boolean island = engaged == HudItem.ISLAND;
        double w = origin.width * (island ? .5 : 1);
        double h = origin.height;
        double dx = (x - pressX) * (west ? -1 : 1);
        double dy = (y - pressY) * (north ? -1 : 1);
        double factor = 1 + (dx * w + dy * h) / Math.max(1, w * w + h * h);
        engaged.setScale((float) (originScale * factor));
        double ratio = engaged.scale() / originScale;
        double width = origin.width * ratio, height = origin.height * ratio;
        double left = west ? origin.right() - width : origin.x;
        double top = island ? originIslandY : origin.y;
        if (north) top += origin.height - height;
        engaged.place(left, top, width, height, screenW, screenH);
        bubble = percent(engaged.scale());
        dirty = changed();
    }

    private boolean changed() {
        return engaged.posX() != originX || engaged.posY() != originY || engaged.scale() != originScale
                || engaged.sizeWidth() != originWidth || engaged.sizeHeight() != originHeight
                || engaged == HudItem.ISLAND && engaged.islandOffset() != originIslandY;
    }

    private static String percent(float value) { return Math.round(value * 100) + "%"; }

    /** 滚轮缩放，以指针为锚。 */
    private void applyWheel(double wheel, double x, double y, Bounds bounds) {
        if (wheel == 0) return;
        HudItem over = hit(x, y, bounds);
        if (over == null || !over.scalable() && !over.wheelAdjustsHeight()) return;
        Rect r = bounds.of(over);
        if (r == null) return;
        float before = over.scale();
        over.setScale((float) (before + wheel * WHEEL_STEP));
        float after = over.scale();
        selected = over;
        if (after == before) {
            bubble = (wheel > 0 ? "已达最大  " : "已达最小  ") + percent(after);
            return;
        }
        bubble = (over.wheelAdjustsHeight() ? "高度 " : "") + percent(after);
        if (over == HudItem.ISLAND) {
            // 岛的 top 是额外挂高。不要把测量矩形自带的顶距反复加回配置。
            over.place(0, over.islandOffset() + (y - r.y) * (1 - after / before), 0, 0, screenW, screenH);
        } else if (!over.wheelAdjustsHeight()) {
            // 锚在指针：缩放前指针在矩形内的相对位置，缩放后保持不变。
            Rect next = StudioGeometry.scaledAround(r, x, y, after / before);
            over.place(next.x, next.y, next.width, next.height, screenW, screenH);
        }
        dirty = true;
    }
}
