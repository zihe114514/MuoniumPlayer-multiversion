package com.muoniumplayer.compat.mc;

/**
 * 1.7.10 {@code net.minecraft.client.gui.GuiTextField} 兼容包装。
 */
public class GuiTextField {

    public final int id;
    public int xPosition;
    public int yPosition;
    public int width;
    public int height;

    private final net.minecraft.client.gui.GuiTextField delegate;

    public GuiTextField(int id, FontRenderer fontRenderer, int x, int y, int width, int height) {
        this.id = id;
        this.xPosition = x;
        this.yPosition = y;
        this.width = width;
        this.height = height;
        net.minecraft.client.gui.FontRenderer fr = fontRenderer != null ? fontRenderer.delegate()
                : net.minecraft.client.Minecraft.getMinecraft().fontRenderer;
        this.delegate = new net.minecraft.client.gui.GuiTextField(fr, x, y, width, height);
    }

    private void syncGeometry() {
        delegate.xPosition = this.xPosition;
        delegate.yPosition = this.yPosition;
        delegate.width = this.width;
        delegate.height = this.height;
    }

    public void setEnableBackgroundDrawing(boolean enable) {
        delegate.setEnableBackgroundDrawing(enable);
    }

    public void setMaxStringLength(int length) {
        delegate.setMaxStringLength(length);
    }

    public void setTextColor(int color) {
        delegate.setTextColor(color);
    }

    public String getText() {
        return delegate.getText();
    }

    public void setText(String text) {
        delegate.setText(text == null ? "" : text);
    }

    public boolean isFocused() {
        return delegate.isFocused();
    }

    public void setFocused(boolean focused) {
        delegate.setFocused(focused);
    }

    public boolean textboxKeyTyped(char typedChar, int keyCode) {
        syncGeometry();
        return delegate.textboxKeyTyped(typedChar, keyCode);
    }

    public boolean mouseClicked(int mouseX, int mouseY, int mouseButton) {
        syncGeometry();
        delegate.mouseClicked(mouseX, mouseY, mouseButton);
        return delegate.isFocused();
    }

    public void updateCursorCounter() {
        delegate.updateCursorCounter();
    }

    public void drawTextBox() {
        syncGeometry();
        delegate.drawTextBox();
    }

    public int getCursorPosition() {
        return delegate.getCursorPosition();
    }

    public void setCursorPosition(int pos) {
        delegate.setCursorPosition(pos);
    }

    public void setCursorPositionEnd() {
        delegate.setCursorPositionEnd();
    }

    public void setSelectionPos(int pos) {
        delegate.setSelectionPos(pos);
    }

    public int getSelectionEnd() {
        return delegate.getSelectionEnd();
    }
}
