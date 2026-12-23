package com.muoniumplayer.compat.gl;

/**
 * 1.7.10 GTNH 下的 {@code org.lwjgl.opengl.GL14} 兼容替身。
 */
public class GL14 extends org.lwjgl.opengl.GL14 {

    protected GL14() {
    }

    public static void glBlendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        org.lwjgl.opengl.GL14.glBlendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
    }
}
