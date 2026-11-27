package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.rendering.SPlayerIcons;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.NCMPanel;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;
import com.muoniumplayer.core.utils.other.multithreading.MultiThreadingUtil;

import java.util.function.Supplier;

/**
 * 「先切页、后加载」的目标页：点了侧栏入口<b>立刻</b>切过来，这一页先亮出页头和加载态，
 * 数据回来再原地换成真正的页面。
 *
 * <h2>为什么要有这一页</h2>
 * <p>原来的 {@code NCMScreen#navigateAsync} 是反过来的：盖着旧页转一枚转子，取到数据才一次性切页；
 * 没有内容就留在旧页上吐一行会自己消失的字。用户的感受是「转圈了，但页面没切过去」，
 * 也不知道点了之后自己身在何处。</p>
 *
 * <p>SPlayer 的做法是点了就 {@code router.push}：路由立刻跳到目标页，旧页先退、新页再进
 * （{@code <Transition mode="out-in">}），目标页自己在「加载中 / 空状态 / 错误态」之间切。
 * 这里照同样的次序：换页转场照常播，用户点完看到的就是那一页的页头。</p>
 *
 * <h2>线程与生命周期</h2>
 * <ul>
 *   <li>{@code loader} 在<b>工作线程</b>调用，只该取数据、不要碰 GL；返回页面的 {@code onInit}
 *       仍由主线程在 {@link NCMScreen#replaceCurrentPanel} 里触发。</li>
 *   <li>结果回主线程时校验两件事：这一页还是不是当前内容页（
 *       {@link NCMScreen#isContentPanelActive}），宿主代际没变
 *       （{@link NCMScreen#getContentHostGeneration}）。用户已经点了别处、或者关了播放器又打开，
 *       这份结果就作废 —— 不能把人从新页面硬拽走。</li>
 *   <li>成功时用 {@code replaceCurrentPanel} 而不是 {@code setCurrentPanel}：加载页只是「取完去哪」
 *       的中转，留在历史里的话按返回会退回它、再加载一遍再把人送走，返回键等于失效。</li>
 * </ul>
 */
public final class DeferredPanel extends NCMPanel {

    /** 页头左右留白（SPlayer 的 {@code px-5}）。 */
    private static final double PAGE_MARGIN = SPlayerStyle.px(20);
    /** 页头上留白（SPlayer 的 {@code pt-2}）。 */
    private static final double HEADER_TOP = SPlayerStyle.px(8);
    /** 标题行高（{@code text-3xl}，行高 36px）。 */
    private static final double TITLE_LINE = SPlayerStyle.px(36);
    /** 页头下留白（SPlayer 的 {@code pb-3}）；内容区从这里起排。 */
    private static final double HEADER_BOTTOM = SPlayerStyle.px(12);

    /** 页头标题；数据没回来之前它是这一页唯一确定的东西。 */
    private final String title;
    /** 空状态用哪枚图标；{@code null} 用 SPlayer 的 {@code music}。 */
    private final String emptyIcon;
    /** 空状态文案；{@code null} 用 SPlayer 的「暂无数据」。 */
    private final String emptyMessage;
    private final Supplier<NCMPanel> loader;

    private final PanelStateWidget state = new PanelStateWidget();
    /**
     * 是否有在途的加载。
     *
     * <p>去重靠它而不是 {@code state.isLoading()}：重试的那一帧控件还在淡出错误态，
     * {@code isLoading()} 仍是 false，连点两下会白发一个请求。这里是「请求发出去了没回来」
     * 的真实状态，与控件正在演哪一段淡入淡出无关。</p>
     */
    private boolean loading;
    /**
     * 侧栏这一行的语义键，由 {@link NCMScreen#navigateAsync} 在切进来之前转交。
     *
     * <p>加载页自己就是当前页，所以 {@code getNavigationKey()} 直接返回它 —— 等待期间侧栏
     * 高亮的是用户点的那一行，而不是停在原来的位置。数据回来换成真页面时再转交给它。</p>
     */
    private String pendingNavigationKey;
    /** 每次发起加载加一；回调靠它认出自己是不是最新那一次。 */
    private long attempt;
    /** 关闭播放器后为真：这一页不再属于任何宿主，迟到的一律作废。 */
    private boolean released;

