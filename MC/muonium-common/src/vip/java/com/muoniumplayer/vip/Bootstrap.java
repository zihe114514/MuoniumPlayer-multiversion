package com.muoniumplayer.vip;

import com.google.gson.Gson;
import com.sun.jna.Native;
import com.sun.jna.platform.win32.Crypt32Util;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import static java.nio.file.StandardOpenOption.*;

/** Loaded before the Minecraft window. The worker never holds the mod JAR open. */
final class Bootstrap {
    private static final java.util.concurrent.atomic.AtomicBoolean started=new java.util.concurrent.atomic.AtomicBoolean();
    private static FileChannel lifetime;
    private static FileLock lease;
    static boolean supportedWindows(String name,String version){
        if(!name.startsWith("Windows"))return false;
        try{return Integer.parseInt(version.split("[.]",2)[0])>=10;}
        catch(NumberFormatException invalid){return false;}
    }
    static void start(Path base,Path source,boolean first,String version,boolean duplicate)throws Exception {
        if(!supportedWindows(System.getProperty("os.name",""),System.getProperty("os.version","")))return;
        if(!started.compareAndSet(false,true))return;
        if(duplicate){
            javax.swing.JOptionPane.showMessageDialog(null,"同一实例已有播放器和引导包，请移走其中一个再启动。","Muonium VIP",javax.swing.JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        Path root=base.toRealPath(),state=root.resolve(".muonium-vip");
        if(!first && !Files.isRegularFile(state.resolve("enabled"),LinkOption.NOFOLLOW_LINKS))return;
        Path target=source.toAbsolutePath().normalize();
        if(!target.getParent().equals(root.resolve("mods")) || !target.toRealPath().equals(target))throw new IOException("MOD origin");
        Files.createDirectories(state);
        if(!state.toRealPath().equals(state))throw new IOException("state folder");
        lifetime=FileChannel.open(state.resolve("active.lock"),CREATE,READ,WRITE,LinkOption.NOFOLLOW_LINKS);
        lease=lifetime.tryLock(0,Long.MAX_VALUE,true);
        if(lease==null)throw new IOException("busy");
        if(!first)System.setProperty("muonium.vip."+Target.MC+"."+Target.LOADER,"active");
        launch(target,state,first?"":version);
    }
    static void unavailable(Throwable e){
        System.err.println("[Muonium VIP] 自动更新未启动，保留当前版本 ("+e.getClass().getSimpleName()+")");
    }
    // Legacy FML exposes a class's origin as a SecureJarHandler union root.
    // Use its public primary path rather than assuming that the root is a flat JAR.
    private static Path runtimeJar(Class<?> type)throws Exception {
        var location=type.getProtectionDomain().getCodeSource().getLocation().toURI();
        Path path=Path.of(location);
        if("union".equalsIgnoreCase(location.getScheme())){
            var fs=path.getFileSystem();
            if(!fs.getClass().getName().equals("cpw.mods.niofs.union.UnionFileSystem"))
                throw new IOException("Unexpected FML provider");
            path=(Path)fs.getClass().getMethod("getPrimaryPath").invoke(fs);
        }
        if(!"file".equalsIgnoreCase(path.toUri().getScheme()) || !Files.isRegularFile(path)
            || path.toString().contains(File.pathSeparator))throw new IOException("Unsupported runtime library source");
        String item=type.getName().replace('.','/')+".class";
        try(ZipFile jar=new ZipFile(path.toFile())){
            if(jar.getEntry(item)==null)throw new IOException("Runtime library mismatch");
        }
        return path.toRealPath();
    }
    static void launch(Path target,Path state,String version) throws Exception {
        // Extract only updater code. No original game args, auth values or arbitrary mod dependencies.
        // Windows keeps a worker JAR locked until its JVM exits. Reap abandoned copies next launch.
        try(var stale=Files.newDirectoryStream(state,"worker-*.jar")){
            for(Path p:stale){
                if(!p.getFileName().toString().matches("worker-[0-9]+[.]jar"))continue;
                try {
                    if(Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS) &&
                        Files.getLastModifiedTime(p).toMillis()<System.currentTimeMillis()-60_000)Files.deleteIfExists(p);
                } catch(IOException busy){}
            }
        }
        Path worker=Files.createTempFile(state,"worker-",".jar");
        worker.toFile().deleteOnExit();
        try (ZipFile source=new ZipFile(target.toFile());
             ZipOutputStream out=new ZipOutputStream(Files.newOutputStream(worker))) {
            var filter=java.util.regex.Pattern.compile("com/muoniumplayer/vip/[A-Za-z0-9_$]+[.]class");
            var entries=source.entries();
            while(entries.hasMoreElements()){
                var e=entries.nextElement();
                String path=e.getName();
                if(!path.startsWith("com/muoniumplayer/vip/"))continue;
                if(!filter.matcher(path).matches() && !path.equals("com/muoniumplayer/vip/native/win-x64.dll")
                    && !path.equals("com/muoniumplayer/vip/native/win-arm64.dll"))continue;
                out.putNextEntry(new ZipEntry(e.getName()));
                try(var input=source.getInputStream(e)){ input.transferTo(out); }
                out.closeEntry();
            }
        }
        if(worker.toString().contains(File.pathSeparator))throw new IOException();
        StringJoiner cp=new StringJoiner(File.pathSeparator).add(worker.toString());
        for (Class<?> c:List.of(Gson.class, Native.class, Crypt32Util.class)) {
            cp.add(runtimeJar(c).toString());
        }
        String id=UUID.randomUUID().toString();

        ProcessBuilder pb=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","javaw.exe").toString(),
            "-Xms8m","-Xmx48m","-XX:+UseSerialGC","-XX:TieredStopAtLevel=1","-XX:ActiveProcessorCount=2",
            "--enable-native-access=ALL-UNNAMED","-cp",cp.toString(),
            "com.muoniumplayer.vip.Worker",target.toString(),version,id);
        pb.directory(state.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        long start=System.nanoTime();
        Process process=pb.start();
        var result=new CompletableFuture<String>();
        Thread reader=new Thread(()->{
            try { result.complete(process.inputReader().readLine()); }
            catch(Exception e){result.completeExceptionally(e);}
        },"Muonium VIP launcher");
        reader.setDaemon(true);
        reader.start();
        try {
            if (("READY "+id).equals(result.get(20,TimeUnit.MINUTES))) {
                process.getOutputStream().write(1);
                process.getOutputStream().flush();
                System.exit(0);
            }
        } finally {
            if(process.isAlive())process.getOutputStream().close();
            Safe.log(state,"CHECK duration_ms="+(System.nanoTime()-start)/1_000_000);
            if (!result.isDone()) process.destroy();
        }
    }
}
