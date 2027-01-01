package com.muoniumplayer.api.impl;

import com.muoniumplayer.render.skija.SkijaImages;

/** 26.3 keeps the game's texture allocation and deletion on its actual render device. */
public class GLStateManagerImpl extends SkijaStateManager {
    /**
     * 删除 GL 纹理。
     *
     * <p>先让 Skia 侧指向这个纹理的视图作废再删，顺序反了就是悬垂引用：
     * Skia 会拿一个已经不存在的纹理名去采样。
     */
    @Override
    public void deleteTexture(int texture) {
        if (SkijaImages.usesRasterTextures()) {
            SkijaImages.deleteRaster(texture);
            return;
        }
        SkijaImages.invalidate(texture);
        com.mojang.renderpearl.backend.opengl.GlStateManager._deleteTexture(texture);
    }

    @Override
    public int generateTexture() {
        if (SkijaImages.usesRasterTextures()) return SkijaImages.newRasterHandle();
        // A restored cover can arrive before the first surface blit, even in probe mode.
        var device = com.mojang.blaze3d.systems.RenderSystem.tryGetDevice();
        if (device == null) throw new IllegalStateException("Texture allocation before GPU initialization");
        String backend = device.getDeviceInfo().backendName();
        if ("Vulkan".equalsIgnoreCase(backend)) {
            SkijaImages.useRasterTextures(true);
            return SkijaImages.newRasterHandle();
        }
        if (!"OpenGL".equalsIgnoreCase(backend)) throw new IllegalStateException("Unknown GPU backend " + backend);
        com.muoniumplayer.compat.d3d12.DxOverlay.prepareImages();
        return com.mojang.renderpearl.backend.opengl.GlStateManager._genTexture();
    }
}
