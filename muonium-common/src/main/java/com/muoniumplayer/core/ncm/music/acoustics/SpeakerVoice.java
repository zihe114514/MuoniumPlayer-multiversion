package com.muoniumplayer.core.ncm.music.acoustics;

/** 一只物理音箱的音频线程状态。左读头传直达声，右读头传未遮挡的反射激励。 */
final class SpeakerVoice {
    private static final double SPEED = SpeakerSeat.SPEED;
    private final StereoDelayLine line = new StereoDelayLine();
    private final SpeakerDirectivity radiation = new SpeakerDirectivity();
    private final EarlyReflections early;

    SpeakerVoice() { this(true); }
    SpeakerVoice(boolean reflections) { early = reflections ? new EarlyReflections() : null; }
    private final float[] echo = new float[2];
    private double oldDirect, newDirect, oldWet, newWet, blend, fadeStep;
    private double cutoff, coefficient, low, dc, previous;
    private double gain, send, level, targetLevel, smoothing;
    private boolean initialized, audible, hasEcho;
    private int rate;
    double x, y, z;
    float direct, tail, echoL, echoR;

    void rebuild(int sampleRate) {
        rate = sampleRate;
        line.rebuild((int) ((168.0 + SpeakerSeat.MAX_EXTRA_METERS) * rate / SPEED) + 8);
        if (early != null) early.rebuild(rate);
        radiation.rebuild(rate);
        fadeStep = 1.0 / (rate * .025);
        smoothing = 1 - Math.exp(-1.0 / (rate * .02));
        clear();
    }

    void clear() {
        line.flush();
        if (early != null) early.flush();
        radiation.clear();
        initialized = audible = hasEcho = false;
        low = dc = previous = level = 0;
        x = y = z = 0;
        direct = tail = echoL = echoR = 0;
    }

    void update(RoomPlan plan, float roomWet, double listenerX, double listenerY, double listenerZ,
                int frames, boolean soloOther, SpeakerSeat.Trim trim) {
        audible = plan.hasSpeakerAnchor;
        targetLevel = audible && !soloOther ? .5 * trim.gain() : 0;
        if (!audible) {
            if (initialized && level == 0) clear();
            return;
        }
        x = plan.speakerX - listenerX;
        y = plan.speakerY - listenerY;
        z = plan.speakerZ - listenerZ;
        radiation.update(plan, listenerX, listenerY, listenerZ);
        // 同一只箱的直达、早反射和尾音激励一同晚发，保留真实绕行距离。
        double nextDirect = (plan.directPathMeters + trim.extraMeters()) * rate / SPEED;
        double nextWet = (plan.directDistanceMeters + trim.extraMeters()) * rate / SPEED;
        double nextGain = plan.directGain * plan.dryGain;
        double nextSend = roomWet > 0 ? Math.min(1.0, plan.wet / roomWet) : 0;
        double targetCutoff = Math.log(plan.directCutoffHz);
        if (!initialized) {
            oldDirect = newDirect = nextDirect;
            oldWet = newWet = nextWet;
            blend = 1;
            gain = nextGain;
            send = nextSend;
            cutoff = targetCutoff;
            initialized = true;
        } else {
            if (blend >= 1 && (Math.abs(nextDirect - newDirect) > .5 || Math.abs(nextWet - newWet) > .5)) {
                oldDirect = newDirect;
                oldWet = newWet;
                newDirect = nextDirect;
                newWet = nextWet;
                blend = 0;
            }
            double a = 1 - Math.exp(-frames / (.06 * rate));
            cutoff += (targetCutoff - cutoff) * a;
            gain += (nextGain - gain) * a;
            send += (nextSend - send) * a;
        }
        coefficient = cutoff >= Math.log(DirectPath.FC_OPEN) - .001 ? 1
                : 1 - Math.exp(-2 * Math.PI * Math.min(.45, Math.exp(cutoff) / rate));
        if (early != null) {
            early.update(plan);
            hasEcho = early.hasOutput();
        }
    }

    void process(float input, double dcFeedback) {
        if (!initialized) return;
        if (!audible) input = 0;
        level += (targetLevel - level) * smoothing;
        if (targetLevel == 0 && level < .00001) level = 0;
        low += coefficient * (radiation.process(input) - low);
        line.write((float) low, input);
        double dry = line.left(newDirect);
        double wet = line.right(newWet);
        if (blend < 1) {
            blend = Math.min(1, blend + fadeStep);
            dry += (line.left(oldDirect) - dry) * (1 - blend);
            wet += (line.right(oldWet) - wet) * (1 - blend);
        }
        direct = (float) (dry * gain * level);
        tail = (float) (wet * send * level);
        if (early == null) return;
        dc = wet - previous + dcFeedback * dc;
        previous = wet;
        if (hasEcho) {
            early.process((float) dc, (float) dc, echo);
            echoL = (float) (echo[0] * level);
            echoR = (float) (echo[1] * level);
        } else {
            echoL = echoR = 0;
        }
    }
}
