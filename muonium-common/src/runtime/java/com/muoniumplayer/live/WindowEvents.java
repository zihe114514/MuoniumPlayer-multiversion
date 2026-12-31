package com.muoniumplayer.live;

import com.muoniumplayer.compat.mc.RuntimeHost;
import com.muoniumplayer.compat.mc.RuntimePlayer;
import com.muoniumplayer.compat.mc.RuntimeAssets;
import net.minecraft.server.packs.repository.PackRepository;
import java.io.IOException;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.*;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;

/**
 * Late equivalents of the player window Mixins. The host supplies typed,
 * compile-checked Minecraft sites. Nothing about the rendering algorithm lives here.
 * ASM comes from the game's loader and is never bundled into the player.
 */
public final class WindowEvents {
    private WindowEvents() {}
    public static final String DISPATCH="com.muoniumplayer.live.WindowEvents$DispatchV2";
    static final String BRIDGE=DISPATCH.replace('.','/');
    private static final String VK_ARGS="(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V";
    private static final String MAIN_ARGS="(Ljava/lang/Object;II)V";

    // Only these JDK-typed callbacks cross the game / player class loader boundary.
    public static final class DispatchV2 {
        private static volatile MethodHandle gl,vk,presented,blit,closing,packs;
        private static Set<Class<?>> sectionOwners;
        private static volatile Map<String,MethodHandle> sectionMethods;
        public static void bindSections(Set<Class<?>> owners,Map<String,MethodHandle> methods) {
            sectionOwners=owners;
            sectionMethods=methods;
        }
        public static java.lang.invoke.CallSite sectionCall(java.lang.invoke.MethodHandles.Lookup caller,
                                                            String name,java.lang.invoke.MethodType signature) {
            var entries=sectionMethods;
            var method=entries==null?null:entries.get(name);
            if(method==null || !sectionOwners.contains(caller.lookupClass()) || !signature.equals(method.type()))
                throw new IllegalStateException("Unrecognized section call "+name);
            return new java.lang.invoke.ConstantCallSite(method);
        }
        private static volatile java.util.function.Consumer<Object> realFrame;
        public static void bindRealFrame(java.util.function.Consumer<Object> present){realFrame=present;}
        public static void presentRealFrame(Object target){
            var handler=realFrame;
            if(handler!=null)handler.accept(target);
        }
        // The game renderer supplies the original draw range at its own call site.
        // Out of session, or when IRC has no pending layers, it is called unchanged.
        private static volatile java.util.function.BooleanSupplier fontsMounted;
        private static java.util.function.Supplier<Object> fontOptions;
        private static MethodHandle[] fonts;
        public static void bindFonts(java.util.function.BooleanSupplier mounted,java.util.function.Supplier<Object> options,
                                     MethodHandle[] callbacks){
            fonts=callbacks;
            fontOptions=options;
            fontsMounted=mounted;
        }
        private static boolean observeFonts(){return fontsMounted!=null && fontsMounted.getAsBoolean();}
        public static void beginFonts()throws Throwable{
            if(observeFonts())fonts[0].invokeExact();
        }
        public static void defineFonts(List<?> stack,Object id)throws Throwable{
            if(observeFonts())fonts[1].invokeExact(stack,id);
        }
        public static java.util.concurrent.CompletableFuture<?> loadFont(
                java.util.concurrent.CompletableFuture<?> provider,Object key,Object resources)throws Throwable{
            return observeFonts()?(java.util.concurrent.CompletableFuture<?>)fonts[2].invokeExact(provider,key,resources):provider;
        }
        public static void publishFonts(Object preparation)throws Throwable{
            if(observeFonts())fonts[3].invokeExact(preparation);
        }
        public static void invalidateFonts()throws Throwable{
            if(observeFonts())fonts[4].invokeExact();
        }
        public static void resolveFonts(Map<?,?> sets,MethodHandle filter)throws Throwable{
            if(observeFonts())fonts[5].invokeExact((Object)sets,(Object)filter.invoke(fontOptions.get()));
        }
        public static void resolveStorage(Object storage,Object options)throws Throwable{
            if(observeFonts())fonts[5].invokeExact(storage,options);
        }

