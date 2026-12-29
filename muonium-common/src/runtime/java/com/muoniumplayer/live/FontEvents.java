package com.muoniumplayer.live;

import com.muoniumplayer.compat.mc.RuntimeAssets;
import com.muoniumplayer.compat.mc.RuntimeHost;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.font.FontManager;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;

/** Observe the same provider definitions, completions and option changes as the bundled IRC.
 * MC still owns the futures, access to resources, ordering and the selected glyphs. */
final class FontEvents {
    private static final String OWNER=Type.getInternalName(FontManager.class);
    private static final String BRIDGE="com/muoniumplayer/live/WindowEvents$Dispatch";
    private static final String FUTURE="Ljava/util/concurrent/CompletableFuture;";
    private static final String RESOURCES=Type.getDescriptor(ResourceManager.class);
    private static final String OPTIONS=Type.getDescriptor(Options.class);
    private static final String OBJECT="Ljava/lang/Object;";
    private static final String LIST="Ljava/util/List;";
    private static final String SET="Ljava/util/Set;";
    private static final String MAP="Ljava/util/Map;";
    private static final String EXECUTOR="Ljava/util/concurrent/Executor;";
    private final boolean mapped=OWNER.equals("net/minecraft/class_378");
    private final boolean srg=RuntimeHost.packMethod().equals("m_10525_");
    private final boolean oldest,storage;
    private final String id;
    FontEvents(String version){
        oldest=version.equals("1.20.1");
        storage=oldest || version.equals("1.21.1");
        id=mapped?"Lnet/minecraft/class_2960;":storage || version.equals("1.21.10")
                ?"Lnet/minecraft/resources/ResourceLocation;":"Lnet/minecraft/resources/Identifier;";
    }
    private String name(String named,String intermediary,String forge){
        return mapped?intermediary:srg?forge:named;
    }
    List<Class<?>> targets(){
        return storage?List.of(FontManager.class,FontSet.class):List.of(FontManager.class);
    }

    static void bind(Class<?> bridge)throws ReflectiveOperationException{
        var loader=FontEvents.class.getClassLoader();
        loader.loadClass("com.muoniumplayer.chat.ChatRuntime").getMethod("enableRuntimeUi").invoke(null);
        var observer=loader.loadClass("com.muoniumplayer.irc.atomchat.font.NativeFontLifecycle");
        var lookup=MethodHandles.publicLookup();
        var empty=MethodType.methodType(void.class);
        var future=CompletableFuture.class;
        var hooks=new MethodHandle[]{
                lookup.findStatic(observer,"begin",empty),
                lookup.findStatic(observer,"definitions",MethodType.methodType(void.class,List.class,Object.class)),
                lookup.findStatic(observer,"loaded",MethodType.methodType(future,future,Object.class,Object.class)),
                lookup.findStatic(observer,"publish",MethodType.methodType(void.class,Object.class)),
                lookup.findStatic(observer,"invalidate",empty),
                lookup.findStatic(observer,"resolved",MethodType.methodType(void.class,Object.class,Object.class))
        };
        BooleanSupplier mounted=RuntimeAssets::mounted;
        java.util.function.Supplier<Object> options=()->Minecraft.getInstance().options;
        bridge.getMethod("bindFonts",BooleanSupplier.class,java.util.function.Supplier.class,MethodHandle[].class)
                .invoke(null,mounted,options,hooks);
    }

