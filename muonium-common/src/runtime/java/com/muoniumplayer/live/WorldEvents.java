package com.muoniumplayer.live;

import com.muoniumplayer.compat.mc.RuntimePlayer;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;

/**
 * The two world passes used by the music player. The typed host supplies its exact
 * descriptors and callbacks. All decisions about glyphs, matrices, depth and effects
 * stay in the original renderer. No change to the layout of an already loaded class.
 */
public final class WorldEvents {
    private static final String GAME = Type.getInternalName(GameRenderer.class);
    private static final String LEVEL = Type.getInternalName(LevelRenderer.class);
    private static final String BRIDGE = WindowEvents.BRIDGE;
    private static final String PASS = "(Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;"
            + "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"
            + "Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"
            + "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;Z)V";

    private static final String CAMERA="Lnet/minecraft/client/renderer/state/level/CameraRenderState;";
    private static final String GRAPH="com/mojang/blaze3d/framegraph/FrameGraphBuilder";
    private static final String EXECUTE="(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;L"+GRAPH+"$Inspector;)V";
    private final String gameArgs, levelName, levelArgs, projection, upload;
    private final Class<?> bufferType;
    private final BiConsumer<Object,Object> matrix;
    private final Runnable after;
    private final BooleanSupplier onTop;
    private record ShaderEvent(String name, String type, java.util.function.Consumer<Object> register) {}
    private final ShaderEvent shader;
    private final boolean tailOnly;

    private WorldEvents(String gameArgs, String levelName, String levelArgs, Class<?> bufferType, String upload,
                        BiConsumer<Object,Object> matrix, Runnable after, BooleanSupplier onTop, ShaderEvent shader, boolean tailOnly) {
        this.gameArgs=gameArgs;
        this.levelName=levelName;
        this.levelArgs=levelArgs;
        this.bufferType=bufferType;
        this.projection=bufferType==null?null:Type.getInternalName(bufferType);
        this.upload=upload;
        this.matrix=matrix;
        this.after=after;
        this.onTop=onTop;
        this.shader=shader;
        this.tailOnly=tailOnly;
    }

    /** 26.x captures the actual level UBO upload, then draws after the world frame graph. */
    public static WorldEvents submits(String gameArgs, String levelName, String levelArgs,
                                      Class<?> buffer, Class<?> slice, BiConsumer<Object,Object> matrix,
                                      Runnable after, BooleanSupplier onTop) {
        return new WorldEvents(gameArgs,levelName,levelArgs,buffer,
                "(Lorg/joml/Matrix4f;)"+Type.getDescriptor(slice),matrix,after,onTop,null,false);
    }

    /** Only the versions whose normal Fabric entry uses a LevelRenderer tail Mixin. */
    public static WorldEvents tail(String name, String descriptor, Runnable draw) {
        return new WorldEvents(null,name,descriptor,null,null,null,draw,null,null,true);
    }

    /** The older late-stage bridge intentionally runs at every normal return. */
    public static WorldEvents onReturn(String name, String descriptor, Runnable draw) {
        return new WorldEvents(null,name,descriptor,null,null,null,draw,null,null,false);
    }

    /** The two older FML clients post a real shader registration event on every client reload. */
    public static WorldEvents shaders(String name,Class<?> event,java.util.function.Consumer<Object> register) {
        if(!"RegisterShadersEvent".equals(event.getSimpleName()))
            throw new IllegalArgumentException("Expected the client shader event");
        return new WorldEvents(null,null,null,null,null,null,null,null,
                new ShaderEvent(name,Type.getInternalName(event),register),false);
    }

    List<Class<?>> targets() {
        if (shader!=null) return List.of(GameRenderer.class);
        if (matrix==null) return List.of(LevelRenderer.class);
        return List.of(GameRenderer.class,bufferType,LevelRenderer.class);
    }

