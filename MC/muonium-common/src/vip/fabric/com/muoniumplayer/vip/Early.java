package com.muoniumplayer.vip;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import net.fabricmc.loader.api.metadata.ModOrigin;
import java.io.IOException;

public final class Early implements PreLaunchEntrypoint {
    @Override public void onPreLaunch(){
        var fabric=FabricLoader.getInstance();
        if(fabric.getEnvironmentType()!=EnvType.CLIENT || fabric.isDevelopmentEnvironment())return;
        try{
            if(!Target.MC.equals(fabric.getModContainer("minecraft").orElseThrow().getMetadata().getVersion().getFriendlyString()))return;
            boolean first=fabric.getModContainer("muonium_updater").isPresent();
            var mod=fabric.getModContainer(first?"muonium_updater":"muonium").orElseThrow();
            var origin=mod.getOrigin();
            if(origin.getKind()!=ModOrigin.Kind.PATH || origin.getPaths().size()!=1)throw new IOException();
            Bootstrap.start(fabric.getGameDir(),origin.getPaths().get(0),first,mod.getMetadata().getVersion().getFriendlyString(),
                first && fabric.getModContainer("muonium").isPresent());
        }catch(Exception | LinkageError e){Bootstrap.unavailable(e);}
    }
}
