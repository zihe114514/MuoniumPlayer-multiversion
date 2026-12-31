package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.ui.ScrollInput;
import com.muoniumplayer.automix.config.AutomixSettings;

import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.input.TouchGestures;
import com.muoniumplayer.core.settings.TouchSettings;

import com.muoniumplayer.core.management.FontManager;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.ncm.music.dto.Music;
import com.muoniumplayer.core.rendering.GlassLook;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.ncm.music.queue.QueueFlowSorter;
import com.muoniumplayer.core.rendering.Rect;
import com.muoniumplayer.core.rendering.ScissorClipManager;
import com.muoniumplayer.core.rendering.StencilClipManager;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.animation.spring.SpringAnimation;
import com.muoniumplayer.core.rendering.animation.spring.SpringParams;
import com.muoniumplayer.core.rendering.rendersystem.RenderSystem;
import com.muoniumplayer.core.rendering.texture.Textures;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.widgets.LabelWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedRectWidget;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.NcmExpressivePalette;
import com.muoniumplayer.core.screens.ncm.ActionFeedback;
import com.muoniumplayer.core.utils.Location;

import java.util.ArrayList;
import java.util.List;

/**
 * 播放器底部的"下一首播放"弹层。
 *
 * <p>列表内容来自 {@link CloudMusic#queuedNextView(List)} 的只读快照，顺序调整只走
 * {@link CloudMusic#moveQueuedNext(int, int)}：当前播放位置、队列长度、播放模式都不受影响，
 * 没用过这个功能的用户拿到的仍然是原来的行为。</p>
 *
 * <p>进了一起听房间后弹层整体切到<b>房间模式</b>（{@link PlayQueueRoomBridge}）：显示的是一起听
 * 歌单而不是本地待播段——房间里的「下一首播放」本来就被改写成房间点歌，本地段在房间里永远是空的。
 * 拖动/移除/清空改走房间协议（服务器房间全量支持；酷狗官方房间只读展示），松手才发一条
 * {@code move}，避免一次拖动变成几十条消息。</p>
 *
 * <p>每一行的位置由本面板在 {@link #onRender(double, double)} 里统一计算（父组件的 onRender
 * 先于子组件执行），列表容器只负责滚动与裁剪，因此不存在"容器自动排列覆盖动画位置"的问题。</p>
 *
 * @author Codex
 */
public class PlayQueuePanel extends NCMPanel {

    /** 行高与槽距。包内可见是给 {@code PlayQueueDragStaticTest} 的：那条夹取要按「一整行留在视口里」
     *  断言，把这两个数在测试里再抄一份迟早和实现对不上。 */
    static final double ROW_HEIGHT = SPlayerStyle.px(56);
    private static final double ROW_GAP = SPlayerStyle.px(4);
    static final double SLOT_HEIGHT = ROW_HEIGHT + ROW_GAP;
    /** 错峰只覆盖开头几行，后续行不会因队列长度额外等待。 */
    static long entranceDelayMillis(int slot) {
        return Math.min(4, slot) * 14L;
    }
    private static final long ROW_FADE_MILLIS = 150L;
    /** 排列结果那一句话在提示位上停留多久。 */
    private static final long FLOW_NOTICE_MILLIS = 4_000L;
    /** 单帧最多补这么多毫秒：与换页、侧栏高亮条同一档。 */
    private static final double MAX_FRAME_MS = 40.0;
    /** 提起来的这一行放大多少（相对自身），{@link QueueRow} 的变换与裁剪外扩都用这一个数。 */
    private static final double DRAG_LIFT_SCALE = .045;
    /** 指针停在列表上下多少像素以内开始自动滚动。 */
    private static final double DRAG_EDGE = 14.0;
    /** 自动滚动的速度，像素/秒（越靠近边缘越快）。原来是每帧 2.5 像素：220fps 下是 550px/s。 */
    private static final double DRAG_AUTO_SCROLL_PPS = 320.0;

    private boolean open;
    /** 这一帧弹层是否处于一起听房间模式（显示房间歌单而非本地待播段）。 */
    private boolean roomMode;
    private CloudMusic.QueuedRemoval lastRemoval;
    private static final long UNDO_NANOS = 5_000_000_000L;
    private long undoUntil;

    double undoRemaining() {
        return canUndo() ? Math.max(0, Math.min(1, (undoUntil - SPlayerStyle.frameNanos()) / (double) UNDO_NANOS)) : 0;
    }

    private String removedLabel;

    boolean canUndo() {
        return lastRemoval != null && !roomMode && lastRemoval.isCurrent()
                && SPlayerStyle.frameNanos() < undoUntil;
    }

    void undoRemoval() {
        if (!canUndo() || PlayQueueRoomBridge.roomActive()) return;
        if (lastRemoval.restore()) localView = null;
        lastRemoval = null;
    }
    /** 房间模式的数据源：快照、乐观顺序与协议落地都在那一层。 */
    private final PlayQueueRoomBridge room = new PlayQueueRoomBridge();
    private long lastFrameNanos;
    private final QueueList list = new QueueList();
    // 弹层每帧量好列表视口，坐标相对本面板。
    private double embeddedListX;
    private double embeddedListY;
    private double embeddedListWidth;
    private double embeddedListHeight;

    /** 界面上的行，顺序与用户队列一致。 */
    private List<Music> localView;
    private final VisibleRows rows = new VisibleRows();
    private List<Music> queueView = List.of();
    private double maxViewport;

    /** All gesture offsets are absolute, while children only cover the visible interval and its margins. */
    private final class VisibleRows {
        final List<QueueRow> mounted = new ArrayList<>();
        int total, first;
        int size() { return total; }
        int end() { return first + mounted.size(); }
        boolean isEmpty() { return total == 0; }
        QueueRow get(int slot) { return slot < first || slot >= end() ? null : mounted.get(slot - first); }
        int indexOf(QueueRow row) {
            int index = mounted.indexOf(row);
            return index < 0 ? -1 : first + index;
        }
        boolean contains(QueueRow row) { return mounted.contains(row); }
        void remove(int index) { mounted.remove(index - first); total--; }
        void add(int index, QueueRow row) { mounted.add(index - first, row); total++; }
        void clear() { mounted.clear(); first = total = 0; }
    }

