package com.muoniumplayer.live;

import com.muoniumplayer.compat.mc.RuntimeHost;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.*;
import net.minecraft.client.renderer.LevelRenderer;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;

/**
 * The optional vanilla terrain sites from SectionDrawMixin. Only the reviewed
 * section loops of 26.x are eligible. A replacement renderer owns its own loop.
 */
public final class TerrainEvents {
    private static final String LEVEL="net/minecraft/client/renderer/LevelRenderer";
    private static final String CHUNK="net/minecraft/client/renderer/chunk/";
    private static final String DATA="net/minecraft/client/renderer/DynamicGpuData$";
    private static final String MESH=CHUNK+"SectionMesh", LAYER=CHUNK+"ChunkSectionLayer";
    private static final String DISPATCHER=CHUNK+"SectionRenderDispatcher";
    private static final String SLICE=DISPATCHER+"$RenderSectionBufferSlice";
    private static final String INFO=DATA+"ChunkSectionInfo", DRAW=DATA+"IndexedDraw";
    private static final String MATRIX="org/joml/Matrix4f", LIST="java/util/ArrayList";
    private static final String LOOKUP="(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
            +"Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;";
    private static final Handle LINK=new Handle(H_INVOKESTATIC,WindowEvents.BRIDGE,
            "sectionCall",LOOKUP,false);
    private final boolean dynamic;
    private final Class<?> compiled;
    private final Map<String,String> descriptors=new LinkedHashMap<>();
    private final Map<String,String> allocations=new LinkedHashMap<>();
    private final String loop,args;
    private static Runnable release;

    static TerrainEvents forVersion(String version)throws ClassNotFoundException{
        if(!Set.of("26.1.2","26.2","26.3","26.4","26.4.1").contains(version)
                || !Boolean.parseBoolean(System.getProperty("muonium.performance.sectionCache","true")))return null;
        return new TerrainEvents(version);
    }

    private TerrainEvents(String version)throws ClassNotFoundException{
        boolean perLayer=version.equals("26.4")||version.equals("26.4.1");
        dynamic=perLayer||version.equals("26.3");
        compiled=dynamic?Class.forName("net.minecraft.client.renderer.chunk.CompiledSectionMesh",false,
                LevelRenderer.class.getClassLoader()):null;
        loop=dynamic?"extractSectionDrawGroups":"prepareChunkRenders";
        args=dynamic?"(ZLjava/util/List;Ljava/util/Map;)I":"(Lorg/joml/Matrix4fc;)L"+CHUNK+"ChunkSectionsToRender;";
        descriptors.put("begin",dynamic?"(L"+LEVEL+";Ljava/util/List;)V":"()V");
        descriptors.put("end","()V");
        descriptors.put("layers","(L"+MESH+";)[L"+LAYER+";");
        descriptors.put("slice","(L"+DISPATCHER+";L"+MESH+";L"+LAYER+";L"+MESH+"$SectionDraw;)L"+SLICE+";");
        if(dynamic){
            descriptors.put("changed","(L"+CHUNK+"CompiledSectionMesh;)V");
            allocation(LIST,"group","()");
            allocation(INFO,"section",perLayer?"(IIIFII)":"(IIIF)");
            allocation(DRAW,"draw","(IIIII)");
        }else allocation(MATRIX,"view","(Lorg/joml/Matrix4fc;)");
    }

    private void allocation(String type,String name,String arguments){
        allocations.put(type,name);
        descriptors.put(name,arguments+"L"+type+";");
    }

    List<Class<?>> targets(){return dynamic?List.of(compiled,LevelRenderer.class):List.of(LevelRenderer.class);}

    Map<String,MethodHandle> callbacks()throws ReflectiveOperationException{
        var loader=RuntimeHost.class.getClassLoader();
        var owner=Class.forName("com.muoniumplayer.compat.mc."+
                (dynamic?"SectionDrawCache$Session":"RuntimeHost$SectionPass"),false,loader);
        var lookup=MethodHandles.publicLookup();
        var table=new HashMap<String,MethodHandle>();
        for(var item:descriptors.entrySet()){
            var signature=MethodType.fromMethodDescriptorString(item.getValue(),loader);
            table.put(item.getKey(),lookup.findStatic(owner,item.getKey(),signature));
        }
        MethodHandle clear=lookup.findStatic(owner,"release",MethodType.methodType(void.class));
        release=()->{
            try{clear.invokeExact();}
            catch(Throwable failure){throw new IllegalStateException("Could not release section snapshots",failure);}
        };
        return Map.copyOf(table);
    }

    private static volatile boolean registered;
    private volatile boolean replaced;
    public static boolean active(){
        return registered && com.muoniumplayer.compat.mc.RuntimePlayer.active();
    }
    public static void clear(){if(release!=null)release.run();}

    void bind(Class<?> bridge)throws ReflectiveOperationException{
        bridge.getMethod("bindSections",Set.class,Map.class).invoke(null,Set.copyOf(targets()),callbacks());
    }

    // The installed mixins use require=0 for a third-party renderer. Keep its
    // loop intact when a mod has already taken ownership of these optional sites.
    byte[] optional(Class<?> target,byte[] bytes){
        try{return wire(target,bytes);}
        catch(IllegalStateException changed){
            replaced=true;
            System.getLogger("MuoniumPlayer/Sections").log(System.Logger.Level.WARNING,
                    "A replacement terrain renderer owns the section loop",changed);
            return bytes;
        }
    }
    void installed(){registered=!replaced;}

