package com.muoniumplayer.compat.d3d12;

import net.minecraft.client.Minecraft;

/** 1.7.10 GTNH 侧 DxProbe 兼容桩（GTNH 仅走 OpenGL 渲染后端）。 */
final class DxProbe {
    void draw(DxWorker worker, GlExchange exchange, int destination) {
    }

    void presented(boolean failed) {
        if (Boolean.getBoolean("muonium.dx12.probe.exit")) {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc != null) {
                mc.shutdown();
            }
        }
    }
}