        private static volatile MethodHandle[] chat;
        public static void bindChat(MethodHandle[] handlers) { chat=handlers; }
        public static Object chatColorTexture(Object device,String label,int usage,Object format,
                                              int width,int height,int depth,int mips,MethodHandle create)throws Throwable{
            MethodHandle[] active=chat;
            if(active!=null && active[5]!=null)usage=(int)active[5].invokeExact(usage);
            return create.invoke(device,label,usage,format,width,height,depth,mips);
        }
        public static void beginChat()throws Throwable {
            MethodHandle[] active=chat;
            if(active!=null && active[0]!=null)active[0].invokeExact();
        }
        public static void finishChat()throws Throwable {
            MethodHandle[] active=chat;
            if(active!=null && active[1]!=null)active[1].invokeExact();
        }
        public static boolean ownsChat()throws Throwable {
            MethodHandle[] active=chat;
            return active!=null && (boolean)active[2].invokeExact();
        }
        public static void chatRange(Object renderer,Object label,Object target,Object matrices,
                                     int from,int to,List<?> draws,MethodHandle original)throws Throwable {
            MethodHandle[] active=chat;
            if(active==null || !(boolean)active[3].invokeExact()){
                original.invoke(renderer,label,target,matrices,from,to);
                return;
            }
            int next=from;
            for(int i=from;i<to;i++){
                Object draw=draws.get(i);
                if(!(boolean)active[4].invokeExact(draw,false))continue;
                if(next<i)original.invoke(renderer,label,target,matrices,next,i);
                next=(boolean)active[4].invokeExact(draw,true)?i:i+1;
            }
            if(next<to)original.invoke(renderer,label,target,matrices,next,to);
        }
        public static void chatRangeWithBuffers(Object renderer,Object label,Object target,Object matrices,Object transform,
                                                Object indices,Object indexType,int from,int to,
                                                List<?> draws,MethodHandle original)throws Throwable {
            MethodHandle[] active=chat;
            if(active==null || !(boolean)active[3].invokeExact()){
                original.invoke(renderer,label,target,matrices,transform,indices,indexType,from,to);
                return;
            }
            int next=from;
            for(int i=from;i<to;i++){
                Object draw=draws.get(i);
                if(!(boolean)active[4].invokeExact(draw,false))continue;
                if(next<i)original.invoke(renderer,label,target,matrices,transform,indices,indexType,next,i);
                next=(boolean)active[4].invokeExact(draw,true)?i:i+1;
            }
            if(next<to)original.invoke(renderer,label,target,matrices,transform,indices,indexType,next,to);
        }
        private static volatile java.util.function.BiConsumer<Object,Object> entities,begin,end;
        private static volatile MethodHandle yaw,pitch;
        public static void bindEntities(java.util.function.BiConsumer<Object,Object> extract,
                java.util.function.BiConsumer<Object,Object> start,java.util.function.BiConsumer<Object,Object> finish,
                MethodHandle y,MethodHandle p){
            entities=extract;begin=start;end=finish;yaw=y;pitch=p;
        }
        public static void playerEntity(Object result,Object source){if(entities!=null)entities.accept(result,source);}
        public static void beginEntity(Object value,Object pose){if(begin!=null)begin.accept(value,pose);}
        public static void endEntity(Object value,Object pose){if(end!=null)end.accept(value,pose);}
        public static float playerYaw(float current)throws Throwable{return yaw==null?current:(float)yaw.invokeExact(current);}
        public static float playerPitch(float current)throws Throwable{return pitch==null?current:(float)pitch.invokeExact(current);}
        private static volatile MethodHandle[] camera;
        private static volatile Runnable cinematic,playerHud;
        private static volatile java.util.function.Consumer<Boolean> gate;
        public static void bindCamera(MethodHandle[] view,Runnable overlay,java.util.function.Consumer<Boolean> layers,
                                      Runnable hud){
            camera=view;cinematic=overlay;gate=layers;playerHud=hud;
        }
        public static void eyeHeight(Object view,float delta,MethodHandle set)throws Throwable{
            if(camera!=null)camera[0].invokeExact(view,delta,set);
        }
        public static void cinePose(Object view,float delta,MethodHandle set,MethodHandle turn)throws Throwable{
            if(camera!=null)camera[1].invokeExact(view,delta,set,turn);
        }
        public static float cineRoll(float value,Object view,boolean degrees)throws Throwable{
            return camera==null?value:(float)camera[2].invokeExact(value,view,degrees);
        }
        public static float cineFov(float value,float delta,boolean world)throws Throwable{
            return camera==null?value:(float)camera[3].invokeExact(value,delta,world);
        }
        public static double wideFov(double value,float delta,boolean world)throws Throwable{
            return camera==null?value:(double)camera[4].invokeExact(value,delta,world);
        }
        public static void clearCamera()throws Throwable { if(camera!=null)camera[5].invokeExact(); }
        public static void cineLevel(Object value)throws Throwable{ if(camera!=null)camera[6].invokeExact(value); }
        public static void hudGate(boolean canceled){if(gate!=null)gate.accept(canceled);}
        public static void playerHud(){if(playerHud!=null)playerHud.run();}
        public static void cineOverlay(){if(cinematic!=null)cinematic.run();}
        private static volatile MethodHandle musicKey,card,scroll,scrollEnd,motion,duck,bindings;
        public static void bindControls(MethodHandle k,MethodHandle c,MethodHandle wheel,MethodHandle wheelEnd,
                                        MethodHandle m,MethodHandle d,MethodHandle keys) {
            musicKey=k;card=c;scroll=wheel;scrollEnd=wheelEnd;motion=m;duck=d;bindings=keys;
        }
        public static void musicKey(long window,int key,int scan,int action,Object event)throws Throwable {
            if(musicKey!=null)musicKey.invokeExact(window,key,scan,action,event);
        }
        public static boolean musicCard(long window,int code,Object event,int action)throws Throwable {
            return card!=null && (boolean)card.invokeExact(window,code,event,action);
        }
        public static void musicScroll(long window,double x,double y)throws Throwable {
            if(scroll!=null)scroll.invokeExact(window,x,y);
        }
        public static void endScroll()throws Throwable { if(scrollEnd!=null)scrollEnd.invokeExact(); }
        public static void cineMove(long window,double x,double y,boolean relative)throws Throwable {
            if(motion!=null)motion.invokeExact(window,x,y,relative);
        }
        public static boolean vanillaMusic(Object sound)throws Throwable {
            return duck!=null && (boolean)duck.invokeExact(sound);
        }
        public static Object musicOptions(Object original)throws Throwable {
            return bindings==null?original:(Object)bindings.invokeExact(original);
        }
        private static volatile java.util.function.BiConsumer<Object,Object> projection;
        private static volatile Runnable afterWorld;
        private static volatile java.util.function.Consumer<Object> shaderRegistration;
        public static void bindShaders(java.util.function.Consumer<Object> registration){shaderRegistration=registration;}
        public static void shaders(Object event){if(shaderRegistration!=null)shaderRegistration.accept(event);}
        private static volatile java.util.function.BooleanSupplier top;
        public static void bindWorld(java.util.function.BiConsumer<Object,Object> matrix, Runnable draw,
                                     java.util.function.BooleanSupplier gate) {
            projection=matrix;afterWorld=draw;top=gate;
        }
        // Main-view identity is established by the game on the render thread.
        // Extra shadow passes must never consume the main view's projection.
        private static Object expectedBuffer, cameraState, renderer;
        private static boolean uploaded, graphComplete;
        private static int levelDepth;
        public static void resetLevelFrame(){
            expectedBuffer=cameraState=renderer=null;
            uploaded=graphComplete=false;
            levelDepth=0;
        }
        public static void expectCamera(Object current){if(levelDepth==0)cameraState=current;}
        public static void expectRenderer(Object current){if(levelDepth==0 && uploaded)renderer=current;}
        public static void expectLevelProjection(Object owner){if(levelDepth==0)expectedBuffer=owner;}
        public static void levelProjection(Object buffer,Object matrix) {
            if(buffer!=expectedBuffer || levelDepth!=0)return;
            expectedBuffer=null;
            uploaded=true;
            if(projection!=null)projection.accept(buffer,matrix);
        }
        public static void enterLevel(Object level,Object camera){
            if(levelDepth>0){levelDepth++;return;}
            if(!uploaded || level!=renderer || camera==null || camera!=cameraState)return;
            levelDepth=1;
            graphComplete=false;
        }
        public static void levelGraphFinished(){if(levelDepth==1)graphComplete=true;}
        public static void leaveLevel(){
            if(levelDepth==0 || --levelDepth>0)return;
            boolean rendered=graphComplete;
            resetLevelFrame();
            if(rendered)afterLevel();
        }
        public static void afterLevel(){if(afterWorld!=null)afterWorld.run();}
        public static boolean lyricPass(boolean vanilla) { return vanilla || (top!=null && top.getAsBoolean()); }
        public static List<?> resources(List<?> selected,Object repository) throws Throwable {
            return packs==null?selected:(List<?>)packs.invokeExact(selected,repository);
        }
        public static void glPresent() throws Throwable { if(gl!=null)gl.invokeExact(); }
        public static void vkBlit(Object device,Object encoder,Object view) throws Throwable {
            if(vk!=null)vk.invokeExact(device,encoder,view);
        }
        public static void afterBlit(Object target,int width,int height) throws Throwable {
            if(blit!=null)blit.invokeExact(target,width,height);
        }
        public static void afterPresent() throws Throwable { if(presented!=null)presented.invokeExact(); }
        public static void closing() throws Throwable { if(closing!=null)closing.invokeExact(); }
        public static void bind(MethodHandle g,MethodHandle v,MethodHandle p,MethodHandle b,MethodHandle c,MethodHandle r){
            gl=g;vk=v;presented=p;blit=b;closing=c;packs=r;
        }
    }

