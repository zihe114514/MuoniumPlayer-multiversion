package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.compat.lwjgl2.Keyboard;
import com.muoniumplayer.compat.lwjgl2.Mouse;
import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;
import com.muoniumplayer.core.utils.cursor.CursorUtils;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.render.skija.SkijaGfx;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.types.Rect;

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

    /**
     * 一项。{@code separator} 为真时在它上方画一条分隔线；{@code children} 非空时它是<b>子菜单</b>
     * （SPlayer {@code DropdownMenuItem.children}）：悬停或点击在右侧探出第二层，自身没有动作。
     */
    public static final class Item {
        private final String icon;
        private final String label;
        private final Runnable action;
        private final boolean separator;
        private final List<Item> children;

        private Item(String icon, String label, Runnable action, boolean separator, List<Item> children) {
            this.icon = icon;
            this.label = label;
            this.action = action;
            this.separator = separator;
            this.children = children;
        }

        public static Item item(String icon, String label, Runnable action) {
            return new Item(icon, label, action, false, Collections.emptyList());
        }

        /** 与上一项之间隔一条线（危险动作放在线的另一头）。 */
        public static Item separated(String icon, String label, Runnable action) {
            return new Item(icon, label, action, true, Collections.emptyList());
        }

        /**
         * 子菜单项（SPlayer 的「更多操作」：复制歌曲名称 / 复制歌曲 ID / 分享歌曲链接折叠在里面）。
         *
         * @param children 第二层的项；{@code separator} 的规则与第一层相同
         */
        public static Item submenu(String icon, String label, Item... children) {
            List<Item> visible = new ArrayList<>();
            if (children != null) {
                for (Item child : children) if (child != null) visible.add(child);
            }
            return new Item(icon, label, null, false, Collections.unmodifiableList(visible));
        }

        /** 是不是子菜单项。 */
        public boolean isSubmenu() {
            return !this.children.isEmpty();
        }
    }

    /** 右键菜单顶部的歌曲头部（SPlayer {@code SContextMenu} 的 {@code #header} 插槽）：封面 + 歌名 + 歌手。 */
    public static final class Header {
        private final Location cover;
        private final String title;
        private final String subtitle;

        public Header(Location cover, String title, String subtitle) {
            this.cover = cover;
            this.title = title;
            this.subtitle = subtitle;
        }
    }

    /** {@code min-w-32}：内容再窄也不比这更窄。 */
    private static final double MIN_WIDTH = SPlayerStyle.px(128);
    /** SPlayer 的右键菜单 {@code max-w-52}：头部歌名再长也不把菜单撑过这个宽度。 */
    private static final double MAX_WIDTH = SPlayerStyle.px(208);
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
    /** 头部封面 {@code size-9}、{@code gap-1.5}、行内 {@code px-1 py-1}。 */
    private static final double HEADER_COVER = SPlayerStyle.px(36);
    private static final double HEADER_GAP = SPlayerStyle.px(6);
    private static final double HEADER_PADDING_X = SPlayerStyle.px(4);
    private static final double HEADER_PADDING_Y = SPlayerStyle.px(4);
    /** 头部下方 {@code SDivider class="mx-1.5 my-0.5"}：1px 线 + 下方 2px（上方的 2px 计入 {@link #HEADER_PADDING_Y} 之后的行尾留白）。 */
    private static final double HEADER_DIVIDER = SPlayerStyle.px(1) + SEPARATOR_GAP;
    /** 子菜单父项右缘的 {@code IconLucideChevronRight size-3 opacity-40}。 */
    private static final double SUBMENU_CHEVRON = SPlayerStyle.px(12);
    /** 子菜单的 {@code side-offset=4}：从父项右缘探出的距离。 */
    private static final double SUBMENU_OFFSET = SPlayerStyle.px(4);
    /** 子菜单 {@code max-h-60}：240px，超出滚动。 */
    private static final double SUBMENU_MAX_HEIGHT = SPlayerStyle.px(240);
    /** 子菜单进场：与主面板同一观感的淡入加侧移。 */
    private static final double SUBMENU_ENTER_MS = 150.0;
    private static final double SUBMENU_SLIDE = SPlayerStyle.px(4);

    private List<Item> items = Collections.emptyList();
    private AbstractWidget<?> anchor;
    /** 没有锚点控件时（右键菜单）改用这个宿主坐标下的落点。 */
    private Double pointerX;
    private Double pointerY;
    /** 右键菜单头部的封面；{@code null} 表示没有头部。 */
    private RoundedImageWidget headerCover;
    /** 头部封面此刻该显示的图；{@code null} = 本次打开没有头部封面。 */
    private Location headerCoverLocation;
    private String headerTitle = "";
    private String headerSubtitle = "";
    private boolean open;
    private long revision;
    /** 固定向上展开（播放栏的菜单）：允许探出宿主顶边，不做「放不下就夹回来」的处理。 */
    private boolean above;
    private boolean closing;
    /** 触发菜单的那一下按压松开之前，不把「鼠标按着」当成点到了别处。 */
    private boolean armed;
    private boolean pointerDown;
    private int hovered = -1;
    /** 菜单面板在宿主坐标系里的位置与尺寸。 */
    private double menuX;
    private double menuY;
    /** 仅 {@link #above} 模式：菜单顶边相对<b>宿主</b>的 y（可为负，表示探出宿主顶边）。 */
    private double menuTop;
    private double menuWidth;
    private double menuHeight;
    /** 0 = 完全收起，1 = 完全展开。 */
    private final CssTransition reveal = new CssTransition(ENTER_MS, TransitionCurveCache.EXPO);
    /** 展开中的子菜单是第几项（{@link #items} 的下标）；-1 = 没有子菜单展开。 */
    private int submenuIndex = -1;
    private int retiringSubmenu = -1;
    private final MenuSelectionMotion selection = new MenuSelectionMotion();
    private final MenuSelectionMotion childSelection = new MenuSelectionMotion();
    private final CssTransition submenuReveal = new CssTransition(SUBMENU_ENTER_MS, TransitionCurveCache.EXPO);
    /** 子菜单面板在宿主坐标系里的位置与尺寸；{@link #submenuLeft} 为真表示探向父项左侧。 */
    private double submenuX;
    private double submenuY;
    private double submenuWidth;
    private double submenuHeight;
    private boolean submenuLeft;
    /** 指针在宿主坐标系里的位置，每帧记一次：画子菜单的悬停底色时要用。 */
    private double lastLocalX;
    private double lastLocalY;
    private long aimUntil;
    private double aimX, aimY;
    private boolean painted;
    private boolean flipped;

    public DropdownMenu() {
        this.setClickable(true);
        this.setShouldOverrideMouseCursor(true);
        this.setHidden(true);
    }

    long revision() {
        return revision;
    }

    public boolean isOpen() {
        return this.open;
    }

    /**
     * 在鼠标位置展开右键菜单（SPlayer {@code SContextMenu}）。{@code screenX}/{@code screenY} 是指针的
     * <b>屏幕坐标</b>（与 {@code AbstractWidget#getX()} 同一口径），这里自己减掉本菜单的原点；
     * 调用方因此不必知道菜单挂在哪一层。菜单左上角对齐落点，探出宿主边缘时让进来。
     *
     * @param header 歌曲头部；传 {@code null} 则没有头部
     */
    public void showAtScreen(Items source, Header header, double screenX, double screenY) {
        // 本菜单铺满整个宿主，所以「相对本菜单」就是「相对宿主」。
        this.pointerX = screenX - this.getX();
        this.pointerY = screenY - this.getY();
        this.headerTitle = header == null ? "" : header.title;
        this.headerSubtitle = header == null ? "" : header.subtitle;
        this.headerCoverLocation = header == null ? null : header.cover;
        if (this.headerCover == null) {
            // 封面控件只建一次，之后每次打开只换图片源：右键很频繁，不能每次都往树里挂新控件。
            this.headerCover = new RoundedImageWidget(() -> this.headerCoverLocation, 0, 0, 0, 0);
            this.addChild(this.headerCover);
            this.headerCover.setClickable(false);
            this.headerCover.setLinearFilter(true);
        }
        if (!this.show(source, null)) {
            this.pointerX = null;
            this.pointerY = null;
        }
    }

    /**
     * 在一个控件的<b>上方</b>展开（SPlayer 播放栏的 {@code SDropdownMenu side="top"}）。播放栏只有几十像素高，
     * 菜单必然探出它的顶边，所以这里不夹回宿主内；{@link #onRender} 会把控件自己的上沿扩出去，
     * 探出去的那部分照样能命中。
     *
     * @return 是否真的展开了
     */
    public boolean showAbove(Items source, Header header, AbstractWidget<?> anchor) {
        this.headerTitle = header == null ? "" : header.title;
        this.headerSubtitle = header == null ? "" : header.subtitle;
        this.headerCoverLocation = header == null ? null : header.cover;
        // 先把 above 立起来，再走 show()：show 只认「不是 above」的那条路径复位它。
        this.above = true;
        boolean shown = this.open0(source, anchor);
        return shown;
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

    /** 展开。一项可见项都没有时什么都不做（SPlayer：这种情况下触发按钮本身也不渲染）。
     * @return 是否真的展开了 */
    public boolean show(Items source, AbstractWidget<?> anchor) {
        this.above = false;
        return this.open0(source, anchor);
    }

    /** 真正的展开逻辑；{@link #above} 由两个公开入口各自先设好。 */
    private boolean open0(Items source, AbstractWidget<?> anchor) {
        List<Item> offered = source == null ? null : source.items();
        List<Item> visible = new ArrayList<>();
        if (offered != null) {
            for (Item item : offered) {
                // 子菜单一个可见子项都没有时整项不出（SPlayer：children 为空的项被过滤掉）。
                if (item == null || (item.isSubmenu() && visibleChildren(item).isEmpty())) continue;
                visible.add(item);
            }
        }
        if (visible.isEmpty()) return false;
        this.items = visible;
        revision++;
        this.anchor = anchor;
        this.painted = false;
        this.aimUntil = 0;
        if (headerCover != null) headerCover.setHidden(!hasHeader());
        this.submenuIndex = retiringSubmenu = -1;
        selection.clear();
        childSelection.clear();
        this.submenuReveal.jumpTo(0.0);
        if (anchor != null && !this.above) {
            // 普通下拉没有头部；四个字段一起清，别让上一次右键菜单的封面残留下来。
            this.pointerX = null;
            this.pointerY = null;
            this.headerTitle = "";
            this.headerSubtitle = "";
            this.headerCoverLocation = null;
        }
        this.open = true;
        this.closing = false;
        this.armed = false;
        this.setHidden(false);
        this.reveal.setTarget(1.0, SPlayerStyle.frameNanos());
        return true;
    }

    /** 收起；已经在收起途中时什么都不做。 */
    public void close() {
        if (!this.open) return;
        this.open = false;
        this.closing = true;
        this.reveal.setTarget(0.0, SPlayerStyle.frameNanos(), EXIT_MS, TransitionCurveCache.EASE_IN);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        long now = SPlayerStyle.frameNanos();
        double shown = this.reveal.advance(now);
        if (!this.open && shown <= 0.0) {
            this.setHidden(true);
            this.closing = false;
            return;
        }
        this.layout();
        // 入场位移也是命中几何的一部分，向上翻转时从下沿靠近点击位置。
        this.menuY += (this.above || flipped ? DROP : -DROP) * (1 - shown);
        this.painted = true;
        if (this.above) {
            // 菜单顶边即本控件顶边；bounds 向上扩到它，探出宿主的部分因此也在命中范围内。
            // 底边仍落在宿主底边，宿主原有的区域照旧由本控件转发。
            this.setBounds(0, this.menuTop, this.getParentWidth(),
                    Math.max(this.menuHeight, this.getParentHeight() - this.menuTop));
        } else {
            // 普通下拉：原点与宿主重合，menuX / menuY 都是「相对宿主」的量。
            this.setBounds(0, 0, this.getParentWidth(), this.getParentHeight());
        }
        double localX = mouseX - this.getX();
        double localY = mouseY - this.getY();
        this.hovered = this.open ? this.itemAt(localX, localY) : -1;

        // 斜穿普通项时短暂保留原父项，越过间隙后由子菜单接管。
        boolean onSubmenuRow = this.hovered >= 0 && this.items.get(this.hovered).isSubmenu();
        boolean overChild = this.hovered < 0 && this.pointerInSubmenu(localX, localY);
        boolean crossing = this.open && this.submenuIndex >= 0 && !overChild
                && this.hovered != this.submenuIndex && now < aimUntil
                && aimsAtChild(localX, localY, lastLocalX, aimX, aimY,
                submenuLeft ? submenuX + submenuWidth : submenuX, submenuY, submenuHeight);
        if (crossing) {
            this.hovered = this.submenuIndex;
            onSubmenuRow = true;
        }
        boolean keep = this.open && (onSubmenuRow || overChild);
        this.setSubmenu(keep ? (onSubmenuRow ? this.hovered : this.submenuIndex) : -1, now);
        this.submenuReveal.advance(now);
        if (submenuReveal.value() <= 0) retiringSubmenu = -1;
        if (onSubmenuRow && !crossing) {
            aimX = localX;
            aimY = localY;
            aimUntil = now + 240_000_000L;
        }
        this.lastLocalX = localX;
        this.lastLocalY = localY;
        // 命中判定要用这一帧的子面板位置，所以布局在这里算，不等绘制。
        if (this.submenuIndex >= 0) this.layoutSubmenu();
        this.watchOutsidePress(localX, localY);

        float alpha = (float) shown;
        double left = this.getX() + this.menuX;
        double top = this.getY() + this.menuY;
        int onSurface = SPlayerStyle.onSurface();
        SPlayerStyle.shadowLg(left, top, this.menuWidth, this.menuHeight, RADIUS, alpha);
        SPlayerStyle.fill(left, top, this.menuWidth, this.menuHeight, RADIUS,
                SPlayerStyle.a(SPlayerStyle.bright(), 1.0, alpha));

        double rowTop = top + PADDING;
        if (this.hasHeader()) {
            rowTop = this.drawHeader(left, rowTop, alpha);
        }
        int target = selection.target(submenuIndex >= 0 ? submenuIndex : hovered, open);
        drawRows(items, left, rowTop, menuWidth, target, selection, alpha, now);
        if ((submenuIndex >= 0 || retiringSubmenu >= 0) && submenuReveal.value() > 0) {
            this.drawSubmenu(alpha * (float) this.submenuReveal.value());
        }
    }

    /** 只在同一张面板内滑动高亮。行的起点始终来自实际菜单几何。 */
    private void drawRows(List<Item> rows, double left, double top, double width, int target,
                          MenuSelectionMotion motion, float alpha, long now) {
        double divider = SPlayerStyle.px(1) + SEPARATOR_GAP * 2;
        double targetTop = target * ITEM_HEIGHT;
        for (int i = 0; i <= target; i++) if (rows.get(i).separator) targetTop += divider;
        motion.update(target, targetTop, ITEM_HEIGHT, now);
        int accent = SPlayerStyle.primary();
        int ink = SPlayerStyle.onSurface();
        if (motion.opacity() > 0) {
            double inset = PADDING + SPlayerStyle.px(2) * motion.pressed();
            SPlayerStyle.fill(left + inset, top + motion.top(), width - inset * 2, ITEM_HEIGHT, ITEM_RADIUS,
                    SPlayerStyle.a(accent, motion.opacity() * (.14 + .13 * motion.pressed()), alpha));
        }
        CFontRenderer font = SPlayerStyle.textSm(false);
        double offset = 0;
        for (int index = 0; index < rows.size(); index++) {
            Item item = rows.get(index);
            if (item.separator) {
                double pad = PADDING + SEPARATOR_SIDE;
                SPlayerStyle.fill(left + pad, top + offset + SEPARATOR_GAP, width - pad * 2,
                        SPlayerStyle.px(1), 0, SPlayerStyle.a(ink, .10, alpha));
                offset += divider;
            }
            double amount = motion.emphasis(offset, ITEM_HEIGHT);
            double cy = top + offset + ITEM_HEIGHT * .5;
            int tint = SPlayerStyle.mix(ink, accent, amount * .8);
            double dx = SPlayerStyle.px(2) * amount * (1 - motion.pressed());
            double textLeft = left + PADDING + ITEM_PADDING_X;
            if (item.icon != null) {
                double center = textLeft + ICON * .5 + dx;
                double size = ICON * (1 + .10 * amount);
                int color = SPlayerStyle.a(tint, .65 + .35 * amount, alpha);
                IconGesture action = motion.action(index);
                if (action != null) action.draw(item.icon, center, cy, size, color);
                else SPlayerIcons.draw(item.icon, center, cy, size, color);
                textLeft += ICON + ICON_GAP;
            }
            double textRight = left + width - PADDING - ITEM_PADDING_X;
            if (item.isSubmenu()) {
                boolean reverse = index == submenuIndex && submenuLeft;
                SPlayerIcons.draw(reverse ? SPlayerIcons.CHEVRON_LEFT : SPlayerIcons.CHEVRON_RIGHT,
                        textRight - SUBMENU_CHEVRON * .5 + (reverse ? -dx : dx), cy, SUBMENU_CHEVRON,
                        SPlayerStyle.a(tint, .55 + .45 * amount, alpha));
                textRight -= SUBMENU_CHEVRON + ICON_GAP;
            }
            double span = Math.max(1, textRight - textLeft);
            SPlayerStyle.text(font, item.label, textLeft + dx, cy, span,
                    SPlayerStyle.a(tint, 1, alpha));
            offset += ITEM_HEIGHT;
        }
    }

    /** 子菜单项里真正会出现的子项：{@code null} 不算。 */
    private static List<Item> visibleChildren(Item item) {
        List<Item> visible = new ArrayList<>();
        for (Item child : item.children) if (child != null) visible.add(child);
        return visible;
    }

    /** 只在向子菜单近边移动的三角区内延迟切项，反向移动立即解除。 */
    static boolean aimsAtChild(double x, double y, double previousX, double startX, double startY,
                               double edge, double top, double height) {
        double distance = edge - startX;
        if (Math.abs(distance) < .01 || (x - previousX) * distance < 0) return false;
        double t = (x - startX) / distance;
        return t > 0 && t <= 1 && y >= startY + (top - startY) * t - 4
                && y <= startY + (top + height - startY) * t + 4;
    }

    /** 换一个展开中的子菜单；同一项重复设置不重启过渡。 */
    private void setSubmenu(int index, long now) {
        if (index == this.submenuIndex) {
            this.submenuReveal.setTarget(this.submenuIndex >= 0 ? 1.0 : 0.0, now);
            return;
        }
        if (index < 0) {
            // 退场仅保留图文和上次排版，立即撤销子菜单命中。
            retiringSubmenu = submenuIndex;
            submenuIndex = -1;
            submenuReveal.setTarget(0, now, 120, TransitionCurveCache.EASE_IN);
            return;
        }
        if (retiringSubmenu != index) {
            childSelection.clear();
            submenuReveal.jumpTo(0);
        }
        retiringSubmenu = -1;
        submenuIndex = index;
        submenuReveal.setTarget(1, now);
    }

    /** 指针是否落在展开中的子菜单面板里。 */
    private boolean pointerInSubmenu(double localX, double localY) {
        if (this.submenuIndex < 0) return false;
        double x = localX - this.submenuX;
        double y = localY - this.submenuY;
        return x >= 0.0 && x <= this.submenuWidth && y >= 0.0 && y <= this.submenuHeight;
    }

    /** 第 {@code index} 项在<b>宿主</b>坐标系里的顶边。 */
    private double rowTopOf(int index) {
        double rowTop = this.menuY + PADDING + this.headerHeight();
        for (int i = 0; i < index; i++) {
            if (this.items.get(i).separator) rowTop += SPlayerStyle.px(1) + SEPARATOR_GAP * 2;
            rowTop += ITEM_HEIGHT;
        }
        if (index < this.items.size() && this.items.get(index).separator) {
            rowTop += SPlayerStyle.px(1) + SEPARATOR_GAP * 2;
        }
        return rowTop;
    }

    /**
     * 算第二层面板的位置与尺寸（SPlayer {@code ContextMenuSubContent}）：从父项右缘 {@code side-offset=4}
     * 处探出；{@code avoid-collisions} + {@code collision-padding=12}：右边放不下就翻到父项左侧，
     * 上下越界也让进宿主里。高度封顶 {@code max-h-60}。
     *
     * <p>与绘制分开：同一帧里后面的命中判定（{@link #pointerInSubmenu}、{@link #submenuAt}）要用
     * 这几个值，不能等到画的时候才算。</p>
     */
    private void layoutSubmenu() {
        List<Item> children = this.items.get(this.submenuIndex).children;
        CFontRenderer font = SPlayerStyle.textSm(false);
        double textWidth = 0.0;
        int separators = 0;
        for (Item child : children) {
            textWidth = Math.max(textWidth, font.getStringWidthD(child.label));
            if (child.separator) separators++;
        }
        this.submenuWidth = Math.max(MIN_WIDTH, PADDING * 2 + ITEM_PADDING_X * 2 + ICON + ICON_GAP + textWidth);
        double fullHeight = PADDING * 2 + children.size() * ITEM_HEIGHT
                + separators * (SPlayerStyle.px(1) + SEPARATOR_GAP * 2);
        this.submenuHeight = Math.min(SUBMENU_MAX_HEIGHT, fullHeight);
        double rowTop = this.rowTopOf(this.submenuIndex);
        double rightX = this.menuX + this.menuWidth + SUBMENU_OFFSET;
        double leftX = this.menuX - SUBMENU_OFFSET - this.submenuWidth;
        this.submenuLeft = rightX + this.submenuWidth > this.getParentWidth() - COLLISION_PADDING
                && leftX >= COLLISION_PADDING;
        double shift = SUBMENU_SLIDE * (1.0 - this.submenuReveal.value()) * (this.submenuLeft ? 1.0 : -1.0);
        this.submenuX = (this.submenuLeft ? leftX : rightX) + shift;
        // 与父项顶边对齐；探出宿主底缘时上移进来。
        this.submenuY = Math.max(COLLISION_PADDING,
                Math.min(rowTop, this.getHeight() - COLLISION_PADDING - this.submenuHeight));
    }

    /** 画第二层面板：外观与主面板同一套，进场时朝探出的方向平移进来。 */
    private void drawSubmenu(float alpha) {
        int paintedIndex = submenuIndex >= 0 ? submenuIndex : retiringSubmenu;
        List<Item> children = items.get(paintedIndex).children;

        // 向右探的从左边滑出，向左探的从右边滑出。
        double left = this.getX() + this.submenuX;
        if (retiringSubmenu >= 0) left += (submenuLeft ? 1 : -1) * SUBMENU_SLIDE * (1 - submenuReveal.value());
        double top = this.getY() + this.submenuY;
        SPlayerStyle.shadowLg(left, top, this.submenuWidth, this.submenuHeight, RADIUS, alpha);
        SPlayerStyle.fill(left, top, this.submenuWidth, this.submenuHeight, RADIUS,
                SPlayerStyle.a(SPlayerStyle.bright(), 1.0, alpha));
        // 超过 max-h-60 时只露出放得下的那几行：内容裁在面板里。
        Canvas canvas = SkijaGfx.canvas();
        int save = canvas.save();
        try {
            canvas.clipRect(Rect.makeXYWH((float) left, (float) top,
                    (float) this.submenuWidth, (float) this.submenuHeight), true);
            this.drawSubmenuRows(children, left, top, alpha);
        } finally {
            canvas.restoreToCount(save);
        }
    }

    /** 子菜单的各行：悬停底色、图标、文字，与第一层同一套画法。 */
    private void drawSubmenuRows(List<Item> children, double left, double top, float alpha) {
        int target = childSelection.target(submenuAt(lastLocalX, lastLocalY), open);
        drawRows(children, left, top + PADDING, submenuWidth, target, childSelection, alpha,
                SPlayerStyle.frameNanos());
    }

    /** 光标落在子菜单的第几项上；不在子面板里返回 -1。 */
    private int submenuAt(double localX, double localY) {
        if (this.submenuIndex < 0 || this.submenuReveal.value() <= 0) return -1;
        double x = localX - this.submenuX;
        double y = localY - this.submenuY;
        if (x < 0.0 || x > this.submenuWidth || y < 0.0 || y > this.submenuHeight) return -1;
        List<Item> children = this.items.get(this.submenuIndex).children;
        double rowTop = PADDING;
        for (int index = 0; index < children.size(); index++) {
            if (children.get(index).separator) rowTop += SPlayerStyle.px(1) + SEPARATOR_GAP * 2;
            if (y < rowTop + ITEM_HEIGHT) return y >= rowTop ? index : -1;
            rowTop += ITEM_HEIGHT;
        }
        return -1;
    }

    private boolean hasHeader() {
        return this.headerCoverLocation != null || !this.headerTitle.isEmpty();
    }

    /** 头部高度：{@code py-1}（上下 4px）+ {@code size-9}（36px）封面行，加 {@code SDivider}（上下 2px + 1px 线）。 */
    private double headerHeight() {
        return hasHeader() ? HEADER_PADDING_Y * 2 + HEADER_COVER + HEADER_DIVIDER : 0.0;
    }

    /**
     * 画歌曲头部：{@code size-9 rounded-md} 封面，右边两行（{@code text-xs font-medium} 歌名、
     * {@code text-[11px] on-surface-variant/60} 歌手），下面一条 {@code mx-1.5 my-0.5} 分隔线。
     *
     * @param top 面板顶边的<b>绝对</b> y，已含进场下落偏移
     * @return 第一项菜单的顶边（绝对坐标）
     */
    private double drawHeader(double left, double top, float alpha) {
        double rowTop = top + HEADER_PADDING_Y;
        if (this.headerCover != null) {
            this.headerCover.setHidden(this.headerCoverLocation == null);
            this.headerCover.setBounds(HEADER_COVER, HEADER_COVER);
            this.headerCover.setRadius(SPlayerStyle.RADIUS_MD);
            // 文字与分隔线直接画在屏幕上；封面是子控件，要减去本菜单自身的绝对原点。
            this.headerCover.setPosition(left + PADDING + HEADER_PADDING_X - this.getX(), rowTop - this.getY());
            this.headerCover.setAlpha(alpha);
        }
        double textLeft = left + PADDING + HEADER_PADDING_X
                + (this.headerCoverLocation == null ? 0.0 : HEADER_COVER + HEADER_GAP);
        double textWidth = Math.max(0.0, left + this.menuWidth - PADDING - textLeft);
        SPlayerStyle.text(SPlayerStyle.textXs(true), this.headerTitle, textLeft, rowTop + HEADER_COVER * .36,
                textWidth, SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha));
        SPlayerStyle.text(SPlayerStyle.textXs(false), this.headerSubtitle, textLeft, rowTop + HEADER_COVER * .72,
                textWidth, SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .60, alpha));
        double lineTop = rowTop + HEADER_COVER + HEADER_PADDING_Y;
        double lineInset = left + PADDING + SEPARATOR_SIDE;
        SPlayerStyle.fill(lineInset, lineTop, this.menuWidth - (lineInset - left) * 2,
                SPlayerStyle.px(1), 0, SPlayerStyle.a(SPlayerStyle.onSurface(), .10, alpha));
        return rowTop + HEADER_COVER + HEADER_PADDING_Y + HEADER_DIVIDER;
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
        // SPlayer 的右键菜单 {@code max-w-52}：头部歌名再长也不把菜单撑过这个宽度，超出截断。
        double headerText = this.hasHeader()
                ? Math.max(SPlayerStyle.textXs(true).getStringWidthD(this.headerTitle),
                SPlayerStyle.textXs(false).getStringWidthD(this.headerSubtitle)) : 0.0;
        double headerWidth = this.hasHeader() ? PADDING * 2 + HEADER_PADDING_X * 2 + headerText
                + (this.headerCoverLocation == null ? 0.0 : HEADER_COVER + HEADER_GAP) : 0.0;
        this.menuWidth = Math.max(MIN_WIDTH, PADDING * 2 + ITEM_PADDING_X * 2 + ICON + ICON_GAP + textWidth);
        if (this.hasHeader()) this.menuWidth = Math.min(MAX_WIDTH, Math.max(this.menuWidth, headerWidth));
        this.menuHeight = PADDING * 2 + this.headerHeight()
                + rows * ITEM_HEIGHT + separators * (SPlayerStyle.px(1) + SEPARATOR_GAP * 2);

        // 宿主原点：above 模式下本控件自己的 bounds 会向上扩，不能再拿自己的 getX/getY 当原点。
        double originX = this.getParentX();
        double originY = this.getParentY();
        double hostWidth = this.getParentWidth();
        double hostHeight = this.getParentHeight();
        boolean pointer = this.anchor == null && this.pointerX != null;
        double x = pointer ? this.pointerX : this.anchor == null ? originX : this.anchor.getX() - originX;
        double y = pointer ? this.pointerY : this.anchor == null ? originY
                : this.anchor.getY() + this.anchor.getHeight() - originY + SIDE_OFFSET;
        // align="start"：菜单左缘与触发按钮左缘对齐；探出宿主右缘就左移进来。
        double rightLimit = hostWidth - COLLISION_PADDING - this.menuWidth;
        this.menuX = Math.max(COLLISION_PADDING, Math.min(x, rightLimit));
        double anchorHeight = this.anchor == null ? 0.0 : this.anchor.getHeight();
        if (this.above) {
            // 播放栏：固定悬在触发键上方。菜单顶边就是本控件自己的顶边（menuY 恒为 0），
            // 控件的 bounds 再由 onRender 按上面这个「相对宿主的顶边」向上扩出去——menuTop 只
            // 依赖锚点与内容高度，不含本控件自身位置的反馈，所以不会逐帧漂移。
            this.menuTop = y - SIDE_OFFSET - this.menuHeight - anchorHeight;
            this.menuY = 0.0;
            return;
        }
        // 下方放不下就翻到按钮上方（avoid-collisions）；右键菜单没有按钮高度可减，贴着落点向上展开。
        boolean flip = y + this.menuHeight > hostHeight - COLLISION_PADDING;
        this.flipped = flip;
        this.menuY = flip ? Math.max(COLLISION_PADDING, y - SIDE_OFFSET - this.menuHeight - anchorHeight)
                : Math.min(y, Math.max(COLLISION_PADDING, hostHeight - COLLISION_PADDING - this.menuHeight));
    }

    /** 光标命中按最近一次绘制的位置判定。 */
    private int itemAt(double localX, double localY) {
        double x = localX - this.menuX;
        double y = localY - this.menuY;
        if (x < 0 || x > this.menuWidth || y < 0 || y > this.menuHeight) return -1;
        double rowTop = PADDING + this.headerHeight();
        // 落在头部或分隔线上不算点中任何一项。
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
     * 子菜单面板也算「菜单里」，指针停在它上面时按下不会关菜单。父项右缘与子面板之间那 4px 的
     * {@code side-offset} 缝隙不算——落进去按下会关菜单，与网页上离开菜单内容再按下一致。
     */
    private void watchOutsidePress(double localX, double localY) {
        // 播放器的菜单由宿主在点击分发时独占处理，触屏不能在松手前提前放行。
        if (getParent() instanceof com.muoniumplayer.core.screens.ncm.NCMPanel) return;
        boolean down = Mouse.isButtonDown(0);
        if (!this.armed) {
            this.armed = !down;
        } else if (down && !this.pointerDown && this.itemAt(localX, localY) < 0
                && !this.pointerInSubmenu(localX, localY)) {
            this.close();
        }
        this.pointerDown = down;
    }

    @Override
    public boolean onMouseClicked(double relativeX, double relativeY, int mouseButton) {
        if (!this.open) return false;
        if (mouseButton == 0 && painted) {
            int child = this.submenuAt(relativeX, relativeY);
            if (child >= 0) {
                childSelection.confirm(child);
                Runnable action = this.items.get(this.submenuIndex).children.get(child).action;
                this.close();
                if (action != null) action.run();
                return true;
            }
            int index = this.itemAt(relativeX, relativeY);
            if (index >= 0 && this.items.get(index).isSubmenu()) {
                // 点父项：只展开它的子菜单，主面板留着（SPlayer 的 SubTrigger 就是这个行为）。
                this.hovered = index;
                this.lastLocalX = relativeX;
                this.lastLocalY = relativeY;
                this.setSubmenu(index, SPlayerStyle.frameNanos());
                return true;
            }
            if (index >= 0) selection.confirm(index);
            this.close();
            if (index >= 0) this.items.get(index).action.run();
        } else {
            this.close();
        }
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
        return this.hovered >= 0 || submenuAt(lastLocalX, lastLocalY) >= 0 ? CursorUtils.HAND : CursorUtils.ARROW;
    }
}
