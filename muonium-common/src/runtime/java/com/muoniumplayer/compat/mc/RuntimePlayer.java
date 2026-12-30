package com.muoniumplayer.compat.mc;

import com.muoniumplayer.MuoniumPlayerClient;
import com.muoniumplayer.core.input.MusicKeybindDispatch;
import com.muoniumplayer.core.ncm.music.CloudMusic;
import com.muoniumplayer.core.screens.onboarding.OnboardingManager;
import com.muoniumplayer.render.skija.SkijaHost;
import com.muoniumplayer.render.skija.SkijaNatives;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import repackage.processing.sound.Engine;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Optional runtime entry for an already initialized game. The normal mod entry never
 * calls this class. One set of host callbacks is reused until the game exits.
 */
public final class RuntimePlayer {
    private static final System.Logger LOG = System.getLogger("MuoniumPlayer/Runtime");
    private static Class<?> ircClient;
    private static boolean initialized, callbacks, closed, broken, irc;
    private static volatile boolean active;
    private static Method ircTick, ircStop, ircOpen;
    private static Screen previous, ircPrompt;
    private static CompletableFuture<String> firstFrame;
    private static long generation;
    private static int frames;
    private static boolean windowClosed;
    private RuntimePlayer() {}

    public static boolean active() { return active; }

    public static String prepare(java.lang.instrument.Instrumentation vm,Path cache,Class<?> game,
                                 String mc,Class<?> platform)throws Exception{
        return prepare(vm,cache,game,mc,platform,null);
    }

    public static String prepare(java.lang.instrument.Instrumentation vm,Path cache,Class<?> game,
                                 String mc,Class<?> platform,com.muoniumplayer.live.WorldEvents world)throws Exception{
        if(game!=Minecraft.class)return "wrong_namespace";
        if(!mc.equals(MuoniumPlayerClient.MC_VERSION) || !mc.equals(RuntimeHost.version()))return "wrong_version";
        Minecraft instance=Minecraft.getInstance();
        if(instance==null||!RuntimeHost.ready(instance))return "not_ready";
        com.muoniumplayer.core.update.GameRestart.disableForLiveSession();
        return com.muoniumplayer.live.WindowEvents.register(vm,cache,platform,game,world);
    }

    public static CompletableFuture<String> control(String command, String loader, String version,
            Path config, Predicate<String> mods, Runnable attach) {
        var result = new CompletableFuture<String>();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return CompletableFuture.completedFuture("not_ready");
        mc.execute(() -> {
            try {
                if (closed) { result.complete("stopped"); return; }
                if (RuntimeAssets.busy()) { result.complete("starting"); return; }
                if ("stop".equals(command)) {
                    boolean cleaned=stop(mc);
                    var rooms=RuntimeParty.afterStop();
                    CompletableFuture.allOf(RuntimeAssets.reload(mc,false),rooms).whenComplete((unused,issue)->
                            result.complete(!cleaned || rooms.isCompletedExceptionally()?"cleanup_failed":
                                    issue==null?"stopped":"stop_reload_failed"));
                    return;
                }
                if (broken) { result.complete("failed"); return; }
                if ("status".equals(command)) {
                    result.complete(active ? frames > 0 ? "active" : "starting" : "stopped");
                    return;
                }
                if (!"open".equals(command) || !RuntimeHost.ready(mc)) {
                    result.complete("not_ready"); return;
                }
                if (firstFrame != null) { result.complete("starting"); return; }
                RuntimeAssets.reload(mc,true).whenCompleteAsync((unused,issue)->{
                    if (issue!=null) { result.complete("reload_failed"); return; }
                    if (closed || broken) { result.complete("failed"); return; }
                    try { open(mc,result,loader,version,config,mods,attach); }
                    catch(Throwable failed){fail(mc,failed);result.complete("failed");}
                },mc::execute);
            } catch (Throwable e) { fail(mc,e); result.complete("failed"); }
        });
        return result;
    }

