package com.muoniumplayer.live;

import com.muoniumplayer.compat.mc.RuntimePlayer;
import com.muoniumplayer.compat.mc.RuntimeAssets;
import com.muoniumplayer.compat.mc.WorldLyricsBridge;
import com.muoniumplayer.compat.mc.WorldBillboard;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.loader.api.FabricLoader;
import java.util.concurrent.CompletableFuture;

/** Activated only by the explicit temporary-player entry after normal client startup. */
public final class FabricLivePlayer {
    private FabricLivePlayer() {}
    private static boolean shaderCallback;
    private static void onReload(boolean enabled) {
        if (!enabled) WorldBillboard.setSonnetShader(null);
        if (!enabled || shaderCallback) return;
        net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback.EVENT.register(context -> {
            if (RuntimeAssets.mounted()) com.muoniumplayer.MuoniumPlayerMod.registerSonnet(context);
        });
        shaderCallback=true;
    }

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
        com.muoniumplayer.compat.mc.RuntimeCamera.registerLevelRotation((view,pose)->
                ((com.mojang.blaze3d.vertex.PoseStack)view).mulPose(
                        com.mojang.math.Axis.ZP.rotationDegrees(-pose.rollDeg())));
        RuntimeAssets.onPipelineChange(FabricLivePlayer::onReload);
        boolean intermediary=net.minecraft.client.renderer.LevelRenderer.class.getName().equals("net.minecraft.class_761");
        String args=java.lang.invoke.MethodType.methodType(void.class,
                com.mojang.blaze3d.vertex.PoseStack.class,float.class,long.class,boolean.class,
                net.minecraft.client.Camera.class,net.minecraft.client.renderer.GameRenderer.class,
                net.minecraft.client.renderer.LightTexture.class,org.joml.Matrix4f.class).toMethodDescriptorString();
        return RuntimePlayer.prepare(vm,cache,game,mc,FabricLivePlayer.class,
                WorldEvents.tail(intermediary ? "method_22710" : "renderLevel",args,WorldLyricsBridge::worldRenderEnd));
    }

    public static CompletableFuture<String> control(String command){
        var loader=FabricLoader.getInstance();
        String version=loader.getModContainer("fabricloader").orElseThrow().getMetadata().getVersion().getFriendlyString();
        return RuntimePlayer.control(command,"fabric",version,loader.getConfigDir(),loader::isModLoaded,
                ()->{
            WorldLyricsBridge.install();
            WorldRenderEvents.LAST.register(context -> {
                if(!RuntimePlayer.active())return;
                com.muoniumplayer.compat.mc.SpeakerRenderBridge.render();
            });
            ClientTickEvents.END_CLIENT_TICK.register(RuntimePlayer::tick);
            com.muoniumplayer.party.net.MpNetFabric.prepareSession();
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(
                    com.muoniumplayer.compat.mc.RuntimeParty::serverTick);
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(
                    com.muoniumplayer.compat.mc.RuntimeParty::serverStopped);
            ClientLifecycleEvents.CLIENT_STOPPING.register(RuntimePlayer::shutdown);
            ScreenEvents.AFTER_INIT.register((mc,screen,width,height)->{
                RuntimePlayer.announcement(screen,
                        button->net.fabricmc.fabric.api.client.screen.v1.Screens.getButtons(screen).add(button),
                        button->net.fabricmc.fabric.api.client.screen.v1.Screens.getButtons(screen).remove(button));
                if(RuntimePlayer.active()) ScreenEvents.afterRender(screen).register(
                        (current,graphics,x,y,delta)->RuntimePlayer.screen(current,graphics));
            });
            HudRenderCallback.EVENT.register((graphics,partial)->{
                if(RuntimePlayer.active())WorldLyricsBridge.hudPhaseDraw();
                RuntimePlayer.hudLayer(graphics);
            });
        });
    }
}
