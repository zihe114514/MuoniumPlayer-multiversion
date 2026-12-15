package com.muoniumplayer.core.screens.ncm.panels;

import com.muoniumplayer.core.interfaces.SharedConstants;
import com.muoniumplayer.core.rendering.ui.container.Panel;
import com.muoniumplayer.core.screens.ncm.NCMPlayerConfig;
import com.muoniumplayer.core.screens.ncm.NCMScreen;
import com.muoniumplayer.core.screens.ncm.SPlayerStyle;

/**
 * 面板条目「一件件落进来」的那套进场：不透明度 + 一段矩阵变换，进度按调用方给的起点与延迟算。
 *
 * <p>给两个用户用：歌单页的曲目行（{@link MusicWidget}）和主页的歌单卡片
 * （{@code HomePanel.PlaylistWidget}）。以前这两处要么只有 alpha（整页像一块布突然亮起），
 * 要么干脆没有进场，节奏还各写各的。时长与幅度集中在这里，两条列表才会是同一套动作。</p>
 *
 * <p>位移与缩放<b>全走矩阵</b>（{@code AbstractWidget#setTransformations} 在 pushMatrix 里跑它），
 * 条目的真实布局边界一动不动 —— 滚动位置与点击判定不受进场影响。这正是原来只做 alpha 的理由，
 * 这里把它保住。</p>
 */
final class PanelItemEntrance {

    /** 一条从演到停的时长（毫秒）。再长就会在快速滚动时看见半透明的行。 */
    private static final long SPLAYER_DURATION_MS = 220L;
    private static final long DURATION_MILLIS = 280L;
    /** 从下方这么多逻辑像素落进来。 */
    private static final double DROP_DISTANCE = 6.0;
    /** 落位前缩到这么多：配合位移才有「落进来」，而不是一句「淡出来」。 */
    private static final double SCALE_FROM = .97;

    private long startedAt = -1L;
    private long delayMillis;
    private boolean started = false;
    private boolean finished = true;
    private RevealQueue queue;
    private boolean modern;

    void reset() {
        queue = null;
        started = false;
        finished = true;
    }

    void begin(RevealQueue queue, long delayMillis) {
        this.queue = queue;
        this.modern = queue.modern;
        this.startedAt = SPlayerStyle.frameNanos();
        this.delayMillis = delayMillis;
        this.started = true;
        // Even a skipped item must tick once to restore alpha and detach its matrix.
        this.finished = false;
    }

    /** 还没轮到过一次 —— 见 {@link RevealQueue}：进场要等条目真的被看见才开始。 */
    boolean isStarted() {
        return started;
    }

    /**
     * 推进到本帧并返回缓动进度：0 = 还没轮到，1 = 已经落位。
     *
     * <p>三次缓出收尾，线性收尾会「啪」地停住。走到 1 之后自己标成演完，调用方据此把
     * {@code transformations} 摘掉 —— 一首 200 行的歌单不该为已经停住的行一直付矩阵开销。</p>
     */
    double tick() {
        if (finished) return 1.0;
        if (delayMillis < 0 || queue.animationsSuppressed || (!modern && NCMScreen.isPanelTransitionRunning())) {
            finishImmediately();
            return 1.0;
        }
        double elapsed = (SPlayerStyle.frameNanos() - startedAt) / 1_000_000.0 - delayMillis;
        if (elapsed <= 0) return 0.0;

        double progress = Math.min(1.0, elapsed / (modern ? (double) SPLAYER_DURATION_MS : DURATION_MILLIS));
        double eased = 1.0 - Math.pow(1.0 - progress, 3.0);
        if (progress >= 1.0) {
            eased = 1.0;
            finished = true;
        }
        return eased;
    }

    boolean isFinished() {
        return finished;
    }

    /** Finish this entrance without waiting for another render tick. */
    void finishImmediately() {
        this.started = true;
        this.finished = true;
        this.queue = null;
        this.startedAt = 0L;
        this.delayMillis = 0L;
    }

    /** 把这一条还没落位的那点位移与缩放乘到当前矩阵上。中心要传条目的绝对中心，缩放才不打偏。 */
    static void applyTransform(double eased, double centerX, double centerY) {
        if (eased >= 1.0) return;

        SharedConstants.api.getGLStateManager().translate(0.0, DROP_DISTANCE * (1.0 - eased), 0.0);
        // Keep SPlayer glyphs at native size throughout the translation.
        if (NCMPlayerConfig.isSPlayerUiEnabled()) return;
        double scale = SCALE_FROM + (1.0 - SCALE_FROM) * eased;
        SharedConstants.api.getGLStateManager().translate(centerX, centerY, 0.0);
        SharedConstants.api.getGLStateManager().scale(scale, scale, 1.0);
        SharedConstants.api.getGLStateManager().translate(-centerX, -centerY, 0.0);
    }

    /** Plain grid cards do not have the homepage's separate reflow transform. */
    abstract static class Card extends Panel {
        private RevealQueue pending;
        private PanelItemEntrance motion;

        final void revealWith(RevealQueue queue) {
            if (queue.canArm()) pending = queue;
        }

