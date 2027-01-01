package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.pipeline.PipelineCache;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderSource;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * MC 26.3 OpenGL. Rebuilding every active world program on a player-only pack
 * change can terminate the process inside the native compiler. Use the game's
 * own source loader and lazy pipeline compiler for the added namespaces. Keep
 * existing pipelines and post chains with their original owner.
 */
final class RuntimePipelines extends PipelineCache {
    private static final System.Logger LOG=System.getLogger("MuoniumPlayer/Resources");
    private static RuntimePipelines active;
    private PipelineCache base;

    private RuntimePipelines(ShaderSource source) {
        super(RenderSystem.getDevice(),source);
    }

    private static boolean own(RenderPipeline pipeline) {
        return switch (pipeline.getLocation().getNamespace()) {
            case "muonium","muonium_irc","muonium_irc_ui" -> true;
            default -> false;
        };
    }

    @Override public CompiledRenderPipeline get(RenderPipeline pipeline) {
        return own(pipeline)?super.get(pipeline):base.get(pipeline);
    }

    @Override public void insert(RenderPipeline pipeline,CompiledRenderPipeline compiled) {
        if(own(pipeline))super.insert(pipeline,compiled);
        else base.insert(pipeline,compiled);
    }

    @Override public void clear() {
        super.clear();
        if(base!=null)base.clear();
    }

    @Override public void close() {
        // A normal Minecraft reload (e.g. F3+T) retires both caches. A
        // player-only change transfers the original one before closing us.
        if(active==this)active=null;
        var previous=base;
        base=null;
        try{super.close();}
        finally{if(previous!=null)previous.close();}
    }

    private static void install(ShaderSource source) {
        var next=source==null?null:new RuntimePipelines(source);
        var old=active;
        var current=RenderSystem.setCurrentPipelineCache(next);
        if(current==null || (old!=null && current!=old)) {
            RenderSystem.setCurrentPipelineCache(current);
            throw new IllegalStateException("Game pipeline cache changed during resource reload");
        }
        var game=old==null?current:old.base;
        if(next!=null)next.base=game;
        else RenderSystem.setCurrentPipelineCache(game);
        active=next;
        if(old!=null){
            old.base=null;
            old.close();
        }
        LOG.log(System.Logger.Level.INFO, next==null?"Player pipelines released":"Player pipelines mounted");
    }

    private static List<String> otherPacks(ResourceManager manager,String id) {
        try(var stream=manager.listPacks()){
            return stream.map(PackResources::packId)
                    .filter(pack->id==null || (!id.equals(pack) && !(id+"-irc").equals(pack))).toList();
        }
    }

    private record PlayerReload(ShaderManager original,Method configs,List<String> packs,String next)
            implements PreparableReloadListener {
        @Override public String getName(){return original.getName();}
        @Override public void prepareSharedState(SharedState state){original.prepareSharedState(state);}
        @Override public CompletableFuture<Void> reload(SharedState state,Executor prepare,
                                                        PreparationBarrier barrier,Executor apply) {
            var resources=state.resourceManager();
            // An actual change to the user's packs needs the full game loader.
            if(!packs.equals(otherPacks(resources,next)))
                return original.reload(state,prepare,barrier,apply);
            return CompletableFuture.supplyAsync(()->{
                if(next==null)return (ShaderSource)null;
                try{return (ShaderSource)configs.invoke(null,resources);}
                catch(ReflectiveOperationException bad){throw new CompletionException(bad);}
            },prepare).thenCompose(source->barrier.wait(source)
                    .thenAcceptAsync(RuntimePipelines::install,apply)
                    .whenComplete((unused,error)->{
                        if(error!=null && source!=null)source.close();
                    }));
        }
    }

    // Fabric uses a final mutable list. NeoForge can supply an immutable
    // sorted list. Preserve the exact order, and undo only our own edit.
    @SuppressWarnings("unchecked")
    private static Runnable bind(ResourceManager manager,PlayerReload stage) throws ReflectiveOperationException {
        Field field=ReloadableResourceManager.class.getDeclaredField("listeners");
        if(!field.trySetAccessible())throw new IllegalAccessException(field.getName());
        var original=(List<PreparableReloadListener>)field.get(manager);
        int slot=original.indexOf(stage.original());
        if(slot<0 || original.lastIndexOf(stage.original())!=slot)
            throw new IllegalStateException("Expected one game shader listener");
        if(Modifier.isFinal(field.getModifiers())){
            original.set(slot,stage);
            return ()->{
                int index=original.indexOf(stage);
                if(index>=0 && original.get(index)==stage)original.set(index,stage.original());
            };
        }
        var copy=new ArrayList<>(original);
        copy.set(slot,stage);
        field.set(manager,copy);
        return ()->{
            try{
                if(field.get(manager)!=copy)return;
                int index=copy.indexOf(stage);
                if(index>=0 && copy.get(index)==stage)copy.set(index,stage.original());
                if(original.equals(copy))field.set(manager,original);
            }catch(IllegalAccessException bad){throw new IllegalStateException(bad);}
        };
    }

    static CompletableFuture<Void> reload(Minecraft mc,String previous,String next) {
        if(!"OpenGL".equalsIgnoreCase(RenderSystem.getDevice().getDeviceInfo().backendName())
                || (previous!=null && active==null))return mc.reloadResourcePacks();
        Runnable restore;
        try{
            var config=ShaderManager.class.getDeclaredMethod("loadConfigs",ResourceManager.class);
            if(!config.trySetAccessible())throw new IllegalAccessException(config.getName());
            var resources=mc.getResourceManager();
            restore=bind(resources,new PlayerReload(mc.getShaderManager(),config,otherPacks(resources,previous),next));
        }catch(ReflectiveOperationException|RuntimeException incompatible){
            LOG.log(System.Logger.Level.WARNING,"Using game shader reload for this resource manager",incompatible);
            return mc.reloadResourcePacks();
        }
        // A loading overlay can defer scheduling until a later frame.
        try{return mc.reloadResourcePacks().whenCompleteAsync((ignored,error)->restore.run(),mc::execute);}
        catch(RuntimeException|Error failure){restore.run();throw failure;}
    }
}
