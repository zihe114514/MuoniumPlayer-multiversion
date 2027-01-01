package com.muoniumplayer.compat.mc;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.PackRepository;

/** Client-only presentation of the verified player and its IRC JAR to Minecraft's normal reload.
 * No pack is selected in options, copied into the game directory, or exposed to a world data pack. */
public final class RuntimeAssets {
    private static final System.Logger LOG=System.getLogger("MuoniumPlayer/Resources");
    private static volatile Bundle desired;
    private static volatile Mount mounted;
    private static volatile boolean closed;
    private static CompletableFuture<Void> pending;
    private static java.util.function.Consumer<Boolean> clientPipeline;
    @FunctionalInterface
    interface ClientReload {
        CompletableFuture<Void> refresh(Minecraft mc,String previous,String next);
    }
    private static ClientReload clientReload;
    static void onClientReload(ClientReload reload) { clientReload=reload; }
    // Only versions with a startup shader declaration need to track the player's resource view.
    public static boolean mounted() { return !closed && mounted!=null; }
    public static void onPipelineChange(java.util.function.Consumer<Boolean> listener) {
        clientPipeline=listener;
    }
    private RuntimeAssets() {}

    private record Bundle(Path player,Path irc,String digest) {}
    private record Mount(Bundle bundle,PackRepository repository,FileSystem player,FileSystem irc) {
        void close(){
            closeQuietly(irc);
            closeQuietly(player);
        }
        String name(){return "muonium-runtime-"+bundle.digest().substring(0,16);}
    }

    /** Called only after the fixed agent entry has checked its own package and its nested dependency. */
    public static void stage(Path archive,Path irc,String digest){
        desired=new Bundle(archive,irc,digest);
    }

    private static void closeQuietly(FileSystem fs){
        if(fs!=null)try{fs.close();}catch(IOException failed){LOG.log(System.Logger.Level.WARNING,"Closing resource view",failed);}
    }

    private static Mount open(Bundle bundle,PackRepository repository){
        FileSystem player=null,chat=null;
        try{
            player=FileSystems.newFileSystem(bundle.player());
            if(!Files.isDirectory(player.getPath("/assets/muonium")))throw new IOException("Player assets missing");
            if(bundle.irc()!=null){
                chat=FileSystems.newFileSystem(bundle.irc());
                if(!Files.isDirectory(chat.getPath("/assets/muonium_irc")))throw new IOException("IRC assets missing");
            }
            return new Mount(bundle,repository,player,chat);
        }catch(IOException|RuntimeException bad){
            closeQuietly(chat);
            closeQuietly(player);
            throw new CompletionException(bad);
        }
    }

    /** The game keeps its original pack order and user packs always take priority. */
    public static List<PackResources> include(List<PackResources> selected,Object repository){
        Mount current=mounted;
        if(current==null || closed || current.repository()!=repository)return selected;
        var packs=new ArrayList<PackResources>(selected.size()+2);
        packs.add(RuntimeHost.resourcePack(current.name(),current.player().getPath("/")));
        if(current.irc()!=null)packs.add(RuntimeHost.resourcePack(current.name()+"-irc",current.irc().getPath("/")));
        packs.addAll(selected);
        return packs;
    }

    private static boolean visible(Minecraft mc,Mount candidate,Mount previous){
        try(var list=mc.getResourceManager().listPacks()){
            var ids=list.map(PackResources::packId).toList();
            if(previous!=null && ids.contains(previous.name()))return false;
            if(candidate==null)return true;
            return ids.contains(candidate.name()) && (candidate.irc()==null || (ids.contains(candidate.name()+"-irc")
                    && mc.getResourceManager().getNamespaces().contains("muonium_irc")))
                    && mc.getResourceManager().getNamespaces().contains("muonium");
        }
    }

    /** State changes run on the client thread. The caller waits through futures, never a render-thread join. */
    static CompletableFuture<Void> reload(Minecraft mc,boolean enable){
        if(closed)return CompletableFuture.failedFuture(new IllegalStateException("Game closed"));
        if(pending!=null)return CompletableFuture.failedFuture(new IllegalStateException("Resource reload in progress"));
        Mount previous=mounted;
        Bundle next=enable?java.util.Objects.requireNonNull(desired):null;
        if(previous==null?next==null:previous.bundle().equals(next))return CompletableFuture.completedFuture(null);
        var repository=mc.getResourcePackRepository();
        var result=new CompletableFuture<Void>();
        pending=result;
        CompletableFuture<Mount> prepared=enable?CompletableFuture.supplyAsync(()->open(next,repository))
                :CompletableFuture.completedFuture(null);
        prepared.whenCompleteAsync((candidate,prepareError)->{
            if(prepareError!=null || closed){
                if(candidate!=null)candidate.close();
                finish(result,prepareError!=null?prepareError:new IllegalStateException("Game closed"));
                return;
            }
            mounted=candidate;
            refresh(mc,previous).whenCompleteAsync((ignored,error)->{
                Throwable issue=error;
                if(issue==null)try{
                    if(closed || !visible(mc,candidate,previous))issue=new IllegalStateException("Client did not bind the expected packs");
                }catch(RuntimeException e){issue=e;}
                if(issue==null){
                    if(previous!=null)previous.close();
                    LOG.log(System.Logger.Level.INFO,"Client resource reload complete: "+(candidate==null?"detached":candidate.name()));
                    finish(result,null);
                    return;
                }
                // One rollback only. User settings and the selected pack collection remain untouched.
                Throwable failed=issue;
                mounted=closed?null:previous;
                var restored=closed?CompletableFuture.completedFuture(null):refresh(mc,candidate);
                restored.whenCompleteAsync((value,rollback)->{
                    if(candidate!=null)candidate.close();
                    if(rollback!=null)failed.addSuppressed(rollback);
                    finish(result,failed);
                },mc::execute);
            },mc::execute);
        },mc::execute);
        return result;
    }

    private static CompletableFuture<Void> refresh(Minecraft mc,Mount previous){
        try{
            if(clientPipeline!=null)clientPipeline.accept(mounted!=null);
            if(clientReload!=null)return clientReload.refresh(mc,previous==null?null:previous.name(),
                    mounted==null?null:mounted.name());
            return mc.reloadResourcePacks();
        }
        catch(RuntimeException|LinkageError failed){return CompletableFuture.failedFuture(failed);}
    }
    static boolean busy(){return pending!=null;}
    private static void finish(CompletableFuture<Void> result,Throwable problem){
        pending=null;
        if(problem==null)result.complete(null);
        else{
            LOG.log(System.Logger.Level.WARNING,"Resource reload failed",problem);
            result.completeExceptionally(problem);
        }
    }
    static void shutdown(){
        closed=true;
        Mount previous=mounted;
        mounted=null;
        if(previous!=null)previous.close();
        if(pending!=null)finish(pending,new IllegalStateException("Game closed"));
    }
}
