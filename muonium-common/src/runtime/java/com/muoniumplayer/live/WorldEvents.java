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
    private static final String BRIDGE = "com/muoniumplayer/live/WindowEvents$Dispatch";
    private static final String PASS = "(Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;"
            + "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"
            + "Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"
            + "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;Z)V";

    private final String gameArgs, levelName, levelArgs, projection, upload;
    private final BiConsumer<Object,Object> matrix;
    private final Runnable after;
    private final BooleanSupplier onTop;
    private record ShaderEvent(String name, String type, java.util.function.Consumer<Object> register) {}
    private final ShaderEvent shader;

    private WorldEvents(String gameArgs, String levelName, String levelArgs, String projection, String upload,
                        BiConsumer<Object,Object> matrix, Runnable after, BooleanSupplier onTop, ShaderEvent shader) {
        this.gameArgs=gameArgs;
        this.levelName=levelName;
        this.levelArgs=levelArgs;
        this.projection=projection;
        this.upload=upload;
        this.matrix=matrix;
        this.after=after;
        this.onTop=onTop;
        this.shader=shader;
    }

    /** 26.x captures the actual level UBO upload, then draws after the world frame graph. */
    public static WorldEvents submits(String gameArgs, String levelName, String levelArgs,
                                      Class<?> buffer, Class<?> slice, BiConsumer<Object,Object> matrix,
                                      Runnable after, BooleanSupplier onTop) {
        return new WorldEvents(gameArgs,levelName,levelArgs,Type.getInternalName(buffer),
                "(Lorg/joml/Matrix4f;)"+Type.getDescriptor(slice),matrix,after,onTop,null);
    }

    /** Only the versions whose normal Fabric entry uses a LevelRenderer tail Mixin. */
    public static WorldEvents tail(String name, String descriptor, Runnable draw) {
        return new WorldEvents(null,name,descriptor,null,null,null,draw,null,null);
    }

    /** The two older FML clients post a real shader registration event on every client reload. */
    public static WorldEvents shaders(String name,Class<?> event,java.util.function.Consumer<Object> register) {
        if(!"RegisterShadersEvent".equals(event.getSimpleName()))
            throw new IllegalArgumentException("Expected the client shader event");
        return new WorldEvents(null,null,null,null,null,null,null,null,
                new ShaderEvent(name,Type.getInternalName(event),register));
    }

    List<Class<?>> targets() {
        if (shader!=null) return List.of(GameRenderer.class);
        if (matrix==null) return List.of(LevelRenderer.class);
        return onTop==null ? List.of(GameRenderer.class) : List.of(GameRenderer.class,LevelRenderer.class);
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

    byte[] wire(Class<?> type,byte[] bytes) {
        var source=new ClassReader(bytes);
        boolean game=type==GameRenderer.class;
        if(!targets().contains(type) || !source.getClassName().equals(game?GAME:LEVEL))
            throw new IllegalStateException("Unexpected player world pass");
        int[] hits=new int[2];
        var dest=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        source.accept(new ClassVisitor(ASM9,dest) {
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] exceptions) {
                MethodVisitor out=super.visitMethod(access,name,desc,signature,exceptions);
                if(shader!=null) {
                    if(!name.equals(shader.name()) || !desc.equals("(Lnet/minecraft/server/packs/resources/ResourceProvider;)V"))
                        return out;
                    return new MethodVisitor(ASM9,out) {
                        @Override public void visitMethodInsn(int op,String owner,String method,String args,boolean itf) {
                            super.visitMethodInsn(op,owner,method,args,itf);
                            if(op==INVOKESPECIAL && owner.equals(shader.type()) && method.equals("<init>")
                                    && args.equals("(Lnet/minecraft/server/packs/resources/ResourceProvider;Ljava/util/List;)V")) {
                                // The original event is still on the operand stack for ModLoader.postEvent.
                                super.visitInsn(DUP);
                                super.visitMethodInsn(INVOKESTATIC,BRIDGE,"shaders","(Ljava/lang/Object;)V",false);
                                hits[0]++;
                            }
                        }
                    };
                }
                boolean level=levelName.equals(name) && levelArgs.equals(desc);
                boolean pass=onTop!=null && name.equals("addMainPass") && desc.equals(PASS);
                if(game ? !(name.equals("renderLevel") && desc.equals(gameArgs)) : !level && !pass) return out;
                return new MethodVisitor(ASM9,out) {
                    private boolean levelBuffer;
                    @Override public void visitFieldInsn(int opcode,String owner,String field,String fieldType) {
                        if(game && opcode==GETFIELD && owner.equals(GAME) && fieldType.equals("L"+projection+";"))
                            levelBuffer=field.equals("levelProjectionMatrixBuffer");
                        super.visitFieldInsn(opcode,owner,field,fieldType);
                    }
                    @Override public void visitMethodInsn(int opcode,String owner,String method,String args,boolean itf) {
                        // Only the getBuffer directly consuming this GameRenderer's level buffer.
                        // Do not record HUD, item, shadow or auxiliary view projections.
                        if(game && levelBuffer && opcode==INVOKEVIRTUAL && owner.equals(projection)
                                && method.equals("getBuffer") && args.equals(upload)) {
                            super.visitInsn(DUP2);
                            super.visitMethodInsn(INVOKESTATIC,BRIDGE,"levelProjection","(Ljava/lang/Object;Ljava/lang/Object;)V",false);
                            hits[0]++;
                        }
                        levelBuffer=false;
                        super.visitMethodInsn(opcode,owner,method,args,itf);
                        if(opcode!=INVOKEVIRTUAL || !owner.equals(LEVEL)) return;
                        if(game && method.equals(levelName) && args.equals(levelArgs)) {
                            super.visitMethodInsn(INVOKESTATIC,BRIDGE,"afterLevel","()V",false);
                            hits[1]++;
                        } else if(!game && onTop!=null && method.equals("frameHasAlwaysOnTopGizmos") && args.equals("()Z")) {
                            // Fabric 26.3/26.4: an ordinary frame may have lyrics but no debug gizmos.
                            super.visitMethodInsn(INVOKESTATIC,BRIDGE,"lyricPass","(Z)Z",false);
                            hits[pass?1:0]++;
                        }
                    }
                    @Override public void visitInsn(int opcode) {
                        if(!game && matrix==null && opcode==RETURN) {
                            super.visitMethodInsn(INVOKESTATIC,BRIDGE,"afterLevel","()V",false);
                            hits[0]++;
                        }
                        super.visitInsn(opcode);
                    }
                };
            }
        },0);
        if(shader!=null ? hits[0]!=1 : matrix==null ? hits[0]<1 : hits[0]!=1 || hits[1]!=1)
            throw new IllegalStateException("Player world sites changed in "+source.getClassName()
                    +" ("+hits[0]+", "+hits[1]+")");
        return dest.toByteArray();
    }
}
