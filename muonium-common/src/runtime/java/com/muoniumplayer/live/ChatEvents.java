package com.muoniumplayer.live;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.muoniumplayer.compat.mc.RuntimeHost;
import java.util.List;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.renderer.GameRenderer;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;

/** Frame boundaries for the player's optional IRC client. Only the documented
 * GUI ranges of the selected game's own renderer can reach the IRC layer queue. */
public final class ChatEvents {
    private static final String BRIDGE=WindowEvents.BRIDGE;
    private static final String OBJECT="Ljava/lang/Object;";
    private final Class<?> renderer;
    private Class<?> items;
    public ChatEvents withItemAtlas(Class<?> atlas) {
        if(!atlas.getName().equals("net.minecraft.client.gui.render.GuiItemAtlas"))
            throw new IllegalArgumentException("Wrong item atlas");
        items=atlas;
        return this;
    }
    private final String chatName,chatArgs,render,renderArgs,extract,extractArgs;
    private final String gui,guiArgs,guiRender,draw,draws,execute,rangeArgs;
    private final boolean legacy,split,guiStart;

    public ChatEvents(String version,Class<?> graphics,Class<?> delta,Class<?> renderer,Class<?> slice,
                      Class<?> buffer,Class<?> indices) {
        this.renderer=renderer;
        boolean mapped=Type.getInternalName(ChatComponent.class).equals("net/minecraft/class_338");
        boolean forge=RuntimeHost.packMethod().equals("m_10525_");
        boolean current=version.startsWith("26.");
        boolean singleChatOffset=version.equals("26.4")||version.equals("26.4.1");
        boolean modernGui=version.equals("26.3")||singleChatOffset;
        split=buffer!=null;
        legacy=!current;
        guiStart=current && !version.equals("26.1.2");
        chatName=forge?"m_280165_":mapped?(version.equals("1.21.11")?"method_75804":"method_1805"):
                current?"extractRenderState":"render";
        String prefix="("+Type.getDescriptor(graphics);
        if(current)chatArgs=prefix+"Lnet/minecraft/client/gui/Font;"+(singleChatOffset?"I":"III")+
                "Lnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V";
        else if(version.equals("1.21.11"))chatArgs=prefix+Type.getDescriptor(net.minecraft.client.gui.Font.class)+"IIIZZ)V";
        else chatArgs=prefix+(version.equals("1.20.1")?"III)V":"IIIZ)V");
        render=mapped?"method_3192":"render";
        renderArgs=modernGui?"()V":delta==null?"(FJZ)V":"("+Type.getDescriptor(delta)+"Z)V";
        extract=guiStart?"extract":"extractGui";
        extractArgs=guiStart?"(Lnet/minecraft/client/DeltaTracker;Z)V":"(Lnet/minecraft/client/DeltaTracker;ZZ)V";
        gui=renderer==null?null:Type.getInternalName(renderer);
        guiArgs=split?"("+Type.getDescriptor(slice)+")V":"()V";
        guiRender=mapped?"method_70890":"render";
        draw=mapped?"method_71291":"draw";
        draws=mapped?"field_59915":"draws";
        execute=mapped?"method_71289":"executeDrawRange";
        rangeArgs=renderer==null?null:"(Ljava/util/function/Supplier;"+Type.getDescriptor(RenderTarget.class)
                +Type.getDescriptor(slice)+(split?Type.getDescriptor(slice)+Type.getDescriptor(buffer)
                +Type.getDescriptor(indices):"")+"II)V";
    }
    List<Class<?>> targets(){
        if(items!=null)return List.of(ChatComponent.class,GameRenderer.class,renderer,items);
        return renderer==null?List.of(ChatComponent.class):List.of(ChatComponent.class,GameRenderer.class,renderer);
    }