    byte[] wire(Class<?> type,byte[] bytes){
        var source=new ClassReader(bytes);
        if(!targets().contains(type) || !source.getClassName().equals(Type.getInternalName(type)))
            throw new IllegalArgumentException("Wrong font manager or storage");
        boolean manager=type==FontManager.class;
        String key="L"+OWNER+(mapped?"$class_8534;":"$BuilderId;");
        String prepared="L"+OWNER+(mapped?"$class_8536;":"$Preparation;");
        String factory=mapped?"Lnet/minecraft/class_389$class_8539;":
                "Lnet/minecraft/client/gui/font/providers/GlyphProviderDefinition$Loader;";
        var output=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        var hits=new java.util.HashSet<String>();
        String sets=name("fontSets","field_2259","");
        String filter=name("getFontOptions","method_57026","");
        String filterArgs="("+OPTIONS+")"+SET;
        source.accept(new ClassVisitor(ASM9,output){
            @Override public FieldVisitor visitField(int flags,String name,String desc,String signature,Object value) {
                if(manager && !storage && name.equals(sets) && desc.equals(MAP) && (flags&ACC_STATIC)==0)hits.add("sets");
                return super.visitField(flags,name,desc,signature,value);
            }
            @Override public MethodVisitor visitMethod(int flags,String method,String desc,String signature,String[] failures){
                var out=super.visitMethod(flags,method,desc,signature,failures);
                boolean isStatic=(flags&ACC_STATIC)!=0;
                if(manager && !storage && isStatic && method.equals(filter) && desc.equals(filterArgs))hits.add("filter");
                boolean prepare=manager && !isStatic && method.equals(name("prepare","method_51608","m_284410_"))
                        && desc.equals("("+RESOURCES+EXECUTOR+")"+FUTURE);
                boolean stack=manager && isStatic && method.equals(name("loadResourceStack","method_51619","m_284270_"))
                        && desc.equals("("+LIST+id+")"+LIST);
                boolean loaded=manager && !isStatic && method.equals(name("safeLoad","method_51613","m_284357_"))
                        && desc.equals("("+key+factory+RESOURCES+EXECUTOR+")"+FUTURE);
                boolean apply=manager && !isStatic && method.equals(name("apply","method_51614","m_284460_"))
                        && desc.equals("("+prepared+Type.getDescriptor(ProfilerFiller.class)+")V");
                boolean options=manager && !isStatic && (oldest
                        ?method.equals(name("setRenames","method_27541","m_95011_")) && desc.equals("("+MAP+")V")
                        :method.equals(name("updateOptions","method_57024","")) && desc.equals("("+OPTIONS+")V"));
                boolean reload=!manager && !isStatic && method.equals(name("reload",oldest?"method_2004":"method_57036","m_95071_"))
                        && desc.equals("("+(oldest?LIST:SET)+")V");
                if(!prepare && !stack && !loaded && !apply && !options && !reload)return out;
                return new MethodVisitor(ASM9,out){
                    // Several 1.x builds discard the resource identifier in the final
                    // stack map. Only retain an unmodified original parameter. Never
                    // reinterpret a local that the host has assigned another value.
                    private String retained(int slot){
                        if(stack && slot==1)return id.substring(1,id.length()-1);
                        if(reload && slot==0)return Type.getInternalName(FontSet.class);
                        if(reload && slot==1)return oldest?"java/util/List":"java/util/Set";
                        if(!storage && (apply||options) && slot==0)return OWNER;
                        return null;
                    }
                    @Override public void visitVarInsn(int opcode,int slot){
                        if(opcode>=ISTORE && opcode<=ASTORE && (retained(slot)!=null ||
                                (opcode==DSTORE||opcode==LSTORE) && retained(slot+1)!=null))
                            throw new IllegalStateException("Font argument slot reused: "+method+" "+slot);
                        super.visitVarInsn(opcode,slot);
                    }
                    @Override public void visitFrame(int kind,int n,Object[] locals,int size,Object[] operands){
                        int minimum=retained(1)!=null?2:retained(0)!=null?1:0;
                        if(minimum==0){super.visitFrame(kind,n,locals,size,operands);return;}
                        if(kind!=F_NEW)throw new IllegalStateException("Expected expanded font frames");
                        int total=Math.max(n,minimum);
                        Object[] fixed=java.util.Arrays.copyOf(locals,total);
                        java.util.Arrays.fill(fixed,n,total,TOP);
                        for(int i=0;i<minimum;i++){
                            var expected=retained(i);
                            if(expected==null)continue;
                            if(fixed[i]!=TOP && !expected.equals(fixed[i]))
                                throw new IllegalStateException("Font parameter changed: "+method+" "+i);
                            fixed[i]=expected;
                        }
                        super.visitFrame(F_NEW,total,fixed,size,operands);
                    }
                    private void send(String callback,String args){
                        super.visitMethodInsn(INVOKESTATIC,BRIDGE,callback,args,false);
                    }
                    @Override public void visitCode(){
                        super.visitCode();
                        if(prepare){send("beginFonts","()V");hits.add("begin");}
                        if(apply){
                            super.visitVarInsn(ALOAD,1);
                            send("publishFonts","("+OBJECT+")V");
                        }
                        if(storage && (apply || options)){
                            send("invalidateFonts","()V");
                            hits.add(apply?"apply":"options");
                        }
                    }
                    @Override public void visitInsn(int opcode){
                        if(stack && opcode==ARETURN){
                            super.visitInsn(DUP);
                            super.visitVarInsn(ALOAD,1);
                            send("defineFonts","("+LIST+OBJECT+")V");hits.add("definitions");
                        }else if(loaded && opcode==ARETURN){
                            super.visitVarInsn(ALOAD,1);
                            super.visitVarInsn(ALOAD,3);
                            send("loadFont","("+FUTURE+OBJECT+OBJECT+")"+FUTURE);hits.add("load");
                        }else if(!storage && (apply||options) && opcode==RETURN){
                            super.visitVarInsn(ALOAD,0);
                            super.visitFieldInsn(GETFIELD,OWNER,sets,MAP);
                            super.visitLdcInsn(new Handle(H_INVOKESTATIC,OWNER,filter,filterArgs,false));
                            send("resolveFonts","("+MAP+"Ljava/lang/invoke/MethodHandle;)V");
                            hits.add(apply?"apply":"options");
                        }else if(reload && opcode==RETURN){
                            super.visitVarInsn(ALOAD,0);
                            super.visitVarInsn(ALOAD,1);
                            send("resolveStorage","("+OBJECT+OBJECT+")V");hits.add("reload");
                        }
                        super.visitInsn(opcode);
                    }
                };
            }
        },ClassReader.EXPAND_FRAMES);
        if(hits.size()!=(manager?(storage?5:7):1))throw new IllegalStateException("Unrecognized font pipeline "+type+" "+hits);
        return output.toByteArray();
    }
}