    private static void open(Minecraft mc, CompletableFuture<String> result, String loader, String version,
                             Path config, Predicate<String> mods, Runnable attach) {
        if (!initialized) {
            RuntimeHost.resetMouse();
            MuoniumPlayerClient.setLoaderId(loader);
            RuntimeHost.initializeForSession(mods);
            if (!SkijaNatives.status().loaded()) {
                LOG.log(System.Logger.Level.WARNING,"Native package not ready: "+SkijaNatives.failure());
                RuntimeAssets.reload(mc,false).whenComplete((unused,issue)->result.complete("native_missing"));
                return;
            }
            // The same OpenAPI, settings, player modules, fonts, audio and catalogs as the installed mod.
            MuoniumPlayerClient.getInstance().init();
            initialized = true;
        }
        if (!callbacks) { attach.run(); callbacks = true; }
        if (!active) {
            frames=0;
            if (Engine.isCreated() && !Engine.isOutputRunning()) Engine.restartSynthIfStopped();
            startIrc(mc,config,mods,loader,version);
            try{RuntimeControls.open(mc,irc?ircClient:null);}
            catch(ReflectiveOperationException error){throw new IllegalStateException("Cannot register music keys",error);}
            active = true;
            RuntimeParty.open(mc,config.resolve("muonium"));
        }
        var screen = RuntimeHost.screen(mc);
        if (!ours(screen)) previous = screen;
        if(com.muoniumplayer.render.skija.StartupRecovery.required()){
            com.muoniumplayer.core.screens.StartupScreen.open(OnboardingManager::openPlayerEntry);
            System.setProperty("muonium.loader.playerActive","true");
            result.complete("legacy_config");
            return;
        }
        firstFrame = result;
        long expected = ++generation;
        if (!MusicKeybindDispatch.isPlayerUi(screen)) OnboardingManager.openPlayerEntry();
        // Acknowledge only after submission through the main player's renderer.
        CompletableFuture.delayedExecutor(25, TimeUnit.SECONDS).execute(() -> mc.execute(() -> {
            if (generation==expected && firstFrame==result) fail(mc,new IllegalStateException("No player frame submitted"));
        }));
    }

    private static void startIrc(Minecraft mc, Path config, Predicate<String> mods, String loader, String version) {
        // IRC is an optional nested library; the player still runs without it.
        try {
            ClassLoader cl=RuntimePlayer.class.getClassLoader();
            Class<?> type=Class.forName("com.muoniumplayer.irc.IrcClient",true,cl);
            ircTick=type.getMethod("tick",Minecraft.class);
            ircStop=type.getMethod("stop");
            var chat=Class.forName("com.muoniumplayer.chat.ChatRuntime",true,cl);
            chat.getMethod("enableRuntimeUi").invoke(null);
            ircOpen=chat.getMethod("openScreen");
            type.getMethod("initialize",Path.class,Path.class,Predicate.class,String.class,String.class)
                    .invoke(null,config,mc.gameDirectory.toPath(),mods,loader,version);
            Object share=chat.getMethod("shareEntry").invoke(null);
            if(share!=null){
                var label=(java.util.function.Supplier<?>)share.getClass().getMethod("label").invoke(share);
                Runnable open=(Runnable)share.getClass().getMethod("open").invoke(share);
                com.muoniumplayer.core.screens.ncm.NCMScreen.bindShareMenu(
                        new com.muoniumplayer.core.screens.ncm.NCMScreen.ShareMenu(()->String.valueOf(label.get()),open));
            }
            ircClient=type;
            RuntimeChat.start(type);
            irc=true;
        } catch (ClassNotFoundException missing) {
            LOG.log(System.Logger.Level.INFO,"Optional IRC is absent");
        } catch (Throwable failure) {
            LOG.log(System.Logger.Level.WARNING,"Could not initialize optional IRC",failure);
            stopIrc();
        }
    }
    private static void stopIrc() {
        irc=false;
        if(ircClient!=null)com.muoniumplayer.core.screens.ncm.NCMScreen.bindShareMenu(null);
        try{RuntimeChat.stop();}catch(Throwable failure){LOG.log(System.Logger.Level.WARNING,"IRC surface cleanup failed",failure);}
        if(ircStop!=null)try {ircStop.invoke(null);}catch(ReflectiveOperationException e){
            LOG.log(System.Logger.Level.WARNING,"IRC close failed",e);
        }
    }

    public static void cancelStartup() {
        if(!active || closed || !com.muoniumplayer.core.update.GameRestart.isSessionOnly())return;
        Minecraft mc=Minecraft.getInstance();
        if(mc==null || !(RuntimeHost.screen(mc) instanceof com.muoniumplayer.core.screens.StartupScreen))return;
        stop(mc);
        if(!RuntimeAssets.busy())RuntimeAssets.reload(mc,false);
    }

    static void openIrcFromTitle(Minecraft mc) {
        if(!active || !irc || ircOpen==null)return;
        try{
            ircOpen.invoke(null);
            if(RuntimeHost.screen(mc) instanceof net.minecraft.client.gui.screens.ConfirmScreen)
                ircPrompt=RuntimeHost.screen(mc);
        }catch(ReflectiveOperationException failure){LOG.log(System.Logger.Level.WARNING,"IRC screen failed",failure);}
    }

