package com.muoniumplayer.ui.components.widgets;

import lombok.Getter;
import lombok.Setter;
import com.muoniumplayer.render.Image;
import com.muoniumplayer.render.TextureManager;
import com.muoniumplayer.render.texture.ITextureObject;
import com.muoniumplayer.ui.components.AbstractWidget;
import com.muoniumplayer.util.Location;

import java.util.function.Supplier;

/**
 */
public class ImageWidget extends AbstractWidget<ImageWidget> {

    @Getter
    @Setter
    private Supplier<Location> locImg;

    public ImageWidget(Supplier<Location> locImg, double x, double y, double width, double height) {
        this.setBounds(x, y, width, height);
        this.locImg = locImg;
    }

    public ImageWidget(Location locImg, double x, double y, double width, double height) {
        this(() -> locImg, x, y, width, height);
    }

    public ImageWidget(double x, double y, double width, double height) {
        this(() -> null, x, y, width, height);
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        Location img = locImg.get();

        if (img == null)
            return;

        ITextureObject textureObject = TextureManager.getInstance().getTexture(img);

        if (textureObject == null)
            return;

        api.getGLStateManager().color(1, 1, 1, this.getAlpha());
        Image.draw(textureObject, this.getX(), this.getY(), this.getWidth(), this.getHeight(), Image.Type.NoColor);
    }
}
