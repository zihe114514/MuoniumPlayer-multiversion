package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;
import com.muoniumplayer.core.utils.cursor.CursorUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * SPlayer 的下拉菜单（{@code SDropdownMenu} / {@code SContextMenu} 同一套外观）：一颗按钮点开，
 * 在它下方长出一块 {@code min-w-32 rounded-lg shadow-lg p-1 text-sm bg-surface-bright} 的小面板。
 *
 * <h2>怎么挂</h2>
 * <p>菜单打开时，点页面里任何别的地方都只关菜单、<b>不</b>落到下面的控件上 —— 网页上这是
 * {@code DropdownMenuPortal} 天然带来的；这里的控件树按「后添加的先接收输入」分发点击，所以只要让
 * 菜单是宿主的<b>最后一个</b>子控件，它就既画在所有兄弟之上、也最先拿到这一下点击并把它吃掉。
 * 它的大小与宿主相同、平时隐藏，打开时才显形。</p>
 *
 * <h2>外观与动效</h2>
 * <p>项是 {@code flex items-center gap-2 px-2 py-1.5 rounded-md}，图标 {@code size-3.5 opacity-60}，
 * 悬停底色 {@code bg-on-surface/12}。进场 {@code animate-popover-in}（200ms，
 * {@code cubic-bezier(0.16, 1, 0.3, 1)}，透明度 0 → 1、下落 6px → 0）；退场
 * {@code animate-popover-out}（150ms，{@code ease-in}）。弹出位置 {@code align="start"}、
 * {@code side-offset=4}，贴不下时按 {@code collision-padding=12} 让进页面里。</p>
 */
public final class DropdownMenu extends Panel {

    /** 每次打开时现取菜单项：带条件的项（「排进房间」只在房间里出现）在这里现判。 */
    public interface Items {
        List<Item> items();
    }

    /** 一项。{@code separator} 为真时在它上方画一条分隔线。 */
    public static final class Item {
        private final String icon;
        private final String label;
        private final Runnable action;
        private final boolean separator;

        private Item(String icon, String label, Runnable action, boolean separator) {
            this.icon = icon;
            this.label = label;
            this.action = action;
            this.separator = separator;
        }

        public static Item item(String icon, String label, Runnable action) {
            return new Item(icon, label, action, false);
        }

        /** 与上一项之间隔一条线（危险动作放在线的另一头）。 */
        public static Item separated(String icon, String label, Runnable action) {
            return new Item(icon, label, action, true);
        }
    }

    /** {@code min-w-32}：内容再窄也不比这更窄。 */
    private static final double MIN_WIDTH = SPlayerStyle.px(128);
    /** 面板内边距 {@code p-1}，也是 {@code rounded-lg} 的圆角。 */
    private static final double PADDING = SPlayerStyle.px(4);
    private static final double RADIUS = SPlayerStyle.px(8);
    /** {@code text-sm}（行高 20px）加 {@code py-1.5}。 */
    private static final double ITEM_HEIGHT = SPlayerStyle.px(32);
    private static final double ITEM_PADDING_X = SPlayerStyle.px(8);
    /** 项的 {@code rounded-md}。 */
    private static final double ITEM_RADIUS = SPlayerStyle.px(6);
    private static final double ICON = SPlayerStyle.px(14);
    /** 项内图标与文字的 {@code gap-2}。 */
    private static final double ICON_GAP = SPlayerStyle.px(8);
    /** 分隔线 {@code SDivider class="mx-1.5 my-0.5"}：{@code h-px}，两侧 6px、上下 2px。 */
    private static final double SEPARATOR_SIDE = SPlayerStyle.px(6);
    private static final double SEPARATOR_GAP = SPlayerStyle.px(2);
    /** {@code side-offset=4}。 */
    private static final double SIDE_OFFSET = SPlayerStyle.px(4);
    /** {@code collision-padding=12}。 */
    private static final double COLLISION_PADDING = SPlayerStyle.px(12);
    /** {@code animate-popover-in}：200ms、{@code cubic-bezier(0.16, 1, 0.3, 1)}、从下方 6px 升起。 */
    private static final double ENTER_MS = 200.0;
    private static final double DROP = SPlayerStyle.px(6);
    /** {@code animate-popover-out}：150ms、{@code ease-in}。 */
    private static final double EXIT_MS = 150.0;

