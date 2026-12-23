package com.muoniumplayer.core.rendering.ui.widgets;

import lombok.Getter;
import lombok.Setter;
import com.muoniumplayer.core.rendering.TextureManager;
import com.muoniumplayer.core.rendering.animation.Interpolations;
import com.muoniumplayer.core.rendering.texture.AnimatedCoverTexture;
import com.muoniumplayer.core.rendering.texture.ITextureObject;
import com.muoniumplayer.core.rendering.ui.AbstractWidget;
import com.muoniumplayer.core.utils.Location;

import java.util.function.Supplier;
import java.util.function.DoubleUnaryOperator;

/**
 */
public class RoundedImageWidget extends AbstractWidget<RoundedImageWidget> {

    @Getter
    @Setter
    private Supplier<Location> locImg;

    @Getter
    private double radius = 0;

    boolean fadeIn = false;
    private DoubleUnaryOperator arrivalStep;
    private boolean waitingForImage;

    // Render-thread stamp. A page containing a moving or fading cover needs a live traversal.
    private static long animatedDraws;

    public static long animatedDraws() {
        return animatedDraws;
    }

    @Getter
    boolean linearFilter = false;

    public RoundedImageWidget(Supplier<Location> locImg, double x, double y, double width, double height) {
        this.setBounds(x, y, width, height);
        this.locImg = locImg;
    }

    public RoundedImageWidget(Location locImg, double x, double y, double width, double height) {
        this(() -> locImg, x, y, width, height);
    }

    public RoundedImageWidget(double x, double y, double width, double height) {
        this(() -> null, x, y, width, height);
    }

    public RoundedImageWidget fadeIn() {
        fadeIn = true;
        waitingForImage = false;
        this.setAlpha(0);
        return this;
    }

    /** 缓存命中直接随父级显示，等过纹理的图片才单独渐入。复用时由 fadeIn 重置。 */
    public RoundedImageWidget fadeOnArrival(DoubleUnaryOperator step) {
        arrivalStep = step;
        return fadeIn();
    }

    @Override
    public void onRender(double mouseX, double mouseY) {
        Location img = locImg.get();

        if (img == null)
            return;

        ITextureObject textureObject = TextureManager.getInstance().getTexture(img);

        if (textureObject == null) {
            waitingForImage = true;
            return;
        }

        if (textureObject instanceof AnimatedCoverTexture || (fadeIn && this.getWidgetAlpha() < 1.0f)) {
            animatedDraws++;
        }
        if (fadeIn && this.getWidgetAlpha() < 1.0f) {
            // 渐显只在自己还没满亮时推进：到位之后每帧一次 setAlpha（内部 new Color）
            // 是纯白花的分配。用 0.25f 的步长，纹理就绪后约 6 帧淡满，与同批封面几乎同时到齐。
            float next;
            if (arrivalStep != null) {
                next = waitingForImage ? (float) arrivalStep.applyAsDouble(getWidgetAlpha()) : 1f;
            } else {
                next = Interpolations.interpolate(this.getWidgetAlpha(), 1.0f, 0.25f);
                if (next > 0.99f) next = 1.0f;
            }
            this.setAlpha(next);
        }

        api.getGLStateManager().color(1, 1, 1, this.getAlpha());
        api.getGLStateManager().bindTexture(textureObject.getGlTextureId());

        if (this.isLinearFilter())
            textureObject.linearFilter();
        else
            textureObject.nearestFilter();

        this.roundedRectTextured(this.getX(), this.getY(), this.getWidth(), this.getHeight(), this.getRadius(), this.getAlpha());
    }

    public RoundedImageWidget setRadius(double radius) {
        this.radius = radius;
        return this;
    }

    public RoundedImageWidget setLinearFilter(boolean linearFilter) {
        this.linearFilter = linearFilter;
        return this;
    }
}
