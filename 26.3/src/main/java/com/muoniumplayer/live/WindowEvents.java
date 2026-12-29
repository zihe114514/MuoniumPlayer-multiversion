package com.muoniumplayer.live;

import java.lang.classfile.*;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.security.ProtectionDomain;

/** Late equivalents of the 26.3 window Mixin event sites. No rendering lives here. */
public final class WindowEvents {
    private WindowEvents() {}
    private static final String GL="com.mojang.renderpearl.backend.opengl.GlSurface";
    private static final String VK="com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface";
    private static final String DEVICE="com.mojang.renderpearl.backend.vulkan.VulkanDevice";
    private static final String BLIT="(Lcom/mojang/renderpearl/backend/api/CommandEncoderBackend;Lcom/mojang/renderpearl/api/textures/GpuTextureView;)V";
    private static final String DISPATCH="com.muoniumplayer.live.WindowEvents$Dispatch";
    private static final ClassDesc SELF=ClassDesc.of(DISPATCH);
    private static final MethodTypeDesc NO_ARGS=MethodTypeDesc.ofDescriptor("()V");
    private static final MethodTypeDesc VK_ARGS=MethodTypeDesc.ofDescriptor("(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V");
    // Only this small java.base-only event relay is visible to the game's window implementation.
    public static final class Dispatch {
    private static volatile MethodHandle gl,vk,presented,closing;
    public static void glPresent() throws Throwable { if(gl!=null)gl.invokeExact(); }
    public static void vkBlit(Object device,Object encoder,Object view) throws Throwable {
        if(vk!=null)vk.invokeExact(device,encoder,view);
    }
    public static void afterPresent() throws Throwable { if(presented!=null)presented.invokeExact(); }
    public static void closing() throws Throwable { if(closing!=null)closing.invokeExact(); }

    public static void bind(Class<?> player) throws ReflectiveOperationException {
        var lookup=MethodHandles.publicLookup();
        var empty=MethodType.methodType(void.class);
        gl=lookup.findStatic(player,"glPresent",empty);
        vk=lookup.findStatic(player,"vkBlit",MethodType.methodType(void.class,Object.class,Object.class,Object.class));
        presented=lookup.findStatic(player,"afterPresent",empty);
        closing=lookup.findStatic(player,"closing",empty);
    }

    }

    private static Class<?> registerDispatch(Class<?> surface,Class<?> platform,java.nio.file.Path cache)throws Exception {
        if(platform==null)return Class.forName(DISPATCH,true,surface.getClassLoader());
        // The game and the attached player have independent class loaders. Publish
        // the four window callbacks only, never the player or its dependencies.
        String path=DISPATCH.replace('.','/')+".class";
        java.nio.file.Path bridge=java.nio.file.Files.createTempFile(cache,"window-",".jar");
        try(var out=new java.util.jar.JarOutputStream(java.nio.file.Files.newOutputStream(bridge));
            var source=WindowEvents.class.getResourceAsStream("/"+path)){
            out.putNextEntry(new java.util.jar.JarEntry(path));
            source.transferTo(out);
            out.closeEntry();
        }
        bridge.toFile().deleteOnExit();
        return (Class<?>)platform.getMethod("registerWindowEvents",java.nio.file.Path.class).invoke(null,bridge);
    }

    static void register(Instrumentation vm, Class<?> surface, Class<?> entry,java.nio.file.Path cache,Class<?> platform) throws Exception {
        boolean vulkan=surface.getName().equals(VK);
        if(!(vulkan || surface.getName().equals(GL)) || !vm.isRetransformClassesSupported() || !vm.isModifiableClass(surface))
            throw new UnsupportedOperationException("Unsupported 26.3 window");
        Class<?> bridge=registerDispatch(surface,platform,cache);
        if(Class.forName(DISPATCH,false,surface.getClassLoader())!=bridge)throw new IllegalStateException("Incompatible window loader");
        bridge.getMethod("bind",Class.class).invoke(null,entry);
        final class WindowListener implements ClassFileTransformer {
            boolean wired;
            Throwable failure;
            final int[] found=new int[3];
            @Override public byte[] transform(ClassLoader loader,String name,Class<?> target,ProtectionDomain domain,byte[] data) {
                if(target!=surface)return null;
                try{
                    var hierarchy=ClassHierarchyResolver.ofResourceParsing(surface.getClassLoader()).cached();
                    var codec=ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(hierarchy));
                    var model=codec.parse(data);
                    java.util.Arrays.fill(found,0);
                    ClassTransform calls=(owner,element)->{
                        if(!(element instanceof MethodModel method)){owner.with(element);return;}
                        boolean present=method.methodName().equalsString("present") && method.methodType().equalsString("()V");
                        boolean close=method.methodName().equalsString("close") && method.methodType().equalsString("()V");
                        boolean blit=vulkan && method.methodName().equalsString("blitFromTexture") && method.methodType().equalsString(BLIT);
                        if(!present && !close && !blit){owner.with(element);return;}
                        owner.transformMethod(method,MethodTransform.transformingCode(new CodeTransform(){
                            @Override public void atStart(CodeBuilder out){
                                if(present && !vulkan)out.invokestatic(SELF,"glPresent",NO_ARGS);
                                if(close){out.invokestatic(SELF,"closing",NO_ARGS);found[1]++;}
                                if(blit){
                                    out.aload(0).getfield(ClassDesc.of(VK),"device",ClassDesc.of(DEVICE))
                                       .aload(1).aload(2).invokestatic(SELF,"vkBlit",VK_ARGS);
                                    found[2]++;
                                }
                            }
                            @Override public void accept(CodeBuilder out,CodeElement instruction){
                                if(present && instruction instanceof ReturnInstruction){
                                    out.invokestatic(SELF,"afterPresent",NO_ARGS);found[0]++;
                                }
                                out.with(instruction);
                            }
                        }));
                    };
                    byte[] updated=codec.transformClass(model,calls);
                    wired=found[0]>0 && found[1]==1 && (!vulkan || found[2]==1);
                    return wired?updated:null;
                }catch(RuntimeException | LinkageError mismatch){
                    failure=mismatch;
                    return null;
                }
            }
        }
        var listener=new WindowListener();
        vm.addTransformer(listener,true);
        try{vm.retransformClasses(surface);}
        finally{vm.removeTransformer(listener);}
        if(!listener.wired)throw new IllegalStateException("No matching 26.3 presentation event: "
                +surface.getSimpleName()+" "+java.util.Arrays.toString(listener.found),listener.failure);
    }
}