    private enum Stage { GL,VULKAN,BLIT,WINDOW,RESOURCES }
    public static final class Site {
        final Class<?> target;
        final Stage stage;
        final String name,descriptor,device,field;
        private Site(Class<?> target,Stage stage,String name,String descriptor,String device,String field){
            this.target=target;this.stage=stage;this.name=name;this.descriptor=descriptor;this.device=device;this.field=field;
        }
        public static Site resources(String method){
            return new Site(PackRepository.class,Stage.RESOURCES,method,"()Ljava/util/List;",null,null);
        }
        public static Site gl(Class<?> surface){return new Site(surface,Stage.GL,"present","()V",null,null);}
        public static Site vulkan(Class<?> surface,Class<?> device,String field,Class<?> encoder,Class<?> view){
            return new Site(surface,Stage.VULKAN,"blitFromTexture","("+Type.getDescriptor(encoder)+Type.getDescriptor(view)+")V",
                    Type.getDescriptor(device),field);
        }
        public static Site blit(Class<?> renderTarget,String method,boolean sized){
            return new Site(renderTarget,Stage.BLIT,method,sized?"(II)V":"()V",null,null);
        }
        public static Site window(Class<?> window){return new Site(window,Stage.WINDOW,"close","()V",null,null);}
    }

    private static Class<?> relay(Instrumentation vm,ClassLoader game,Class<?> platform,Path cache)throws Exception{
        if(platform==null){
            try { return Class.forName(DISPATCH,true,game); }
            catch(ClassNotFoundException isolated){
                // Legacy ModLauncher uses the platform class loader as its parent.
                // Its instrumented game classes only need the JDK-only event relay.
            }
        }
        Path path=Files.createTempFile(cache,"window-",".jar");
        path.toFile().deleteOnExit();
        try(var out=new JarOutputStream(Files.newOutputStream(path));var source=WindowEvents.class.getResourceAsStream("/"+BRIDGE+".class")){
            if(source==null)throw new IOException("Missing player window callback");
            out.putNextEntry(new JarEntry(BRIDGE+".class"));source.transferTo(out);out.closeEntry();
        }
        if(platform!=null)return (Class<?>)platform.getMethod("registerWindowEvents",Path.class).invoke(null,path);
        try(var callbacks=new java.util.jar.JarFile(path.toFile())){
            vm.appendToBootstrapClassLoaderSearch(callbacks);
        }
        return Class.forName(DISPATCH,true,game);
    }

