package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.rendering.ScissorClipManager;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.SheetClock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 一次侧栏重建的几何快照、行注册、位移和退场。只接收上一代的快照与待退场控件。 */
final class SidebarTransitions {
    private final NavigateBar bar;
    private final String sourceIdentity;
    private final boolean sourceChanged;
    private final Map<String, SidebarLayoutMotion.Snapshot> previousGeometry;
    private final Map<String, AbstractWidget<?>> sidebarEntries = new LinkedHashMap<>();
    private final List<AbstractWidget<?>> pendingRows = new ArrayList<>();
    private final Map<String, SidebarLayoutMotion> relocations = new LinkedHashMap<>();
    private final Map<String, AbstractWidget<?>> previousSections;
    private final Map<String, AbstractWidget<?>> sidebarSections = new LinkedHashMap<>();
    private final List<RetiringSection> retiringSections = new ArrayList<>();
    private final double previousViewportTop, previousViewportBottom;

    final Panel retirementLayer = new Panel() {
        @Override protected void beforeRenderChildren(double x, double y) {
            ScissorClipManager.begin(getX(), getY(), getWidth(), getHeight());
        }
        @Override protected void afterRenderChildren(double x, double y) {
            ScissorClipManager.end();
        }
    };
    /**
     * 上一次侧栏摆出来的那一批行：签名 → 当时那个行控件。
     *
     * <p>侧栏不是就地更新的：账号歌单异步落地、换音源，走的都是 {@code NCMScreen#markDirty}
     * → {@code NCMScreen#layout} → {@code new NavigateBar()}，整棵控件树重建。所以新行天生
     * 「第一帧就画满」，而旧行则是凭空消失。留的不只是签名、连控件一起留，退场才有东西可演：
     * 被换下去的那几行交给新一棵侧栏继续画完（见 {@link #retiringRows}）。</p>
     *
     * <p>常驻行（主页/排行榜）两边签名相同，既不重亮也不退场 —— 它们根本没换。</p>
     *
     * <p>静态字段是刻意的：这一棵树整个生命周期里只会有一个侧栏活着，旧的连同它的字段一起被丢掉，
     * 跨重建能留下的只有类上的东西。</p>
     */
    private static final SidebarRows<PlaylistItem> announcedRows = new SidebarRows<>();

    /** 本次重建是否静默。构造时从静态位取走并清掉，不污染下一次。 */
    private final boolean silentBuild;
    /** 这一次重建摆出来的行，{@link #publish()} 末尾交还给 {@link #announcedRows}。 */
    private final Map<String, PlaylistItem> sidebarRows = new LinkedHashMap<>();
    /** 被换下去、正在退场的行。它们挂在侧栏自己身上（不是列表容器），所以不占槽位、不推新行。 */
    private final List<PlaylistItem> retiringRows = new ArrayList<>();
    /** 退场起算时刻；{@code <= 0} 表示这一批还没开始（第一次推进回调时记，避免装配到渲染之间的空档算进时长）。 */
    private long retiringStartedAt;
    private boolean retiringStarted;
    /** 逐行退场时长，单位为毫秒。 */
    private static final long RETIRE_MILLIS = 150L;
    /** 逐行错开的间隔，与退场时长同量级：十二行也就多拖 132ms，不会变成排队等消失。 */
    private static final long RETIRE_STAGGER_MILLIS = 11L;
    private static final int RETIRE_STAGGER_LIMIT = 14;

    SidebarTransitions(NavigateBar bar, SidebarTransitions previous, boolean silentBuild, String sourceIdentity) {
        this.bar = bar;
        this.sourceIdentity = sourceIdentity;
        this.sourceChanged = bar.sourceChanged;
        this.silentBuild = silentBuild;
        this.previousGeometry = previous == null ? Collections.emptyMap() : previous.captureGeometry();
        this.previousSections = previous == null ? new LinkedHashMap<>()
                : new LinkedHashMap<>(previous.sidebarSections);
        this.previousViewportTop = previous == null ? 0 : previous.bar.playlistPanel.getY();
        this.previousViewportBottom = previous == null ? 0
                : previousViewportTop + previous.bar.playlistPanel.getHeight();
    }

    AbstractWidget<?> entry(String key) {
        return sidebarEntries.get(key);
    }

    void publish() {
        // The widget tree uses CopyOnWriteArrayList. Publish one ordered snapshot, including duplicate keys.
        bar.playlistPanel.addChild(pendingRows);
        pendingRows.clear();
        // 上一次有、这一次没有的那些行交给退场。签名要在装配<b>全部</b>做完之后才交还：只记到一半
        // 会让没记上的那批无辜重亮一次，或者反过来把该退的那批漏掉。
        // 静默换代（音源切换）时这一整段跳过：旧行直接随旧树一起丢掉，不再演退场。
        List<PlaylistItem> leaving = announcedRows.publish(this.sidebarRows, this.silentBuild);
        this.retireRows(leaving);
        if (this.silentBuild) this.previousSections.clear();
        else this.retireSections();
    }

