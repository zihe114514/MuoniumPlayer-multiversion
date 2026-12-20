package com.muoniumplayer.api.impl;

import com.muoniumplayer.api.interfaces.render.GLStateManager;
import com.muoniumplayer.render.skija.SkijaGfx;
import com.muoniumplayer.render.skija.SkijaImages;

/**
 * 1.7.10 GTNH 下的 Skia 绘制状态门面实现。
 */
public class GLStateManagerImpl implements GLStateManager {

    @Override
    public void pushMatrix() {
        SkijaGfx.pushMatrix();
    }

    @Override
    public void popMatrix() {
        SkijaGfx.popMatrix();
    }

    @Override
    public void pushAttrib() {
        SkijaGfx.pushAttrib();
    }

    @Override
    public void popAttrib() {
        SkijaGfx.popAttrib();
    }

    @Override
    public void resetColor() {
        SkijaGfx.resetColor();
    }

    @Override
    public void translate(double x, double y, double z) {
        SkijaGfx.translate(x, y);
    }

    @Override
    public void scale(double x, double y, double z) {
        SkijaGfx.scale(x, y);
    }

    @Override
    public void rotate(float angle, float x, float y, float z) {
        if (z != 0f && x == 0f && y == 0f) {
            SkijaGfx.rotateZ(z > 0 ? angle : -angle);
        } else if (y != 0f && x == 0f && z == 0f) {
            SkijaGfx.rotateY(y > 0 ? angle : -angle);
        } else if (x != 0f && y == 0f && z == 0f) {
            SkijaGfx.rotateX(x > 0 ? angle : -angle);
        }
    }

    @Override
    public void color(float r, float g, float b, float a) {
        SkijaGfx.setColor(r, g, b, a);
    }

    @Override
    public void blendFunc(int srcFactor, int dstFactor) {
        SkijaGfx.setBlendMode(SkijaGfx.fromGlBlendFunc(srcFactor, dstFactor));
    }

    @Override
    public void tryBlendFuncSeparate(int srcFactor, int dstFactor, int srcFactorAlpha, int dstFactorAlpha) {
        SkijaGfx.setBlendMode(SkijaGfx.fromGlBlendFunc(srcFactor, dstFactor));
    }

    @Override
    public void bindTexture(int texture) {
        SkijaGfx.setBoundTexture(texture);
    }

    @Override
    public void alphaFunc(int func, float ref) {
    }

    @Override
    public void shadeModel(int mode) {
    }

    @Override
    public void matrixMode(int mode) {
    }

    @Override
    public void loadIdentity() {
    }

    @Override
    public void ortho(double left, double right, double bottom, double top, double zNear, double zFar) {
    }

    @Override
    public void clear(int mask) {
    }

    @Override
    public void clearColor(float r, float g, float b, float a) {
    }

    @Override
    public void clearDepth(double depth) {
    }

    @Override
    public void viewport(int x, int y, int width, int height) {
    }

    @Override
    public void colorMask(boolean r, boolean g, boolean b, boolean a) {
    }

    @Override
    public void depthMask(boolean flag) {
    }

    @Override
    public void setActiveTexture(int textureUnit) {
    }

    @Override
    public void callList(int list) {
    }

    @Override
    public void enableBlend() {
    }

    @Override
    public void disableBlend() {
    }

    @Override
    public void enableAlpha() {
    }

    @Override
    public void disableAlpha() {
    }

    @Override
    public void enableTexture2D() {
    }

    @Override
    public void disableTexture2D() {
    }

    @Override
    public void enableDepth() {
    }

    @Override
    public void disableDepth() {
    }

    @Override
    public void enableCull() {
    }

    @Override
    public void disableCull() {
    }

    @Override
    public void enableLighting() {
    }

    @Override
    public void disableLighting() {
    }

    @Override
    public void enableColorMaterial() {
    }

    @Override
    public void deleteTexture(int texture) {
        SkijaImages.invalidate(texture);
        com.muoniumplayer.compat.gl.GL11.glDeleteTextures(texture);
    }

    @Override
    public int generateTexture() {
        return com.muoniumplayer.compat.gl.GL11.glGenTextures();
    }
}
