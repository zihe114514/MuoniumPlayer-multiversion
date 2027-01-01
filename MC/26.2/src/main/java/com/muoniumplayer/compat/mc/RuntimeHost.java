package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.opengl.GlSurface;
import com.mojang.blaze3d.vulkan.VulkanGpuSurface;
import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import com.muoniumplayer.compat.vulkan.SkijaVulkanLayer;
import com.muoniumplayer.live.WindowEvents.Site;
import com.muoniumplayer.render.skija.DxSession;
import com.muoniumplayer.render.skija.GgtuFrame;
import com.muoniumplayer.render.skija.SkijaHost;
import java.util.List;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackRepository;

/** Minecraft 26.2: the same callbacks as this tree's GlSurfaceMixin and VulkanSurfaceMixin. */
public final class RuntimeHost {
    private static SkijaVulkanLayer vulkan;
    private RuntimeHost() {}

    /** The view belongs to one prepareChunkRenders invocation, including nested shadow passes. */
    public static final class SectionPass {
        private static final java.util.ArrayDeque<SectionPass> stack = new java.util.ArrayDeque<>();
        private static final boolean verify = Boolean.getBoolean("muonium.performance.verifySections");
        private static ChunkSectionLayer[] layers;
        private Matrix4f snapshot;
        private SectionPass() {}
        public static void begin() {
            if (com.muoniumplayer.live.TerrainEvents.active()) stack.push(new SectionPass());
        }
        public static Matrix4f view(Matrix4fc source) {
            var pass = stack.peek();
            if (pass == null) return new Matrix4f(source);
            if (pass.snapshot == null) pass.snapshot = new Matrix4f(source);
            else if (verify && !pass.snapshot.equals(new Matrix4f(source)))
                throw new IllegalStateException("View matrix changed during terrain extraction");
            return pass.snapshot;
        }
        public static ChunkSectionLayer[] layers(SectionMesh mesh) {
            if (stack.isEmpty()) return ChunkSectionLayer.values();
            if (layers == null) layers = ChunkSectionLayer.values();
            return layers;
        }
        public static SectionRenderDispatcher.RenderSectionBufferSlice slice(SectionRenderDispatcher dispatcher,
                SectionMesh mesh, ChunkSectionLayer layer, SectionMesh.SectionDraw draw) {
            if (!stack.isEmpty() && draw == null && dispatcher.getClass() == SectionRenderDispatcher.class) return null;
            return dispatcher.getRenderSectionSlice(mesh, layer);
        }
        public static void end() { if (!stack.isEmpty()) stack.pop(); }
        public static void release() { stack.clear(); layers = null; }
    }

    /** The same main target and same compositor are used by both player entries. */
    public static void beforeGeneratedFrames(com.mojang.blaze3d.pipeline.RenderTarget target) {
        GgtuFrame.useWindow();
        var window = Minecraft.getInstance().getWindow();
        if (target.width != window.getWidth() || target.height != window.getHeight()
                || target.width <= 0 || target.height <= 0) return;
        if (target.getColorTexture() instanceof com.mojang.blaze3d.opengl.GlTexture color) {
            GgtuFrame.compositeGl(color.glId(), SkijaHost::compositeFrame);
        } else if (target.getColorTextureView() != null) {
            SkijaVulkanLayer.beforeGeneration(target.getColorTextureView());
        }
    }
    public static com.muoniumplayer.live.WorldEvents worldEvents(boolean fabric) {
        return com.muoniumplayer.live.WorldEvents.submits("(Lnet/minecraft/client/DeltaTracker;)V", "render",
                "(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lnet/minecraft/client/DeltaTracker;Z"
                + "Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lorg/joml/Matrix4fc;"
                + "Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;Z)V",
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

    public static com.muoniumplayer.live.ChatEvents chatEvents() {
        return new com.muoniumplayer.live.ChatEvents("26.2",
                net.minecraft.client.gui.GuiGraphicsExtractor.class,
                net.minecraft.client.DeltaTracker.class,net.minecraft.client.gui.render.GuiRenderer.class,
                com.mojang.blaze3d.buffers.GpuBufferSlice.class,null,null);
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
                net.minecraft.client.DeltaTracker.class,null,null);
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
        com.muoniumplayer.render.skija.StartupRecovery.initialize(mods.test("muoniumconfigv1"));
    }
    public static com.muoniumplayer.live.ControlEvents controls() {
        return new com.muoniumplayer.live.ControlEvents(
                net.minecraft.client.gui.screens.options.controls.KeyBindsScreen.class,
                net.minecraft.client.gui.screens.options.controls.KeyBindsList.class,
                net.minecraft.client.input.KeyEvent.class,net.minecraft.client.input.MouseButtonInfo.class,false);
    }
    static Object chatCategory() {
        return net.minecraft.client.KeyMapping.Category.register(
                net.minecraft.resources.Identifier.fromNamespaceAndPath("muonium","irc"));
    }
    static boolean typing(Screen screen) {
        return screen!=null && screen.getFocused() instanceof net.minecraft.client.gui.components.EditBox input
                && input.canConsumeInput();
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
        return code;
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
