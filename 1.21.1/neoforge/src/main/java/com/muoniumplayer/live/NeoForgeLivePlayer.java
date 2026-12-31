package com.muoniumplayer.live;

import com.muoniumplayer.compat.mc.RuntimePlayer;
import com.muoniumplayer.compat.mc.WorldLyricsBridge;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import java.util.concurrent.CompletableFuture;

/** Uses the running client event bus only. Does not replay mod construction events. */
public final class NeoForgeLivePlayer {
    private NeoForgeLivePlayer() {}
    public static String prepare(java.lang.instrument.Instrumentation vm,java.nio.file.Path cache,
                                 Class<?> game,String mc)throws Exception {
        if(ModList.get().isLoaded("muonium"))return "installed";
        com.muoniumplayer.compat.mc.RuntimeAssets.onPipelineChange(enabled->{
            if(!enabled)com.muoniumplayer.compat.mc.WorldBillboard.setSonnetShader(null);
        });
        String shaderName="reloadShaders";
        return RuntimePlayer.prepare(vm,cache,game,mc,null,
                WorldEvents.shaders(shaderName,RegisterShadersEvent.class,
                        event -> com.muoniumplayer.loader.neoforge.MuoniumPlayerNeoForge.registerSonnet((RegisterShadersEvent)event)));
    }

    public static CompletableFuture<String> control(String command){
        var mods=ModList.get();
        String version=mods.getModContainerById("neoforge").orElseThrow().getModInfo().getVersion().toString();
        return RuntimePlayer.control(command,"neoforge",version,FMLPaths.CONFIGDIR.get(),mods::isLoaded,
                ()->{
            WorldLyricsBridge.install();
            var bus=NeoForge.EVENT_BUS;
            com.muoniumplayer.party.net.MpNetNeoForge.prepareSession();
            bus.addListener(net.neoforged.neoforge.event.tick.ServerTickEvent.Post.class,
                    event -> com.muoniumplayer.compat.mc.RuntimeParty.serverTick(event.getServer()));
            bus.addListener(net.neoforged.neoforge.event.server.ServerStoppedEvent.class,
                    event -> com.muoniumplayer.compat.mc.RuntimeParty.serverStopped(event.getServer()));
            bus.addListener(RenderGuiEvent.Pre.class,event->{
                if(RuntimePlayer.active())WorldLyricsBridge.hudPhaseDraw();
            });
            bus.addListener(RenderLevelStageEvent.class,event->{
                if(!RuntimePlayer.active() || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL)return;
                WorldLyricsBridge.worldRenderEnd();
                com.muoniumplayer.compat.mc.SpeakerRenderBridge.render(true);
            });
            bus.addListener(ClientTickEvent.Post.class,e->RuntimePlayer.tick(Minecraft.getInstance()));
            bus.addListener(ScreenEvent.Init.Post.class,
                    e->RuntimePlayer.announcement(e.getScreen(),e::addListener,e::removeListener));
            bus.addListener(ScreenEvent.Render.Post.class,e->RuntimePlayer.screen(e.getScreen(),e.getGuiGraphics()));
            bus.addListener(RenderGuiEvent.Post.class,e->RuntimePlayer.hudLayer(e.getGuiGraphics()));
        });
    }
}
