package com.muoniumplayer.compat.mc;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.minecraft.client.Minecraft;

/** Per-session handles for the optional IRC library embedded in this exact main JAR. */
public final class RuntimeChat {
    private static final System.Logger LOG=System.getLogger("MuoniumPlayer/Chat");
    private static MethodHandle bind,notice,foreground,cleanup,reset;
    private static Object connection;
    private static boolean active;
    private RuntimeChat(){}

    public static void relay(Class<?> bridge)throws ReflectiveOperationException{
        bind=MethodHandles.publicLookup().findStatic(bridge,"bindChat",
                MethodType.methodType(void.class,MethodHandle[].class));
    }
    static void start(Class<?> client)throws Throwable{
        var lookup=MethodHandles.publicLookup();
        var empty=MethodType.methodType(void.class);
        var flag=MethodType.methodType(boolean.class);
        com.muoniumplayer.core.ncm.youtube.RuntimePlaylistAccess.connect(client);
        var handles=new MethodHandle[5];
        String version=com.muoniumplayer.MuoniumPlayerClient.MC_VERSION;
        if(!version.equals("1.21.1") && !version.equals("1.20.1")){
            var tail=Class.forName("com.muoniumplayer.irc.atomchat.render.FrameTail",false,client.getClassLoader());
            handles[0]=lookup.findStatic(tail,"begin",empty);
            handles[1]=lookup.findStatic(tail,"finish",empty);
            handles[3]=lookup.findStatic(tail,"hasLayers",flag);
            handles[4]=lookup.findStatic(client,"runtimeLayer",MethodType.methodType(boolean.class,Object.class,boolean.class));
            cleanup=lookup.findStatic(tail,"close",empty);
        }
        handles[2]=lookup.findStatic(RuntimeChat.class,"chatOpen",flag);
        foreground=lookup.findStatic(client,"runtimeOwnsForeground",flag);
        notice=lookup.findStatic(client,"runtimeHud",MethodType.methodType(void.class,Object.class));
        reset=lookup.findStatic(client,"runtimeDisconnect",empty);
        connection=Minecraft.getInstance().getConnection();
        active=true;
        bind.invokeExact(handles);
    }
    static void stop()throws Throwable{
        boolean wasActive=active;
        active=false;
        connection=null;
        if(bind!=null)bind.invokeExact((MethodHandle[])null);
        if(wasActive&&cleanup!=null)cleanup.invokeExact();
    }
    public static boolean chatOpen(){
        if(!RuntimePlayer.active()||!active)return false;
        var current=RuntimeHost.screen(Minecraft.getInstance());
        return current!=null && current.getClass().getClassLoader()==RuntimeChat.class.getClassLoader()
                && current.getClass().getName().equals("com.muoniumplayer.irc.atomchat.screen.AtomChatScreen");
    }
    static boolean foreground(){
        if(!active)return false;
        try{return (boolean)foreground.invokeExact();}
        catch(Throwable failure){throw new IllegalStateException("Cannot determine IRC foreground",failure);}
    }
    static void hud(Object graphics) {
        if(!active)return;
        try{notice.invokeExact(graphics);}
        catch(Throwable problem){
            LOG.log(System.Logger.Level.ERROR,"IRC notification surface failed",problem);
            throw new IllegalStateException("IRC notification surface failed",problem);
        }
    }
    static void network(Minecraft mc)throws Throwable{
        var next=mc.getConnection();
        if(connection!=null && connection!=next) {
            if(active)reset.invokeExact();
            com.muoniumplayer.party.MpPartyClient.onDisconnect();
            com.muoniumplayer.core.lyrics3d.WorldLyricsState.get().releaseSession();
        }
        connection=next;
    }
}