    public static String register(Instrumentation vm,Path cache,Class<?> platform,Class<?> gameType,
                                  WorldEvents world)throws Exception{
        if(!vm.isRetransformClassesSupported())return "runtime_unsupported";
        var sites=new ArrayList<>(RuntimeHost.sites());
        if(sites.isEmpty())return "graphics_backend";
        sites.add(Site.resources(RuntimeHost.packMethod()));
        var game=gameType.getClassLoader();
        var bindings=new LinkedHashMap<Class<?>,java.util.function.UnaryOperator<byte[]>>();
        for(Site site:sites)bindings.put(site.target,bytes->wire(site,bytes));
        if(world!=null)for(Class<?> target:world.targets())bindings.put(target,bytes->world.wire(target,bytes));
        var terrain=TerrainEvents.forVersion(com.muoniumplayer.MuoniumPlayerClient.MC_VERSION);
        if(terrain!=null)for(Class<?> target:terrain.targets())bindings.merge(target,bytes->terrain.optional(target,bytes),
                (first,next)->bytes->next.apply(first.apply(bytes)));
        var controls=RuntimeHost.controls();
        for(Class<?> target:controls.targets())bindings.put(target,bytes->controls.wire(target,bytes));
        var entities=RuntimeHost.entityEvents();
        for(Class<?> target:entities.targets())bindings.put(target,bytes->entities.wire(target,bytes));
        var camera=RuntimeHost.cameraEvents();
        for(Class<?> target:camera.targets())bindings.merge(target,bytes->camera.wire(target,bytes),
                (first,next)->bytes->next.apply(first.apply(bytes)));
        boolean bundled=RuntimePlayer.class.getClassLoader().getResource("com/muoniumplayer/irc/IrcClient.class")!=null;
        if(bundled){
            var fonts=new FontEvents(com.muoniumplayer.MuoniumPlayerClient.MC_VERSION);
            for(Class<?> target:fonts.targets())bindings.put(target,bytes->fonts.wire(target,bytes));
            var chat=RuntimeHost.chatEvents();
            for(Class<?> target:chat.targets())bindings.merge(target,bytes->chat.wire(target,bytes),
                    (first,next)->bytes->next.apply(first.apply(bytes)));
        }
        var presenter=GgtuEvents.target(game);
        if(presenter!=null)bindings.put(presenter,GgtuEvents::wire);
        for(Class<?> target:bindings.keySet()){
            if(target.getClassLoader()!=game)return report("loader_mismatch",target);
            if(!vm.isModifiableClass(target))return report("fixed_class",target);
        }
        Class<?> bridge=relay(vm,game,platform,cache);
        if(Class.forName(DISPATCH,false,game)!=bridge)throw new IllegalStateException("Incompatible window loader");
        var lookup=MethodHandles.publicLookup();
        var empty=MethodType.methodType(void.class);
        var gl=sites.stream().anyMatch(s->s.stage==Stage.GL);
        var vk=sites.stream().anyMatch(s->s.stage==Stage.VULKAN);
        var target=sites.stream().anyMatch(s->s.stage==Stage.BLIT);
        var handle=MethodHandle.class;
        bridge.getMethod("bind",handle,handle,handle,handle,handle,handle).invoke(null,
            gl?lookup.findStatic(RuntimeHost.class,"glPresent",empty):null,
            vk?lookup.findStatic(RuntimeHost.class,"vkBlit",MethodType.methodType(void.class,Object.class,Object.class,Object.class)):null,
            gl||vk?lookup.findStatic(RuntimeHost.class,"afterPresent",empty):null,
            target?lookup.findStatic(RuntimeHost.class,"afterBlit",MethodType.methodType(void.class,Object.class,int.class,int.class)):null,
            lookup.findStatic(RuntimePlayer.class,"closing",empty),
            lookup.findStatic(RuntimeAssets.class,"include",MethodType.methodType(List.class,List.class,Object.class)));
        var matched=java.util.concurrent.ConcurrentHashMap.<Class<?>>newKeySet();
        var failures=new java.util.concurrent.ConcurrentHashMap<Class<?>,Throwable>();
        var listener=new ClassFileTransformer(){
            @Override public byte[] transform(ClassLoader loader,String name,Class<?> type,ProtectionDomain domain,byte[] bytes){
                if(type==null || loader!=game)return null;
                var callback=bindings.get(type);
                if(callback==null)return null;
                try{
                    byte[] result=callback.apply(bytes);
                    matched.add(type);
                    return result;
                }catch(RuntimeException|LinkageError invalid){
                    failures.put(type,invalid);
                    return null;
                }
            }
        };
        if(terrain!=null)terrain.bind(bridge);
        var types=bindings.keySet().toArray(Class<?>[]::new);
        vm.addTransformer(listener,true);
        try{vm.retransformClasses(types);}
        finally{vm.removeTransformer(listener);}
        if(matched.size()!=bindings.size()){
            Class<?> first=null;
            for(var missed:types){
                if(matched.contains(missed))continue;
                if(first==null)first=missed;
                var error=failures.get(missed);
                // Some launchers do not forward the platform logger to latest.log.
                System.err.println("[MuoniumPlayer/Runtime] Missing callback in "+missed.getName()
                        + (error==null?"":": "+error));
            }
            return report("hook_conflict",first);
        }
        if(terrain!=null)terrain.installed();
        if(world!=null)world.bind(bridge);
        if(presenter!=null)bridge.getMethod("bindRealFrame",java.util.function.Consumer.class)
                .invoke(null,RuntimePlayer.presentationHandler());
        controls.bind(bridge);
        camera.bind(bridge);
        entities.bind(bridge);
        if(bundled)FontEvents.bind(bridge);
        com.muoniumplayer.compat.mc.RuntimeChat.relay(bridge);
        return "ready";
    }

