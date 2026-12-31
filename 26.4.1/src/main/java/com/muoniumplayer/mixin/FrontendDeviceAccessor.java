package com.muoniumplayer.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(com.mojang.renderpearl.frontend.FrontendGpuDevice.class)
public interface FrontendDeviceAccessor {
    @Accessor("backend")
    com.mojang.renderpearl.backend.api.GpuDeviceBackend muonium$backend();
}