    private Map<String, SidebarLayoutMotion.Snapshot> captureGeometry() {
        Map<String, SidebarLayoutMotion.Snapshot> result = new LinkedHashMap<>();
        for (Map.Entry<String, AbstractWidget<?>> entry : this.sidebarEntries.entrySet()) {
            AbstractWidget<?> widget = entry.getValue();
            if (widget.isHidden() || widget.getHeight() <= 0) continue;
            SidebarLayoutMotion motion = this.relocations.get(entry.getKey());
            double offset = motion == null ? 0 : motion.offset();
            result.put(entry.getKey(), new SidebarLayoutMotion.Snapshot(
                    widget.getRelativeY() + offset, widget.getWidgetAlpha()));
        }
        return result;
    }

    private void armRelocation(String key, AbstractWidget<?> widget, boolean enterIfNew) {
        // 静默换代：位置/透明度都直接落到最终值，不装位移与淡入变换。
        if (this.silentBuild || widget.isHidden()) return;
        SidebarLayoutMotion.Snapshot old = this.previousGeometry.get(key);
        if (old == null && (!announcedRows.initialized() || !enterIfNew)) return;
        int order = Math.max(0, this.sidebarEntries.size() - 1);
        SidebarLayoutMotion.EntranceStyle style = SidebarLayoutMotion.entranceStyleFor(
                key, this.sourceChanged, order);
        long delayMillis = old == null
                ? (this.sourceChanged ? 45L : 0L) + Math.min(order, 12) * 18L
                : Math.min(order, 10) * 14L;
        SidebarLayoutMotion motion = new SidebarLayoutMotion(
                old, delayMillis, SidebarLayoutMotion.REFLOW_MAX_TRAVEL, style);
        this.relocations.put(key, motion);
        if (old == null) widget.setAlpha(0f);
        applyRelocationTransform(widget, motion, 900.0 / SheetClock.speed());
    }

    static void applyRelocationTransform(AbstractWidget<?> widget, SidebarLayoutMotion motion, double durationMillis) {
        widget.setTransformations(() -> {
            motion.tick(SPlayerStyle.frameTimeMillis(), widget.getRelativeY(), durationMillis);
            widget.setAlpha(motion.alpha());
            if (motion.isFinished()) {
                widget.setTransformations(null);
                return;
            }
            double offsetX = motion.offsetX();
            double offsetY = motion.offset();
            double scale = motion.scale();
            if (offsetX != 0.0 || offsetY != 0.0) {
                SharedConstants.api.getGLStateManager().translate(offsetX, offsetY, 0.0);
            }
            if (scale != 1.0) {
                double cx = widget.getX() + widget.getWidth() * 0.5;
                double cy = widget.getY() + widget.getHeight() * 0.5;
                SharedConstants.api.getGLStateManager().translate(cx, cy, 0.0);
                SharedConstants.api.getGLStateManager().scale(scale, scale, 1.0);
                SharedConstants.api.getGLStateManager().translate(-cx, -cy, 0.0);
            }
        });
    }

    void addSidebarSection(String key, AbstractWidget<?> widget) {
        key = SidebarLayoutMotion.rowKey(key, this.sourceIdentity);
        if (widget instanceof NavigateBar.SectionHeader section) {
            section.onOpening(bar.getHeaderLayer().entrance, sidebarRows.size());
        }
        this.sidebarSections.put(key, widget);
        this.sidebarEntries.put(key, widget);
        this.armRelocation(key, widget, true);
        pendingRows.add(widget);
    }

    private static final class RetiringSection {
        final AbstractWidget<?> widget;
        final double absoluteY;
        final float alpha;
        RetiringSection(AbstractWidget<?> widget) {
            this.widget = widget;
            this.absoluteY = widget.getY();
            this.alpha = widget.getWidgetAlpha();
        }
    }

    private void retireSections() {
        for (Map.Entry<String, AbstractWidget<?>> entry : this.previousSections.entrySet()) {
            AbstractWidget<?> widget = entry.getValue();
            if (this.sidebarSections.containsKey(entry.getKey()) || widget.isHidden()
                    || widget.getY() + widget.getHeight() <= this.previousViewportTop
                    || widget.getY() >= this.previousViewportBottom) continue;
            RetiringSection section = new RetiringSection(widget);
            widget.setClickable(false);
            widget.setTransformations(null);
            widget.setParent(this.retirementLayer);
            this.retirementLayer.addChild(widget);
            this.retiringSections.add(section);
        }
        // 已交接的幽灵只有裁剪层临时持有；不能长期保留整棵旧侧栏。
        this.previousSections.clear();
    }

