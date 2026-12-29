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

/** Minecraft 1.21.1. Only the main target's (II)V blit is a presentation event. */
public final class RuntimeHost {
    private RuntimeHost() {}
    public static String packMethod(){
        return PackRepository.class.getName().equals("net.minecraft.class_3283")?"method_29211":"openAllSelected";
    }
    static PackResources resourcePack(String id,java.nio.file.Path root){
        var info=new net.minecraft.server.packs.PackLocationInfo(id,net.minecraft.network.chat.Component.literal("MuoniumPlayer"),
                net.minecraft.server.packs.repository.PackSource.BUILT_IN,java.util.Optional.empty());
        return new PathPackResources(info,root);
    }
    public static String version(){return SharedConstants.getCurrentVersion().getId();}
    public static boolean ready(Minecraft mc){return mc.isGameLoadFinished();}
    public static Screen screen(Minecraft mc){return mc.screen;}
    public static void show(Minecraft mc,Screen screen){mc.setScreen(screen);}

    private static String blitName(){
        return RenderTarget.class.getName().equals("net.minecraft.class_276")?"method_1237":"blitToScreen";
    }
    public static List<Site> sites(){
        return List.of(Site.blit(RenderTarget.class,blitName(),true),Site.window(Window.class));
    }
    public static void afterBlit(Object target,int width,int height){
        if(!RuntimePlayer.active() || GgtuFrame.handled())return;
        try{
            Minecraft mc=Minecraft.getInstance();
            if(mc==null || target!=mc.getMainRenderTarget())return;
            boolean ready=SkijaHost.hasPlayerFrame();
            SkijaHost.drawPostCompositeCineOverlay();
            DxSession.finishImmediateFrame(width,height,0);
            if(ready)RuntimePlayer.submitted();
        }catch(Throwable failure){RuntimePlayer.renderFailed(failure);}
    }
    static void closeWindow(){SkijaHost.shutdown();}
}