    private static String report(String code,Class<?> target){
        String name=target==null?"unknown":target.getSimpleName();
        System.err.println("[MuoniumPlayer/Runtime] "+code+" "+name);
        return code+":"+(name.matches("[A-Za-z0-9_$]{1,64}")?name:"unknown");
    }

    /** A Mixin TAIL selects the final return in declaration order. Early
     * cancellation returns introduced by other renderers are not frame completions. */
    static int returnCount(ClassReader source,String method,String descriptor){
        int[] count={0};
        source.accept(new ClassVisitor(ASM9){
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] failures){
                if(!name.equals(method) || !desc.equals(descriptor))return null;
                return new MethodVisitor(ASM9){
                    @Override public void visitInsn(int opcode){if(opcode==RETURN)count[0]++;}
                };
            }
        },ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        return count[0];
    }

    // Preserve existing stack maps. Each inserted callback consumes exactly the
    // operands it loads and does not add a branch or modify the class structure.
    private static byte[] wire(Site site,byte[] bytes){
        var source=new ClassReader(bytes);
        String owner=site.target.getName().replace('.','/');
        if(!source.getClassName().equals(owner))throw new IllegalStateException("Wrong window type");
        var output=new ClassWriter(source,ClassWriter.COMPUTE_MAXS);
        boolean surface=site.stage==Stage.GL || site.stage==Stage.VULKAN;
        int blitReturns=site.stage==Stage.BLIT?returnCount(source,site.name,site.descriptor):0;
        int[] count=new int[4];
        source.accept(new ClassVisitor(ASM9,output){
            @Override public FieldVisitor visitField(int access,String name,String desc,String signature,Object value){
                if(name.equals(site.field)&&desc.equals(site.device))count[3]++;
                return super.visitField(access,name,desc,signature,value);
            }
            @Override public MethodVisitor visitMethod(int access,String name,String desc,String signature,String[] exceptions){
                MethodVisitor next=super.visitMethod(access,name,desc,signature,exceptions);
                boolean own=site.name.equals(name)&&site.descriptor.equals(desc);
                boolean present=surface&&name.equals("present")&&desc.equals("()V");
                boolean close=(surface||site.stage==Stage.WINDOW)&&name.equals("close")&&desc.equals("()V");
                if(!own&&!present&&!close)return next;
                return new MethodVisitor(ASM9,next){
                    private int remaining=blitReturns;
                    private void invoke(String event,String descriptor){
                        super.visitMethodInsn(INVOKESTATIC,BRIDGE,event,descriptor,false);
                    }
                    @Override public void visitCode(){
                        super.visitCode();
                        if(close){invoke("closing","()V");count[2]++;}
                        if(own&&site.stage==Stage.GL){invoke("glPresent","()V");count[0]++;}
                        if(own&&site.stage==Stage.VULKAN){
                            visitVarInsn(ALOAD,0);
                            visitFieldInsn(GETFIELD,owner,site.field,site.device);
                            visitVarInsn(ALOAD,1);visitVarInsn(ALOAD,2);
                            invoke("vkBlit",VK_ARGS);count[0]++;
                        }
                    }
                    @Override public void visitInsn(int opcode){
                        if(own&&site.stage==Stage.RESOURCES&&opcode==ARETURN){
                            visitVarInsn(ALOAD,0);
                            invoke("resources","(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;");
                            count[0]++;
                        }
                        if(opcode==RETURN){
                            if(present){invoke("afterPresent","()V");count[1]++;}
                            if(own&&site.stage==Stage.BLIT && --remaining==0){
                                visitVarInsn(ALOAD,0);
                                if(desc.equals("(II)V")){visitVarInsn(ILOAD,1);visitVarInsn(ILOAD,2);}
                                else{super.visitInsn(ICONST_0);super.visitInsn(ICONST_0);}
                                invoke("afterBlit",MAIN_ARGS);count[0]++;
                            }
                        }
                        super.visitInsn(opcode);
                    }
                };
            }
        },0);
        if((site.stage!=Stage.WINDOW&&count[0]==0)||(surface&&count[1]==0)
                ||((surface||site.stage==Stage.WINDOW)&&count[2]!=1)||(site.stage==Stage.VULKAN&&count[3]!=1))
            throw new IllegalStateException("Missing "+owner+" callback "+Arrays.toString(count));
        return output.toByteArray();
    }
}
