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
import java.util.jar.JarFile;

/** JDK-only entry in the same artifact that the target mod loader discovers at startup. */
public final class PlayerAgentV2 {
    private static final String RESULT="muonium.loader.music.result.v1";
    private static final Set<String> LIBRARIES=Set.of("MuoniumIRC.jar","skija-shared-0.143.17.jar",
            "types-0.2.0.jar","core-3.5.3.jar","rhino-relocated-1.7.15.jar");
    private static PlayerLoader player;
    private static Class<?> entry;
    private static String activeBuild,assetBuild,activeGame,activeLane;
    private static Path codeArchive;
    private PlayerAgentV2(){}

    public static synchronized void agentmain(String args,Instrumentation vm) {
        String[] parts=args==null?new String[0]:args.split("\\|",-1);
        if(parts.length!=4 || !parts[0].matches("[a-f0-9-]{36}") ||
                !Set.of("open","stop","status").contains(parts[1]) ||
                !Set.of("fabric","neoforge","forge").contains(parts[2]) || !parts[3].matches("[a-f0-9]{64}"))return;
        String status;
        try{status=control(vm,parts[1],parts[2],parts[3]);}
        catch(Exception|LinkageError problem){
            System.getLogger("MuoniumPlayer/Runtime").log(System.Logger.Level.ERROR,"Unable to start MuoniumPlayer",problem);
            status="failed";
        }
        System.setProperty(RESULT,parts[0]+"|"+status);
    }
    private static String control(Instrumentation vm,String action,String lane,String hash)throws Exception{
        if(activeLane!=null && !activeLane.equals(lane))return "wrong_version";
        if(player==null && !action.equals("open"))return "stopped";
        Class<?> mc=null;
        for(Class<?> c:vm.getAllLoadedClasses()){
            String name=c.getName();
            if(name.equals("net.minecraft.client.Minecraft") ||
                    (lane.equals("fabric") && name.equals("net.minecraft.class_310")))mc=c;
        }
        if(mc==null || mc.getClassLoader()==null)return "not_ready";
        var host=mc.getClassLoader();
        if(player==null){
            // A running session keeps its original owner. A previous unsuccessful
            // V1 attempt may have loaded the old entry, but never claimed a session.
            if(!System.getProperty("muonium.loader.activeBuild","").isEmpty())return "session_conflict";
            for(Class<?> c:vm.getAllLoadedClasses())
                if(c.getName().equals("com.muoniumplayer.MuoniumPlayerClient") && c.getClassLoader()==host)return "installed";
            boolean fabric=lane.equals("fabric");
            // The VM can retain this entry after an unsuccessful activation. Resolve
            // the controller-approved content address, not the first attempt's name.
            Path archive=Path.of(PlayerAgentV2.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .resolveSibling(hash+".jar");
            if(!verified(archive,hash))return "unsupported_build";
            String platform=switch(lane){
                case "fabric" -> "com.muoniumplayer.live.FabricLivePlayer";
                case "forge" -> "com.muoniumplayer.live.ForgeLivePlayer";
                case "neoforge" -> "com.muoniumplayer.live.NeoForgeLivePlayer";
                default -> throw new IllegalArgumentException();
            };
            var urls=new ArrayList<URL>();
            urls.add(archive.toUri().toURL());
            Path libs=Path.of(System.getenv("LOCALAPPDATA"),"MuoniumPlayer","runtime","player",hash);
            Files.createDirectories(libs);
            if(!libs.isAbsolute()||!libs.normalize().equals(libs.toRealPath()))throw new IOException("Invalid library path");
            String mcVersion;
            try(var zip=new JarFile(archive.toFile())){
                var manifest=zip.getManifest().getMainAttributes();
                mcVersion=manifest.getValue("Muonium-Minecraft");
                if(mcVersion==null || mcVersion.equals("1.7.10") || !lane.equals(manifest.getValue("Muonium-Loader")) ||
                        !"2".equals(manifest.getValue("Muonium-Runtime")) ||
                        !PlayerAgentV2.class.getName().equals(manifest.getValue("Agent-Class")))return "wrong_version";
                String prefix=fabric?"META-INF/jars/":"META-INF/jarjar/";
                for(String lib:LIBRARIES){
                    if(zip.getEntry(prefix+lib)!=null)urls.add(library(zip,prefix+lib,libs.resolve(lib)));
                }
                // Skija uses the project's ordinary verified companion package for both entry modes.
            }
            var candidate=new PlayerLoader(urls.toArray(URL[]::new),host);
            try{
                // The exact compiled host verifies its game class, mappings, version and loader
                // before registering any callbacks. No game/loader types cross this JDK boundary.
                Class<?> adapter=candidate.loadClass(platform);
                String result;
                try {
                    result=(String)adapter.getMethod("prepare",Instrumentation.class,Path.class,Class.class,String.class)
                            .invoke(null,vm,libs,mc,mcVersion);
                }catch(NoClassDefFoundError missing){
                    return fabric && String.valueOf(missing.getMessage()).contains("fabric/api")?"missing_api":"wrong_namespace";
                }catch(java.lang.reflect.InvocationTargetException e){
                    if(e.getCause() instanceof NoClassDefFoundError missing){
                        if(fabric && String.valueOf(missing.getMessage()).contains("fabric/api"))return "missing_api";
                        if(String.valueOf(missing.getMessage()).startsWith("net/minecraft/"))return "wrong_namespace";
                    }
                    throw e;
                }
                if(!"ready".equals(result))return result;
                stage(candidate,archive,libs.resolve("MuoniumIRC.jar"),hash);
                entry=adapter;
                player=candidate;
                activeBuild=hash;
                codeArchive=archive;
                activeGame=mcVersion;
                activeLane=lane;
                System.setProperty("muonium.loader.activeBuild",hash);
            }finally{if(player==null)candidate.close();}
        }
        if(action.equals("open") && !hash.equals(assetBuild)){
            // An already loaded player remains the only code owner in this JVM.
            // Only open the signed replacement as a resource view for the same game/loader.
            Path next=codeArchive.resolveSibling(hash+".jar");
            if(!verified(next,hash))return "unsupported_build";
            try(var zip=new JarFile(next.toFile())){
                var header=zip.getManifest().getMainAttributes();
                if(!activeGame.equals(header.getValue("Muonium-Minecraft"))
                        || !lane.equals(header.getValue("Muonium-Loader"))
                        || !"1".equals(header.getValue("Muonium-Resource-API")))return "assets_incompatible";
                Path libs=Path.of(System.getenv("LOCALAPPDATA"),"MuoniumPlayer","runtime","player",hash);
                Files.createDirectories(libs);
                if(!libs.isAbsolute()||!libs.normalize().equals(libs.toRealPath()))throw new IOException("Invalid library path");
                Path irc=libs.resolve("MuoniumIRC.jar");
                String item=(lane.equals("fabric")?"META-INF/jars/":"META-INF/jarjar/")+"MuoniumIRC.jar";
                if(zip.getEntry(item)!=null)library(zip,item,irc);else irc=null;
                stage(player,next,irc,hash);
            }
        }
        var task=(CompletableFuture<?>)entry.getMethod("control",String.class).invoke(null,action);
        String result=(String)task.get(150,TimeUnit.SECONDS);
        return action.equals("open") && "opened".equals(result) && !hash.equals(activeBuild)?"assets_updated":result;
    }

    private static void stage(PlayerLoader loader,Path archive,Path irc,String digest)throws Exception{
        loader.loadClass("com.muoniumplayer.compat.mc.RuntimeAssets")
                .getMethod("stage",Path.class,Path.class,String.class)
                .invoke(null,archive,irc!=null && Files.isRegularFile(irc,LinkOption.NOFOLLOW_LINKS)?irc:null,digest);
        assetBuild=digest;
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
        PlayerLoader(URL[] urls,ClassLoader parent){super("MuoniumPlayer",urls,parent);}
        @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
            // An installed server-side room engine must retain its own protocol state.
            if(!name.startsWith("com.muoniumplayer.")&&!name.startsWith("yun.shan.mpsync.")
                    &&!name.startsWith("repackage.")&&!name.startsWith("io.github.humbleui."))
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