    int mountedCount() { return rows.mounted.size(); }
    Music mountedTrack(int slot) {
        QueueRow row = rows.get(slot);
        return row == null ? null : row.music;
    }
    /** 已经离开队列、正在淡出的行；它们不参与排位，只是别让列表凭空少一行。 */
    private final List<QueueRow> fadingRows = new ArrayList<>();
    private String flowNotice = "";
    private long flowNoticeUntil;
    /**
     * 后台排列每出一句新话就把这个序号 +1；界面靠「序号变了」而不是「文案变了」来重新计那 4 秒。
     *
     * <p>每帧刷倒计时会让那句结论永远不消失，而结论到货的时刻又不在本帧里 —— 只有批次自己知道
     * 什么时候换了一句话。</p>
     */
    private long flowNoticeSerial;
    private QueueRow draggingRow;
    private double dragGrabOffset;
    /**
     * 提起来的那一行超出列表框多少：放大 {@link #DRAG_LIFT_SCALE} 之后，行会比列表还宽一圈，
     * 而列表用 scissor/stencil 把子组件裁在自己的框里 —— 于是被拖的这张「卡片」左右两边各被
     * 削掉约 3 像素。裁剪矩形按这个量外扩，行就完整了；外扩上限是弹层自己的内边距，绝不越出弹层。
     */
    private double dragOverhangX;
    private double dragOverhangY;

    /** 平滑线性进度，让起步与收尾都不生硬。 */
    private static double smooth(double value) {
        double clamped = Math.max(0.0, Math.min(1.0, value));
        return clamped * clamped * (3.0 - 2.0 * clamped);
    }

    boolean inRoom() {
        return this.roomMode;
    }

    boolean canSort() {
        return !this.roomMode && (QueueFlowSorter.isRunning()
                || (this.rows.size() >= 2 && AutomixSettings.isAdvancedModeEnabled()));
    }

    String sortLabel() {
        return QueueFlowSorter.isRunning() ? "取消" : "排列";
    }

    void toggleSort() {
        if (!canSort() || PlayQueueRoomBridge.roomActive()) return;
        this.cancelDrag();
        if (!QueueFlowSorter.cancel()) QueueFlowSorter.request();
    }

    String status() {
        if (this.roomMode) return this.rows.isEmpty() ? this.room.emptyHint() : this.room.hint();
        if (canUndo()) return removedLabel;
        if (draggingRow != null) return "移至第 " + (draggingRow.slot + 1) + " 首";
        long serial = QueueFlowSorter.noticeSerial();
        if (serial != this.flowNoticeSerial) {
            this.flowNoticeSerial = serial;
            this.flowNotice = QueueFlowSorter.lastNotice();
            this.flowNoticeUntil = SPlayerStyle.frameNanos() + FLOW_NOTICE_MILLIS * 1_000_000L;
        }
        if (QueueFlowSorter.isRunning()) return QueueFlowSorter.notice();
        return SPlayerStyle.frameNanos() < flowNoticeUntil ? flowNotice : "";
    }

    /**
     * 确认之后的真正清空：只有弹层在确认框的「确认」回调里调它。
     *
     * <p>房间模式先于本地：进了服务器房间后本地待播段永远为空，清的只能是房间歌单
     * （{@code this.room.clear()}），没进房才走本地（{@code CloudMusic.clearQueuedNextSongs()}）。
     */
    void clearConfirmed() {
        if (this.roomMode != PlayQueueRoomBridge.roomActive() || !this.canClearForEmbed()) return;
        this.cancelDrag();
        if (this.roomMode) this.room.clear();
        else CloudMusic.clearQueuedNextSongs();
    }

    /** 此刻界面上的行数（房间模式下是房间歌单的条数）。 */
    public int getItemCount() {
        return this.rows.size();
    }

    /**
     * 滚回列表顶部。这是「待播段」，没有 SPlayer 那种「当前播放项」可以定位，所以弹层表头那颗
     * 定位按钮的语义是回到第一行。
     */
    public void scrollToTop() {
        this.list.scrollTarget = 0.0;
        this.list.scrollActual = 0.0;
    }

    /**
     * 嵌入模式：按此刻的行数算列表该多高（内容少时收缩，多时封顶）。弹层先调它量高度，
     * 再用 {@link #layoutEmbedded} 把量好的框摆下去。只有嵌入模式下有意义。
     */
    void measureEmbedded(double maxHeight) {
        // 弹层的 onRender 先于子组件执行：它量高度时 rows 还停在上一帧。先对齐一次，
        // 队列刚从空变非空（或反过来）的那一帧弹层就能量对，不会晚一帧才长出来。
        boolean nextRoom = PlayQueueRoomBridge.roomActive();
        if (nextRoom != this.roomMode) {
            this.cancelDrag();
            this.lastRemoval = null;
            this.roomMode = nextRoom;
            this.scrollToTop();
        }
        this.maxViewport = Math.max(0, maxHeight);
        this.syncRows();
        if (!canUndo()) lastRemoval = null;
        this.embeddedListHeight = viewportHeight(this.rows.size(), maxHeight);
    }

    static double viewportHeight(int count, double available) {
        if (count <= 0) return 0;
        int slots = Math.max(1, (int) Math.floor((available + ROW_GAP + 1e-6) / SLOT_HEIGHT));
        return Math.min(count, slots) * SLOT_HEIGHT - ROW_GAP;
    }

    /** 嵌入模式：把量好的列表视口摆到弹层给的位置（相对本面板的坐标）。 */
    void layoutEmbedded(double x, double y, double width) {
        this.embeddedListX = x;
        this.embeddedListY = y;
        this.embeddedListWidth = width;
    }

    /** 嵌入模式下列表此刻的高度（刚由 {@link #measureEmbedded} 量出来的那个）。 */
    double getEmbeddedListHeight() {
        return this.embeddedListHeight;
    }

    /** 只改变本帧裁剪与命中，完整内容和下一帧测量仍由队列快照决定。 */
    void presentHeight(double height) {
        embeddedListHeight = Math.max(0, Math.min(embeddedListHeight, height));
    }

    /**
     * 嵌入模式下的清空权限：队列非空，且房间里要有控制权（与上面「清空」按钮同一个判据）。
     * 给弹层表头那颗清空按钮决定禁用与否。
     */
    boolean canClearForEmbed() {
        return !this.roomMode || this.room.canClear();
    }

    /** 嵌入模式下的「松手」：弹层要开确认框之前先把没提交的拖动退掉，不让它悬在半路。 */
    void cancelDragForEmbed() {
        this.cancelDrag();
    }

