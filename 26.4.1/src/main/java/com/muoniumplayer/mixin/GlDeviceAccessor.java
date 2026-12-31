package com.muoniumplayer.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlDevice")
public interface GlDeviceAccessor {
    @Accessor("stateManager")
    com.mojang.renderpearl.backend.opengl.GlStateManager muonium$stateManager();
}