    public DeferredPanel(String title, Supplier<NCMPanel> loader) {
        // 没显式指定空状态时按标题查表：调用方（两份侧栏共三十多处）一行都不用改，
        // 「哪个栏目配哪枚图标、哪句话」只存在下面这一张表里。
        this(title, null, null, loader);
    }

    public DeferredPanel(String title, String emptyIcon, String emptyMessage, Supplier<NCMPanel> loader) {
        this.title = title == null ? "" : title;
        final EmptyState preset = emptyStateFor(this.title);
        this.emptyIcon = emptyIcon != null ? emptyIcon : preset.icon;
        this.emptyMessage = emptyMessage != null ? emptyMessage : preset.message;
        this.loader = loader == null ? () -> null : loader;
    }

    /** 一个栏目的空状态：一枚图标 + 一句话。 */
    private static final class EmptyState {
        final String icon;
        final String message;

        EmptyState(String icon, String message) {
            this.icon = icon;
            this.message = message;
        }
    }

    /**
     * 侧栏各栏目空状态的对照表。
     *
     * <p>有 SPlayer 对应页面的，图标与文案<b>照搬</b>它的 i18n（{@code history.empty}、
     * {@code cloud.empty}、{@code daily.empty}、{@code favorites.empty}）。SPlayer 没有对应页面的
     * 栏目（排行榜 / 已购专辑 / 电台 / 免费听）文案是按它空状态的句式拟的，<b>不是</b>它的原文。</p>
     *
     * <p>按标题精确匹配。这里的 {@code case} 必须是调用方<b>实际传进来</b>的字符串：
     * {@code NavigateBar} 与 {@code ClassicNavigateBar} 共 30 多处 {@code navigateAsync} 调用，
     * 字面量一共只有下面这 10 个（两份侧栏对称，各占一半）。新增栏目时在这里补一行，
     * 不要回头去改那三十几处调用点。</p>
     *
     * <p>搜索结果那种标题带动态后缀的（「专辑 · 某某」）落不到表里，用通用的「暂无数据」。</p>
     */
    private static EmptyState emptyStateFor(String title) {
        if (title == null) return GENERIC_EMPTY;
        switch (title) {
            // —— 以下四项照搬 SPlayer ——
            case "最近播放":
                return new EmptyState(SPlayerIcons.HISTORY, "还没有播放记录，先去随便听点什么吧");
            case "音乐云盘":
                return new EmptyState(SPlayerIcons.CLOUD, "云盘里还没有歌曲");
            case "每日推荐":
                return new EmptyState(SPlayerIcons.CALENDAR_DAYS, "暂无每日推荐内容");
            case "我收藏的歌曲":
                return new EmptyState(SPlayerIcons.STAR, "这里还空空如也，去发现一些喜欢的内容吧");
            // —— 以下四项 SPlayer 没有对应页面，文案是按它的句式拟的 ——
            case "排行榜":
                return new EmptyState(SPlayerIcons.CHART_PIE, "暂无排行榜内容");
            case "已购专辑":
                return new EmptyState(SPlayerIcons.DISC, "还没有已购买的专辑");
            case "QQ 电台":
            case "汽水电台":
            case "电台 · 播客":
                return new EmptyState(SPlayerIcons.RADIO, "暂无电台内容");
            case "酷狗免费听":
                return new EmptyState(SPlayerIcons.HEART, "还没有可免费听取的歌曲");
            default:
                return GENERIC_EMPTY;
        }
    }

    /** 落不到表里的栏目：SPlayer 的 {@code IconLucideMusic} + {@code common.noData}。 */
    private static final EmptyState GENERIC_EMPTY = new EmptyState(SPlayerIcons.MUSIC, "暂无数据");

    /** 切进来之前由 {@link NCMScreen#navigateAsync} 转交，见 {@link #pendingNavigationKey}。 */
    public void setPendingNavigationKey(String key) {
        this.pendingNavigationKey = key == null || key.trim().isEmpty() ? null : key;
    }

    /**
     * 加载期间这一页就「是」那个栏目：侧栏靠它高亮用户点的那一行。
     * 原来的实现要等数据回来才高亮，等待期间高亮条停在原地，像是没点上。
     */
    @Override
    public String getNavigationKey() {
        return this.pendingNavigationKey != null ? this.pendingNavigationKey : super.getNavigationKey();
    }

