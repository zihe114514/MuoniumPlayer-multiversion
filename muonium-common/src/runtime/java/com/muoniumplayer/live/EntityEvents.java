package com.muoniumplayer.live;

import com.mojang.blaze3d.vertex.PoseStack;
import com.muoniumplayer.compat.mc.RuntimeHost;
import com.muoniumplayer.compat.mc.RuntimePlayer;
import com.muoniumplayer.core.ncm.music.MusicSpin;
import com.muoniumplayer.core.ncm.music.TransparentMode;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.*;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;

/** The player owns its render state. There are no added fields on Minecraft entities. */
public final class EntityEvents {
    private static final String BRIDGE="com/muoniumplayer/live/WindowEvents$Dispatch";
    private static final String PAIR="(Ljava/lang/Object;Ljava/lang/Object;)V";
    private static final String POSE=Type.getInternalName(PoseStack.class);
    private static final String ENTITY=Type.getInternalName(Entity.class);
    private static final String LOCAL=Type.getInternalName(LocalPlayer.class);
    private static final Map<Object,float[]> SCALES=Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<ArrayDeque<Integer>> DEPTH=ThreadLocal.withInitial(ArrayDeque::new);
    private final String state,model,draw,head;
    private final boolean mapped=ENTITY.equals("net/minecraft/class_1297");
    private final boolean srg=RuntimeHost.packMethod().equals("m_10525_");
    private final BiConsumer<PoseStack,Entity> rotate;

    private EntityEvents(String state,String model,String draw,String head,BiConsumer<PoseStack,Entity> rotate){
        this.state=state;this.model=model;this.draw=draw;this.head=head;this.rotate=rotate;
    }
    public static EntityEvents extracted(Class<?> state,Class<?> camera,Class<?> collector){
        return new EntityEvents(Type.getInternalName(state),null,
                "("+Type.getDescriptor(state)+Type.getDescriptor(camera)+"DDDL"+POSE+";"+Type.getDescriptor(collector)+")V",null,null);
    }
    public static EntityEvents immediate(Class<?> model,Class<?> buffers,BiConsumer<PoseStack,Entity> rotate){
        return new EntityEvents(null,Type.getInternalName(model),
                "(L"+ENTITY+";DDDFFL"+POSE+";"+Type.getDescriptor(buffers)+"I)V",
                "("+Type.getDescriptor(LivingEntity.class)+"FFL"+POSE+";"+Type.getDescriptor(buffers)+"I)V",rotate);
    }
    List<Class<?>> targets(){
        return state==null?List.of(EntityRenderDispatcher.class,LivingEntityRenderer.class,LocalPlayer.class):
                List.of(EntityRenderDispatcher.class,LocalPlayer.class);
    }

    void bind(Class<?> bridge)throws ReflectiveOperationException{
        var h=MethodHandle.class;
        var lookup=MethodHandles.publicLookup();
        var angle=MethodType.methodType(float.class,float.class);
        BiConsumer<Object,Object> collect=this::collect;
        BiConsumer<Object,Object> begin=this::begin;
        BiConsumer<Object,Object> end=this::end;
        bridge.getMethod("bindEntities",BiConsumer.class,BiConsumer.class,BiConsumer.class,h,h)
                .invoke(null,collect,begin,end,lookup.findStatic(EntityEvents.class,"yaw",angle),
                        lookup.findStatic(EntityEvents.class,"pitch",angle));
    }
    public static void clear(){SCALES.clear();DEPTH.remove();}
    private void collect(Object result,Object source){
        if(!RuntimePlayer.active() || result==null)return;
        RuntimeHost.animateEntity((Entity)source,result);
        if(state!=null){
            if(TransparentMode.isEnabled())SCALES.put(result,new float[]{TransparentMode.widthScale(),TransparentMode.heightScale()});
            else if(!SCALES.isEmpty())SCALES.remove(result);
        }
    }
    private void begin(Object value,Object matrix){
        if(!RuntimePlayer.active())return;
        PoseStack pose=(PoseStack)matrix;
        if(state!=null){
            float[] scales=SCALES.isEmpty()?null:SCALES.get(value);
            if(scales!=null){pose.pushPose();pose.scale(scales[0],scales[1],1f);}
            return;
        }
        int pushed=0;
        if(value instanceof LivingEntity living){
            boolean self=living==Minecraft.getInstance().player;
            if(MusicSpin.entitySpins(self,living instanceof Player,true)){
                pose.pushPose();pushed++;
                rotate.accept(pose,living);
            }
            if(TransparentMode.isEnabled()){
                pose.pushPose();pushed++;
                pose.scale(TransparentMode.widthScale(),TransparentMode.heightScale(),1f);
            }
        }
        DEPTH.get().push(pushed);
    }
    private void end(Object value,Object matrix){
        if(!RuntimePlayer.active())return;
        PoseStack pose=(PoseStack)matrix;
        if(state!=null){
            if(!SCALES.isEmpty() && SCALES.containsKey(value))pose.popPose();
        }else {
            var stack=DEPTH.get();
            if(!stack.isEmpty())for(int n=stack.pop();n>0;n--)pose.popPose();
        }
    }
    public static float yaw(float current){return RuntimePlayer.active()?MusicSpin.packetYaw(current):current;}
    public static float pitch(float current){return RuntimePlayer.active()?MusicSpin.packetPitch(current):current;}
    private String id(String name,String intermediary,String forge){return mapped?intermediary:srg?forge:name;}

