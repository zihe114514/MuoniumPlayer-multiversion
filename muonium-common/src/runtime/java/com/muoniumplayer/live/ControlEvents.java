package com.muoniumplayer.live;

import com.muoniumplayer.compat.mc.RuntimeControls;
import com.muoniumplayer.compat.mc.RuntimeHost;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.Options;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.MusicManager;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;

/**
 * Client music shortcuts, music-card input and the vanilla music gate. Only the
 * game's own handlers are eligible. No native window callbacks or system hotkeys.
 */
public final class ControlEvents {
    private static final String BRIDGE="com/muoniumplayer/live/WindowEvents$Dispatch";
    private static final String KEYS=Type.getDescriptor(KeyMapping[].class);
    private static final String SOUND=Type.getDescriptor(SoundInstance.class);
    private static final String OPTIONS=Type.getInternalName(Options.class);
    private static final String KEY_ARGS="(JIIILjava/lang/Object;)V";
    private static final String BUTTON_ARGS="(JILjava/lang/Object;I)Z";
    private static final String MOVE_ARGS="(JDDZ)V";
    private static final String SCROLL_ARGS="(JDD)V";
    private static final String DUCK_ARGS="(Ljava/lang/Object;)Z";
    private static final String OPTIONS_ARGS="(Ljava/lang/Object;)Ljava/lang/Object;";

    private final Class<?> screen,list;
    private final boolean modern,relative;
    private final String keyArgs,buttonArgs,moveArgs;
    private final String key,button,scroll,move,tick,current,mappings;

    public ControlEvents(Class<?> screen,Class<?> list,Class<?> keyEvent,Class<?> buttonEvent,boolean relative){
        this.screen=screen;
        this.list=list;
        this.relative=relative;
        modern=keyEvent!=null;
        keyArgs=modern?"(JI"+Type.getDescriptor(keyEvent)+")V":"(JIIII)V";
        buttonArgs=modern?"(J"+Type.getDescriptor(buttonEvent)+"I)V":"(JIII)V";
        moveArgs=relative?"(JDDDD)V":"(JDD)V";
        // Production Fabric 1.x and Forge 1.20.1 use their own mapping namespaces.
        boolean intermediary=KeyMapping.class.getName().equals("net.minecraft.class_304");
        boolean srg=RuntimeHost.packMethod().equals("m_10525_");
        key=intermediary?"method_1466":srg?"m_90893_":"keyPress";
        button=intermediary?"method_1601":srg?"m_91530_":modern?"onButton":"onPress";
        scroll=intermediary?"method_1598":srg?"m_91526_":"onScroll";
        move=intermediary?"method_1600":srg?"m_91561_":"onMove";
        tick=intermediary?"method_18669":srg?"m_120183_":"tick";
        current=intermediary?"field_5574":srg?"f_120179_":"currentMusic";
        mappings=intermediary?"field_1839":srg?"f_92059_":"keyMappings";
    }

    List<Class<?>> targets(){
        return List.of(KeyboardHandler.class,MouseHandler.class,MusicManager.class,Options.class,screen,list);
    }
    private static MethodHandle handler(String name,String args)throws ReflectiveOperationException {
        return MethodHandles.publicLookup().findStatic(RuntimeControls.class,name,
                MethodType.fromMethodDescriptorString(args,null));
    }
    void bind(Class<?> bridge)throws ReflectiveOperationException {
        var h=MethodHandle.class;
        bridge.getMethod("bindControls",h,h,h,h,h,h,h).invoke(null,handler("musicKey",KEY_ARGS),
                handler("musicCard",BUTTON_ARGS),handler("scroll",SCROLL_ARGS),handler("endScroll","()V"),handler("move",MOVE_ARGS),
                handler("vanillaMusic",DUCK_ARGS),handler("options",OPTIONS_ARGS));
    }

