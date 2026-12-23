package com.muoniumplayer.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlTexture")
public interface GlTextureAccessor {
    @Invoker("glId")
    int muonium$glId();
}