    public void setOpen(boolean open) {
        if (this.open == open) return;
        this.open = open;

        if (!open) {
            this.cancelDrag();
            this.lastRemoval = null;
            return;
        }

        // 重开时保持阅读位置，已有行跟随整个弹层显现。
        for (QueueRow row : this.rows.mounted) {
            row.resetFeedback();
            row.appearedAt = SPlayerStyle.frameNanos() / 1_000_000L - ROW_FADE_MILLIS;
        }
    }

    @Override
    public void onInit() {
        this.getChildren().clear();
        this.list.getChildren().clear();
        this.localView = null;
        this.rows.clear();
        this.queueView = List.of();
        this.fadingRows.clear();
        this.draggingRow = null;
        this.list.scrollTarget = 0.0;
        this.list.scrollActual = 0.0;

        this.addChild(this.list);
        this.flowNoticeSerial = QueueFlowSorter.noticeSerial();
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        long clockNow = SPlayerStyle.frameNanos();
        double frameMs = this.lastFrameNanos == 0L ? 0.0
                : Math.min(MAX_FRAME_MS, (clockNow - this.lastFrameNanos) / 1_000_000.0);
        this.lastFrameNanos = clockNow;
        // measureEmbedded 已经同步了本帧的队列快照。
        this.list.setBounds(this.embeddedListWidth, this.embeddedListHeight)
                .setPosition(this.embeddedListX, this.embeddedListY);
        this.list.contentHeight = Math.max(0.0, this.rows.size() * SLOT_HEIGHT - ROW_GAP);
        this.layoutRows(mouseX, mouseY, frameMs);
    }

    /** 把每一行搬到这一帧该在的位置：拖动、入场、淡出与裁剪外扩都在这一段里。 */
    private void layoutRows(double mouseX, double mouseY, double frameMs) {
        if (draggingRow != null && NCMScreen.getInstance().isModalOverlayActive()) cancelDrag();
        this.list.advanceScroll(mouseX, mouseY, frameMs);
        updateWindow(false);
        this.updateDrag(mouseX, mouseY, frameMs);
        this.maybeBeginDragByLongPress();

        double seconds = Math.max(0, frameMs) / 1000.0;
        double liftStep = 1 - Math.exp(-seconds * 24);
        double fadeFactor = Math.exp(-seconds * 25);
        long now = SPlayerStyle.frameNanos() / 1_000_000L;

        double lifted = 0.0;
        int rowCount = this.rows.end();
        for (int slot = this.rows.first; slot < rowCount; slot++) {
            QueueRow row = this.rows.get(slot);
            row.slot = slot;
            // Hidden rows outside the guard band have no visible spring or hover to update.
            double targetY = slot * SLOT_HEIGHT;
            double viewportY = targetY - list.scrollActual;
            if (row != draggingRow && row.isHidden() && row.lift < .001
                    && (viewportY < -2 * SLOT_HEIGHT || viewportY > list.getHeight() + SLOT_HEIGHT)) {
                if (row.animation.getCurrentPosition() != targetY) {
                    row.animation.setTargetPosition(targetY);
                    row.animation.setPosition(targetY);
                }
                continue;
            }

            if (row == this.draggingRow) {
                // 拖动中的行 1:1 跟着鼠标，松手后弹簧从当前位置接着走，不会跳。
                row.animation.setPosition(row.dragY);
            } else {
                row.animation.setTargetPosition(slot * SLOT_HEIGHT);
            }
            row.animation.update(seconds);
            row.lift += ((row == this.draggingRow ? 1.0 : 0.0) - row.lift) * liftStep;
            this.applyRowLayout(row, now);
            lifted = Math.max(lifted, row.lift);
        }

        boolean retired = false;
        for (int index = this.fadingRows.size() - 1; index >= 0; index--) {
            QueueRow row = this.fadingRows.get(index);
            row.fade *= fadeFactor;
            row.lift *= 1 - liftStep;
            row.animation.update(seconds);
            this.applyRowLayout(row, now);

            if (row.fade <= .02) {
                retired = true;
            } else {
                lifted = Math.max(lifted, row.lift);
            }
        }

        if (retired) {
            this.list.getChildren().removeIf(child -> child instanceof QueueRow row && row.removing && row.fade <= .02);
            this.fadingRows.removeIf(row -> row.fade <= .02);
        }

        // 裁剪外扩量跟着抬起程度走，所以排在 lift 这一帧插值之后算。没在拖的时候是 0，
        // 列表的裁剪和以前一模一样。父 onRender 先于子组件渲染，这里写完列表这帧就能用上。
        // 取的是「所有行里抬得最高的那一行」而不是「正在被拖的那一行」：松手之后 draggingRow
        // 立刻清空，可那一行还要带着放大后的尺寸回落好几帧，按被拖的那行算就会在松手的一瞬间
        // 把它重新削掉一截。
        double overhangLimit = SPlayerStyle.px(8);
        this.dragOverhangX = Math.min(overhangLimit, this.list.getWidth() * DRAG_LIFT_SCALE * lifted * .5);
        this.dragOverhangY = Math.min(overhangLimit, ROW_HEIGHT * DRAG_LIFT_SCALE * lifted * .5);
    }

