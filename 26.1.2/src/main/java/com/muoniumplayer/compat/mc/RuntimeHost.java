package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.Window;
import com.muoniumplayer.live.WindowEvents.Site;
import com.muoniumplayer.render.skija.DxSession;
import com.muoniumplayer.render.skija.GgtuFrame;
import com.muoniumplayer.render.skija.SkijaHost;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackRepository;

/** Minecraft 26.1.2. Only the main target's ()V blit is a presentation event. */
public final class RuntimeHost {
    private RuntimeHost() {}
    public static com.muoniumplayer.live.WorldEvents worldEvents(boolean fabric) {
        return com.muoniumplayer.live.WorldEvents.submits("(Lnet/minecraft/client/DeltaTracker;)V", "renderLevel",
                "(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lnet/minecraft/client/DeltaTracker;Z"
                + "Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lorg/joml/Matrix4fc;"
                + "Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;Z"
                + "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;)V",
                net.minecraft.client.renderer.ProjectionMatrixBuffer.class,
                com.mojang.blaze3d.buffers.GpuBufferSlice.class,
                WorldLyricsHudDraw::noteRuntimeLevelProjection, WorldLyricsHudDraw::worldRenderDraw,
                null);
    }

    public static void collect(net.minecraft.client.renderer.SubmitNodeCollector collector) {
        if (!RuntimePlayer.active()) return;
        WorldLyricsBridge.worldRenderCollect(collector);
        SpeakerRenderBridge.collect(collector);
    }

    public static String packMethod(){
        return "openAllSelected";
    }
    static PackResources resourcePack(String id,java.nio.file.Path root){
        var info=new net.minecraft.server.packs.PackLocationInfo(id,net.minecraft.network.chat.Component.literal("MuoniumPlayer"),
                net.minecraft.server.packs.repository.PackSource.BUILT_IN,java.util.Optional.empty());
        return new PathPackResources(info,root);
    }
    public static String version(){return SharedConstants.getCurrentVersion().id();}
    public static boolean ready(Minecraft mc){
        return mc.isGameLoadFinished() && com.mojang.blaze3d.systems.RenderSystem.tryGetDevice()!=null;
    }
    public static Screen screen(Minecraft mc){return mc.screen;}
    public static void show(Minecraft mc,Screen screen){mc.setScreen(screen);}

    public static List<Site> sites(){
        // Match the stock 26.1.2 host's backend requirement before registering callbacks.
        var device=com.mojang.blaze3d.systems.RenderSystem.tryGetDevice();
        if(device==null || !"OpenGL".equalsIgnoreCase(device.getBackendName()))return List.of();
        return List.of(Site.blit(RenderTarget.class,"blitToScreen",false),Site.window(Window.class));
    }
    public static void afterBlit(Object target,int width,int height){
        if(!RuntimePlayer.active() || GgtuFrame.handled())return;
        try{
            Minecraft mc=Minecraft.getInstance();
            if(mc==null || target!=mc.getMainRenderTarget())return;
            boolean ready=SkijaHost.hasPlayerFrame();
            SkijaHost.compositeFrame();
            DxSession.afterSwap();
            if(ready)RuntimePlayer.submitted();
        }catch(Throwable failure){RuntimePlayer.renderFailed(failure);}
    }
    static void closeWindow(){SkijaHost.shutdown();}
}