    private List<Item> items = Collections.emptyList();
    private AbstractWidget<?> anchor;
    private boolean open;
    private boolean closing;
    /** 触发菜单的那一下按压松开之前，不把「鼠标按着」当成点到了别处。 */
    private boolean armed;
    private boolean pointerDown;
    private int hovered = -1;
    /** 菜单面板在宿主坐标系里的位置与尺寸。 */
    private double menuX;
    private double menuY;
    private double menuWidth;
    private double menuHeight;
    /** 0 = 完全收起，1 = 完全展开。 */
    private final CssTransition reveal = new CssTransition(ENTER_MS, TransitionCurveCache.EXPO);

    public DropdownMenu() {
        this.setClickable(true);
        this.setShouldOverrideMouseCursor(true);
        this.setHidden(true);
    }

    public boolean isOpen() {
        return this.open;
    }

    /**
     * 保证自己是宿主的<b>最后一个</b>子控件。建页之后才挂上来的控件（比如本地单的空状态）会排到
     * 它后面 —— 那样空状态的图就画在菜单之上。已经排在最后时什么都不做。
     */
    public void toFront(AbstractWidget<?> host) {
        List<AbstractWidget<?>> children = host.getChildren();
        if (children.isEmpty() || children.get(children.size() - 1) == this) return;
        children.remove(this);
        host.addChild(this);
    }

    /** 展开。一项可见项都没有时什么都不做（SPlayer：这种情况下触发按钮本身也不渲染）。 */
    public void show(Items source, AbstractWidget<?> anchor) {
        List<Item> offered = source == null ? null : source.items();
        List<Item> visible = new ArrayList<>();
        if (offered != null) {
            for (Item item : offered) if (item != null) visible.add(item);
        }
        if (visible.isEmpty()) return;
        this.items = visible;
        this.anchor = anchor;
        this.open = true;
        this.closing = false;
        this.armed = false;
        this.setHidden(false);
        this.reveal.setTarget(1.0, System.nanoTime());
    }

    /** 收起；已经在收起途中时什么都不做。 */
    public void close() {
        if (!this.open) return;
        this.open = false;
        this.closing = true;
        this.reveal.setTarget(0.0, System.nanoTime(), EXIT_MS, TransitionCurveCache.EASE_IN);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        long now = System.nanoTime();
        double shown = this.reveal.advance(now);
        if (!this.open && shown <= 0.0) {
            this.setHidden(true);
            this.closing = false;
            return;
        }
        this.setBounds(0, 0, this.getParentWidth(), this.getParentHeight());
        double localX = mouseX - this.getX();
        double localY = mouseY - this.getY();
        this.layout();
        this.hovered = this.open ? this.itemAt(localX, localY) : -1;
        this.watchOutsidePress(localX, localY);

        float alpha = (float) shown;
        double left = this.getX() + this.menuX;
        double top = this.getY() + this.menuY + DROP * (1.0 - shown);
        int onSurface = SPlayerStyle.onSurface();
        SPlayerStyle.shadowLg(left, top, this.menuWidth, this.menuHeight, RADIUS, alpha);
        SPlayerStyle.fill(left, top, this.menuWidth, this.menuHeight, RADIUS,
                SPlayerStyle.a(SPlayerStyle.bright(), 1.0, alpha));

        CFontRenderer font = SPlayerStyle.textSm(false);
        double rowTop = top + PADDING;
        for (int index = 0; index < this.items.size(); index++) {
            Item item = this.items.get(index);
            if (item.separator) {
                double lineInset = PADDING + SEPARATOR_SIDE;
                SPlayerStyle.fill(left + lineInset, rowTop + SEPARATOR_GAP, this.menuWidth - lineInset * 2,
                        SPlayerStyle.px(1), 0, SPlayerStyle.a(onSurface, .10, alpha));
                rowTop += SPlayerStyle.px(1) + SEPARATOR_GAP * 2;
            }
            if (index == this.hovered) {
                SPlayerStyle.fill(left + PADDING, rowTop, this.menuWidth - PADDING * 2, ITEM_HEIGHT, ITEM_RADIUS,
                        SPlayerStyle.a(onSurface, .12, alpha));
            }
            double centerY = rowTop + ITEM_HEIGHT * .5;
            double textLeft = left + PADDING + ITEM_PADDING_X;
            if (item.icon != null) {
                SPlayerIcons.draw(item.icon, textLeft + ICON * .5, centerY, ICON,
                        SPlayerStyle.a(onSurface, .60, alpha));
                textLeft += ICON + ICON_GAP;
            }
            SPlayerStyle.text(font, item.label, textLeft, centerY,
                    left + this.menuWidth - PADDING - ITEM_PADDING_X - textLeft,
                    SPlayerStyle.a(onSurface, 1.0, alpha));
            rowTop += ITEM_HEIGHT;
        }
    }