        @Override
        public void renderWidget(double mouseX, double mouseY, int wheel) {
            if (pending != null && !isHidden()) {
                long delay = pending.nextDelayMillis();
                if (delay >= 0) {
                    motion = new PanelItemEntrance();
                    motion.begin(pending, delay);
                    setTransformations(this::advanceReveal);
                }
                pending = null;
            }
            super.renderWidget(mouseX, mouseY, wheel);
        }

        private void advanceReveal() {
            double eased = motion.tick();
            setAlpha((float) eased);
            if (motion.isFinished()) {
                finishReveal();
            } else {
                applyTransform(eased, getX() + getWidth() * .5, getY() + getHeight() * .5);
            }
        }

        private void finishReveal() {
            pending = null;
            motion = null;
            setTransformations(null);
            setAlpha(1f);
        }

        @Override public void onViewportExit() {
            finishReveal();
            super.onViewportExit();
        }

        @Override public void finishTransientAnimations() {
            finishReveal();
            super.finishTransientAnimations();
        }
    }

    /**
     * 给「这一帧第一次被看见」的条目发错峰号。
     *
     * <p>为什么不是建页时按序号一次性发好：{@code ScrollPanel#shouldRenderChildren} 会把视口外的
     * 行整个跳过，它们的回调一帧都不跑。于是「滚进视口」天然等于「第一次被渲染」—— 建页时就发好
     * 号的话，下面的行在你滚到它之前早就演完了，往下滚什么动画都看不见。
     *
     * <p>面板在自己的 {@code onRender} 开头调一次 {@link #beginFrame()}（它跑在子控件之前），
     * 条目在第一次被渲染时领号。首屏那一批拿到的是从 0 往上排的号，所以还是原来那道自上而下的
     * 瀑布。SPlayer 只对首屏发号，滚动、拖动、回滚和复用直接落位。
     */
    static final class RevealQueue {

        /** 首屏那一批比换页转场晚一档到场；滚进来的行不留这一档，否则会出现一段空白行。 */
        private static final long FIRST_BATCH_LEAD_MILLIS = 90L;
        private static final long STAGGER_MILLIS = 16L;
        private static final int STAGGER_LIMIT = 28;

        private final boolean modern;

        RevealQueue() {
            this(NCMPlayerConfig.isSPlayerUiEnabled());
        }

        RevealQueue(boolean modern) {
            this(modern, false);
        }

        boolean canArm() {
            return !modern || (!animationsSuppressed && (firstBatch || (progressive && batchStart != 0
                    && SPlayerStyle.frameNanos() - batchStart < 120_000_000L)));
        }

        private long settleNanos;
        private long batchStart;
        private int batchCount;
        private final boolean progressive;

        // Home builds its first viewport over several frames. Keep one stagger sequence.
        static RevealQueue progressive() {
            return new RevealQueue(NCMPlayerConfig.isSPlayerUiEnabled(), true);
        }

        RevealQueue(boolean modern, boolean progressive) {
            this.modern = modern;
            this.progressive = progressive;
        }

        boolean isRevealing() {
            return settleNanos != 0 && SPlayerStyle.frameNanos() < settleNanos;
        }

        private int revealedThisFrame;
        private boolean firstBatch = true;
        private boolean animationsSuppressed;

        /** 快速滚动时只保留内容落位，不给新视口条目叠加 alpha/矩阵动画。 */
        void setAnimationsSuppressed(boolean animationsSuppressed) {
            this.animationsSuppressed = animationsSuppressed;
            if (modern && animationsSuppressed) {
                firstBatch = false;
                batchStart = 0;
            }
        }

        /** 每帧开头调用：这一帧里新看见的条目重新从 0 号排起。 */
        void beginFrame() {
            if (this.revealedThisFrame > 0) this.firstBatch = false;
            this.revealedThisFrame = 0;
        }

        /** 重新武装：换页重建整列时（{@code onInit} 再走一遍）首屏那一档要再给一次。 */
        void restart() {
            this.settleNanos = 0;
            this.batchStart = 0;
            this.batchCount = 0;
            this.revealedThisFrame = 0;
            this.firstBatch = true;
        }

        /** 领一个错峰延迟（毫秒）。 */
        long nextDelayMillis() {
            if (modern) {
                if (!canArm()) return -1L;
                long now = SPlayerStyle.frameNanos();
                if (batchCount == 0) batchStart = now;
                revealedThisFrame++;
                long elapsed = progressive ? Math.max(0, (now - batchStart) / 1_000_000L) : 0;
                long delay = Math.max(0, Math.min(batchCount++, 8) * 15L - elapsed);
                settleNanos = now + (delay + SPLAYER_DURATION_MS) * 1_000_000L;
                return delay;
            }
            if (this.animationsSuppressed) {
                return -1L;
            }
            long delay = (this.firstBatch ? FIRST_BATCH_LEAD_MILLIS : 0L)
                    + Math.min(this.revealedThisFrame++, STAGGER_LIMIT) * STAGGER_MILLIS;
            return delay;
        }
    }
}
