package com.muoniumplayer.live;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.muoniumplayer.compat.mc.RuntimeHost;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Modifier;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;

/** Optional real-frame handoff, only on lanes whose packaged Mixin also declares GGTU. */
final class GgtuEvents {
    private static final String OWNER="com.maxim.resolutionscaler.render.FramePresentHook";
    private static final String BRIDGE="com/muoniumplayer/live/WindowEvents$Dispatch";
    private GgtuEvents() {}

    static Class<?> target(ClassLoader game)throws IOException {
        if(game.getResource(OWNER.replace('.','/')+".class")==null)return null;
        boolean supported=false;
        try(var stream=RuntimeHost.class.getResourceAsStream("/muonium.mixins.json")){
            if(stream==null)throw new IOException("Missing player Mixin declarations");
            var client=JsonParser.parseReader(new InputStreamReader(stream,StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("client");
            for(var entry:client)if("GgtuPresentMixin".equals(entry.getAsString()))supported=true;
        }
        if(!supported)return null;
        try{
            var hook=Class.forName(OWNER,false,game);
            if(hook.getClassLoader()!=game)throw new IllegalStateException("Foreign presentation loader");
            for(var entry:java.util.List.of(hook.getDeclaredMethod("present",RenderTarget.class),
                    hook.getDeclaredMethod("presentForeign",Runnable.class))){
                if(!Modifier.isPublic(entry.getModifiers()) || !Modifier.isStatic(entry.getModifiers())
                        || entry.getReturnType()!=void.class)throw new NoSuchMethodException(entry.getName());
            }
            return hook;
        }catch(ReflectiveOperationException|IllegalStateException|LinkageError unsupported){
            System.getLogger("MuoniumPlayer/GGTU").log(System.Logger.Level.WARNING,
                    "Unrecognized presenter. The player will composite at the window.",unsupported);
            return null;
        }
    }

    static byte[] wire(byte[] bytes){
        var source=new ClassReader(bytes);
        if(!source.getClassName().equals(OWNER.replace('.','/')))throw new IllegalArgumentException("Wrong presenter");
        var output=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        String expected="("+Type.getDescriptor(RenderTarget.class)+")V";
        int[] sites={0,0};
        source.accept(new ClassVisitor(ASM9,output){
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] exceptions) {
                var original=super.visitMethod(access,name,desc,signature,exceptions);
                boolean main="present".equals(name) && expected.equals(desc);
                boolean foreign="presentForeign".equals(name) && "(Ljava/lang/Runnable;)V".equals(desc);
                if((access&(ACC_STATIC|ACC_PUBLIC))!=(ACC_STATIC|ACC_PUBLIC) || !(main||foreign))return original;
                return new MethodVisitor(ASM9,original){
                    @Override public void visitCode(){
                        super.visitCode();
                        if(main)super.visitVarInsn(ALOAD,0);
                        else super.visitInsn(ACONST_NULL);
                        super.visitMethodInsn(INVOKESTATIC,BRIDGE,"presentRealFrame","(Ljava/lang/Object;)V",false);
                        sites[main?0:1]++;
                    }
                };
            }
        },0);
        if(sites[0]!=1 || sites[1]!=1)throw new IllegalStateException("GGTU presentation signature changed");
        return output.toByteArray();
    }
}
