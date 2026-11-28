package com.muoniumplayer.core.screens.hudstudio;

import com.muoniumplayer.core.screens.hud.HudSettingsModel;
import com.muoniumplayer.core.screens.hudstudio.HudItem.Rect;
import com.muoniumplayer.core.screens.hudstudio.StudioPanel.Layout;
import com.muoniumplayer.core.screens.hudstudio.StudioPanel.Row;

import java.awt.Color;

/**
 * 设置栏里的<b>取色器状态</b>：当前的色相 / 饱和度 / 明度，以及把指针位置换算成它们。
 *
 * <p>颜色本身是真值，HSB 是它的编辑态：打开时从条目读入，之后由拖动改写，再合成颜色写回条目。</p>
 */
public final class StudioColor {

    private float hue, saturation, brightness;

    /** 从一个颜色读入编辑态。 */
    public void load(Color color) {
        int rgb = color.getRGB();
        float[] hsb = Color.RGBtoHSB((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, null);
        hue = hsb[0];
        saturation = hsb[1];
        brightness = hsb[2];
    }

    public float hue() {
        return hue;
    }

    public float saturation() {
        return saturation;
    }

    public float brightness() {
        return brightness;
    }

    /** 当前编辑态对应的颜色（0xRRGGBB）。 */
    public int rgb() {
        return Color.HSBtoRGB(hue, saturation, brightness) & 0xFFFFFF;
    }

    /** 当前色相的纯色（SV 面板的底色）。 */
    public int pureHue() {
        return Color.HSBtoRGB(hue, 1f, 1f) & 0xFFFFFF;
    }

    /** 指针落在 SV 面板上：横向是饱和度，纵向是明度（上亮下暗）。 */
    public void pickSaturationValue(Rect sv, double x, double y) {
        saturation = unit((x - sv.x) / Math.max(1, sv.width));
        brightness = 1f - unit((y - sv.y) / Math.max(1, sv.height));
    }

    /** 指针落在色相条上：横向是色相。 */
    public void pickHue(Rect hueBar, double x) {
        hue = unit((x - hueBar.x) / Math.max(1, hueBar.width));
    }

    /** 把一个 0xRRGGBB 写进编辑态（HEX 框提交后用，下次拖动从这里出发）。 */
    public void setRgb(int rgb) {
        load(new Color(rgb & 0xFFFFFF));
    }

    private static float unit(double value) {
        return (float) (value < 0 ? 0 : value > 1 ? 1 : value);
    }
}