    byte[] wire(Class<?> type,byte[] bytes) {
        ClassReader source=new ClassReader(bytes);
        if(!targets().contains(type) || !source.getClassName().equals(Type.getInternalName(type)))
            throw new IllegalStateException("Unexpected music control target");
        boolean keyboard=type==KeyboardHandler.class,mouse=type==MouseHandler.class;
        boolean mixer=type==MusicManager.class,options=type==Options.class||type==screen||type==list;
        ClassWriter writer=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        int[] matched=new int[4];
        source.accept(new ClassVisitor(ASM9,writer){
            @Override public FieldVisitor visitField(int access,String name,String desc,String signature,Object value) {
                if(mixer && name.equals(current) && desc.equals(SOUND))matched[3]++;
                return super.visitField(access,name,desc,signature,value);
            }
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] exceptions){
                MethodVisitor out=super.visitMethod(access,name,desc,signature,exceptions);
                boolean press=keyboard && name.equals(key) && desc.equals(keyArgs);
                boolean card=mouse && name.equals(button) && desc.equals(buttonArgs);
                boolean wheel=mouse && name.equals(scroll) && desc.equals(SCROLL_ARGS);
                boolean motion=mouse && name.equals(move) && desc.equals(moveArgs);
                boolean duck=mixer && name.equals(tick) && desc.equals("()V");
                if(!press && !card && !wheel && !motion && !duck && !options)return out;
                return new MethodVisitor(ASM9,out){
                    private void call(String method,String signature){
                        super.visitMethodInsn(INVOKESTATIC,BRIDGE,method,signature,false);
                    }
                    private void cancelIfHandled(){
                        // Both cancellable methods return void. The original start has an empty stack.
                        var vanilla=new Label();
                        super.visitJumpInsn(IFEQ,vanilla);
                        super.visitInsn(RETURN);
                        super.visitLabel(vanilla);
                        super.visitFrame(F_SAME,0,null,0,null);
                    }
                    @Override public void visitCode(){
                        super.visitCode();
                        if(press){
                            super.visitVarInsn(LLOAD,1);
                            if(modern){
                                super.visitInsn(ICONST_0);super.visitInsn(ICONST_0);
                                super.visitVarInsn(ILOAD,3);super.visitVarInsn(ALOAD,4);
                            }else{
                                super.visitVarInsn(ILOAD,3);super.visitVarInsn(ILOAD,4);
                                super.visitVarInsn(ILOAD,5);super.visitInsn(ACONST_NULL);
                            }
                            call("musicKey",KEY_ARGS);matched[0]++;
                        }else if(card){
                            super.visitVarInsn(LLOAD,1);
                            if(modern){super.visitInsn(ICONST_0);super.visitVarInsn(ALOAD,3);}
                            else{super.visitVarInsn(ILOAD,3);super.visitInsn(ACONST_NULL);}
                            super.visitVarInsn(ILOAD,4);
                            call("musicCard",BUTTON_ARGS);cancelIfHandled();matched[0]++;
                        }else if(wheel){
                            super.visitVarInsn(LLOAD,1);super.visitVarInsn(DLOAD,3);super.visitVarInsn(DLOAD,5);
                            call("musicScroll",SCROLL_ARGS);matched[1]++;
                        }else if(motion){
                            super.visitVarInsn(LLOAD,1);
                            super.visitVarInsn(DLOAD,relative?7:3);super.visitVarInsn(DLOAD,relative?9:5);
                            super.visitInsn(relative?ICONST_1:ICONST_0);
                            call("cineMove",MOVE_ARGS);matched[2]++;
                        }else if(duck){
                            super.visitVarInsn(ALOAD,0);
                            super.visitFieldInsn(GETFIELD,source.getClassName(),current,SOUND);
                            call("vanillaMusic",DUCK_ARGS);cancelIfHandled();matched[0]++;
                        }
                    }
                    @Override public void visitInsn(int opcode){
                        if(wheel && opcode==RETURN)call("endScroll","()V");
                        super.visitInsn(opcode);
                    }
                    @Override public void visitFieldInsn(int op,String owner,String field,String descriptor){
                        super.visitFieldInsn(op,owner,field,descriptor);
                        if(options && op==GETFIELD && owner.equals(OPTIONS) && field.equals(mappings)
                                && descriptor.equals(KEYS)){
                            // Final arrays on Fabric are never reassigned. Only the controls
                            // and the options serializer see this session's additional keys.
                            call("musicOptions",OPTIONS_ARGS);
                            super.visitTypeInsn(CHECKCAST,KEYS);matched[0]++;
                        }
                    }
                };
            }
        },0);
        if((options ? matched[0]<1 : matched[0]!=1) || (mouse&&(matched[1]!=1 || matched[2]!=1))
                || (mixer&&matched[3]!=1))
            throw new IllegalStateException("Missing music control hook in "+source.getClassName()
                    +" "+java.util.Arrays.toString(matched));
        return writer.toByteArray();
    }
}