    public static void tick(Minecraft mc) {
        if (!active) return;
        try {
            var open=RuntimeHost.screen(mc);
            if (open!=ircPrompt) ircPrompt=null;
            RuntimeChat.network(mc);
            RuntimeParty.update(mc);
            MuoniumPlayerClient.getInstance().onClientTick(mc);
            if (irc) {
                try {
                    Screen before=RuntimeHost.screen(mc);
                    ircTick.invoke(null,mc);
                    if(before==null && RuntimeHost.screen(mc) instanceof net.minecraft.client.gui.screens.ConfirmScreen)
                        ircPrompt=RuntimeHost.screen(mc);
                }
                catch(ReflectiveOperationException failure){LOG.log(System.Logger.Level.WARNING,"IRC tick failed",failure);stopIrc();}
            }
        } catch (Throwable failure) { fail(mc,failure); }
    }

    private static Runnable removeAnnouncement;

    public static void announcement(Screen screen,
            java.util.function.Consumer<net.minecraft.client.gui.components.Button> add,
            java.util.function.Consumer<net.minecraft.client.gui.components.Button> remove) {
        if(!active || !com.muoniumplayer.core.screens.TitleMenuAnnouncementButton.appliesTo(screen))return;
        clearAnnouncement();
        var button=com.muoniumplayer.core.screens.TitleMenuAnnouncementButton.create();
        add.accept(button);
        removeAnnouncement=()->remove.accept(button);
    }

    private static void clearAnnouncement(){
        var remove=removeAnnouncement;
        removeAnnouncement=null;
        if(remove!=null)remove.run();
    }

    public static void screen(Screen screen,Object graphics) {
        if (!active) return;
        try {
            if(!RuntimeChat.foreground())MuoniumPlayerClient.getInstance().onScreenRendered(screen);
            RuntimeHost.layerNotice(graphics,true);
        } catch(Throwable failure){fail(Minecraft.getInstance(),failure);}
    }
    public static void hudLayer(Object graphics) {
        if(!active)return;
        // 26.3 schedules its own HUD after the vanilla extraction, including cached HUD frames.
        if(!"26.3".equals(MuoniumPlayerClient.MC_VERSION))hud();
        if(active)try{
            RuntimeHost.layerNotice(graphics,false);
            RuntimeChat.hud(graphics);
        }catch(Throwable failure){fail(Minecraft.getInstance(),failure);}
    }
    public static void hud() {
        if (!active) return;
        try { if(!RuntimeChat.foreground())MuoniumPlayerClient.getInstance().onHudRender(); }
        catch(Throwable failure){fail(Minecraft.getInstance(),failure);}
    }
    /** The optional presenter must acknowledge the original frame before the ordinary swap is skipped. */
    public static java.util.function.Consumer<Object> presentationHandler()throws ReflectiveOperationException{
        var target=com.mojang.blaze3d.pipeline.RenderTarget.class;
        var callback=java.lang.invoke.MethodHandles.publicLookup().findStatic(RuntimeHost.class,
                "beforeGeneratedFrames",java.lang.invoke.MethodType.methodType(void.class,target));
        return source->{
            if(!active)return;
            if(source==null){com.muoniumplayer.render.skija.GgtuFrame.useWindow();return;}
            try{
                boolean ready=SkijaHost.hasPlayerFrame();
                callback.invokeExact((com.mojang.blaze3d.pipeline.RenderTarget)source);
                if(ready && com.muoniumplayer.render.skija.GgtuFrame.handled())submitted();
            }catch(Throwable failure){renderFailed(failure);}
        };
    }

    static void renderFailed(Throwable cause){
        fail(Minecraft.getInstance(),cause);
    }
    static void submitted(){
        if(!SkijaHost.isAvailable())return;
        frames++;
        var screen=RuntimeHost.screen(Minecraft.getInstance());
        if(firstFrame!=null && ours(screen)){
            var pending=firstFrame;
            firstFrame=null;
            System.setProperty("muonium.loader.playerActive","true");
            LOG.log(System.Logger.Level.INFO,"Submitted "+screen.getClass().getSimpleName()+" | IRC="+irc);
            pending.complete(irc?"opened":"opened_without_irc");
        }
    }
    public static void closing(){
        if(windowClosed)return;
        windowClosed=true;
        try{
            if(!closed && initialized)shutdown(Minecraft.getInstance());
            if(initialized)RuntimeHost.closeWindow();
        }catch(Throwable e){LOG.log(System.Logger.Level.WARNING,"Player window cleanup failed",e);}
    }