    /** 把一行搬到它这一帧该在的位置，并处理视口内外的可见性与命中框。 */
    private void applyRowLayout(QueueRow row, long now) {
        // 房间模式下每一行的两枚手势控件（拖动把手、移除）按权限逐帧开合；正在淡出的行
        // 两个都关掉，别让一个已经不在歌单里的条目还能被点出一条指令。
        if (this.roomMode && !row.removing) {
            row.canDrag = this.room.canReorder();
            row.canRemove = this.room.canRemove(row.slot);
        } else {
            row.canDrag = !row.removing;
            row.canRemove = !row.removing;
        }

        double y = row.animation.getCurrentPosition() - this.list.scrollActual;
        double rowHeight = ROW_HEIGHT;
        double exitX = row.removing ? -SPlayerStyle.px(26) * (1 - row.fade) : 0;
        row.setBounds(Math.max(0, this.list.getWidth() - SPlayerStyle.px(14)), rowHeight).setPosition(exitX, y);

        boolean offscreen = y + rowHeight < -.5 || y > this.list.getHeight() + .5;
        boolean fullyInside = y >= -.5 && y + rowHeight <= this.list.getHeight() + .5;
        // 手里那一行永远要看得见：它被 {@link #updateDrag} 夹在视口里，正常不会走到这条分支，
        // 但一旦因为边界情况被判成「滚出去了」，表现就是拖着拖着行凭空消失，比裁切还糟。
        boolean dragging = row == this.draggingRow;
        row.setHidden(offscreen && !dragging);
        if (offscreen || this.list.scrollActual > 0 || this.list.scrollTarget > 0 || dragging) {
            row.appearedAt = Math.min(row.appearedAt, now - ROW_FADE_MILLIS);
        }
        if (offscreen && !dragging) row.resetFeedback();
        double entrance = row.removing ? 1.0 : Math.max(0.0, Math.min(1.0,
                (now - row.appearedAt) / (double) ROW_FADE_MILLIS));
        row.setClickable((fullyInside || dragging) && !row.removing && entrance > .15);
        double reveal = smooth(entrance);
        if (!row.removing && reveal < 1) row.setPosition(-SPlayerStyle.px(9) * (1 - reveal), y);
        row.setAlpha((float) (row.fade * reveal));
    }

    /** 用队列快照对齐界面上的行，尽量复用同一个行对象，动画状态才不会被重建打断。 */
    private void syncRows() {
        List<Music> queued = this.roomMode ? this.room.snapshot() : CloudMusic.queuedNextView(localView);
        boolean changed = roomMode ? !matchesRows(queued) : queued != localView;
        localView = roomMode ? null : queued;
        present(queued, changed, list.scrollActual, maxViewport);
    }

    private boolean matchesRows(List<Music> queued) {
        if (queued.size() != rows.size()) return false;
        for (int i = rows.first; i < rows.end(); i++) {
            Music shown = rows.get(i).music;
            if (shown != queued.get(i) && (!roomMode || !shown.equals(queued.get(i)))) return false;
        }
        return true;
    }

    private void updateWindow(boolean changed) {
        present(queueView, changed, list.scrollActual, maxViewport);
    }

    void present(List<Music> queued, boolean changed, double offset, double viewport) {
        queueView = queued;
        if (changed && draggingRow != null && !matchesRows(queued)) cancelDrag();
        int count = queued.size();
        int capacity = Math.max(1, (int) Math.ceil(viewport / SLOT_HEIGHT));
        int top = Math.min(Math.max(0, count - capacity), Math.max(0, (int) (offset / SLOT_HEIGHT)));
        int first = Math.max(0, top - 2);
        int end = Math.min(count, top + capacity + 3);
        if (!changed && first == rows.first && end == rows.end() && count == rows.size()) return;
        long started = System.nanoTime();
        boolean opening = rows.isEmpty();
        long now = SPlayerStyle.frameNanos() / 1_000_000L;
        List<QueueRow> old = new ArrayList<>(rows.mounted);
        List<QueueRow> next = new ArrayList<>(end - first);
        for (int slot = first; slot < end; slot++) {
            Music song = queueView.get(slot);
            QueueRow match = null;
            for (int i = 0; i < old.size(); i++) {
                QueueRow candidate = old.get(i);
                if (candidate.music == song || roomMode && candidate.music.equals(song)) {
                    match = old.remove(i);
                    break;
                }
            }
            next.add(match);
        }
        if (draggingRow != null && old.contains(draggingRow)) cancelDrag();
        for (int slot = first; slot < end; slot++) {
            QueueRow row = next.get(slot - first);
            if (row == null) {
                Music song = queueView.get(slot);
                if (!changed && !old.isEmpty()) {
                    row = old.remove(old.size() - 1);
                    row.bind(song);
                } else {
                    row = new QueueRow(song);
                    list.addChild(row);
                }
                row.appearedAt = !changed ? now - ROW_FADE_MILLIS
                        : now + (opening ? entranceDelayMillis(slot - first) : 0L);
                double y = slot * SLOT_HEIGHT;
                row.animation.setTargetPosition(y);
                row.animation.setPosition(y + (!opening && changed ? SPlayerStyle.px(4) : 0));
                next.set(slot - first, row);
            }
            row.slot = slot;
        }
        for (QueueRow row : old) {
            if (!changed || row.isHidden() || fadingRows.size() >= capacity + 3) {
                list.getChildren().remove(row);
            } else {
                row.removing = true;
                row.setClickable(false);
                fadingRows.add(row);
            }
        }
        rows.first = first;
        rows.total = count;
        rows.mounted.clear();
        rows.mounted.addAll(next);
        if (draggingRow != null) {
            list.getChildren().remove(draggingRow);
            list.getChildren().add(draggingRow);
        }
        if (changed) com.muoniumplayer.core.ncm.music.PlaybackPerformance.elapsed(
                com.muoniumplayer.core.ncm.music.PlaybackPerformance.Metric.QUEUE_PANEL, started);
    }

    private void maybeBeginDragByLongPress() {
        if (!TouchSettings.ENABLED || this.draggingRow != null || !open || list.bar.active()) {
            return;
        }
        TouchGestures gestures = TouchGestures.get();
        if (!gestures.longPressElapsed() || !gestures.isPressed()
                || !list.shouldClickChildren(gestures.startX(), gestures.startY())
                || NCMScreen.getInstance().isModalOverlayActive()) {
            return;
        }
        // 按压起点换算到列表内容坐标（updateDrag 同一套换算的逆推），落不进任何一行就不抓。
        double contentY = gestures.startY() - this.list.getY() + this.list.scrollActual;
        if (contentY < 0.0) {
            return;
        }
        int slot = (int) Math.floor(contentY / SLOT_HEIGHT);
        if (slot < 0 || slot >= this.rows.size()) {
            return;
        }
        QueueRow row = this.rows.get(slot);
        if (row == null || row.removing || !row.canDrag) {
            return;
        }
        this.beginDrag(row, gestures.startY() - row.getY());
    }

    private void beginDrag(QueueRow row, double grabOffsetY) {
        if (row == null || row.removing || !this.rows.contains(row)) return;
        // 房间模式里没有控制权的成员、以及只读的官方房间歌单，按住一行不该有任何反应。
        if (this.roomMode && !this.room.canReorder()) return;
        this.draggingRow = row;
        this.dragGrabOffset = grabOffsetY;
        row.dragY = row.animation.getCurrentPosition();
        // 子组件顺序就是渲染顺序：把被拖的行挪到最后，它才会浮在其它行之上。
        this.list.getChildren().remove(row);
        this.list.getChildren().add(row);
    }

