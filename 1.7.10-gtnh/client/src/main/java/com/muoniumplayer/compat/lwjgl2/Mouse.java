package com.muoniumplayer.compat.lwjgl2;

/**
 * 1.7.10 GTNH (lwjgl3ify) 下的 Mouse 兼容层。
 * 直接委托给 {@code org.lwjglx.input.Mouse}，并额外支持从 {@code HostGuiScreen#handleMouseInput()}
 * 累加滚轮增量，避免原版事件泵消费掉滚轮后 {@link #getDWheel()} 读到 0。
 */
public final class Mouse {

    private static final int WHEEL_UNIT_PER_NOTCH = 120;
    private static final Object LOCK = new Object();
    private static int accumulatedWheel;

    private Mouse() {
    }

    public static boolean isButtonDown(int button) {
        if (button < 0) {
            return false;
        }
        try {
            return org.lwjglx.input.Mouse.isButtonDown(button);
        } catch (Throwable t) {
            return false;
        }
    }

    public static int getX() {
        try {
            return org.lwjglx.input.Mouse.getX();
        } catch (Throwable t) {
            return 0;
        }
    }

    public static int getY() {
        try {
            return org.lwjglx.input.Mouse.getY();
        } catch (Throwable t) {
            return 0;
        }
    }

    public static int getDWheel() {
        int raw = 0;
        try {
            raw = org.lwjglx.input.Mouse.getDWheel();
        } catch (Throwable ignored) {
        }
        synchronized (LOCK) {
            int value = accumulatedWheel;
            accumulatedWheel = 0;
            return value != 0 ? value : raw;
        }
    }

    public static void pushRawDWheel(int rawDelta) {
        if (rawDelta == 0) {
            return;
        }
        synchronized (LOCK) {
            accumulatedWheel += rawDelta;
        }
    }

    public static void pushScrollNotches(double notches) {
        if (notches == 0.0) {
            return;
        }
        synchronized (LOCK) {
            accumulatedWheel += (int) Math.round(notches * WHEEL_UNIT_PER_NOTCH);
        }
    }

    public static void pushScreenScrollNotches(double notches) {
        pushScrollNotches(notches);
    }
}