    private static boolean ours(Screen s){
        return s!=null && s.getClass().getClassLoader()==RuntimePlayer.class.getClassLoader()
                && s.getClass().getName().startsWith("com.muoniumplayer.");
    }
    // A single failing optional component must never prevent audio shutdown,
    // camera restoration, or removal of the player's packs.
    private static final class Cleanup {
        boolean complete=true;
        void run(String step,Runnable action) {
            try { action.run(); }
            catch(Throwable problem) {
                complete=false;
                LOG.log(System.Logger.Level.WARNING,"Session cleanup: "+step,problem);
            }
        }
    }

    private static boolean stop(Minecraft mc) {
        active=false;
        System.clearProperty("muonium.loader.playerActive");
        generation++;
        if(firstFrame!=null){firstFrame.complete("stopped");firstFrame=null;}
        var cleanup=new Cleanup();
        cleanup.run("announcement",RuntimePlayer::clearAnnouncement);
        cleanup.run("startup",com.muoniumplayer.core.screens.StartupScreen::releaseSession);
        cleanup.run("screen",()->{
            if(ours(RuntimeHost.screen(mc)) || (ircPrompt!=null && RuntimeHost.screen(mc)==ircPrompt))
                RuntimeHost.show(mc,mc.level==null && previous instanceof TitleScreen ? previous : null);
        });
        previous=null;
        ircPrompt=null;
        if(initialized) {
            cleanup.run("cinematic",com.muoniumplayer.core.cine.CineDirector::releaseSession);
            cleanup.run("camera",CineProbe::left);
            cleanup.run("camera pose",RuntimeCamera::clear);
            cleanup.run("entity state",com.muoniumplayer.live.EntityEvents::clear);
            cleanup.run("section views",com.muoniumplayer.live.TerrainEvents::clear);
            cleanup.run("direct room",com.muoniumplayer.party.direct.MpDirect::close);
            cleanup.run("relay room",()->{
                var relay=com.muoniumplayer.party.relay.MpRelay.instance();
                if(relay!=null)relay.close();
            });
            cleanup.run("room",RuntimeParty::stop);
        }
        cleanup.run("keys",RuntimeControls::close);
        cleanup.run("IRC",RuntimePlayer::stopIrc);
        if(initialized){
            cleanup.run("media controls",com.muoniumplayer.core.ncm.music.SmtcPublisher::shutdown);
            cleanup.run("external service",com.muoniumplayer.core.ncm.music.ExternalMediaService::stop);
            cleanup.run("external playback",com.muoniumplayer.core.ncm.music.ExternalPlayback::forceDetachIfMirroring);
            cleanup.run("playback",()->CloudMusic.stopPlaybackAndClear(null));
        }
        cleanup.run("audio output",Engine::shutdownOutput);
        if(initialized && !windowClosed) {
            cleanup.run("world lyrics",com.muoniumplayer.core.lyrics3d.WorldLyricsRenderer::releaseResources);
            cleanup.run("lyric anchors",com.muoniumplayer.core.lyrics3d.WorldLyricsState.get()::releaseSession);
            cleanup.run("lyric batch",com.muoniumplayer.render.skija.GlLyricBatch::release);
            cleanup.run("lyric trails",com.muoniumplayer.render.skija.SkijaTrailRenderer::release);
            cleanup.run("world textures",WorldBillboard::releaseSessionTextures);
            cleanup.run("glyph atlas",com.muoniumplayer.core.lyrics3d.LyricGlyphAtlas::releaseSession);
            cleanup.run("window",SkijaHost::suspendSession);
        }
        return cleanup.complete;
    }
    private static void fail(Minecraft mc, Throwable failure){
        LOG.log(System.Logger.Level.ERROR,"Runtime playback stopped",failure);
        broken=true;
        if(firstFrame!=null){firstFrame.complete("failed");firstFrame=null;}
        try{
            stop(mc);
            if(!closed && !RuntimeAssets.busy())RuntimeAssets.reload(mc,false);
        }catch(Throwable cleanup){LOG.log(System.Logger.Level.WARNING,"Cleanup failed",cleanup);}
    }
    public static void shutdown(Minecraft mc){
        if(closed)return;
        closed=true;
        try { stop(mc); }
        finally {
            try { if (initialized) CloudMusic.shutdownPlayback(); }
            finally { try{closing();}finally{RuntimeAssets.shutdown();} }
        }
    }
}