    private void updateDrag(double mouseX, double mouseY, double frameMs) {
        QueueRow row = this.draggingRow;
        if (row == null) return;

        // 松手是一次完成（房间模式下这里才把最终位置发给服务器）；行被移除、被对齐掉
        // 都是中途夭折，不发。两种结局分开，别把「提交」混进 cancelDrag 里——
        // 收起弹层、点「排列」这些地方也在调它。
        boolean released = !Mouse.isButtonDown(0);
        if (released || row.removing || !this.rows.contains(row)) {
            this.endDrag(released);
            return;
        }

        int rowCount = this.rows.size();
        double contentHigh = Math.max(0.0, (rowCount - 1) * SLOT_HEIGHT);
        double grow = ROW_HEIGHT * DRAG_LIFT_SCALE * row.lift * .5;
        double desired = mouseY - this.list.getY() + this.list.scrollActual - this.dragGrabOffset;
        row.dragY = clampDragToViewport(desired, this.list.scrollActual, this.list.getHeight(),
                contentHigh, grow);

        // 拖到列表上下边缘时自动滚动，长队列才能一路拖到头或拖到底。速度按毫秒折算：
        // 原来写的是「每帧 2.5 像素」，220fps 下是 550px/s、60fps 下只有 150px/s，帧率一改手感就变。
        double top = this.list.getY();
        double bottom = top + this.list.getHeight();
        double scrollStep = DRAG_AUTO_SCROLL_PPS * frameMs / 1000.0;
        if (mouseY < top + DRAG_EDGE) {
            this.list.scrollTarget -= scrollStep * edgeStrength(top + DRAG_EDGE - mouseY);
        } else if (mouseY > bottom - DRAG_EDGE) {
            this.list.scrollTarget += scrollStep * edgeStrength(mouseY - bottom + DRAG_EDGE);
        }

        int from = this.rows.indexOf(row);
        int target = (int) Math.round(row.dragY / SLOT_HEIGHT);
        target = Math.max(rows.first, Math.min(rows.end() - 1, target));

        // 本地模式每一格换位都直接写进 playList；房间模式只动暂存顺序（松手才发一条 move），
        // 但两边的返回值语义相同：顺序真的变了才让界面跟着搬行。
        if (target != from) {
            if (from < 0 || !this.moveDisplayRow(from, target)) {
                if (!this.roomMode) this.cancelDrag();
                return;
            }
            this.localView = null;
            this.rows.remove(from);
            this.rows.add(target, row);
        }
    }

    /** 把一次换位落到当前模式的数据源上：本地写活队列，房间写暂存。 */
    private boolean moveDisplayRow(int from, int to) {
        return this.roomMode ? this.room.move(from, to) : CloudMusic.moveQueuedNext(from, to,
                rows.get(from).music, rows.get(to).music);
    }

    /**
     * 一次拖动的两种结局。松手（{@code commit}）时房间模式把暂存顺序发给服务器——
     * 本地模式没有任何收尾要做，它的每一格换位在拖动途中就已经写进队列了。
     */
    private void endDrag(boolean commit) {
        QueueRow row = this.draggingRow;
        this.draggingRow = null;
        if (commit && row != null && !row.removing) row.tap.click();
        if (this.roomMode) {
            if (commit && row != null) this.room.commitMove(row.music);
            else this.room.rollbackMove();
        }
    }

    /** 越出边缘带多少就使多大劲：刚进带子是四分之一速，越到边界外越满。 */
    private static double edgeStrength(double over) {
        return .25 + .75 * Math.max(0.0, Math.min(1.0, over / DRAG_EDGE));
    }

    /**
     * 把被拖那一行的<b>内容</b>坐标夹进「此刻看得见的那一段内容」里。
     *
     * <p>行在屏幕上的位置是 {@code dragY - scroll}，所以只按内容范围 {@code [0, contentHigh]} 夹
     * 是不够的：边缘自动滚动一把内容挪走，或者指针冲得比滚动快，行就会跑到视口之外，被列表的
     * scissor 削掉半张卡片，更糟的是被 {@link #applyRowLayout} 判成「完全滚出视口」而整行隐藏 ——
     * 手里那张卡片就这么凭空消失，松手才发现自己拖了个空。</p>
     *
     * <p>两段范围取交集：内容范围保证下标换算不出界，视口范围保证看得见。空集时（比如只剩一行）
     * 退化成视口下界，行仍然钉在看得见的位置上。{@code overhang} 是提起来后放大溢出的一边，
     * 留出来才不会被裁剪矩形削到。</p>
     *
     * <p>包内可见是给 {@code PlayQueueDragStaticTest} 的：这一段是纯算术，也正是「手里的行会不会
     * 消失」这个问题的全部答案，能在内存里真跑，不该只留在源码里被字符串比对。</p>
     */
    static double clampDragToViewport(double desired, double scroll, double viewportHeight,
                                      double contentHigh, double overhang) {
        double rowHeight = ROW_HEIGHT;
        double viewLow = scroll + overhang;
        double viewHigh = scroll + Math.max(0.0, viewportHeight - rowHeight - overhang);
        double low = Math.max(0.0, Math.min(contentHigh, viewLow));
        double high = Math.max(low, Math.min(contentHigh, viewHigh));
        return Math.max(low, Math.min(high, desired));
    }

    /**
     * 把某一行从用户队列里移除。位置按界面上的行序换算成队列下标，移除成功后本帧就把它
     * 交给淡出列表，界面不会等到下一次快照对齐才有反馈。
     */
    private void removeRow(QueueRow row) {
        int index = this.rows.indexOf(row);
        if (index < 0 || row.removing) return;
        // 房间模式先提交移除、再断拖动：cancelDrag 会回滚未提交的拖动顺序，顺序颠倒的话
        // 回滚就发生在「按用户看到的顺序取下标」之后，删掉的不再是用户指着的那一行。
        if (this.roomMode != PlayQueueRoomBridge.roomActive()) return;
        boolean removed;
        if (roomMode) {
            removed = this.room.remove(index);
        } else {
            lastRemoval = CloudMusic.removeQueuedNextForUndo(index, row.music);
            removed = lastRemoval != null;
            if (removed) {
                undoUntil = SPlayerStyle.frameNanos() + UNDO_NANOS;
                removedLabel = "已移除「" + row.music.getName() + "」";
            }
        }
        if (row == this.draggingRow) this.cancelDrag();
        if (!removed) return;

        this.localView = null;
        this.rows.remove(index);
        row.removing = true;
        row.setClickable(false);
        if (!this.fadingRows.contains(row)) this.fadingRows.add(row);
    }