    byte[] wire(Class<?> type,byte[] bytes){
        ClassReader source=new ClassReader(bytes);
        String owner=source.getClassName();
        if(!targets().contains(type)||!owner.equals(Type.getInternalName(type)))throw new IllegalArgumentException(owner);
        var output=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        boolean modern=state!=null,entities=type==EntityRenderDispatcher.class,local=type==LocalPlayer.class;
        String extractArgs="(L"+ENTITY+";F)L"+state+";";
        String submitName=modern?id("submit","method_72976",""):id("render","method_3954","m_114384_");
        String fire=modern?id("displayFireAnimation","field_53335",""):id("displayFireAnimation","method_5862","m_6051_");
        int[] hits=new int[4];
        source.accept(new ClassVisitor(ASM9,output){
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] exceptions){
                var out=super.visitMethod(access,name,desc,signature,exceptions);
                boolean extract=entities && modern && name.equals(id("extractEntity","method_72977","")) && desc.equals(extractArgs);
                boolean submit=entities && name.equals(submitName) && desc.equals(draw);
                boolean position=local && name.equals(id("sendPosition","method_3136","m_108640_")) && desc.equals("()V");
                boolean animate=type==LivingEntityRenderer.class && desc.equals(head) && name.equals(id("render","method_4054","m_7392_"));
                if(!extract&&!submit&&!position&&!animate)return out;
                return new MethodVisitor(ASM9,out){
                    private void event(String method,String args){super.visitMethodInsn(INVOKESTATIC,BRIDGE,method,args,false);}
                    private void drawEvent(String method){
                        super.visitVarInsn(ALOAD,1);super.visitVarInsn(ALOAD,modern?9:10);event(method,PAIR);
                    }
                    @Override public void visitInsn(int opcode){
                        if(extract && opcode==ARETURN){
                            super.visitInsn(DUP);super.visitVarInsn(ALOAD,1);event("playerEntity",PAIR);hits[0]++;
                        }
                        super.visitInsn(opcode);
                    }
                    @Override public void visitFieldInsn(int op,String cls,String field,String descriptor){
                        if(submit && modern && op==GETFIELD && cls.equals(state) && field.equals(fire)
                                && descriptor.equals("Z") && hits[2]==0){drawEvent("endEntity");hits[2]++;}
                        super.visitFieldInsn(op,cls,field,descriptor);
                    }
                    @Override public void visitMethodInsn(int op,String cls,String method,String args,boolean itf){
                        if(submit && !modern && cls.equals(ENTITY) && method.equals(fire) && args.equals("()Z")){
                            drawEvent("endEntity");hits[2]++;
                        }
                        super.visitMethodInsn(op,cls,method,args,itf);
                        if(submit && hits[1]==0 && cls.equals(POSE)
                                && method.equals(id("translate","method_22904","m_85837_")) && args.equals("(DDD)V")){
                            drawEvent("beginEntity");hits[1]++;
                        }
                        if(animate && cls.equals(model) && method.equals(id("setupAnim","method_2819","m_6973_"))
                                && args.equals("(L"+ENTITY+";FFFFF)V")){
                            super.visitVarInsn(ALOAD,0);
                            super.visitFieldInsn(GETFIELD,owner,id("model","field_4737","f_115290_"),"L"+model+";");
                            super.visitVarInsn(ALOAD,1);event("playerEntity",PAIR);hits[0]++;
                        }
                        if(position && cls.equals(LOCAL) && args.equals("()F")){
                            if(method.equals(id("getYRot","method_36454","m_146908_"))){event("playerYaw","(F)F");hits[0]++;}
                            if(method.equals(id("getXRot","method_36455","m_146909_"))){event("playerPitch","(F)F");hits[1]++;}
                        }
                    }
                };
            }
        },0);
        boolean valid=entities?(!modern || hits[0]>0) && hits[1]==1 && hits[2]==1:
                local?hits[0]>0 && hits[0]==hits[1]:hits[0]==1;
        if(!valid)throw new IllegalStateException("Player animation targets changed: "+owner+" "+Arrays.toString(hits));
        return output.toByteArray();
    }
}
