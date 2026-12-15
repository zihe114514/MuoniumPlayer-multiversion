package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.font.CFontRenderer;
import com.muoniumplayer.core.rendering.font.GlyphInkMetrics;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.rendering.ui.container.ScrollPanel;
import com.muoniumplayer.core.rendering.ui.widgets.RoundedImageWidget;
import com.muoniumplayer.core.screens.ncm.SPlayerButton;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.screens.ncm.TransitionCurveCache;
import com.muoniumplayer.render.skija.SkijaClip;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * SPlayer 详情页的页头（{@code Collection.vue} / {@code Artist.vue} / {@code History.vue} 的同一段结构）：
 * 左边一张封面，右边一列信息 —— 标题、一段可收起的补充信息、贴底的操作栏。
 *
 * <h2>往下滚就收起</h2>
 * <p>页头自始至终在滚动区<b>外面</b>（不是吸顶）：列表滚过 10px，整块切到紧凑的一档 ——
 * 封面 {@code size-40 → size-20}、标题 {@code text-3xl → text-xl}、间距收窄、补充信息整段收起；
 * 滚回最顶上再展开。中间那段是滞回区，不会在临界点上来回抖。</p>
 *
 * <p>SPlayer 只切一个布尔量，剩下的交给一句 {@code transition-[...] duration-300}；这里没有浏览器，
 * 所以所有尺寸都是「展开值 → 折叠值」按同一个进度 {@code t} 线性插值，而 {@code t} 走
 * CSS 那条曲线（{@link TransitionCurveCache#MOTION_LAGGING}，300ms）—— 于是封面、间距、字号、
 * 收起是同一条曲线上的同一拍，这也是它看着顺滑的原因。标题字号在两档字体之间连续缩放
 * （{@link SPlayerStyle#textScaled}），不瞬切。</p>
 *
 * <h2>谁负责定位</h2>
 * <p>封面、按钮、搜索框、Tab 仍然是<b>页面</b>的子控件（点击、封面接力都照旧）；本类只负责每帧
 * 把它们摆到该在的位置上，并且自己画标题和标题旁的小图标。所以页头必须在它们<b>之前</b>加进页面：
 * 它的布局先跑，那些控件随后渲染时读到的就是这一帧的新位置。</p>
 *
 * <h2>没有封面的页头</h2>
 * <p>播放历史（{@code History.vue}）、喜欢的音乐（{@code Liked.vue}）、收藏（{@code Favorites.vue}）
 * 那一种是它的简化形态：不折叠，标题行固定大字号（{@code text-3xl}，与加载页同一尺寸，
 * 所以数据到达换成真页面时标题不会跳），与操作栏之间是 {@code mb-4}。它没有封面来分
 * 「展开 / 折叠」，布局上直接借用折叠那一档的间距 —— 但<b>标题字号不跟着缩</b>：
 * 折叠比例只管有封面的页头，见 {@link #onRender}。</p>
 */
public final class DetailHeader extends Panel {
    private float titleReveal = 1f, factsReveal = 1f, actionReveal = 1f;

    void followCover(double progress) {
        titleReveal = reveal(progress, 0, .68);
        factsReveal = reveal(progress, .06, .78);
        actionReveal = reveal(progress, .12, .88);
    }

    static float reveal(double progress, double start, double end) {
        double t = Math.max(0, Math.min(1, (progress - start) / (end - start)));
        return (float) (t * t * (3 - 2 * t));
    }
    /** {@code px-5}：页头左右留白，也是标题的起点。 */
    public static final double SIDE = SPlayerStyle.px(20);
    /** {@code mt-2}、{@code pb-2}。 */
    private static final double TOP = SPlayerStyle.px(8);
    private static final double BOTTOM = SPlayerStyle.px(8);
    /** {@code size-40 → size-20}。 */
    private static final double COVER_EXPANDED = SPlayerStyle.px(160);
    private static final double COVER_COLLAPSED = SPlayerStyle.px(80);
    /** 封面与信息列 {@code gap-5 → gap-3}；信息列内部 {@code gap-2 → gap-0.5}。 */
    private static final double GAP_EXPANDED = SPlayerStyle.px(20);
    private static final double GAP_COLLAPSED = SPlayerStyle.px(12);
    private static final double STACK_GAP_EXPANDED = SPlayerStyle.px(8);
    private static final double STACK_GAP_COLLAPSED = SPlayerStyle.px(2);
    /** 没有封面时标题行与操作栏之间的 {@code mb-4}。 */
    private static final double PLAIN_STACK_GAP = SPlayerStyle.px(16);
    /** 标题行高 {@code text-3xl}（36px）→ {@code text-xl}（28px）。 */
    private static final double LINE_EXPANDED = SPlayerStyle.px(36);
    private static final double LINE_COLLAPSED = SPlayerStyle.px(28);
    /** 同两档在 {@link SPlayerStyle} 里对应的字体梯子：{@code pf34bold} → {@code pf24bold}。 */
    private static final double TITLE_FONT_EXPANDED = 34.0;
    private static final double TITLE_FONT_COLLAPSED = 24.0;
    /** 操作栏：{@code SButton} medium 的 {@code h-9}，按钮之间 {@code gap-3}。 */
    private static final double ACTION_HEIGHT = SPlayerStyle.px(36);
    private static final double BUTTON_GAP = SPlayerStyle.px(12);
    private static final double TRANSITION_MS = 300.0;
    /** 折叠阈值 {@code scrollTop > 10}；展开那头 SPlayer 写的是 {@code scrollTop === 0}，
     *  这里的滚动位置是浮点补间，落到半像素以内就算回到了顶上。 */
    private static final double COLLAPSE_AT = SPlayerStyle.px(10);
    private static final double EXPAND_AT = .5;
    /** 标题旁那组小图标：每枚占 {@code size-6} 的位置、之间 {@code gap-1}、竖线 1px。 */
    private static final double TITLE_ICON_SLOT = SPlayerStyle.px(24);
    private static final double TITLE_ICON = SPlayerStyle.px(16);
    private static final double TITLE_ICON_GAP = SPlayerStyle.px(4);
    private static final double TITLE_ICON_GROUP_GAP = SPlayerStyle.px(12);
    /** 标题旁的小字（{@code History.vue} 的歌曲数）：离标题 {@code gap-4}，图标 {@code size-3.5}。 */
    private static final double TITLE_NOTE_GAP = SPlayerStyle.px(16);
    private static final double TITLE_NOTE_ICON = SPlayerStyle.px(14);
    /** 手机比例的窄内容区放不下展开态：整个页头固定在折叠那一档。 */
    public static final double COMPACT_BELOW = 400.0;

    private RoundedImageWidget cover;
    private boolean roundCover;
    private Supplier<String> title = () -> "";
    private String titleSourceIcon;
    private String titleTypeIcon;
    private Supplier<String> titleNote;
    private String titleNoteIcon;
    private boolean titleNoteShown;
    /** 收起的那一段（简介 + 元信息，或歌手页的统计行）；页面给内容，这里管位置、裁切与淡出。 */
    private Panel collapsible;
    private double collapsibleHeight;
    private final List<SPlayerButton> actions = new ArrayList<>();
    private SPlayerSearchField search;
    private SPlayerTabs tabs;
    private ScrollPanel watched;
    /** {@code Artist.vue} 多出来的两处：信息列 {@code py-1}、行的下边距 {@code mb-4 → mb-3}。 */
    private double infoPaddingY;
    private double rowMarginExpanded;
    private double rowMarginCollapsed;
    private boolean collapsed;
    private boolean collapseForced;
    private final CssTransition collapse = new CssTransition(TRANSITION_MS, TransitionCurveCache.MOTION_LAGGING);
    /** 这一帧的折叠程度：0 展开、1 折叠。 */
    private double t;
    private double headerHeight;
    private double infoLeft;
    private double infoWidth;
    private double titleWidth;
    private double titleCenterY;
    private String measuredTitle;
    private String visibleTitle;
    private double measuredBudget;
    private long measuredRevision;
    private double foldClipHeight;
    private boolean foldClipped;

    public DetailHeader() {
        this.setClickable(false);
        this.setBeforeRenderCallback(this::frame);
    }

    // ------------------------------------------------------------------
    // 页面描述这个页头
    // ------------------------------------------------------------------

    /** 左边那张封面（或圆形头像）。不调就是没有封面的简洁页头。 */
    public DetailHeader cover(RoundedImageWidget cover, boolean round) {
        this.cover = cover;
        this.roundCover = round;
        if (cover != null) cover.setClickable(false);
        return this;
    }

    public DetailHeader title(Supplier<String> title) {
        this.title = title == null ? () -> "" : title;
        return this;
    }

    /** 标题右边的小图标组：{@code 来源 | 类型}（SPlayer 的 globe-2 与碟片/列表/电台/云）。类型可为空。 */
    public DetailHeader titleIcons(String sourceIcon, String typeIcon) {
        this.titleSourceIcon = sourceIcon;
        this.titleTypeIcon = typeIcon;
        return this;
    }

    /**
     * 标题右边的一句小字，与标题基线对齐（{@code History.vue}：{@code IconLucideMusic} 加「共 N 首」）。
     * 每帧现取；返回空串就不画。
     */
    public DetailHeader titleNote(Supplier<String> note, String icon) {
        this.titleNote = note;
        this.titleNoteIcon = icon;
        return this;
    }

    /**
     * 会随折叠收起的那一段。
     *
     * @param content 自绘面板：按自己的左上角为原点画，折叠时从底部被裁掉、同时淡出
     * @param height  它展开时的高度
     */
    public DetailHeader collapsible(Panel content, double height) {
        if (this.collapsible != null) this.getChildren().remove(this.collapsible);
        this.collapsible = content;
        this.collapsibleHeight = Math.max(0.0, height);
        if (content != null) {
            content.setClickable(false);
            this.addChild(content);
        }
        return this;
    }

    /** 操作栏左侧的一颗按钮，按加入顺序从左往右排。 */
    public DetailHeader action(SPlayerButton button) {
        this.actions.add(button);
        return this;
    }

    /** 操作栏右端的搜索框（SPlayer 的 {@code SInput}）。 */
    public DetailHeader search(SPlayerSearchField search) {
        this.search = search;
        return this;
    }

    /** 页头最下面的一排 Tab（歌手页的「歌曲 / 专辑」）。 */
    public DetailHeader tabs(SPlayerTabs tabs) {
        this.tabs = tabs;
        return this;
    }

    /** 盯着哪个滚动区决定折叠。不调就永远不随滚动折叠。 */
    public DetailHeader watch(ScrollPanel list) {
        this.watched = list;
        return this;
    }

    /** {@code Artist.vue} 的那一套间距：信息列 {@code py-1}、行下方 {@code mb-4 → mb-3}。 */
    public DetailHeader artistStyle() {
        this.infoPaddingY = SPlayerStyle.px(4);
        this.rowMarginExpanded = SPlayerStyle.px(16);
        this.rowMarginCollapsed = SPlayerStyle.px(12);
        return this;
    }

    /** 重新加载数据时复位（SPlayer 的 {@code loadCollection} 第一句就是 {@code collapsed.value = false}）。 */
    public void resetCollapse() {
        this.collapsed = false;
        this.collapseForced = false;
        this.collapse.jumpTo(0.0);
    }

    /**
     * 强制收起：歌手页切到「专辑」那一栏时 {@code collapsed.value = true}。
     * 取消强制不会自己展开 —— 和 SPlayer 一样，要等用户滚回顶上。
     */
    public void forceCollapse(boolean forced) {
        this.collapseForced = forced;
        if (forced) this.collapsed = true;
    }

    public boolean isCollapsed() {
        return this.collapsed;
    }

    /** 页头此刻的总高。列表容器按它让位。 */
    public double height() {
        return this.headerHeight;
    }

    /** 信息列（标题、按钮、搜索框所在的这一列）此刻的左缘与宽度，面板本地坐标。 */
    public double infoLeft() {
        return this.infoLeft;
    }

    public double infoWidth() {
        return this.infoWidth;
    }

    // ------------------------------------------------------------------
    // 每帧：判定折叠 → 算尺寸 → 摆放
    // ------------------------------------------------------------------

    private void frame() {
        long now = SPlayerStyle.frameNanos();
        boolean hasCover = this.cover != null;
        boolean compact = hasCover && this.getParentWidth() < COMPACT_BELOW;

        if (!hasCover || compact) {
            // 没有封面就没有可收的东西；窄内容区放不下展开态。两种情况都钉在折叠那一档，不过渡。
            this.collapse.jumpTo(1.0);
        } else {
            boolean want = this.collapsed;
            if (this.watched != null) {
                double offset = this.watched.actualScrollOffset;
                if (!this.collapsed && offset > COLLAPSE_AT) want = true;
                else if (this.collapsed && offset <= EXPAND_AT) want = false;
            }
            this.collapsed = want;
            this.collapse.setTarget(this.collapseForced || this.collapsed ? 1.0 : 0.0, now);
        }
        this.t = hasCover ? this.collapse.advance(now) : 1.0;

        double width = this.getParentWidth();
        double t = this.t;
        double coverSize = lerp(COVER_EXPANDED, COVER_COLLAPSED, t);
        double gap = lerp(GAP_EXPANDED, GAP_COLLAPSED, t);
        boolean hasFold = this.collapsible != null;
        double stackGap = hasCover ? lerp(STACK_GAP_EXPANDED, STACK_GAP_COLLAPSED, t) : PLAIN_STACK_GAP;
        double line = hasCover ? lerp(LINE_EXPANDED, LINE_COLLAPSED, t) : LINE_EXPANDED;
        // grid-rows 从 1fr 到 0fr：这一段的高度按同一条曲线缩到 0。
        double foldVisible = hasFold ? this.collapsibleHeight * (1.0 - t) : 0.0;

        this.infoLeft = hasCover ? SIDE + coverSize + gap : SIDE;
        this.infoWidth = Math.max(1.0, width - this.infoLeft - SIDE);
        double stackTop = TOP + this.infoPaddingY;
        double stackHeight = line + (hasFold ? stackGap : 0.0) + foldVisible;
        double rowHeight;
        double actionBarY;
        if (hasCover) {
            // 信息列被封面撑开（align-items: stretch），操作栏 mt-auto 贴底。
            rowHeight = Math.max(coverSize, this.infoPaddingY * 2 + stackHeight + ACTION_HEIGHT);
            actionBarY = TOP + rowHeight - this.infoPaddingY - ACTION_HEIGHT;
        } else {
            // 无封面时操作栏叠在标题行下方；一页既没有按钮也没有搜索框时（收藏页），那一段
            // 空的操作行不再预留高度，页头跟着收缩，标题与页签之间不留死空间。
            boolean hasActionBar = this.search != null;
            if (!hasActionBar) {
                for (SPlayerButton button : this.actions) {
                    if (!button.isHidden()) {
                        hasActionBar = true;
                        break;
                    }
                }
            }
            rowHeight = stackHeight + (hasActionBar ? ACTION_HEIGHT : 0.0);
            actionBarY = stackTop + stackHeight;
        }
        double rowMargin = lerp(this.rowMarginExpanded, this.rowMarginCollapsed, t);
        double tabsHeight = this.tabs == null ? 0.0 : SPlayerTabs.height();
        this.headerHeight = TOP + rowHeight + rowMargin + tabsHeight + BOTTOM;
        this.setBounds(0, 0, width, this.headerHeight);

        if (hasCover) {
            this.cover.setBounds(coverSize, coverSize);
            this.cover.setPosition(SIDE, TOP);
            this.cover.setRadius(this.roundCover ? coverSize * .5 : SPlayerStyle.RADIUS_XL);
        }
        if (hasFold) {
            this.collapsible.setPosition(this.infoLeft, stackTop + line + stackGap);
            this.collapsible.setBounds(this.infoWidth, this.collapsibleHeight);
            this.collapsible.setAlpha((float) (1.0 - t) * factsReveal);
            this.collapsible.setHidden(foldVisible <= .01);
            this.foldClipHeight = foldVisible;
        }
        double buttonX = this.infoLeft;
        for (SPlayerButton button : this.actions) {
            // 这一颗此刻不成立（没有可收藏的上游、没有可进的重命名入口）：整颗不占位。
            if (button.isHidden()) continue;
            if (button.getWidgetAlpha() != actionReveal) button.setAlpha(actionReveal);
            double buttonWidth = button.preferredWidth(ACTION_HEIGHT);
            button.setBounds(buttonX, actionBarY, buttonWidth, ACTION_HEIGHT);
            buttonX += buttonWidth + BUTTON_GAP;
        }
        if (this.search != null) {
            double searchWidth = this.search.layoutWidth(now);
            if (this.search.getWidgetAlpha() != actionReveal) this.search.setAlpha(actionReveal);
            this.search.setBounds(this.infoLeft + this.infoWidth - searchWidth, actionBarY, searchWidth, ACTION_HEIGHT);
        }
        if (this.tabs != null) {
            this.tabs.setPosition(SIDE, TOP + rowHeight + rowMargin);
            this.tabs.setBounds(Math.min(this.tabs.width(), Math.max(1.0, width - SIDE * 2)), tabsHeight);
        }

        boolean hasIcons = this.titleSourceIcon != null;
        double iconsWidth = hasIcons
                ? TITLE_ICON_SLOT * 2 + TITLE_ICON_GAP + SPlayerStyle.px(1) + TITLE_ICON_GROUP_GAP : 0.0;
        String note = this.titleNote == null ? null : this.titleNote.get();
        this.titleNoteShown = note != null && !note.isEmpty();
        double noteWidth = 0.0;
        if (this.titleNoteShown) {
            noteWidth = TITLE_NOTE_GAP;
            if (this.titleNoteIcon != null) noteWidth += TITLE_NOTE_ICON + SPlayerStyle.px(4);
            noteWidth += SPlayerStyle.textSm(false).getStringWidthD(note);
        }
        this.titleWidth = Math.max(1.0, this.infoWidth - iconsWidth - noteWidth);
        this.titleCenterY = stackTop + line * .5;
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        float alpha = this.getAlpha() * titleReveal;
        if (this.cover != null) {
            // 封面底下垫一块：纹理还没到（或这张单根本没有图）时不至于留一个透明的洞。
            double size = this.cover.getWidth();
            double radius = this.roundCover ? size * .5 : SPlayerStyle.RADIUS_XL;
            SPlayerStyle.fill(this.cover.getX(), this.cover.getY(), size, size, radius,
                    SPlayerStyle.a(SPlayerStyle.card(), 1.0, alpha));
            SPlayerIcons.draw(SPlayerIcons.MUSIC, this.cover.getX() + size * .5, this.cover.getY() + size * .5,
                    size * .28, SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .40, alpha));
        }

        // 标题：两档字体之间按比例缩放（CSS 的 transition-[font-size]）。没有封面时固定大字号 ——
        // 这里的 t 只是拿来借折叠那一档的布局，SPlayer 的 Liked / History / Favorites 标题写的就是
        // text-3xl；跟着 t 缩会让标题画成 70%，而加载页（DeferredPanel）画的是全尺寸，数据一到就
        // 瞬间变小一截。
        double scale = this.cover != null
                ? lerp(1.0, TITLE_FONT_COLLAPSED / TITLE_FONT_EXPANDED, this.t) : 1.0;
        double left = this.getX() + this.infoLeft;
        String rawTitle = this.title.get();
        CFontRenderer titleFont = SPlayerStyle.text3xl();
        double budget = Math.max(0, this.titleWidth - SPlayerStyle.px(2)) / scale;
        if (visibleTitle == null || !java.util.Objects.equals(rawTitle, measuredTitle)
                || measuredBudget != budget || measuredRevision != titleFont.metricsRevision()) {
            measuredTitle = rawTitle;
            measuredBudget = budget;
            measuredRevision = titleFont.metricsRevision();
            visibleTitle = SPlayerStyle.fitTitle(titleFont, rawTitle, budget);
        }
        double textWidth = SPlayerStyle.textScaled(SPlayerStyle.text3xl(), visibleTitle, left,
                this.getY() + this.titleCenterY, this.titleWidth,
                SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, alpha), scale);

        if (this.titleSourceIcon != null) {
            int primary = SPlayerStyle.primary();
            double centerY = this.getY() + this.titleCenterY;
            // h1 是 flex-1 truncate，图标组 shrink-0：它跟在（可能被截断的）标题后面。
            double slotLeft = left + Math.min(textWidth, this.titleWidth) + TITLE_ICON_GROUP_GAP;
            SPlayerIcons.draw(this.titleSourceIcon, slotLeft + TITLE_ICON_SLOT * .5, centerY, TITLE_ICON,
                    SPlayerStyle.a(primary, 1.0, alpha));
            slotLeft += TITLE_ICON_SLOT + TITLE_ICON_GAP;
            if (this.titleTypeIcon != null) {
                SPlayerStyle.fill(slotLeft, centerY - SPlayerStyle.px(8), SPlayerStyle.px(1), SPlayerStyle.px(16), 0,
                        SPlayerStyle.a(SPlayerStyle.onSurface(), .10, alpha));
                slotLeft += SPlayerStyle.px(1) + TITLE_ICON_GAP;
                SPlayerIcons.draw(this.titleTypeIcon, slotLeft + TITLE_ICON_SLOT * .5, centerY, TITLE_ICON,
                        SPlayerStyle.a(primary, .65, alpha));
            }
        }

        // 标题旁的小字（播放历史的「♪ 共 N 首」）：text-sm、on-surface-variant/50，
        // 与标题 items-baseline —— 以「国」字墨迹的底边当基线，两档字号各算各的。
        if (this.titleNoteShown) {
            CFontRenderer noteFont = SPlayerStyle.textSm(false);
            int noteColor = SPlayerStyle.a(SPlayerStyle.onSurfaceVariant(), .50, alpha);
            GlyphInkMetrics titleInk = GlyphInkMetrics.of(SPlayerStyle.text3xl(), '国');
            GlyphInkMetrics noteInk = GlyphInkMetrics.of(noteFont, '国');
            double centerY = this.getY() + this.titleCenterY;
            double titleBottom = centerY + (titleInk == null ? 0.0 : titleInk.height * .5 * scale);
            double noteY = titleBottom - (noteInk == null ? 0.0 : noteInk.offsetY + noteInk.height);
            double noteX = left + Math.min(textWidth, this.titleWidth) + TITLE_NOTE_GAP;
            if (this.titleNoteIcon != null) {
                double iconCenter = noteY + (noteInk == null ? 0.0 : noteInk.offsetY + noteInk.height * .5);
                SPlayerIcons.draw(this.titleNoteIcon, noteX + TITLE_NOTE_ICON * .5, iconCenter, TITLE_NOTE_ICON, noteColor);
                noteX += TITLE_NOTE_ICON + SPlayerStyle.px(4);
            }
            noteFont.drawString(this.titleNote.get(), noteX, noteY, noteColor);
        }
    }

    /** 收起中的那一段从底部被裁掉（{@code overflow-hidden}）：只留它此刻该有的那一段高度。 */
    @Override
    protected void beforeRenderChildren(double mouseX, double mouseY) {
        if (this.collapsible == null || this.collapsible.isHidden()
                || this.foldClipHeight >= this.collapsibleHeight - .01) return;
        SkijaClip.scissorBegin(this.collapsible.getX(), this.collapsible.getY(),
                this.collapsible.getWidth(), this.foldClipHeight);
        this.foldClipped = true;
    }

    @Override
    protected void afterRenderChildren(double mouseX, double mouseY) {
        if (!this.foldClipped) return;
        SkijaClip.scissorEnd();
        this.foldClipped = false;
    }

    private static double lerp(double from, double to, double t) {
        return from + (to - from) * t;
    }
}
