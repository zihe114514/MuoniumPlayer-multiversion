package com.muoniumplayer.live;

import java.io.*;
import java.lang.instrument.Instrumentation;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

/** JDK-only entry in the same artifact that Fabric and NeoForge discover at startup. */
public final class PlayerAgent {
    private static final String RESULT="muonium.loader.music.result.v1";
    private static final Set<String> LIBRARIES=Set.of("MuoniumIRC.jar","skija-shared-0.143.17.jar",
            "types-0.2.0.jar","core-3.5.3.jar","rhino-relocated-1.7.15.jar");
    private static PlayerLoader player;
    private static Class<?> entry;
    private static String activeBuild;
    private PlayerAgent(){}

    public static synchronized void agentmain(String args,Instrumentation vm) {
        String[] parts=args==null?new String[0]:args.split("\\|",-1);
        if(parts.length!=4 || !parts[0].matches("[a-f0-9-]{36}") ||
                !Set.of("open","stop","status").contains(parts[1]) ||
                !Set.of("fabric","neoforge").contains(parts[2]) || !parts[3].matches("[a-f0-9]{64}"))return;
        String status;
        try{status=control(vm,parts[1],parts[2],parts[3]);}
        catch(Exception|LinkageError problem){
            System.getLogger("MuoniumPlayer/Runtime").log(System.Logger.Level.ERROR,"Unable to start the 26.3 player",problem);
            status="failed";
        }
        System.setProperty(RESULT,parts[0]+"|"+status);
    }
    private static String control(Instrumentation vm,String action,String lane,String hash)throws Exception{
        Class<?> mc=null,window=null;
        for(Class<?> c:vm.getAllLoadedClasses()){
            String name=c.getName();
            if(name.equals("net.minecraft.client.Minecraft"))mc=c;
            if(name.equals("com.muoniumplayer.MuoniumPlayerClient") && c.getClassLoader()!=player)return "installed";
        }
        if(mc==null)return "not_ready";
        var host=mc.getClassLoader();
        var version=host.loadClass("net.minecraft.SharedConstants").getMethod("getCurrentVersion").invoke(null);
        if(!"26.3".equals(host.loadClass("net.minecraft.WorldVersion").getMethod("id").invoke(version)))return "wrong_version";
        boolean fabric=lane.equals("fabric");
        Class<?> mods=host.loadClass(fabric?"net.fabricmc.loader.api.FabricLoader":"net.neoforged.fml.ModList");
        Object list=mods.getMethod(fabric?"getInstance":"get").invoke(null);
        var loaded=mods.getMethod(fabric?"isModLoaded":"isLoaded",String.class);
        if(Boolean.TRUE.equals(loaded.invoke(list,"muonium")))return "installed";
        if(player==null && !action.equals("open"))return "stopped";
        if(activeBuild!=null && !activeBuild.equals(hash))return "restart_required";
        if(player==null){
            var device=host.loadClass("com.mojang.blaze3d.systems.RenderSystem").getMethod("tryGetDevice").invoke(null);
            if(device==null)return "not_ready";
            var info=host.loadClass("com.mojang.renderpearl.api.device.GpuDevice").getMethod("getDeviceInfo").invoke(device);
            String api=(String)info.getClass().getMethod("backendName").invoke(info);
            String type=switch(api.toLowerCase(Locale.ROOT)){
                case "opengl" -> "com.mojang.renderpearl.backend.opengl.GlSurface";
                case "vulkan" -> "com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface";
                default -> null;
            };
            if(type==null)return "unsupported_renderer";
            for(Class<?> c:vm.getAllLoadedClasses())if(c.getName().equals(type) && c.getClassLoader()==host)window=c;
            if(window==null)return "not_ready";
            if(fabric){
                try{host.loadClass("net.fabricmc.fabric.api.client.screen.v1.ScreenEvents");
                    host.loadClass("net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry");}
                catch(ClassNotFoundException absent){return "missing_api";}
            }
            Path archive=Path.of(PlayerAgent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if(!verified(archive,hash))return "restart_required";
            var urls=new ArrayList<URL>();
            urls.add(archive.toUri().toURL());
            Path libs=Path.of(System.getenv("LOCALAPPDATA"),"MuoniumPlayer","runtime","player",hash);
            Files.createDirectories(libs);
            if(Files.isSymbolicLink(libs))throw new IOException("Invalid library path");
            try(var zip=new ZipFile(archive.toFile())){
                String prefix=fabric?"META-INF/jars/":"META-INF/jarjar/";
                for(String lib:LIBRARIES){
                    if(zip.getEntry(prefix+lib)!=null)urls.add(library(zip,prefix+lib,libs.resolve(lib)));
                }
                // Skija uses the project's ordinary verified companion package for both entry modes.
            }
            var candidate=new PlayerLoader(urls.toArray(URL[]::new),host);
            try{
                entry=candidate.loadClass(fabric?"com.muoniumplayer.live.FabricLivePlayer":"com.muoniumplayer.live.NeoForgeLivePlayer");
                var events=candidate.loadClass("com.muoniumplayer.compat.mc.RuntimePlayer");
                WindowEvents.register(vm,window,events,libs,fabric?entry:null);
                player=candidate;
                activeBuild=hash;
                System.setProperty("muonium.loader.activeBuild",hash);
            }finally{if(player==null)candidate.close();}
        }
        var task=(CompletableFuture<?>)entry.getMethod("control",String.class).invoke(null,action);
        return (String)task.get(40,TimeUnit.SECONDS);
    }

    private static URL library(ZipFile zip,String key,Path file)throws Exception{
        var item=zip.getEntry(key);
        if(item==null || item.getSize()<1 || item.getSize()>24L*1024*1024)throw new IOException("Invalid embedded component "+key);
        byte[] bytes;
        try(var input=zip.getInputStream(item)){bytes=input.readNBytes((int)item.getSize()+1);}
        if(bytes.length!=item.getSize())throw new IOException("Truncated "+key);
        String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(!verified(file,digest)){
            var tmp=Files.createTempFile(file.getParent(),"component-",".part");
            try{
                Files.write(tmp,bytes);
                Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(tmp);}
        }
        return file.toUri().toURL();
    }
    private static boolean verified(Path file,String expected)throws Exception{
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))return false;
        var digest=MessageDigest.getInstance("SHA-256");
        try(var in=Files.newInputStream(file)){
            byte[] block=new byte[65536];
            for(int n;(n=in.read(block))>0;)digest.update(block,0,n);
        }
        return HexFormat.of().formatHex(digest.digest()).equals(expected);
    }

    /** Player-owned packages come from the mod. Minecraft, loader and LWJGL types must belong to the game. */
    private static final class PlayerLoader extends URLClassLoader {
        PlayerLoader(URL[] urls,ClassLoader parent){super("MuoniumPlayer-26.3",urls,parent);}
        @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
            if(!name.startsWith("com.muoniumplayer.")&&!name.startsWith("repackage.")&&!name.startsWith("io.github.humbleui."))
                return super.loadClass(name,resolve);
            synchronized(getClassLoadingLock(name)){
                Class<?> type=findLoadedClass(name);
                if(type==null)type=findClass(name);
                if(resolve)resolveClass(type);
                return type;
            }
        }
    }
}
