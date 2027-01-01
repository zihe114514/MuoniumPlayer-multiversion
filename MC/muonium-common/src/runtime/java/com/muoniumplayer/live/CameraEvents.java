package com.muoniumplayer.live;

import com.mojang.blaze3d.vertex.PoseStack;
import com.muoniumplayer.compat.mc.RuntimeCamera;
import com.muoniumplayer.compat.mc.RuntimeHost;
import com.muoniumplayer.compat.mc.RuntimePlayer;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.client.Camera;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.Entity;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;

/** One version's verified camera, world FOV and cinematic overlay stages. */
public final class CameraEvents {
    private static final String CAMERA=Type.getInternalName(Camera.class);
    private static final String BRIDGE=WindowEvents.BRIDGE;
    private static final String HEIGHT="(Ljava/lang/Object;FLjava/lang/invoke/MethodHandle;)V";
    private static final String POSE="(Ljava/lang/Object;FLjava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodHandle;)V";
    private static final String ROLL="(FLjava/lang/Object;Z)F";
    private static final String LEVEL="(Ljava/lang/Object;)V";
    private final boolean modern,oldest,wide;
    private final Class<?> hud,layer;
    private final Consumer<Boolean> gate;
    private final String setup,setupArgs,position,rotation,fov,fovArgs,hudRender,hudArgs;
    private final String renderWorld,xRot;
    private final Handle setPosition,setRotation;

    public CameraEvents(Class<?> level,boolean wide,Class<?> hud,Class<?> graphics,Class<?> delta,
                        Consumer<Boolean> gate,Class<?> layer) {
        this.modern=level==null;
        this.wide=wide;
        this.oldest=hud==GameRenderer.class;
        this.hud=hud;
        this.gate=gate;
        this.layer=layer;
        boolean mapped=CAMERA.equals("net/minecraft/class_4184");
        boolean srg=RuntimeHost.packMethod().equals("m_10525_");
        setup=modern?"alignWithEntity":mapped?"method_19321":srg?"m_90575_":"setup";
        setupArgs=modern?"(F)V":"("+Type.getDescriptor(level)+Type.getDescriptor(Entity.class)+"ZZF)V";
        position=mapped?"method_19327":srg?"m_90584_":"setPosition";
        rotation=mapped?"method_19325":srg?"m_90572_":"setRotation";
        fov=modern?"calculateFov":mapped?"method_3196":srg?"m_109141_":"getFov";
        fovArgs=modern?"(F)F":"(L"+CAMERA+";FZ)"+(wide?"D":"F");
        hudRender=modern?"extractRenderState":mapped?(oldest?"method_3192":"method_1753"):srg?"m_109093_":"render";
        hudArgs=oldest?"(FJZ)V":"("+Type.getDescriptor(graphics)+(delta==null?"":Type.getDescriptor(delta))+")V";
        renderWorld=mapped?"method_3188":srg?"m_109089_":"renderLevel";
        xRot=mapped?"method_19329":srg?"m_90589_":"getXRot";
        // These handles are resolved by Camera itself, with the original protected access.
        setPosition=new Handle(H_INVOKEVIRTUAL,CAMERA,position,"(DDD)V",false);
        setRotation=new Handle(H_INVOKEVIRTUAL,CAMERA,rotation,"(FF)V",false);
    }

    List<Class<?>> targets() {
        var types=new LinkedHashSet<Class<?>>();
        types.add(Camera.class);
        if(!modern)types.add(GameRenderer.class);
        types.add(hud);
        if(gate!=null)types.add(Gui.class);
        if(layer!=null)types.add(layer);
        return List.copyOf(types);
    }
    private static MethodHandle action(String name,String descriptor)throws ReflectiveOperationException {
        return MethodHandles.publicLookup().findStatic(RuntimeCamera.class,name,
                MethodType.fromMethodDescriptorString(descriptor,null));
    }
    void bind(Class<?> bridge)throws ReflectiveOperationException {
        Consumer<Boolean> layers=gate==null?null:value->{if(RuntimePlayer.active())gate.accept(value);};
        MethodHandle[] handlers={action("adjustHeight",HEIGHT),action("pose",POSE),action("roll",ROLL),
                action("fov","(FFZ)F"),action("wideFov","(DFZ)D"),action("clear","()V"),action("level",LEVEL)};
        bridge.getMethod("bindCamera",MethodHandle[].class,Runnable.class,Consumer.class,Runnable.class)
                .invoke(null,handlers,(Runnable)RuntimeCamera::overlay,layers,(Runnable)RuntimePlayer::hud);
    }

    private static final class Matches {
        int height,pose,roll,fov,hud,frame,enter,accept,world;
        void check(boolean camera,boolean lens,boolean overlay,boolean gui,boolean manager,boolean oldest,String type){
            if((camera&&(height!=1 || pose!=1 || roll!=1)) || (lens&&fov<1) || (overlay&&hud!=1)
                    || (gui&&frame!=1) || (manager&&(enter!=1 || accept!=1)) || (oldest&&world!=1))
                throw new IllegalStateException("Camera or HUD contract changed in "+type+" "
                        +List.of(height,pose,roll,fov,hud,frame,enter,accept,world));
        }
    }