    private void cancelDrag() {
        this.draggingRow = null;
        // 房间模式下没发出去的拖动顺序一并退掉：中断的拖动不该在界面上留下一份
        // 服务器从来没有过的顺序（回滚只动未提交的移动，已发的移除/清空不受影响）。
        if (this.roomMode) this.room.rollbackMove();
    }

    private static boolean loadCover(Music music) {
        TextureManager textureManager = TextureManager.getInstance();
        Location coverLocation = music.getSmallCoverLocation();
        if (textureManager.getTexture(coverLocation) != null) return true;

        String url = music.getCoverUrl(64);
        if (url == null || url.trim().isEmpty()) {
            // GD 封面仍在异步预取：下一帧再试，不要对空串发起无效下载。
            return false;
        }
        Textures.downloadTextureAndLoadAsync(url, coverLocation);
        return true;
    }

    /**
     * 队列列表容器：只管滚动、裁剪和滚轮，不自动排列子组件——行的位置由
     * {@link PlayQueuePanel#onRender(double, double)} 决定。
     */
    private final class QueueList extends AbstractWidget<QueueList> {

        private final ScrollInput.Bar bar = new ScrollInput.Bar();
        private float barAlpha;
        private double scrollTarget;
        private double scrollActual;
        private double contentHeight;

        /** 本轮纵向拖动是否由本列表认领（行抓取排序期间必须让位）。 */
        private boolean touchDragging;

        /** 甩动的最小速度（GUI 像素/ms）：低于它的松手只停住，不给惯性。 */
        private static final double QUEUE_FLING_MIN_VELOCITY = 0.05;

        @Override
        public void onRender(double mouseX, double mouseY) {
            // Parent advances before placing rows so the painted position matches the pointer.
        }

        private void advanceScroll(double mouseX, double mouseY, double frameMs) {
            if (bar.active()) {
                scrollTarget = scrollActual = bar.drag(mouseY, scrollActual);
            } else {
                this.advanceTouchDrag();
            }
            double max = Math.max(0.0, contentHeight - getHeight());
            scrollTarget = Math.max(0, Math.min(scrollTarget, max));
            scrollActual = Math.max(0, Math.min(ScrollInput.advance(scrollActual, scrollTarget, frameMs), max));
            bar.layout(getX() + getWidth() - 3, getY(), getHeight(), max, scrollActual, mouseX, mouseY);
            boolean show = bar.highlighted() || scrollActual != scrollTarget;
            barAlpha = max <= .5 ? 0 : (float) Math.max(.38, Math.min(1, barAlpha + frameMs / (show ? 120 : -200)));
        }

        @Override
        protected boolean pressScrollBar(double x, double y, ScrollInput.Capture input) {
            return !isHidden() && draggingRow == null && bar.press(x, y, input,
                    value -> scrollTarget = scrollActual = value);
        }

        /**
         * 触屏拖动滚动（符号与滚轮一致：偏移 0 = 顶，手指向下 dy&gt;0 = {@code target -= dy}）。
         * 与 ScrollPanel 的同款逻辑分开写而不是抽公共类：这里滚动状态是裸字段、
         * 抓取排序还要参与互斥，抽象反而把两处差异藏进参数里。
         */
        private void advanceTouchDrag() {
            TouchGestures gestures = TouchGestures.get();
            if (!TouchSettings.ENABLED || PlayQueuePanel.this.draggingRow != null
                    || NCMScreen.getInstance().isModalOverlayActive()) {
                this.touchDragging = false;
                return;
            }
            if (this.touchDragging) {
                if (gestures.isVerticalDrag() && gestures.claimedBy() == this) {
                    double dy = gestures.dy();
                    if (dy != 0) {
                        double max = Math.max(0.0, this.contentHeight - this.getHeight());
                        this.scrollTarget = Math.max(0.0, Math.min(this.scrollTarget - dy, max));
                        this.scrollActual = this.scrollTarget;
                    }
                    return;
                }
                this.touchDragging = false;
                if (!gestures.isPressed()) {
                    double velocity = gestures.velocityY();
                    if (Math.abs(velocity) > QUEUE_FLING_MIN_VELOCITY) {
                        double distance = Math.min(TouchSettings.FLING_MAX_DISTANCE,
                                (velocity * velocity) / (2.0 * TouchSettings.FLING_DECEL));
                        double max = Math.max(0.0, this.contentHeight - this.getHeight());
                        this.scrollTarget = Math.max(0.0, Math.min(
                                this.scrollTarget - Math.signum(velocity) * distance, max));
                    }
                }
                return;
            }
            if (gestures.isVerticalDrag()
                    && gestures.claimedBy() == null
                    && this.contentHeight - this.getHeight() > 0.0
                    && this.testHovered(gestures.startX(), gestures.startY())) {
                this.touchDragging = gestures.claim(this);
            }
        }

        @Override
        public boolean onDWheel(double mouseX, double mouseY, int dWheel) {
            double step = SLOT_HEIGHT;
            if (draggingRow != null) return true;
            scrollTarget = ScrollInput.target(scrollActual, scrollTarget, dWheel, step, getHeight());

            double max = Math.max(0.0, this.contentHeight - this.getHeight());
            this.scrollTarget = Math.max(0.0, Math.min(this.scrollTarget, max));
            return true;
        }

        @Override
        public boolean canBeScrolled() {
            return true;
        }

        @Override
        protected boolean shouldClickChildren(double mouseX, double mouseY) {
            return this.testHovered(mouseX, mouseY);
        }

        @Override
        protected void beforeRenderChildren(double mouseX, double mouseY) {
            // 裁剪矩形跟着被提起来的那一行外扩：放大之后的行比列表宽一圈，不扩就会被削掉左右两边。
            // 上限是弹层自己的内边距（父面板里已经夹过一次），所以最多是长到弹层边缘为止。
            double inflateX = PlayQueuePanel.this.dragOverhangX;
            double inflateY = PlayQueuePanel.this.dragOverhangY;
            double x = this.getX() - inflateX;
            double y = this.getY() - inflateY;
            double width = this.getWidth() + inflateX * 2.0;
            double height = this.getHeight() + inflateY * 2.0;
            ScissorClipManager.begin(x, y, width, height);
            StencilClipManager.beginClip(() -> Rect.draw(x, y, width, height, -1));
        }

