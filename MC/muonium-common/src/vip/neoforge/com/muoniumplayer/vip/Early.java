package com.muoniumplayer.vip;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.common.Mod;


public final class Early {
    private Early(){}
    public static void start(){
        if(FMLEnvironment.getDist()!=Dist.CLIENT)return;
        try{
            var registry=ModList.get();
            boolean first=registry.getModContainerById("muonium_updater").isPresent();
            var mod=registry.getModContainerById(first?"muonium_updater":"muonium").orElseThrow().getModInfo();
            if(!Target.MC.equals(registry.getModContainerById("minecraft").orElseThrow().getModInfo().getVersion().toString()))return;
            Bootstrap.start(FMLPaths.GAMEDIR.get(),mod.getOwningFile().getFile().getFilePath(),first,
                mod.getVersion().toString(),first && registry.getModContainerById("muonium").isPresent());
        }catch(Exception | LinkageError e){Bootstrap.unavailable(e);}
    }
}
