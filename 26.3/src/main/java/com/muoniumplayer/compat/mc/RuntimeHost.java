package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.backend.api.CommandEncoderBackend;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.opengl.GlSurface;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.muoniumplayer.compat.vulkan.SkijaVulkanLayer;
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

/** Minecraft 26.3: the same callbacks as this tree's GlSurfaceMixin and VulkanSurfaceMixin. */
public final class RuntimeHost {
    private static SkijaVulkanLayer vulkan;
    private RuntimeHost() {}

    /** The same main target and same compositor are used by both player entries. */
    public static void beforeGeneratedFrames(com.mojang.blaze3d.pipeline.RenderTarget target) {
        GgtuFrame.useWindow();
        var window = Minecraft.getInstance().getWindow();
        if (target.width != window.getWidth() || target.height != window.getHeight()
                || target.width <= 0 || target.height <= 0) return;
        if (target.getColorTexture() instanceof com.mojang.renderpearl.backend.opengl.GlTexture color) {
            GgtuFrame.compositeGl(color.glId(), SkijaHost::compositeFrame);
        } else if (target.getColorTextureView() != null) {
            SkijaVulkanLayer.beforeGeneration(target.getColorTextureView());
        }
    }
    public static com.muoniumplayer.live.WorldEvents worldEvents(boolean fabric) {
        RuntimeAssets.onPipelineChange(RuntimeHost::trailPipeline);
        RuntimeAssets.onClientReload(RuntimePipelines::reload);
        return com.muoniumplayer.live.WorldEvents.submits("()V", "render",
                "(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Z"
                + "Lnet/minecraft/client/renderer/state/level/CameraRenderState;"
                + "Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Lorg/joml/Vector4f;ZZ)V",
                net.minecraft.client.renderer.ProjectionMatrixBuffer.class,
                com.mojang.renderpearl.api.buffers.GpuBufferSlice.class,
                WorldLyricsHudDraw::noteRuntimeLevelProjection, WorldLyricsHudDraw::worldRenderDraw,
                fabric ? () -> LyricOnTopSubmitter.submittedThisFrame : null);
    }

    public static void collect(net.minecraft.client.renderer.SubmitNodeCollector collector) {
        if (!RuntimePlayer.active()) return;
        WorldLyricsBridge.collectWorldLyrics(collector);
        SpeakerRenderBridge.collect(collector);
    }

    // Both loader registrations end up in this game's optional pipeline table. Only the
    // player's own entry participates in its reload. Never replace a foreign pipeline.
    @SuppressWarnings("unchecked")
    private static void trailPipeline(boolean enabled) {
        var trail=com.muoniumplayer.compat.vulkan.VulkanLyricCanvas.trailPipeline();
        try {
            var field=net.minecraft.client.renderer.RenderPipelines.class.getDeclaredField("OPTIONAL_PIPELINES_BY_LOCATION");
            if (!field.trySetAccessible()) throw new IllegalAccessException(field.getName());
            var pipelines=(java.util.Map<net.minecraft.resources.Identifier,
                    com.mojang.renderpearl.api.pipeline.RenderPipeline>)field.get(null);
            if (enabled) {
                var existing=pipelines.putIfAbsent(trail.getLocation(),trail);
                if (existing!=null && existing!=trail) throw new IllegalStateException("Lyric pipeline is already owned");
            } else pipelines.remove(trail.getLocation(),trail);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot update the world lyric pipeline",failure);
        }
    }

    private static Class<?> hudManager;
    public static void hudManager(Class<?> type){hudManager=type;}
    public static com.muoniumplayer.live.ChatEvents chatEvents() {
        return new com.muoniumplayer.live.ChatEvents("26.3",
                net.minecraft.client.gui.GuiGraphicsExtractor.class,
                net.minecraft.client.DeltaTracker.class,net.minecraft.client.gui.render.GuiRenderer.class,
                com.mojang.renderpearl.api.buffers.GpuBufferSlice.class,null,null)
                .withItemAtlas(net.minecraft.client.gui.render.GuiItemAtlas.class);
    }
    public static com.muoniumplayer.live.EntityEvents entityEvents() {
        return com.muoniumplayer.live.EntityEvents.extracted(
                net.minecraft.client.renderer.entity.state.EntityRenderState.class,
                net.minecraft.client.renderer.state.level.CameraRenderState.class,
                net.minecraft.client.renderer.SubmitNodeCollector.class);
    }
    /** Used both by the startup Mixin and the current-session render event. */
    public static void animateEntity(net.minecraft.world.entity.Entity entity,Object model) {
        if (!(model instanceof net.minecraft.client.renderer.entity.state.LivingEntityRenderState state)) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean isSelf = entity == mc.player;
        boolean isPlayer = entity instanceof net.minecraft.world.entity.player.Player;
        if (com.muoniumplayer.core.ncm.music.MusicSpin.headShakeActiveFor(isSelf, isPlayer)) {
            float[] head = com.muoniumplayer.core.ncm.music.MusicSpin.headDeltas();
            state.yRot += head[0];
            state.xRot += head[1];
        }
        float angle = com.muoniumplayer.core.ncm.music.MusicSpin.entityAngleDegrees(isSelf, isPlayer, true,
                entity.getYRot());
        if (angle == 0f) {
            return;
        }
        // yRot 存的是「头相对身体的差」，加在 bodyRot 上头会跟着身体一起转；
        // 差值不变，头身关系保持原样。
        state.bodyRot += angle;
    }

