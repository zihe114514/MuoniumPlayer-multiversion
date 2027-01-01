package com.muoniumplayer.vip;

import java.nio.channels.*;
import java.nio.file.*;
import java.util.zip.*;
import static java.nio.file.StandardOpenOption.*;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static com.muoniumplayer.vip.Safe.*;

final class Install {
    final Path target,state,journal;
    String old;
    private final java.nio.file.attribute.BasicFileAttributes original;
    Install(Path target,Path state) throws Exception {
        this.state=state;
        this.target=target;
        journal=state.resolve("transaction.json");
        checkLocation();
        recover();
        original=info();
        try(var files=Files.list(state)){
            for(Path p:files.toList()){
                if(!p.getFileName().toString().matches("(package-[0-9]+[.]part|(backup|restore|save)-[0-9]+[.]tmp)"))continue;
                try{
                    if(Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))Files.deleteIfExists(p);
                } catch(java.io.IOException ignored){}
            }
        }
    }
    private void checkLocation() throws Exception {
        require(state.getFileName().toString().equals(".muonium-vip") && state.toRealPath().equals(state)
            && target.getParent().equals(state.getParent().resolve("mods"))
            && target.toRealPath().equals(target) && Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS)
            && target.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar"),
            "无法确认当前实例的 MOD 路径。");
    }
    private void recover() throws Exception {
        if(!Files.exists(journal))return;
        var j=parseObject(Files.readString(journal));
        String before=str(j,"before"),after=str(j,"after");
        require(str(j,"target").equals(target.getFileName().toString()) && before.matches("[a-f0-9]{64}")
            && after.matches("[a-f0-9]{64}"),"上次更新记录异常，备份保留在 .muonium-vip。");
        String current=hash(target);
        require(current.equals(before) || current.equals(after),"目标已改变，未覆盖。请检查 .muonium-vip 中的备份。");
        log(state,current.equals(after)?"RECOVER installed":"RECOVER original");
        Files.delete(journal);
    }
    void verifyCurrent(String version) throws Exception {
        try(var z=new ZipFile(target.toFile())){
            var m=Release.metadata(z);
            require(version.isEmpty()?str(m,"id").equals("muonium_updater"):
                str(m,"id").equals("muonium") && str(m,"version").equals(version),"启动后 MOD 已改变，取消更新。");
        }
    }
    private java.nio.file.attribute.BasicFileAttributes info() throws Exception {
        return Files.readAttributes(target,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    }
    void preflight(Release r) throws Exception {
        checkLocation();
        var now=info();
        require(java.util.Objects.equals(original.fileKey(),now.fileKey()) && original.size()==now.size()
            && original.lastModifiedTime().equals(now.lastModifiedTime()),"目标文件已改变，请重启后再试。");
        if(old==null)old=hash(target);
        require(Files.getFileStore(state).getUsableSpace()>r.size()+Files.size(target)+16*1024*1024,
            "空间不足，需要为下载和备份留出空间。");
        require(Files.isWritable(target.getParent()) && Files.isWritable(target),"没有写入 MOD 的权限。");
        unique();
    }
    private void unique() throws Exception {
        try(var paths=Files.list(target.getParent())){
            for(Path p:paths.toList()){
                if(p.equals(target) || !p.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar"))continue;
                String id;
                try(var z=new ZipFile(p.toFile())){id=str(Release.metadata(z),"id");}
                catch(Exception ignored){continue;}
                require(!id.equals("muonium") && !id.equals("muonium_updater"),"检测到重复的播放器或引导包，请先移走其他版本。");
            }
        }
    }
    private void unchanged() throws Exception {
        checkLocation();
        require(old!=null && hash(target).equals(old),"目标已改变，已停止替换。");
    }
    static void durableCopy(Path src,Path dst) throws Exception {
        Files.copy(src,dst,REPLACE_EXISTING);
        try(var channel=FileChannel.open(dst,WRITE)){channel.force(true);}
    }
    void commit(Release r,Path staged) throws Exception {
        require(staged.getParent().equals(state) && staged.toRealPath().equals(staged),"缓存文件路径异常。");
        unchanged();
        unique();
        r.verify(staged);
        Path backup=state.resolve(old+".bak");
        if(!Files.exists(backup)){
            Path tmp=Files.createTempFile(state,"backup-",".tmp");
            try {
                durableCopy(target,tmp);
                require(hash(tmp).equals(old),"备份验证失败。");
                Files.move(tmp,backup,ATOMIC_MOVE);
            } finally {Files.deleteIfExists(tmp);}
        }
        require(hash(backup).equals(old),"原版备份损坏，未替换。");
        write(state.resolve("enabled"),(Target.MC+" "+Target.LOADER+"\n").getBytes(UTF_8));
        write(journal,JSON.toJson(obj("before",old,"after",r.digest(),"target",target.getFileName().toString())).getBytes(UTF_8));
        boolean moved=false;
        for(int i=0;i<8;i++){
            unchanged();
            try {
                Files.move(staged,target,ATOMIC_MOVE,REPLACE_EXISTING);
                moved=true;
                break;
            } catch(AtomicMoveNotSupportedException e){throw new Problem("磁盘不支持原子替换，已保留原版。");}
              catch(FileSystemException e){Thread.sleep(350);}
        }
        require(moved,"文件仍被占用或不可写，已保留原版。");
        try {r.verify(target);}
        catch(Exception bad){
            Path restore=Files.createTempFile(state,"restore-",".tmp");
            try {
                durableCopy(backup,restore);
                require(hash(restore).equals(old),"恢复副本损坏。");
                Files.move(restore,target,ATOMIC_MOVE,REPLACE_EXISTING);
                require(old!=null && hash(target).equals(old),"恢复结果不匹配。");
            } catch(Exception failed){
                throw new Problem("恢复失败，请把 .muonium-vip/"+old+".bak 复制回 mods 并改回原文件名。");
            } finally {Files.deleteIfExists(restore);}
            throw new Problem("安装校验失败，已恢复旧版。");
        }
        log(state,"INSTALLED "+r.version()+" sha256="+r.digest());
        try {Files.delete(journal);} catch(Exception ignored){}
    }
}