        @Override
        protected void afterRenderChildren(double mouseX, double mouseY) {
            try {
                StencilClipManager.endClip();
            } finally {
                ScissorClipManager.end();
            }
            if (barAlpha > .015f && draggingRow == null) {
                roundedRect(bar.left(), bar.thumbTop, bar.width(), bar.length, bar.width() * .5,
                        RenderSystem.reAlpha(NCMScreen.getColor(NCMScreen.ColorType.SECONDARY_TEXT),
                                barAlpha * bar.opacity() * getAlpha()));
            }
        }
    }

    /** 队列里的一行：只负责自己的外观，位置与透明度由父面板每帧写入。 */
    private final class QueueRow extends RoundedRectWidget {

        private Music music;
        private final SpringAnimation animation = new SpringAnimation(new SpringParams(1.0, 36.0, 324.0, false));

        private int slot;
        /** 被拖起来的程度，0 为静止、1 为完全提起。 */
        private double lift;
        /** 拖动中这一帧应该在的内容坐标 Y。 */
        private double dragY;
        private double fade = 1.0;
        private float hover;
        private float removeHover;
        private final ActionFeedback tap = new ActionFeedback();
        private boolean removing;

        private void resetFeedback() {
            tap.reset();
            hover = removeHover = 0;
        }

        /** 这一帧这行允不允许拖动 / 移除：本地模式恒开，房间模式按权限逐帧写入（见 applyRowLayout）。 */
        private boolean canDrag = true;
        private boolean canRemove = true;
        private long appearedAt;
        private boolean coverRequested;
        private final RoundedImageWidget cover;
        /** 歌名与歌手两行：嵌入模式下它们作为一组在行里垂直居中，辅助方法要读它们的高度。 */
        private final LabelWidget name;
        private final LabelWidget artist;