    void bind(Class<?> bridge) throws ReflectiveOperationException {
        if(shader!=null) {
            java.util.function.Consumer<Object> listener=event->{
                if (com.muoniumplayer.compat.mc.RuntimeAssets.mounted()) shader.register().accept(event);
            };
            bridge.getMethod("bindShaders",java.util.function.Consumer.class).invoke(null,listener);
            return;
        }
        BiConsumer<Object,Object> project = matrix==null ? null : (buffer,projection) -> {
            if (RuntimePlayer.active()) matrix.accept(buffer,projection);
        };
        Runnable draw = () -> { if (RuntimePlayer.active()) after.run(); };
        BooleanSupplier gate = onTop==null ? null : () -> RuntimePlayer.active() && onTop.getAsBoolean();
        bridge.getMethod("bindWorld",BiConsumer.class,Runnable.class,BooleanSupplier.class).invoke(null,project,draw,gate);
    }

    private static int cameraSlot(String descriptor) {
        int slot=1, found=-1;
        for(Type t:Type.getArgumentTypes(descriptor)){
            if(CAMERA.equals(t.getDescriptor())){
                if(found>=0)throw new IllegalStateException("Ambiguous level camera");
                found=slot;
            }
            slot+=t.getSize();
        }
        if(found<0)throw new IllegalStateException("Missing level camera");
        return found;
    }

    private int worldAnchor(int op,String owner,String field,String desc) {
        if(op!=GETFIELD)return 0;
        if(owner.equals(GAME) && field.equals("levelProjectionMatrixBuffer") && desc.equals("L"+projection+";"))return 1;
        if(owner.equals("net/minecraft/client/renderer/state/level/LevelRenderState")
                && field.equals("cameraRenderState") && desc.equals(CAMERA))return 2;
        if(owner.equals("net/minecraft/client/Minecraft") && field.equals("levelRenderer")
                && desc.equals("L"+LEVEL+";"))return 4;
        return 0;
    }

    private boolean shaderConstructor(int op,String owner,String method,String desc) {
        return op==INVOKESPECIAL && owner.equals(shader.type()) && method.equals("<init>")
                && desc.equals("(Lnet/minecraft/server/packs/resources/ResourceProvider;Ljava/util/List;)V");
    }

    private int graphAnchor(int op,String owner,String name,String desc) {
        if(op!=INVOKEVIRTUAL)return 0;
        if(owner.equals(GRAPH) && name.equals("execute") && desc.equals(EXECUTE))return 1;
        if(onTop!=null && owner.equals(LEVEL) && name.equals("frameHasAlwaysOnTopGizmos") && desc.equals("()Z"))return 2;
        return 0;
    }