    // 26.3 and 26.4 create a fresh GuiItemAtlas for the IRC scratch pass. Only
    // augment its color usage, never the depth texture or an existing GPU image.
    private static byte[] colorUsage(ClassReader source){
        var result=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        int[] hits={0,0};
        source.accept(new ClassVisitor(ASM9,result){
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] exceptions){
                var out=super.visitMethod(access,name,desc,signature,exceptions);
                if(!name.equals("<init>") || !desc.equals("(Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;II)V"))
                    return out;
                return new MethodVisitor(ASM9,out){
                    boolean color;
                    @Override public void visitFieldInsn(int op,String owner,String field,String type){
                        if(op==GETSTATIC && owner.equals("com/mojang/renderpearl/api/GpuFormat")
                                && type.equals("L"+owner+";"))color=field.equals("RGBA8_UNORM");
                        super.visitFieldInsn(op,owner,field,type);
                    }
                    @Override public void visitMethodInsn(int op,String owner,String name,String desc,boolean itf){
                        if(op==INVOKEINTERFACE && owner.equals("com/mojang/renderpearl/api/device/GpuDevice")
                                && name.equals("createTexture") && desc.equals("(Ljava/lang/String;ILcom/mojang/renderpearl/api/GpuFormat;IIII)Lcom/mojang/renderpearl/api/textures/GpuTexture;")){
                            hits[1]++;
                            if(color){
                                // Preserve the real flags supplied by the caller, including flags added by other mods.
                                super.visitLdcInsn(new Handle(H_INVOKEINTERFACE,owner,name,desc,true));
                                super.visitMethodInsn(INVOKESTATIC,BRIDGE,"chatColorTexture",
                                        "(Ljava/lang/Object;Ljava/lang/String;ILjava/lang/Object;IIIILjava/lang/invoke/MethodHandle;)Ljava/lang/Object;",false);
                                super.visitTypeInsn(CHECKCAST,"com/mojang/renderpearl/api/textures/GpuTexture");
                                hits[0]++;
                                color=false;
                                return;
                            }
                        }
                        super.visitMethodInsn(op,owner,name,desc,itf);
                    }
                };
            }
        },0);
        if(hits[0]!=1 || hits[1]!=2)throw new IllegalStateException("Item atlas layout changed");
        return result.toByteArray();
    }

    byte[] wire(Class<?> type,byte[] bytes) {
        var source=new ClassReader(bytes);
        if(!targets().contains(type)||!source.getClassName().equals(Type.getInternalName(type)))
            throw new IllegalArgumentException("Invalid IRC GUI target");
        if(type==items)return colorUsage(source);
        var output=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        int[] sites=new int[4];
        source.accept(new ClassVisitor(ASM9,output){
            @Override public FieldVisitor visitField(int flags,String name,String desc,String signature,Object value){
                if(type==renderer && name.equals(draws) && desc.equals("Ljava/util/List;"))sites[3]++;
                return super.visitField(flags,name,desc,signature,value);
            }
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] failures){
                var out=super.visitMethod(access,name,desc,signature,failures);
                boolean chat=type==ChatComponent.class && name.equals(chatName) && desc.equals(chatArgs);
                boolean paint=type==GameRenderer.class && name.equals(render) && desc.equals(renderArgs);
                boolean start=legacy?paint:type==GameRenderer.class && name.equals(extract) && desc.equals(extractArgs);
                boolean layer=type==renderer && name.equals(draw)&&desc.equals(guiArgs);
                if(!chat&&!paint&&!start&&!layer)return out;
                return new MethodVisitor(ASM9,out){
                    @Override public void visitCode(){
                        super.visitCode();
                        if(chat){
                            super.visitMethodInsn(INVOKESTATIC,BRIDGE,"ownsChat","()Z",false);
                            Label vanilla=new Label();
                            super.visitJumpInsn(IFEQ,vanilla);super.visitInsn(RETURN);
                            super.visitLabel(vanilla);super.visitFrame(F_SAME,0,null,0,null);sites[0]++;
                        }
                        if(start&&!guiStart)begin();
                    }
                    private void begin(){
                        super.visitMethodInsn(INVOKESTATIC,BRIDGE,"beginChat","()V",false);
                        sites[0]++;
                    }
                    @Override public void visitMethodInsn(int op,String cls,String method,String args,boolean itf){
                        if(start && guiStart && cls.equals(Type.getInternalName(Gui.class)) && method.equals("extractRenderState")
                                &&args.equals("(Lnet/minecraft/client/DeltaTracker;ZZ)V"))begin();
                        if(layer && op==INVOKEVIRTUAL && cls.equals(gui) && method.equals(execute)&&args.equals(rangeArgs)){
                            super.visitVarInsn(ALOAD,0);
                            super.visitFieldInsn(GETFIELD,gui,draws,"Ljava/util/List;");
                            super.visitLdcInsn(new Handle(H_INVOKEVIRTUAL,gui,execute,rangeArgs,false));
                            String signature="("+OBJECT.repeat(split?7:4)+"IILjava/util/List;Ljava/lang/invoke/MethodHandle;)V";
                            super.visitMethodInsn(INVOKESTATIC,BRIDGE,split?"chatRangeWithBuffers":"chatRange",signature,false);
                            sites[2]++;
                            return;
                        }
                        super.visitMethodInsn(op,cls,method,args,itf);
                        if(paint&&cls.equals(gui)&&method.equals(guiRender)&&args.equals(guiArgs)){
                            super.visitMethodInsn(INVOKESTATIC,BRIDGE,"finishChat","()V",false);sites[1]++;
                        }
                    }
                };
            }
        },0);
        boolean matched=type==renderer?sites[2]==2&&sites[3]==1:sites[0]==1 && (type==ChatComponent.class || sites[1]==1);
        if(!matched)throw new IllegalStateException("Missing IRC foreground stage in "+type+" "+java.util.Arrays.toString(sites));
        return output.toByteArray();
    }
}
