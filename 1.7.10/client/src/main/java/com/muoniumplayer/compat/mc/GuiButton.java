package com.muoniumplayer.compat.mc;

/**
 * 1.8.9 风格的按钮兼容类。
 */
public class GuiButton {

    public final int id;
    public int xPosition;
    public int yPosition;
    public int width;
    public int height;
    public String displayString;
    public boolean enabled = true;
    public boolean visible = true;

    private final net.minecraft.client.gui.GuiButton delegate;

    public GuiButton(int id, int x, int y, String displayString) {
        this(id, x, y, 200, 20, displayString);
    }

    public GuiButton(int id, int x, int y, int width, int height, String displayString) {
        this.id = id;
        this.xPosition = x;
        this.yPosition = y;
        this.width = width;
        this.height = height;
        this.displayString = displayString;
        this.delegate = new net.minecraft.client.gui.GuiButton(id, x, y, width, height,
                displayString == null ? "" : displayString);
    }

    void syncToDelegate() {
        delegate.xPosition = this.xPosition;
        delegate.yPosition = this.yPosition;
        delegate.width = this.width;
        delegate.height = this.height;
        delegate.displayString = this.displayString == null ? "" : this.displayString;
        delegate.enabled = this.enabled;
        delegate.visible = this.visible;
    }

    public void drawButton(net.minecraft.client.Minecraft mc, int mouseX, int mouseY) {
        syncToDelegate();
        if (visible && mc != null) {
            delegate.drawButton(mc, mouseX, mouseY);
        }
    }

    public boolean mousePressed(int mouseX, int mouseY) {
        return this.enabled && this.visible
                && mouseX >= xPosition && mouseY >= yPosition
                && mouseX < xPosition + width && mouseY < yPosition + height;
    }

    public void playDownSound(net.minecraft.client.audio.SoundHandler soundHandler) {
        if (soundHandler != null) {
            delegate.func_146113_a(soundHandler);
        }
    }
}
