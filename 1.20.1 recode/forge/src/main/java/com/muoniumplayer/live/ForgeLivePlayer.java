package com.muoniumplayer.live;

import com.muoniumplayer.compat.mc.RuntimePlayer;
import com.muoniumplayer.compat.mc.WorldLyricsBridge;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RegisterShadersEvent;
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
        com.muoniumplayer.compat.mc.RuntimeAssets.onPipelineChange(enabled->{
            if(!enabled)com.muoniumplayer.compat.mc.WorldBillboard.setSonnetShader(null);
        });
        CameraEvents.cameraAngles(net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles.class);
        com.muoniumplayer.compat.mc.RuntimeCamera.registerLevelRotation((value,pose)->{
            var event=(net.minecraftforge.client.event.ViewportEvent.ComputeCameraAngles)value;
            event.setYaw(pose.yawDeg());
            event.setPitch(pose.pitchDeg());
            event.setRoll(-pose.rollDeg());
        });
        String shaderName="reloadShaders";
        try {
            net.minecraft.client.renderer.GameRenderer.class.getDeclaredMethod(shaderName,
                    net.minecraft.server.packs.resources.ResourceProvider.class);
        } catch(NoSuchMethodException mapped) {
            shaderName="m_172767_";
        }
        return RuntimePlayer.prepare(vm,cache,game,mc,null,
                WorldEvents.shaders(shaderName,RegisterShadersEvent.class,
                        event -> com.muoniumplayer.loader.forge.MuoniumPlayerForge.registerSonnet((RegisterShadersEvent)event)));
    }

    public static CompletableFuture<String> control(String command) {
        var mods = ModList.get();
        String version = mods.getModContainerById("forge").orElseThrow().getModInfo().getVersion().toString();
        return RuntimePlayer.control(command, "forge", version, FMLPaths.CONFIGDIR.get(), mods::isLoaded,
                ForgeLivePlayer::register);
    }

    private static void register() {
        com.muoniumplayer.render.skija.SkijaHost.usePreBlitDxPresentation();
        WorldLyricsBridge.install();
        var bus = MinecraftForge.EVENT_BUS;
        com.muoniumplayer.party.net.MpNetForge.prepareSession();
        bus.addListener(EventPriority.NORMAL, false, TickEvent.ServerTickEvent.class, event -> {
            if (event.phase==TickEvent.Phase.END) com.muoniumplayer.compat.mc.RuntimeParty.serverTick(event.getServer());
        });
        bus.addListener(EventPriority.NORMAL, false, net.minecraftforge.event.server.ServerStoppedEvent.class,
                event -> com.muoniumplayer.compat.mc.RuntimeParty.serverStopped(event.getServer()));
        bus.addListener(EventPriority.NORMAL, false, RenderGuiEvent.Pre.class, event->{
            if(RuntimePlayer.active())WorldLyricsBridge.hudPhaseDraw();
        });
        bus.addListener(EventPriority.NORMAL, false, RenderLevelStageEvent.class, event->{
            if(!RuntimePlayer.active() || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL)return;
            WorldLyricsBridge.worldRenderEnd();
            com.muoniumplayer.compat.mc.SpeakerRenderBridge.render();
        });
        bus.addListener(EventPriority.NORMAL, false, TickEvent.ClientTickEvent.class, e -> {
            if (e.phase == TickEvent.Phase.END) RuntimePlayer.tick(Minecraft.getInstance());
        });
        bus.addListener(EventPriority.NORMAL, false, ScreenEvent.Init.Post.class,
                e->RuntimePlayer.announcement(e.getScreen(),e::addListener,e::removeListener));
        bus.addListener(EventPriority.NORMAL, false, ScreenEvent.Render.Post.class,
                e -> RuntimePlayer.screen(e.getScreen(),e.getGuiGraphics()));
        bus.addListener(EventPriority.NORMAL, false, RenderGuiEvent.Post.class, e -> RuntimePlayer.hudLayer(e.getGuiGraphics()));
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
