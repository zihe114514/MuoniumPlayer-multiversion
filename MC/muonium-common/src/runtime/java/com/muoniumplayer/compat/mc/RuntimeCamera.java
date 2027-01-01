package com.muoniumplayer.compat.mc;

import com.muoniumplayer.core.cine.CineDirector;
import com.muoniumplayer.core.cine.CinePose;
import com.muoniumplayer.core.ncm.music.TransparentMode;
import java.lang.invoke.MethodHandle;
import java.util.function.BiConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;

/** The camera itself owns the protected setters. Its confirmed call site passes
 * them to the same director used by the startup Mixins, never to the desktop. */
public final class RuntimeCamera {
    private static Camera applying,applied;
    private static CinePose shot;
    private static BiConsumer<Object,CinePose> levelRotation;

    private RuntimeCamera() {}

    public static void registerLevelRotation(BiConsumer<Object,CinePose> action){levelRotation=action;}

    private static boolean local(Camera camera) {
        var player=Minecraft.getInstance().player;
        return player!=null && player.isAlive() && player==RuntimeHost.viewEntity(camera);
    }

    public static void adjustHeight(Object view,float partial,MethodHandle position)throws Throwable{
        if (!RuntimePlayer.active() || !TransparentMode.cameraFollows())return;
        var camera=(Camera)view;
        if(!local(camera) || Minecraft.getInstance().player.isSleeping())return;
        float scale=TransparentMode.heightScale();
        if(scale>=1f)return;
        var eye=RuntimeHost.eye(camera);
        double feet=RuntimeHost.feet(Minecraft.getInstance().player,partial);
        position.invokeExact(camera,eye.x,eye.y+(eye.y-feet)*(scale-1),eye.z);
    }

    public static void clear() { applying=null;applied=null;shot=null; }

    public static void pose(Object view,float partial,MethodHandle position,MethodHandle rotation)throws Throwable{
        if(!RuntimePlayer.active() || !CineDirector.isActive())return;
        var camera=(Camera)view;
        if(!local(camera))return;
        CinePose next=CineDirector.currentPose(partial);
        if(next==null)return;
        position.invokeExact(camera,next.x(),next.y(),next.z());
        applying=camera;
        shot=next;
        try{
            rotation.invokeExact(camera,next.yawDeg(),next.pitchDeg());
            applied=camera;
        }finally{applying=null;}
    }

    public static float roll(float vanilla,Object view,boolean degrees) {
        if(applying==null || applying!=view || shot==null || !Float.isFinite(shot.rollDeg()))return vanilla;
        return degrees?shot.rollDeg():-(float)Math.toRadians(shot.rollDeg());
    }

    public static void level(Object value) {
        if(!RuntimePlayer.active() || levelRotation==null || applied==null || shot==null
                || !CineDirector.isActive() || !local(applied))return;
        var mc=Minecraft.getInstance();
        if(mc.getCameraEntity()==mc.player)levelRotation.accept(value,shot);
    }

    public static float fov(float vanilla,float partial,boolean world) {
        return world && RuntimePlayer.active() && CineDirector.isActive()
                ? vanilla+CineDirector.fovOffsetDeg(partial):vanilla;
    }

    public static double wideFov(double vanilla,float partial,boolean world) {
        return world && RuntimePlayer.active() && CineDirector.isActive()
                ? vanilla+CineDirector.fovOffsetDeg(partial):vanilla;
    }

    public static void overlay() {
        if(!RuntimePlayer.active() || !CineDirector.isActive())return;
        var transition=CineDirector.cineOverlayRunnable();
        if(transition!=null)RuntimeHost.deferCinematic(transition);
    }
}