    public static com.muoniumplayer.live.CameraEvents cameraEvents() {
        return new com.muoniumplayer.live.CameraEvents(null,false,
                net.minecraft.client.gui.Hud.class,net.minecraft.client.gui.GuiGraphicsExtractor.class,
                net.minecraft.client.DeltaTracker.class,
                canceled -> com.muoniumplayer.MuoniumPlayerClient.getInstance().setHudLayersCanceled(canceled),hudManager);
    }
    static net.minecraft.world.entity.Entity viewEntity(net.minecraft.client.Camera camera){return camera.entity();}
    static net.minecraft.world.phys.Vec3 eye(net.minecraft.client.Camera camera){return camera.position();}
    static double feet(net.minecraft.client.player.LocalPlayer player,float partial){
        return player.getY();
    }
    static void deferCinematic(Runnable overlay){SkijaHost.deferPostCompositeCineOverlay(overlay);}

    static void layerNotice(Object graphics,boolean screen) {
        com.muoniumplayer.MuoniumPlayerClient.getInstance().onRenderLayerNotice(
                (net.minecraft.client.gui.GuiGraphicsExtractor)graphics,screen);
    }
    static void initializeForSession(java.util.function.Predicate<String> mods) {
        com.muoniumplayer.MuoniumPlayerClient.setDeferQuickPlay(mods.test("gnetum"));
        com.muoniumplayer.render.skija.StartupRecovery.initialize(mods.test("muoniumconfigv1"));
    }
    public static com.muoniumplayer.live.ControlEvents controls() {
        return new com.muoniumplayer.live.ControlEvents(
                net.minecraft.client.gui.screens.options.controls.KeyBindsScreen.class,
                net.minecraft.client.gui.screens.options.controls.KeyBindsList.class,
                net.minecraft.client.input.KeyEvent.class,net.minecraft.client.input.MouseButtonInfo.class,true);
    }
    static Object chatCategory() {
        return net.minecraft.client.KeyMapping.Category.register(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("muonium","irc"));
    }
    static boolean typing(Screen screen) {
        return screen!=null && screen.isInputCaptured();
    }
    static int keyCode(int raw,Object event) {
        return ((net.minecraft.client.input.KeyEvent)event).key();
    }
    static String bindingName(int raw,int scan,Object event) {
        return com.mojang.blaze3d.platform.InputConstants.getKey((net.minecraft.client.input.KeyEvent)event).getName();
    }
    static int buttonCode(int raw,Object event) {
        return event==null?-1:((net.minecraft.client.input.MouseButtonInfo)event).button();
    }
    static int mouseButton(int code,int action) {
        int button=com.muoniumplayer.compat.lwjgl2.Mouse.fromSdlButton(code);
        com.muoniumplayer.compat.lwjgl2.Mouse.setButtonPressed(button,action==1);
        return button;
    }
    static void resetMouse(){com.muoniumplayer.compat.lwjgl2.Mouse.resetSessionInput();}

    public static String packMethod(){
        return "openAllSelected";
    }
    static PackResources resourcePack(String id,java.nio.file.Path root){
        var info=new net.minecraft.server.packs.PackLocationInfo(id,net.minecraft.network.chat.Component.literal("MuoniumPlayer"),
                net.minecraft.server.packs.repository.PackSource.BUILT_IN,java.util.Optional.empty());
        return new PathPackResources(info,root);
    }
    public static String version(){return SharedConstants.getCurrentVersion().id();}
    public static boolean ready(Minecraft mc){return mc.isGameLoadFinished() && RenderSystem.tryGetDevice()!=null;}
    public static Screen screen(Minecraft mc){return mc.gui.screen();}
    public static void show(Minecraft mc,Screen screen){mc.gui.setScreen(screen);}
    public static List<Site> sites(){
        String name=RenderSystem.getDevice().getDeviceInfo().backendName();
        if("OpenGL".equalsIgnoreCase(name))return List.of(Site.gl(GlSurface.class));
        if("Vulkan".equalsIgnoreCase(name))return List.of(
                Site.vulkan(VulkanGpuSurface.class,VulkanDevice.class,"device",CommandEncoderBackend.class,GpuTextureView.class));
        return List.of();
    }
    public static void glPresent(){
        if(!RuntimePlayer.active() || GgtuFrame.handled())return;
        try{
            boolean ready=SkijaHost.hasPlayerFrame();
            SkijaHost.compositeFrame();
            if(ready)RuntimePlayer.submitted();
        }catch(Throwable error){RuntimePlayer.renderFailed(error);}
    }
    public static void vkBlit(Object device,Object encoder,Object color){
        if(!RuntimePlayer.active() || GgtuFrame.handled())return;
        try{
            if(vulkan==null)vulkan=new SkijaVulkanLayer((VulkanDevice)device);
            boolean ready=SkijaHost.hasPlayerFrame();
            vulkan.renderUi((VulkanCommandEncoder)encoder,(GpuTextureView)color);
            if(ready)RuntimePlayer.submitted();
        }catch(Throwable error){RuntimePlayer.renderFailed(error);}
    }
    public static void afterPresent(){
        if(!RuntimePlayer.active())return;
        try{
            if(vulkan!=null){if(!GgtuFrame.handled())vulkan.afterPresent();}
            else DxSession.afterSwap();
        }catch(Throwable error){RuntimePlayer.renderFailed(error);}
    }
    static void closeWindow(){
        if(vulkan!=null){GgtuFrame.useWindow();vulkan.close();vulkan=null;}
        else SkijaHost.shutdown();
    }
}