    /** 每帧重排：宿主尺寸、锚点位置都会随窗口变，量出来的代价只是几次查缓存的字宽。 */
    private void layout() {
        double textWidth = 0.0;
        int rows = 0;
        int separators = 0;
        CFontRenderer font = SPlayerStyle.textSm(false);
        for (Item item : this.items) {
            textWidth = Math.max(textWidth, font.getStringWidthD(item.label));
            rows++;
            if (item.separator) separators++;
        }
        this.menuWidth = Math.max(MIN_WIDTH, PADDING * 2 + ITEM_PADDING_X * 2 + ICON + ICON_GAP + textWidth);
        this.menuHeight = PADDING * 2 + rows * ITEM_HEIGHT + separators * (SPlayerStyle.px(1) + SEPARATOR_GAP * 2);

        double originX = this.getX();
        double originY = this.getY();
        double hostWidth = this.getParentWidth();
        double hostHeight = this.getParentHeight();
        double x = this.anchor == null ? originX : this.anchor.getX() - originX;
        double y = this.anchor == null ? originY : this.anchor.getY() + this.anchor.getHeight() - originY + SIDE_OFFSET;
        // align="start"：菜单左缘与触发按钮左缘对齐；探出宿主右缘就左移进来。
        double rightLimit = hostWidth - COLLISION_PADDING - this.menuWidth;
        this.menuX = Math.max(COLLISION_PADDING, Math.min(x, rightLimit));
        // 下方放不下就翻到按钮上方（avoid-collisions）。
        this.menuY = y + this.menuHeight > hostHeight - COLLISION_PADDING
                ? Math.max(COLLISION_PADDING, y - SIDE_OFFSET - this.menuHeight - this.anchor.getHeight()) : y;
    }

    /** 光标落在第几项上；不在菜单面板里返回 -1。按最终位置算（动画里的那 6px 下落不算）。 */
    private int itemAt(double localX, double localY) {
        double x = localX - this.menuX;
        double y = localY - this.menuY;
        if (x < 0 || x > this.menuWidth || y < 0 || y > this.menuHeight) return -1;
        double rowTop = PADDING;
        for (int index = 0; index < this.items.size(); index++) {
            if (this.items.get(index).separator) rowTop += SPlayerStyle.px(1) + SEPARATOR_GAP * 2;
            if (y < rowTop + ITEM_HEIGHT) return y >= rowTop ? index : -1;
            rowTop += ITEM_HEIGHT;
        }
        return -1;
    }

    /**
     * 点到了页面外面（侧栏、底栏）时这一下到不了控件树，只能每帧看鼠标：按下沿落在线内就收起。
     * 页面里的点击走 {@link #onMouseClicked}，这里是它管不到的那一圈的兜底。
     */
    private void watchOutsidePress(double localX, double localY) {
        boolean down = Mouse.isButtonDown(0);
        if (!this.armed) {
            this.armed = !down;
        } else if (down && !this.pointerDown && this.itemAt(localX, localY) < 0) {
            this.close();
        }
        this.pointerDown = down;
    }

    @Override
    public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
        if (!this.open) return false;
        int index = mouseButton == 0 ? this.itemAt(relativeX, relativeY) : -1;
        this.close();
        if (index >= 0) this.items.get(index).action.run();
        // 菜单开着的时候，这一下点击不落到下面的任何控件上（包括点在菜单外面的那一下）。
        return true;
    }

    @Override
    public boolean onDWheel(double mouseX, double mouseY, int dWheel) {
        // 打开时滚轮归菜单：底下那列歌不该跟着滚（SPlayer 的菜单是一层，滚不穿）。
        return this.open;
    }

    @Override
    public boolean onKeyTyped(char character, int keyCode) {
        if (this.open && keyCode == Keyboard.KEY_ESCAPE) {
            this.close();
            return true;
        }
        return false;
    }

    @Override
    public long getHoveringCursorType() {
        return this.hovered >= 0 ? CursorUtils.HAND : CursorUtils.ARROW;
    }
}
