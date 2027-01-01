package com.muoniumplayer.compat.mc;

import com.muoniumplayer.api.OpenAPI;
import com.muoniumplayer.api.features.ExtensionScreen;
import com.muoniumplayer.host.PlayerControls;
import com.muoniumplayer.host.PlayerWindow;
import com.muoniumplayer.host.WindowDiagnostics;
import net.minecraft.client.Minecraft;

/** Host bindings for modern game clients. The legacy client has its own thread and window lifecycle. */
public abstract class GameOpenAPI extends OpenAPI implements WindowDiagnostics {
    @Override public PlayerWindow playerWindow() { return GameWindow.INSTANCE; }
    @Override public PlayerControls<ExtensionScreen> playerControls() { return GamePlayerControls.INSTANCE; }

    @Override public String clientVersion() {
        return com.muoniumplayer.MuoniumPlayerClient.MOD_VERSION + " / MC "
                + com.muoniumplayer.MuoniumPlayerClient.MC_VERSION;
    }

    @Override public boolean isClientThread() {
        Minecraft client = Minecraft.getInstance();
        return client != null ? client.isSameThread() : "Render thread".equals(Thread.currentThread().getName());
    }

    @Override public void resizeProbeWindow(int width, int height) {
        Minecraft.getInstance().getWindow().setWindowed(width, height);
    }

    @Override public void closeProbeWindow() { Minecraft.getInstance().stop(); }
}
