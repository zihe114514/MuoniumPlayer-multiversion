package com.muoniumplayer.live;

import com.muoniumplayer.compat.mc.RuntimePlayer;
import com.muoniumplayer.compat.mc.RuntimeHost;
import com.muoniumplayer.compat.mc.WorldLyricsBridge;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import java.util.concurrent.CompletableFuture;

/** Activated only by the explicit temporary-player entry after normal client startup. */
public final class FabricLivePlayer {
    private FabricLivePlayer() {}

    /** Only the package-local window callback is registered with the Fabric launcher's class path. */
    public static Class<?> registerWindowEvents(java.nio.file.Path relay) throws ClassNotFoundException {
        var launcher=net.fabricmc.loader.impl.launch.FabricLauncherBase.getLauncher();
        String type="com.muoniumplayer.live.WindowEvents$Dispatch";
        launcher.addToClassPath(relay,type);
        return Class.forName(type,true,launcher.getTargetClassLoader());
    }
    public static String prepare(java.lang.instrument.Instrumentation vm,java.nio.file.Path cache,
                                 Class<?> game,String mc)throws Exception {
        var loader=FabricLoader.getInstance();
        if(loader.isModLoaded("muonium"))return "installed";
        if(!loader.isModLoaded("fabric-screen-api-v1") || !loader.isModLoaded("fabric-rendering-v1") ||
                !loader.isModLoaded("fabric-lifecycle-events-v1") || !loader.isModLoaded("fabric-networking-api-v1"))return "missing_api";
        return RuntimePlayer.prepare(vm,cache,game,mc,FabricLivePlayer.class,RuntimeHost.worldEvents(true));
    }

    public static CompletableFuture<String> control(String command){
        var loader=FabricLoader.getInstance();
        String version=loader.getModContainer("fabricloader").orElseThrow().getMetadata().getVersion().getFriendlyString();
        return RuntimePlayer.control(command,"fabric",version,loader.getConfigDir(),loader::isModLoaded,
                ()->{
            WorldLyricsBridge.install();
            net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(
                    context -> RuntimeHost.collect(context.submitNodeCollector()));
            ClientTickEvents.END_CLIENT_TICK.register(RuntimePlayer::tick);
            com.muoniumplayer.party.net.MpNetFabric.prepareSession();
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(
                    com.muoniumplayer.compat.mc.RuntimeParty::serverTick);
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(
                    com.muoniumplayer.compat.mc.RuntimeParty::serverStopped);
            ClientLifecycleEvents.CLIENT_STOPPING.register(RuntimePlayer::shutdown);
            ScreenEvents.AFTER_INIT.register((mc,screen,width,height)->{
                RuntimePlayer.announcement(screen,
                        button->net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen).add(button),
                        button->net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen).remove(button));
                if(RuntimePlayer.active()) ScreenEvents.afterExtract(screen).register(
                        (current,graphics,x,y,delta)->RuntimePlayer.screen(current,graphics));
            });
            // The player's HUD follows Gui.extractRenderState, including cached-vanilla frames.
            HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("muonium","runtime_hud"),(graphics,delta)->{
                RuntimePlayer.hudLayer(graphics);
            });
        });
    }
}