    byte[] wire(Class<?> target,byte[] bytes){
        if(!targets().contains(target))throw new IllegalArgumentException("Unexpected terrain target");
        var source=new ClassReader(bytes);
        if(!source.getClassName().equals(Type.getInternalName(target)))throw new IllegalArgumentException("Wrong section class");
        var output=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        Map<String,Integer> hits=new HashMap<>();
        source.accept(new ClassVisitor(ASM9,output){
            @Override public MethodVisitor visitMethod(int flags,String name,String desc,String signature,String[] failures){
                var mv=super.visitMethod(flags,name,desc,signature,failures);
                if((flags&ACC_STATIC)!=0)return mv;
                if(target==compiled){
                    boolean upload=(name.equals("setVertexBufferUploaded")||name.equals("setIndexBufferUploaded"))
                            && desc.equals("(L"+LAYER+";)V");
                    if(!upload && !(name.equals("close")&&desc.equals("()V")))return mv;
                    return new MethodVisitor(ASM9,mv){
                        @Override public void visitCode(){
                            super.visitCode();
                            super.visitVarInsn(ALOAD,0);
                            super.visitInvokeDynamicInsn("changed",descriptors.get("changed"),LINK);
                            hits.merge(name,1,Integer::sum);
                        }
                    };
                }
                if(!name.equals(loop)||!desc.equals(args))return mv;
                return new MethodVisitor(ASM9,mv){
                    int layers, mesh=-1, draw=-1;
                    String pending;
                    boolean duplicate;
                    void call(String name){
                        super.visitInvokeDynamicInsn(name,descriptors.get(name),LINK);
                        hits.merge(name,1,Integer::sum);
                    }
                    @Override public void visitCode(){
                        super.visitCode();
                        if(dynamic){super.visitVarInsn(ALOAD,0);super.visitVarInsn(ALOAD,2);}
                        call("begin");
                    }
                    @Override public void visitTypeInsn(int opcode,String type){
                        if(opcode==NEW && allocations.containsKey(type)){
                            if(pending!=null)throw new IllegalStateException("Nested section constructor");
                            pending=type;
                            duplicate=true;
                            return;
                        }
                        super.visitTypeInsn(opcode,type);
                    }
                    @Override public void visitInsn(int op){
                        if(duplicate){
                            if(op!=DUP)throw new IllegalStateException("Unknown section allocation");
                            duplicate=false;return;
                        }
                        if(op==(dynamic?IRETURN:ARETURN)){
                            if(pending!=null)throw new IllegalStateException("Unfinished section allocation");
                            call("end");
                        }
                        super.visitInsn(op);
                    }
                    @Override public void visitVarInsn(int op,int slot){
                        if(op==ASTORE){
                            if(mesh==-2)mesh=slot;
                            if(draw==-2)draw=slot;
                        }
                        super.visitVarInsn(op,slot);
                    }
                    @Override public void visitMethodInsn(int op,String owner,String method,String desc,boolean itf){
                        if(op==INVOKEVIRTUAL && owner.equals(DISPATCHER+"$RenderSection") && method.equals("getSectionMesh")
                                && desc.equals("()L"+MESH+";"))mesh=-2;
                        if(op==INVOKEINTERFACE && owner.equals(MESH) && method.equals("getSectionDraw")
                                && desc.equals("(L"+LAYER+";)L"+MESH+"$SectionDraw;"))draw=-2;
                        if(op==INVOKESTATIC && owner.equals(LAYER) && method.equals("values") && desc.equals("()[L"+LAYER+";")
                                && layers++==(dynamic?0:1)){
                            if(mesh<0)throw new IllegalStateException("No current section mesh");
                            super.visitVarInsn(ALOAD,mesh);call("layers");return;
                        }
                        if(op==INVOKEVIRTUAL && owner.equals(DISPATCHER) && method.equals("getRenderSectionSlice")
                                && desc.equals("(L"+MESH+";L"+LAYER+";)L"+SLICE+";")){
                            if(draw<0)throw new IllegalStateException("No current section draw");
                            super.visitVarInsn(ALOAD,draw);call("slice");return;
                        }
                        if(op==INVOKESPECIAL && owner.equals(pending) && method.equals("<init>")){
                            String entry=allocations.get(owner);
                            if(!descriptors.get(entry).equals(desc.substring(0,desc.length()-1)+"L"+owner+";"))
                                throw new IllegalStateException("Different section record layout");
                            call(entry);pending=null;return;
                        }
                        super.visitMethodInsn(op,owner,method,desc,itf);
                    }
                };
            }
        },0);
        var expected=target==compiled?Set.of("setVertexBufferUploaded","setIndexBufferUploaded","close"):
                dynamic?Set.of("begin","end","layers","slice","group","section","draw"):Set.of("begin","end","layers","slice","view");
        if(!hits.keySet().equals(expected) || hits.entrySet().stream().anyMatch(e->!e.getKey().equals("end")&&e.getValue()!=1))
            throw new IllegalStateException("Unrecognized terrain layout "+hits);
        return output.toByteArray();
    }
}