    byte[] wire(Class<?> type,byte[] bytes){
        var source=new ClassReader(bytes);
        if(!targets().contains(type)||!Type.getInternalName(type).equals(source.getClassName()))
            throw new IllegalArgumentException("Unexpected cinematic stage");
        var dest=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        boolean camera=type==Camera.class;
        boolean lens=modern?camera:type==GameRenderer.class;
        boolean gui=gate!=null && type==Gui.class;
        boolean manager=type==layer;
        boolean legacy=oldest && type==GameRenderer.class;
        // Resolve only the instructions inside a wrapper. HEAD, TAIL and
        // return-value callbacks still belong to the public entry.
        RenderBody.Anchor height=(op,owner,method,args)->owner.equals(CAMERA)
                && method.equals(position) && args.equals("(DDD)V") ? 1 : 0;
        RenderBody.Anchor roll=(op,owner,method,args)->{
            if(owner.equals(CAMERA)&&method.equals(rotation)&&args.equals("(FFF)V"))return 1;
            if(owner.equals("org/joml/Quaternionf")&&method.equals("rotationYXZ")
                    &&args.equals("(FFF)Lorg/joml/Quaternionf;"))return 2;
            return 0;
        };
        RenderBody alignBody=camera?RenderBody.resolve(source,setup,setupArgs,1,height):null;
        RenderBody rollBody=camera?RenderBody.resolve(source,rotation,"(FF)V",1,
                (op,owner,method,args)->roll.mask(op,owner,method,args)==0?0:1):null;
        RenderBody frameBody=gui?RenderBody.resolve(source,"extractRenderState",
                "(Lnet/minecraft/client/DeltaTracker;ZZ)V",1,(op,owner,method,args)->
                    owner.equals(Type.getInternalName(hud)) && method.equals(hudRender) && args.equals(hudArgs)?1:0):null;
        RenderBody layerBody=manager?RenderBody.resolve(source,"render",hudArgs,1,(op,owner,method,args)->
                owner.equals(source.getClassName()) && method.equals("renderInner") && args.equals(hudArgs)?1:0):null;
        Class<?> angles=layerRotationEvent;
        RenderBody.Anchor level=(op,owner,method,args)->{
            if(angles==null)return owner.equals(CAMERA)&&method.equals(xRot)&&args.equals("()F")?1:0;
            return method.equals("onCameraSetup")
                    && args.equals("(L"+source.getClassName()+";L"+CAMERA+";F)"+Type.getDescriptor(angles))?1:0;
        };
        RenderBody worldBody=legacy?RenderBody.resolve(source,renderWorld,
                "(FJ"+Type.getDescriptor(PoseStack.class)+")V",1,level):null;
        Matches matches=new Matches();
        // @At("TAIL") means only the last return, including in a method with early exits.
        int[] tails={0,0};
        if(camera||type==hud)source.accept(new ClassVisitor(ASM9){
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] exceptions){
                int index=camera&&name.equals(setup)&&desc.equals(setupArgs)?0:
                        type==hud&&name.equals(hudRender)&&desc.equals(hudArgs)?1:-1;
                if(index<0)return null;
                return new MethodVisitor(ASM9){
                    @Override public void visitInsn(int opcode){if(opcode==RETURN)tails[index]++;}
                };
            }
        },ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        source.accept(new ClassVisitor(ASM9,dest) {
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] exceptions) {
                var out=super.visitMethod(access,name,desc,signature,exceptions);
                boolean align=camera&&name.equals(setup)&&desc.equals(setupArgs);
                boolean adjust=alignBody!=null && alignBody.matches(name,desc);
                boolean rotate=rollBody!=null && rollBody.matches(name,desc);
                boolean zoom=lens&&name.equals(fov)&&desc.equals(fovArgs);
                boolean overlay=type==hud&&name.equals(hudRender)&&desc.equals(hudArgs);
                boolean frame=frameBody!=null && frameBody.matches(name,desc);
                boolean layers=manager&&name.equals("render")&&desc.equals(hudArgs);
                boolean layerDraw=layerBody!=null && layerBody.matches(name,desc);
                boolean world=worldBody!=null && worldBody.matches(name,desc);
                if(!align&&!adjust&&!rotate&&!zoom&&!overlay&&!frame&&!layers&&!layerDraw&&!world)return out;
                return new MethodVisitor(ASM9,out) {
                    private void call(String event,String signature){
                        super.visitMethodInsn(INVOKESTATIC,BRIDGE,event,signature,false);
                    }
                    private void canceled(boolean value){
                        super.visitInsn(value?ICONST_1:ICONST_0);call("hudGate","(Z)V");
                    }
                    // Some 1.x production classes end setup() with a CHOP frame
                    // dropping even the receiver. The JVM cannot read an erased local.
                    // Retain only the original parameters our callbacks consume. Refuse
                    // the site if an optimizer actually reuses one of those slots.
                    private Object required(int slot) {
                        if(modern)return null;
                        if((align||adjust||rotate) && slot==0)return CAMERA;
                        if((align||adjust) && slot==5 || zoom && slot==2)return FLOAT;
                        if(zoom && slot==3)return INTEGER;
                        return null;
                    }
                    @Override public void visitVarInsn(int opcode,int slot) {
                        if(opcode>=ISTORE && opcode<=ASTORE) {
                            Object expected=required(slot);
                            if(expected!=null && !(expected==FLOAT && opcode==FSTORE || expected==INTEGER && opcode==ISTORE)
                                    || (opcode==DSTORE||opcode==LSTORE)&&required(slot+1)!=null)
                                throw new IllegalStateException("Camera input slot reused: "+slot);
                        }
                        super.visitVarInsn(opcode,slot);
                    }
                    @Override public void visitFrame(int kind,int n,Object[] locals,int size,Object[] stack){
                        if(modern || !(align||adjust||rotate||zoom)){super.visitFrame(kind,n,locals,size,stack);return;}
                        if(kind!=F_NEW)throw new IllegalStateException("Expected an expanded camera frame");
                        int minimum=(align||adjust)?6:zoom?4:1;
                        int count=Math.max(n,minimum);
                        Object[] stable=Arrays.copyOf(locals,count);
                        Arrays.fill(stable,n,count,TOP);
                        for(int i=0;i<minimum;i++){
                            Object expected=required(i);
                            if(expected!=null){
                                if(stable[i]!=TOP && !expected.equals(stable[i]))
                                    throw new IllegalStateException("Unexpected camera input at "+i);
                                stable[i]=expected;
                            }
                        }
                        super.visitFrame(F_NEW,count,stable,size,stack);
                    }
                    @Override public void visitCode(){
                        super.visitCode();
                        if(align)call("clearCamera","()V");
                        if(layers){canceled(true);matches.enter++;}
                    }
                    @Override public void visitInsn(int op){
                        if(align && op==RETURN && --tails[0]==0){
                            super.visitVarInsn(ALOAD,0);
                            super.visitVarInsn(FLOAD,modern?1:5);
                            super.visitLdcInsn(setPosition);super.visitLdcInsn(setRotation);
                            call("cinePose",POSE);matches.pose++;
                        }
                        if(overlay && op==RETURN && --tails[1]==0){call("cineOverlay","()V");matches.hud++;}
                        if(zoom && op==(wide?DRETURN:FRETURN)){
                            super.visitVarInsn(FLOAD,modern?1:2);
                            if(modern)super.visitInsn(ICONST_1);else super.visitVarInsn(ILOAD,3);
                            call(wide?"wideFov":"cineFov",wide?"(DFZ)D":"(FFZ)F");matches.fov++;
                        }
                        super.visitInsn(op);
                    }
                    @Override public void visitMethodInsn(int op,String owner,String method,String args,boolean itf){
                        int unit=rotate?roll.mask(op,owner,method,args):0;
                        if(unit!=0) {
                            super.visitVarInsn(ALOAD,0);super.visitInsn(unit==1?ICONST_1:ICONST_0);
                            call("cineRoll",ROLL);matches.roll++;
                        }
                        boolean boundary=frame && owner.equals(Type.getInternalName(hud))&&method.equals(hudRender)&&args.equals(hudArgs);
                        if(boundary)canceled(false);
                        if(layerDraw && owner.equals(source.getClassName())&&method.equals("renderInner")&&args.equals(hudArgs)) {
                            canceled(false);matches.accept++;
                        }
                        boolean levelAngle=world && level.mask(op,owner,method,args)==1;
                        if(levelAngle && angles==null){
                            super.visitVarInsn(ALOAD,4);
                            call("cineLevel",LEVEL);matches.world++;
                        }
                        super.visitMethodInsn(op,owner,method,args,itf);
                        if(adjust && matches.height==0 && height.mask(op,owner,method,args)==1){
                            super.visitVarInsn(ALOAD,0);super.visitVarInsn(FLOAD,modern?1:5);
                            super.visitLdcInsn(setPosition);
                            call("eyeHeight",HEIGHT);matches.height++;
                        }
                        if(boundary){call("playerHud","()V");matches.frame++;}
                        if(levelAngle && angles!=null) {
                            super.visitInsn(DUP);call("cineLevel",LEVEL);matches.world++;
                        }
                    }
                };
            }
        },modern?0:ClassReader.EXPAND_FRAMES);
        matches.check(camera,lens,type==hud,gui,manager,legacy,source.getClassName());
        return dest.toByteArray();
    }

    private static Class<?> layerRotationEvent;
    public static void cameraAngles(Class<?> type){layerRotationEvent=type;}
}