        @Override
        public void onRender(double mouseX, double mouseY) {
            // 标签默认在画完才回填高度。首次进入视口就要用两行的真实高度居中。
            measureLabel(name);
            measureLabel(artist);
            boolean dragging = this == draggingRow;
            boolean hovered = open && draggingRow == null && isClickable()
                    && testHovered(mouseX, mouseY) && !list.bar.active();
            tap.update(hovered);
            hover = tap.hover();
            boolean next = !roomMode && slot == 0 && !removing;
            this.setFillAlpha(dragging ? 1.0f : (next ? .10f : 0f) + .085f * hover + .09f * tap.press());
            super.onRender(mouseX, mouseY);
            if (next && !dragging) {
                double h = SPlayerStyle.px(16 + hover * 8);
                SPlayerStyle.fill(getX(), getY() + (ROW_HEIGHT - h) / 2, SPlayerStyle.px(2.6), h, SPlayerStyle.px(1.3),
                        SPlayerStyle.a(SPlayerStyle.primary(), .93, getAlpha()));
            }
            if (cover.getWidgetAlpha() < 1f) {
                double size = SPlayerStyle.px(40);
                double x = getX() + SPlayerStyle.px(8);
                double y = getY() + (ROW_HEIGHT - size) * .5;
                roundedRect(x, y, size, size, SPlayerStyle.px(6),
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .07, getAlpha()));
                SPlayerIcons.draw(SPlayerIcons.MUSIC, x + size * .5, y + size * .5, size * .46,
                        SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .72, getAlpha()));
            }
        }

        private static void measureLabel(LabelWidget label) {
            if (label.getHeight() > 0) return;
            var font = label.getFont() != null ? label.getFont() : FontManager.pf18;
            if (font != null) label.setBounds(font.getStringWidthD(label.getLabel()), font.getStringHeight(label.getLabel()));
        }

        private void bind(Music next) {
            resetForReuse();
            music = next;
            coverRequested = false;
            Location location = next.getSmallCoverLocation();
            cover.setLocImg(() -> location);
            cover.fadeIn();
            name.setLabel(next.getName());
            artist.setLabel(next.getArtistsName());
            resetFeedback();
            lift = 0;
            fade = 1;
            removing = false;
        }

        private QueueRow(Music music) {
            this.music = music;
            this.setShouldOverrideMouseCursor(true);
            this.setGlassRim(GlassLook.Surface.PLAYER);

            RoundedRectWidget remove = new RoundedRectWidget();
            DragHandleWidget handle = new DragHandleWidget();
            useClickBounds();
            this.setBeforeRenderCallback(() -> {
                if (!this.coverRequested) this.coverRequested = loadCover(this.music);
                // 隐藏的子控件不再执行自身回调。房间权限恢复时由行重新开启。
                remove.setHidden(!canRemove || removing);
                handle.setHidden(!canDrag);

                boolean dragging = this == PlayQueuePanel.this.draggingRow;
                this.setRadius(SPlayerStyle.RADIUS_MD);
                this.setColor(dragging || !roomMode && slot == 0 ? SPlayerStyle.primary() : SPlayerStyle.onSurface());
            });

            // 拖起来的一行略微放大浮起，放手后 lift 归零就自己恢复原样。放大比例必须和
            // 面板算裁剪外扩用的那一个数是同一个，不然削掉的还是会被削掉。
            this.setTransformations(() -> {
                if (this.lift <= .002) return;
                this.scaleAtPos(this.getX() + this.getWidth() * .5,
                        this.getY() + this.getHeight() * .5, 1.0 + DRAG_LIFT_SCALE * this.lift);
            });

            this.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
                if (mouseButton != 0) return true;
                // 触屏时代「点击即抓取」会让滚动列表的第一步变成抓起一张卡片：
                // 抓取改由长按触发（maybeBeginDragByLongPress），点击只负责消费掉自己。
                // 手势层关闭时回到旧行为（按下即抓、按住拖动），那是纯鼠标时代的语义。
                if (canDrag) tap.click();
                if (!TouchSettings.ENABLED) {
                    PlayQueuePanel.this.beginDrag(this, relativeY);
                }
                return true;
            });

            this.cover = new RoundedImageWidget(this.music.getSmallCoverLocation(), 0, 0, 0, 0);
            this.addChild(cover);
            cover.setClickable(false);
            cover.fadeOnArrival(value -> SPlayerStyle.approach((float) value, 1f)).setLinearFilter(true);
            cover.setBeforeRenderCallback(() -> cover
                    .setBounds(SPlayerStyle.px(40), SPlayerStyle.px(40))
                    .setRadius(SPlayerStyle.px(6))
                    .setPosition(SPlayerStyle.px(8),
                            (ROW_HEIGHT - cover.getHeight()) * .5));

            LabelWidget name = new LabelWidget(this.music.getName(), SPlayerStyle.textSm(true));
            this.name = name;
            this.addChild(name);
            name.setClickable(false).setTooltip(() -> this.music.getName());
            name.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            name.setBeforeRenderCallback(() -> name
                    .setColor(this == draggingRow ? SPlayerStyle.onPrimary() : SPlayerStyle.onSurface())
                    .setMaxWidth(Math.max(10.0, this.getWidth() - this.textLeft() - this.textRightReserve()))
                    .setPosition(this.textLeft(), this.textTop()));

            LabelWidget artist = new LabelWidget(this.music.getArtistsName(), FontManager.pf12);
            this.artist = artist;
            this.addChild(artist);
            artist.setClickable(false).setTooltip(() -> this.music.getArtistsName());
            artist.setWidthLimitType(LabelWidget.WidthLimitType.TRIM_TO_WIDTH);
            artist.setBeforeRenderCallback(() -> artist
                    .setColor(this == draggingRow ? SPlayerStyle.onPrimary() : SPlayerStyle.onSurfaceVariant())
                    .setMaxWidth(Math.max(10.0, this.getWidth() - this.textLeft() - this.textRightReserve()))
                    .setPosition(this.textLeft(), this.artistTop()));

            // 移除按钮排在把手左边，并且自己吃掉点击，否则按下去会变成"开始拖动"。
            // 房间模式下没有权限（别人的点歌、且自己不是房主/管理员）时整颗收掉：
            // 一颗按了只会被服务端拒绝的按钮，比没有按钮更让人误会。
            this.addChild(remove);
            remove.useClickBounds();
            remove.setShouldOverrideMouseCursor(true);
            remove.setTooltip("从列表移除");
            remove.setBeforeRenderCallback(() -> {
                removeHover = SPlayerStyle.approach(removeHover,
                        remove.isHovering() && draggingRow == null && canRemove ? 1 : 0);
                remove.setClickable(this.isClickable() && draggingRow == null && hover > .15f);
                double removeSize = SPlayerStyle.px(28);
                remove.setBounds(removeSize, removeSize)
                        .setPosition(Math.max(0.0, this.getWidth() - removeSize - this.removeRight()),
                                (ROW_HEIGHT - removeSize) * .5)
                        .setRadius(SPlayerStyle.RADIUS_MD)
                        .setColor(SPlayerStyle.mix(SPlayerStyle.bright(), NcmExpressivePalette.live().error(),
                                .06 + .16 * removeHover));
                // SPlayer：size=tiny 的 ghost 圆钮，只有行悬停时才显形（opacity-0 group-hover:opacity-100）。
                remove.setAlpha(hover);
                remove.setPosition(remove.getRelativeX() + SPlayerStyle.px(4) * (1 - hover), remove.getRelativeY());
            });
            remove.setOnClickCallback((relativeX, relativeY, mouseButton) -> {
                if (mouseButton == 0 && !this.removing && this.canRemove) {
                    PlayQueuePanel.this.removeRow(this);
                }
                return true;
            });

            LabelWidget removeText = new LabelWidget("×", FontManager.pf16);
            measureLabel(removeText);
            remove.addChild(removeText);
            removeText.setClickable(false);
            removeText.setBeforeRenderCallback(() -> removeText
                    .setColor(SPlayerStyle.mix(SPlayerStyle.onSurface(), NcmExpressivePalette.live().error(), removeHover))
                    .center());

            this.addChild(handle);
            handle.setClickable(false);
            handle.setBeforeRenderCallback(() -> {
                handle.emphasis = Math.max(lift, .68 * hover + .3 * tap.press());
                // 拖不动的时候把手收掉：六个圆点的意思是「抓住我」，对一个抓不起来的行
                // 摆这个手势是在邀请用户做一件做不到的事。
                handle
                        .setBounds(SPlayerStyle.px(12), 7.0)
                        .setPosition(Math.max(0.0, this.getWidth() - handle.getWidth() - SPlayerStyle.px(6)),
                                (ROW_HEIGHT - 7.0) * .5)
                        .setColor(NCMScreen.getColor(this == PlayQueuePanel.this.draggingRow
                                ? NCMScreen.ColorType.PRIMARY_TEXT
                                : NCMScreen.ColorType.SECONDARY_TEXT));
            });
        }

        private double textLeft() {
            return SPlayerStyle.px(8) + SPlayerStyle.px(40) + SPlayerStyle.px(10);
        }

        private double textRightReserve() {
            return SPlayerStyle.px((canDrag ? 26 : 8) + (canRemove ? 32 * hover : 0));
        }

        // 以两行中心定位，避免字体回填高度或空歌手让歌名贴到第二行。
        private double textTop() {
            double offset = artist.getLabel().isBlank() ? 0 : SPlayerStyle.px(9);
            return (ROW_HEIGHT - name.getHeight()) * .5 - offset;
        }

        private double artistTop() {
            return (ROW_HEIGHT - artist.getHeight()) * .5 + SPlayerStyle.px(10);
        }

        private double removeRight() {
            return SPlayerStyle.px(canDrag ? 24 : 6);
        }
    }

    /** 右侧的拖动把手：两列圆点，纯几何绘制，不依赖任何图标字体。 */
    private static final class DragHandleWidget extends AbstractWidget<DragHandleWidget> {
        double emphasis;

        @Override
        public void onRender(double mouseX, double mouseY) {
            int color = this.getHexColor();
            for (int bar = 0; bar < 3; bar++) {
                double y = getY() + 3.8 + (bar - 1) * (3.0 + emphasis * .55);
                double radius = .8 + .18 * emphasis;
                for (int column = 0; column < 2; column++) {
                    double x = getX() + getWidth() * .5 + (column - .5) * (3.6 + emphasis * .7);
                    SPlayerStyle.circle(x, y, radius, color);
                }
            }
        }
    }
}