    /**
     * 把一行挂进侧栏，并且只在「上一次侧栏里没有这一行」时给它装一次进场。
     *
     * <p>侧栏走的是整树重建，所以判断新旧只能靠行签名，见 {@link #announcedRows}；
     * 相同键位且高度未变的固定栏目保持静止，空位由后续条目上滑平滑补齐，新增条目按分布式动效插入。</p>
     */
    PlaylistItem addSidebarRow(String key, PlaylistItem item) {
        key = SidebarLayoutMotion.rowKey(key, this.sourceIdentity);
        final String navigationKey = key;
        // 侧栏入口的文案/面板类型并不唯一：排行榜和电台都可能落到 HomePanel，最近播放
        // 和已购专辑也都可能落到 NeteaseDiscoveryPanel。点击时把语义键交给目标页，异步加载完成后仍能
        // 精确恢复这一个高亮条，而不是按 instanceof 猜成“主页”。
        final Runnable originalAction = item.onClick;
        item.onClick = () -> NCMScreen.getInstance().runSidebarAction(navigationKey, originalAction);
        item.onOpening(bar.getHeaderLayer().entrance, sidebarRows.size());
        this.sidebarRows.put(key, item);
        this.sidebarEntries.put(key, item);
        item.setBounds(Math.max(1, bar.getWidth() - SPlayerStyle.px(24)), item.rowHeight());
        this.armRelocation(key, item, true);
        pendingRows.add(item);
        return item;
    }

    /**
     * 把上一次有、这一次没有的行交给新侧栏在独立裁剪层里快速错峰淡出退场；
     * 新建或保留下来的同级/后续栏目不中断动画，缺位会通过 FLIP 顺滑上滑补齐。
     */
    private void retireRows(Collection<PlaylistItem> leaving) {
        for (PlaylistItem stale : new ArrayList<>(this.retiringRows)) this.retirementLayer.getChildren().remove(stale);
        this.retiringRows.clear();
        this.retiringStarted = false;
        if (leaving == null || leaving.isEmpty()) return;

        double leftInset = SPlayerStyle.px(12);
        for (PlaylistItem row : leaving) {
            if (row == null || row.isHidden() || row.getWidgetAlpha() <= .01f
                    || row.getY() + row.getHeight() <= this.previousViewportTop
                    || row.getY() >= this.previousViewportBottom) continue;
            row.beginRetirement();
            this.retiringRows.add(row);
            this.retirementLayer.addChild(row);
            row.setPosition(leftInset, 0);
        }
    }

    /** 每帧推进退场：旧行向左淡出，旧标题淡出；演完就从裁剪层摘掉。 */
    void advanceRetiringRows() {
        if (this.retiringRows.isEmpty() && this.retiringSections.isEmpty()) return;
        long now = SPlayerStyle.frameTimeMillis();
        if (!retiringStarted) {
            retiringStarted = true;
            retiringStartedAt = now;
        }
        long elapsed = now - this.retiringStartedAt;

        double leftInset = SPlayerStyle.px(12);
        for (int index = this.retiringRows.size() - 1; index >= 0; index--) {
            PlaylistItem row = this.retiringRows.get(index);
            // 裁剪层此时已经完成本帧布局，重新钉住原来的绝对位置。
            long delay = Math.min(index, RETIRE_STAGGER_LIMIT) * RETIRE_STAGGER_MILLIS;
            double progress = Math.max(0.0, Math.min(1.0, (elapsed - delay) / (double) RETIRE_MILLIS));
            row.retireAt(leftInset, this.retirementLayer.getY(), progress);
            if (progress >= 1.0) {
                this.retiringRows.remove(index);
                this.retirementLayer.getChildren().remove(row);
            }
        }
        for (int index = this.retiringSections.size() - 1; index >= 0; index--) {
            RetiringSection section = this.retiringSections.get(index);
            double progress = Math.max(0.0, Math.min(1.0, elapsed / (double) RETIRE_MILLIS));
            double out = Math.pow(progress, .35);
            section.widget.setPosition(section.widget.getRelativeX(),
                    section.absoluteY - this.retirementLayer.getY());
            section.widget.setAlpha((float) (section.alpha * (1.0 - out)));
            if (progress >= 1.0) {
                this.retirementLayer.getChildren().remove(section.widget);
                this.retiringSections.remove(index);
            }
        }
    }
}