    byte[] wire(Class<?> type,byte[] bytes) {
        var source=new ClassReader(bytes);
        boolean game=type==GameRenderer.class;
        boolean buffer=type==bufferType;
        if(!targets().contains(type) || !source.getClassName().equals(Type.getInternalName(type)))
            throw new IllegalStateException("Unexpected player world pass");
        // Only internal instruction sites need body resolution. Entry/exit-only
        // callbacks retain the loader's public RETURN vs TAIL semantics.
        RenderBody displayBody=game && matrix!=null
                ? RenderBody.resolve(source,"renderLevel",gameArgs,7,this::worldAnchor) : null;
        RenderBody levelBody=type!=LevelRenderer.class ? null : matrix==null
                ? new RenderBody(levelName,levelArgs)
                : RenderBody.resolve(source,levelName,levelArgs,onTop==null?1:3,this::graphAnchor);
        RenderBody passBody=levelBody!=null && onTop!=null
                ? RenderBody.resolve(source,"addMainPass",PASS,2,this::graphAnchor) : null;
        RenderBody shaderBody=shader==null?null:RenderBody.resolve(source,shader.name(),
                "(Lnet/minecraft/server/packs/resources/ResourceProvider;)V",1,
                (op,cls,member,args)->shaderConstructor(op,cls,member,args)?1:0);
        int[] hits=new int[5];
        int exits=tailOnly?WindowEvents.returnCount(source,levelName,levelArgs):0;
        var dest=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        source.accept(new ClassVisitor(ASM9,dest) {
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] exceptions) {
                MethodVisitor out=super.visitMethod(access,name,desc,signature,exceptions);
                if(buffer) {
                    // Callers may wrap the upload. Capture at the same
                    // getBuffer entry as ProjectionMatrixBufferMixin, with the
                    // receiver checked against the current main pass only.
                    if((access&ACC_STATIC)!=0 || !name.equals("getBuffer") || !desc.equals(upload))return out;
                    return new MethodVisitor(ASM9,out) {
                        @Override public void visitCode(){
                            super.visitCode();
                            super.visitVarInsn(ALOAD,0);
                            super.visitVarInsn(ALOAD,1);
                            super.visitMethodInsn(INVOKESTATIC,BRIDGE,"levelProjection","(Ljava/lang/Object;Ljava/lang/Object;)V",false);
                            hits[0]++;
                        }
                    };
                }
                if(shader!=null) {
                    if(!shaderBody.matches(name,desc))
                        return out;
                    return new MethodVisitor(ASM9,out) {
                        @Override public void visitMethodInsn(int op,String owner,String method,String args,boolean itf) {
                            super.visitMethodInsn(op,owner,method,args,itf);
                            if(shaderConstructor(op,owner,method,args)) {
                                // The original event is still on the operand stack for ModLoader.postEvent.
                                super.visitInsn(DUP);
                                super.visitMethodInsn(INVOKESTATIC,BRIDGE,"shaders","(Ljava/lang/Object;)V",false);
                                hits[0]++;
                            }
                        }
                    };
                }
                boolean display=displayBody!=null && displayBody.matches(name,desc);
                boolean level=levelBody!=null && levelBody.matches(name,desc);
                boolean pass=passBody!=null && passBody.matches(name,desc);
                if(!display && !level && !pass)return out;
                return new MethodVisitor(ASM9,out) {
                    private int remaining=exits;
                    private void call(String name,String desc){
                        super.visitMethodInsn(INVOKESTATIC,BRIDGE,name,desc,false);
                    }
                    @Override public void visitCode(){
                        super.visitCode();
                        if(display)call("resetLevelFrame","()V");
                        if(level && matrix!=null){
                            super.visitVarInsn(ALOAD,0);
                            super.visitVarInsn(ALOAD,cameraSlot(levelArgs));
                            call("enterLevel","(Ljava/lang/Object;Ljava/lang/Object;)V");
                            hits[2]++;
                        }
                    }
                    @Override public void visitFieldInsn(int opcode,String owner,String field,String fieldType) {
                        super.visitFieldInsn(opcode,owner,field,fieldType);
                        if(!display)return;
                        String callback;
                        switch(worldAnchor(opcode,owner,field,fieldType)){
                            case 1 -> {callback="expectLevelProjection";hits[0]++;}
                            case 2 -> {callback="expectCamera";hits[1]++;}
                            case 4 -> {callback="expectRenderer";hits[2]++;}
                            default -> {return;}
                        }
                        super.visitInsn(DUP);
                        call(callback,"(Ljava/lang/Object;)V");
                    }
                    @Override public void visitMethodInsn(int opcode,String owner,String method,String args,boolean itf) {
                        super.visitMethodInsn(opcode,owner,method,args,itf);
                        int mark=graphAnchor(opcode,owner,method,args);
                        if(level && matrix!=null && mark==1){
                            // The graph must have executed, including any passes added by other mods.
                            call("levelGraphFinished","()V");
                            hits[3]++;
                        }
                        if((level || pass) && mark==2) {
                            call("lyricPass","(Z)Z");
                            hits[pass?1:0]++;
                        }
                    }
                    @Override public void visitInsn(int opcode) {
                        if(opcode==RETURN){
                            if(display)call("resetLevelFrame","()V");
                            if(level){
                                if(matrix==null){
                                    if(!tailOnly || --remaining==0){call("afterLevel","()V");hits[0]++;}
                                }
                                else{call("leaveLevel","()V");hits[4]++;}
                            }
                        }
                        super.visitInsn(opcode);
                    }
                };
            }
        },0);
        boolean valid;
        if(shader!=null || buffer)valid=hits[0]==1;
        else if(matrix==null)valid=hits[0]>0;
        else if(game)valid=hits[0]>0 && hits[1]>0 && hits[2]>0;
        else valid=hits[2]==1 && hits[3]==1 && hits[4]>0 && (onTop==null || hits[0]==1 && hits[1]==1);
        if(!valid)throw new IllegalStateException("Player world stages changed in "+source.getClassName()
                +" "+java.util.Arrays.toString(hits));
        return dest.toByteArray();
    }
}
