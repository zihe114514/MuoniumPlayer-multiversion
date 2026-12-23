package com.muoniumplayer.core.ncm.music.acoustics;

/** 调度锁持有整场预算。每次派发独立份额，只用获准交付的结果调整下一轮。 */
public final class SceneRayBudget {
    private static final int FULL_SCALE = 256;
    private final AcousticRayField.Budget budget = new AcousticRayField.Budget();
    private double leftWeight = .5;

    void reset() {
        leftWeight = .5;
        budget.reset();
    }

    Round begin(int channels) {
        double weight = channels == 3 ? leftWeight : channels == 1 ? 1 : 0;
        // 固化本次两档的缩放，任务执行期间切世界或换箱不会改变已派发的上限。
        int moving = budget.count(true, FULL_SCALE);
        int settled = budget.count(false, FULL_SCALE);
        return new Round(new Share(moving, settled, weight, true),
                new Share(moving, settled, weight, false));
    }

    void accept(Round round, StereoPlan pair, long nanos) {
        if (pair != null && pair.left().hasSpeakerAnchor && pair.right().hasSpeakerAnchor) {
            double l = contribution(pair.left()), r = contribution(pair.right());
            // 至少留四分之一给弱侧，避免遮挡解除时没有可用反射。每轮最多改变一半差额。
            double target = Math.max(.25, Math.min(.75, l / (l + r)));
            leftWeight += .5 * (target - leftWeight);
        }
        if (round.left.rays + round.right.rays == 0) return;
        boolean moving = round.left.moved || round.right.moved;
        // 站定时实际只投一批，将四批折算到原有站定目标。两个声源合计一次反馈。
        budget.record(moving, moving ? nanos : nanos * AcousticSampling.BATCHES);
    }

    private static double contribution(RoomPlan plan) {
        double energy = plan.directGain * plan.directGain + plan.wet * plan.wet;
        for (int i = 0; i < plan.tapCount; i++) {
            energy += plan.tapGainL[i] * plan.tapGainL[i] + plan.tapGainR[i] * plan.tapGainR[i];
        }
        return Math.sqrt(energy + 1e-6);
    }

    record Round(Share left, Share right) { }

    /** 仅后台串行采样写本次实际开销。缓存命中保留零条。 */
    public static final class Share {
        private final int movingScale, settledScale;
        private final double leftWeight;
        private final boolean left;
        int rays;
        boolean moved;

        private Share(int movingScale, int settledScale, double leftWeight, boolean left) {
            this.movingScale = movingScale;
            this.settledScale = settledScale;
            this.leftWeight = leftWeight;
            this.left = left;
        }

        int allocate(boolean moving, int movingLimit, int settledLimit) {
            int total = moving ? movingLimit * movingScale / FULL_SCALE
                    : settledLimit * settledScale / (FULL_SCALE * AcousticSampling.BATCHES);
            int split = (int) Math.round(total * leftWeight);
            if (leftWeight > 0 && leftWeight < 1) split = Math.max(32, Math.min(total - 32, split));
            moved = moving;
            rays = left ? split : total - split;
            return rays;
        }
    }
}
