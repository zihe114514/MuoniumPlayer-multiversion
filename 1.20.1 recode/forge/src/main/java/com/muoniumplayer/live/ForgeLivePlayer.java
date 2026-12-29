package com.muoniumplayer.live;

import com.muoniumplayer.compat.mc.RuntimePlayer;
import com.muoniumplayer.render.skija.DxSession;
import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;

/** Forge 47.4.0 uses one event class per phase pair, unlike the NeoForge Post events. */
public final class ForgeLivePlayer {
    private ForgeLivePlayer() {}

    public static String prepare(Instrumentation vm, Path cache, Class<?> game, String mc) throws Exception {
        if (FMLEnvironment.dist != Dist.CLIENT) return "wrong_version";
        if (ModList.get().isLoaded("muonium")) return "installed";
        return RuntimePlayer.prepare(vm, cache, game, mc, null);
    }

    public static CompletableFuture<String> control(String command) {
        var mods = ModList.get();
        String version = mods.getModContainerById("forge").orElseThrow().getModInfo().getVersion().toString();
        return RuntimePlayer.control(command, "forge", version, FMLPaths.CONFIGDIR.get(), mods::isLoaded,
                ForgeLivePlayer::register);
    }

    private static void register() {
        com.muoniumplayer.render.skija.SkijaHost.usePreBlitDxPresentation();
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener(EventPriority.NORMAL, false, TickEvent.ClientTickEvent.class, e -> {
            if (e.phase == TickEvent.Phase.END) RuntimePlayer.tick(Minecraft.getInstance());
        });
        bus.addListener(EventPriority.NORMAL, false, ScreenEvent.Render.Post.class,
                e -> RuntimePlayer.screen(e.getScreen()));
        bus.addListener(EventPriority.NORMAL, false, RenderGuiEvent.Post.class, e -> RuntimePlayer.hud());
        // As in the regular Forge entry, this is the pre-blit DX handoff.
        bus.addListener(EventPriority.NORMAL, false, TickEvent.RenderTickEvent.class, e -> {
            if (e.phase != TickEvent.Phase.END || !RuntimePlayer.active() || !DxSession.needsFrame()) return;
            Minecraft mc = Minecraft.getInstance();
            var window = mc.getWindow();
            if (com.muoniumplayer.core.cine.CineDirector.isActive()) DxSession.queueCine();
            DxSession.finishImmediateFrame(window.getWidth(), window.getHeight(), mc.getMainRenderTarget().frameBufferId);
        });
    }
}
