package com.muoniumplayer.core.rendering.animation.spring;

import lombok.Getter;
import java.util.function.DoubleUnaryOperator;

/** Analytic position and derivatives for an animation with optional delayed retargets. */
public class SpringAnimation {

    @Getter
    private double currentPosition;
    private double targetPosition, currentTime;
    private SpringParams params = new SpringParams();
    private QueuedParams queueParams;
    private QueuedPosition queuePosition;
    private boolean settled = true;
    private boolean critical;
    private double distance, decay, frequency, residual;

    // The three evaluators share one coefficient set for the lifetime of the spring.
    private final DoubleUnaryOperator currentSolver = this::position;
    private final DoubleUnaryOperator getV = this::velocity;
    private final DoubleUnaryOperator getV2 = this::acceleration;

    public SpringAnimation(double current) {
        this.targetPosition = current;
        this.currentPosition = current;
    }

    public SpringAnimation() {
        this(0.0);
    }

    public SpringAnimation(SpringParams params) {
        this();
        this.setParams(params);
    }

    private double position(double t) {
        if (settled) return targetPosition;
        double displacement = critical ? distance + t * residual
                : Math.cos(t * frequency) * distance + Math.sin(t * frequency) * residual;
        return targetPosition - displacement * Math.exp(t * decay);
    }

    private double velocity(double t) {
        if (settled) return 0;
        if (critical) return -(residual + decay * (distance + t * residual)) * Math.exp(t * decay);
        double cos = Math.cos(t * frequency), sin = Math.sin(t * frequency);
        return -Math.exp(t * decay) * (decay * (cos * distance + sin * residual)
                + frequency * (-sin * distance + cos * residual));
    }

    private double acceleration(double t) {
        if (settled) return 0;
        if (critical) return -(2.0 * decay * residual + decay * decay * (distance + t * residual)) * Math.exp(t * decay);
        double cos = Math.cos(t * frequency), sin = Math.sin(t * frequency);
        return -Math.exp(t * decay) * ((decay * decay - frequency * frequency) * (cos * distance + sin * residual)
                + 2.0 * decay * frequency * (-sin * distance + cos * residual));
    }

    /** Local to one list. Rows started by the same tick usually have identical
     * exponential and trigonometric arguments, even when their targets differ. */
    public static final class Batch {
        private double exponent = Double.NaN, angle = Double.NaN;
        private double envelope, cos, sin;

        public boolean update(SpringAnimation[] rows, double dt) {
            boolean moving = false;
            for (SpringAnimation row : rows) {
                row.advance(dt, this);
                if (!row.settled || row.queuePosition != null || row.queueParams != null) moving = true;
            }
            return moving;
        }

        private double position(SpringAnimation row) {
            double t = row.currentTime;
            double power = t * row.decay;
            if (Double.doubleToRawLongBits(power) != Double.doubleToRawLongBits(exponent) || Double.isNaN(power)) {
                exponent = power;
                envelope = Math.exp(power);
            }
            if (row.critical) return row.targetPosition - (row.distance + t * row.residual) * envelope;
            double phase = t * row.frequency;
            if (Double.doubleToRawLongBits(phase) != Double.doubleToRawLongBits(angle) || Double.isNaN(phase)) {
                angle = phase;
                cos = Math.cos(phase);
                sin = Math.sin(phase);
            }
            return row.targetPosition - (cos * row.distance + sin * row.residual) * envelope;
        }
    }

    public void update(double delta) {
        advance(delta, null);
    }

    private void advance(double delta, Batch batch) {
        this.currentTime += delta;
        if (!settled) {
            currentPosition = batch == null ? currentSolver.applyAsDouble(currentTime) : batch.position(this);
        }

        if (this.queueParams != null) {
            this.queueParams.time -= delta;
            if (this.queueParams.time <= 0) {
                this.setParams(queueParams.params);
                this.queueParams = null;
            }
        }

        if (this.queuePosition != null) {
            this.queuePosition.time -= delta;
            if (this.queuePosition.time <= 0) {
                this.setTargetPosition(queuePosition.position);
                this.queuePosition = null;
            }
        }

        if (!this.settled && this.isArrived()) {
            this.setPosition(this.targetPosition);
        }
    }

    /** Hard timeline discontinuity: an old delayed target must not wake the spring after the jump. */
    public void snapTo(double position) {
        queuePosition = null;
        queueParams = null;
        setPosition(position);
    }

    public void setPosition(double position) {
        this.targetPosition = position;
        this.currentPosition = position;
        this.currentTime = 0.0;
        this.settled = true;
    }

    public void setTargetPosition(double position, double delay) {

        // UI layout submits its target every frame. Do not restart an unchanged
        // spring or lose momentum on that hot path.
        if (delay <= 0.0 && position == this.targetPosition && this.queuePosition == null)
            return;

        if (position == this.targetPosition && (this.queuePosition != null && this.queuePosition.time == delay))
            return;

        if (delay > 0) {
            this.queuePosition = new QueuedPosition(position, delay);
        } else {
            this.queuePosition = null;
            this.targetPosition = position;
            this.resetSolver();
        }
    }

    public void setTargetPosition(double position) {
        this.setTargetPosition(position, 0.0);
    }

    public void setParams(SpringParams newParams, double delay) {
        if (delay > 0) {
            this.queueParams = new QueuedParams(newParams, delay);
        } else {
            this.params = newParams;
            if (!this.settled) {
                this.resetSolver();
            }
        }
    }

    public void setParams(SpringParams newParams) {
        this.setParams(newParams, 0.0);
    }

    public boolean isArrived() {
        return this.queueParams == null && this.queuePosition == null
                && (this.settled || (Math.abs(this.targetPosition - this.currentPosition) < 0.01
                && Math.abs(this.getV.applyAsDouble(this.currentTime)) < 0.01
                && Math.abs(this.getV2.applyAsDouble(this.currentTime)) < 0.01));
    }

    private void resetSolver() {
        double v = this.getV.applyAsDouble(this.currentTime);
        this.currentTime = 0.0;

        this.settled = false;
        double mass = params.mass, damping = params.damping, stiffness = params.stiffness;
        distance = targetPosition - currentPosition;
        critical = params.soft || damping >= 2.0 * Math.sqrt(stiffness * mass);
        if (critical) {
            decay = -Math.sqrt(stiffness / mass);
            residual = -decay * distance - v;
        } else {
            double damped = Math.sqrt(4.0 * mass * stiffness - damping * damping);
            residual = (damping * distance - 2.0 * mass * v) / damped;
            frequency = (0.5 * damped) / mass;
            decay = -(0.5 * damping) / mass;
        }
    }
}