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

/** Minecraft 1.20.1. Only the main target's (II)V blit is a presentation event. */
public final class RuntimeHost {
    private RuntimeHost() {}

    /** The same main target and same compositor are used by both player entries. */
    public static void beforeGeneratedFrames(com.mojang.blaze3d.pipeline.RenderTarget target) {
        GgtuFrame.useWindow();
        var window = Minecraft.getInstance().getWindow();
        if (target.width != window.getWidth() || target.height != window.getHeight()
                || target.width <= 0 || target.height <= 0) return;
        if (target.frameBufferId <= 0) return;
        GgtuFrame.beforeGeneration(() -> {
            SkijaHost.drawPostCompositeCineOverlay();
            DxSession.finishImmediateFrame(target.width, target.height, target.frameBufferId);
        });
    }
    public static com.muoniumplayer.live.ChatEvents chatEvents() {
        return new com.muoniumplayer.live.ChatEvents("1.20.1",
                net.minecraft.client.gui.GuiGraphics.class,
                null,null,null,null,null);
    }
    public static com.muoniumplayer.live.EntityEvents entityEvents() {
        return com.muoniumplayer.live.EntityEvents.immediate(net.minecraft.client.model.EntityModel.class,
                net.minecraft.client.renderer.MultiBufferSource.class,(pose,entity)->pose.mulPose(
                        com.mojang.math.Axis.YP.rotationDegrees(
                                com.muoniumplayer.core.ncm.music.MusicSpin.entityModelAngle(
                                        entity==Minecraft.getInstance().player,entity.getYRot()))));
    }
    /** Used both by the startup Mixin and the current-session render event. */
    public static void animateEntity(net.minecraft.world.entity.Entity entity,Object model) {
        boolean isSelf = entity == Minecraft.getInstance().player;
        if (!com.muoniumplayer.core.ncm.music.MusicSpin.headShakeActiveFor(isSelf, entity instanceof net.minecraft.world.entity.player.Player)) {
            return;
        }
        if (!(model instanceof net.minecraft.client.model.HeadedModel headed)) {
            // 没头的生物（少数模型）不参与头部动作。
            return;
        }
        float[] head = com.muoniumplayer.core.ncm.music.MusicSpin.headDeltas();
        if (head[0] == 0f && head[1] == 0f) {
            return;
        }
        net.minecraft.client.model.geom.ModelPart headPart = headed.getHead();
        headPart.yRot += head[0] * ((float) Math.PI / 180F);
        headPart.xRot += head[1] * ((float) Math.PI / 180F);
    }

    public static com.muoniumplayer.live.CameraEvents cameraEvents() {
        return new com.muoniumplayer.live.CameraEvents(net.minecraft.world.level.BlockGetter.class,true,
                net.minecraft.client.renderer.GameRenderer.class,null,
                null,null,null);
    }
    static net.minecraft.world.entity.Entity viewEntity(net.minecraft.client.Camera camera){return camera.getEntity();}
    static net.minecraft.world.phys.Vec3 eye(net.minecraft.client.Camera camera){return camera.getPosition();}
    static double feet(net.minecraft.client.player.LocalPlayer player,float partial){
        return net.minecraft.util.Mth.lerp((double)partial,player.yo,player.getY());
    }
    static void deferCinematic(Runnable overlay){SkijaHost.deferPostCompositeCineOverlay(overlay);}

    static void layerNotice(Object graphics,boolean screen) {
        com.muoniumplayer.MuoniumPlayerClient.getInstance().onRenderLayerNotice(
                (net.minecraft.client.gui.GuiGraphics)graphics,screen);
    }
    static void initializeForSession(java.util.function.Predicate<String> mods) {
        com.muoniumplayer.render.skija.StartupRecovery.initialize(mods.test("muoniumconfigv1"));
    }
    public static com.muoniumplayer.live.ControlEvents controls() {
        return new com.muoniumplayer.live.ControlEvents(
                net.minecraft.client.gui.screens.controls.KeyBindsScreen.class,
                net.minecraft.client.gui.screens.controls.KeyBindsList.class,
                null,null,false);
    }
    static Object chatCategory() {
        return com.muoniumplayer.MuoniumPlayerClient.KEY_CATEGORY;
    }
    static boolean typing(Screen screen) {
        return screen!=null && screen.getFocused() instanceof net.minecraft.client.gui.components.EditBox input
                && input.canConsumeInput();
    }
    static int keyCode(int raw,Object event) {
        return raw;
    }
    static String bindingName(int raw,int scan,Object event) {
        return com.mojang.blaze3d.platform.InputConstants.getKey(raw,scan).getName();
    }
    static int buttonCode(int raw,Object event) {
        return raw;
    }
    static int mouseButton(int code,int action) {
        return code;
    }
    static void resetMouse(){com.muoniumplayer.compat.lwjgl2.Mouse.resetSessionInput();}

    public static String packMethod(){
        if(PackRepository.class.getName().equals("net.minecraft.class_3283"))return "method_29211";
        try{
            PackRepository.class.getMethod("openAllSelected");
            return "openAllSelected";
        }catch(NoSuchMethodException mapped){return "m_10525_";}
    }
    static PackResources resourcePack(String id,java.nio.file.Path root){
        return new PathPackResources(id,root,true);
    }
    public static String version(){return SharedConstants.getCurrentVersion().getId();}
    public static boolean ready(Minecraft mc){return mc.getWindow()!=null && mc.getMainRenderTarget()!=null && mc.getOverlay()==null;}
    public static Screen screen(Minecraft mc){return mc.screen;}
    public static void show(Minecraft mc,Screen screen){mc.setScreen(screen);}

    private static String blitName(){
        if(RenderTarget.class.getName().equals("net.minecraft.class_276"))return "method_1237";
        // The Forge development class retains Mojang names. The reobfuscated package uses SRG.
        try {
            RenderTarget.class.getMethod("blitToScreen",int.class,int.class);
            return "blitToScreen";
        } catch(NoSuchMethodException mapped) {
            return "m_83938_";
        }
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
            if(!SkijaHost.presentsDxBeforeBlit())DxSession.finishImmediateFrame(width,height,0);
            if(ready)RuntimePlayer.submitted();
        }catch(Throwable failure){RuntimePlayer.renderFailed(failure);}
    }
    static void closeWindow(){SkijaHost.shutdown();}
}