    @Override
    public void onInit() {
        // onInit 是「重新开始」：作废在途的那一次，并解除加载去重，
        // 否则上一次还没回来时（账户元数据到达会重建整页）新的加载会被去重挡掉。
        this.attempt++;
        this.released = false;
        this.loading = false;
        this.getChildren().clear();

        // 页头：SPlayer 的 text-3xl 粗体标题。数据到达换成真页面时，对方的页头在同一位置，
        // 所以标题不会跳。
        final AbstractWidget<?> header = new Panel() {
            @Override
            public void onRender(double mouseX, double mouseY) {
                SPlayerStyle.text(SPlayerStyle.text3xl(), DeferredPanel.this.title,
                        this.getX() + PAGE_MARGIN, this.getY() + HEADER_TOP + TITLE_LINE * .5,
                        Math.max(1.0, this.getWidth() - PAGE_MARGIN * 2),
                        SPlayerStyle.a(SPlayerStyle.onSurface(), 1.0, this.getAlpha()));
            }
        };
        header.setClickable(false);
        this.addChild(header);
        header.setBeforeRenderCallback(() -> header.setBounds(0, 0, this.getWidth(), this.getHeight()));

        // 状态组画在页头下面的整块内容区里，自己垂直居中。
        this.addChild(this.state);
        this.state.setBeforeRenderCallback(() -> this.state.setBounds(0, HEADER_TOP + TITLE_LINE + HEADER_BOTTOM,
                Math.max(1.0, this.getWidth()), Math.max(1.0,
                        this.getHeight() - HEADER_TOP - TITLE_LINE - HEADER_BOTTOM)));

        this.startLoading();
    }

    /** 关闭播放器时调用：作废在途的那一次加载，别让它回来换页。 */
    public void release() {
        this.released = true;
        this.loading = false;
        this.attempt++;
    }

    /** 这一页是否还在等数据回来。宿主用它判断「用户正盯着一个加载中的页面」。 */
    public boolean isLoading() {
        return this.loading;
    }

    private void startLoading() {
        // 去重放在最前面：重试期间连点、或同一帧两次触发，只发一个请求。
        if (this.loading) return;
        this.loading = true;
        final long ticket = ++this.attempt;
        final long hostGeneration = NCMScreen.getInstance().getContentHostGeneration();
        this.state.loading(null);
        MultiThreadingUtil.runAsync(() -> {
            NCMPanel loaded = null;
            Throwable failure = null;
            try {
                loaded = this.loader.get();
            } catch (Throwable throwable) {
                failure = throwable;
                System.err.println("[Music] 页面加载失败（" + this.title + "）: " + throwable);
            }
            final NCMPanel panel = loaded;
            final Throwable error = failure;
            MultiThreadingUtil.runOnMainThread(() -> this.deliver(ticket, hostGeneration, panel, error));
        });
    }

    /** 结果回到主线程。先确认自己还是最新那一次、且仍在当前宿主里，再动界面。 */
    private void deliver(long ticket, long hostGeneration, NCMPanel panel, Throwable error) {
        final NCMScreen screen = NCMScreen.getInstance();
        if (ticket != this.attempt || this.released) return;
        this.loading = false;
        if (hostGeneration != screen.getContentHostGeneration()) return;
        // 用户已经点了别处：这一页不再是当前内容页，结果作废。
        if (!screen.isContentPanelActive(this)) return;

        if (error == null && panel != null) {
            // 语义键转交给真页面：replaceCurrentPanel 走 innerSetCurrentPanel 时，屏幕上的
            // pendingPanelNavigationKey 已经被这一页取走清空了，不转交的话侧栏高亮会掉。
            if (this.pendingNavigationKey != null) panel.setNavigationKey(this.pendingNavigationKey);
            screen.replaceCurrentPanel(panel);
            return;
        }
        // 加载态 → 空状态 / 错误态：PanelStateWidget 自己按 out-in 先淡出转子再淡入新的一组。
        if (error != null) {
            this.state.error(describe(error), this::retry);
        } else {
            this.state.empty(this.emptyIcon, this.emptyMessage);
        }
    }

    private void retry() {
        this.startLoading();
    }

    /** 给用户看的失败原因：没有消息的异常退到类名，别留一行空白。 */
    private static String describe(Throwable error) {
        if (error == null) return "";
        final String message = error.getMessage();
        if (message != null && !message.trim().isEmpty()) return message.trim();
        final String name = error.getClass().getSimpleName();
        return name == null || name.isEmpty() ? "未知错误" : name;
    }
}
