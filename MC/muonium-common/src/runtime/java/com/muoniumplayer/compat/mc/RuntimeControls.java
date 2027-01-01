package com.muoniumplayer.compat.mc;

import com.mojang.blaze3d.platform.InputConstants;
import com.muoniumplayer.MuoniumPlayerClient;
import com.muoniumplayer.compat.lwjgl2.Display;
import com.muoniumplayer.core.input.MusicKeybindDispatch;
import com.muoniumplayer.core.ncm.music.VanillaMusicDucker;
import com.muoniumplayer.core.rendering.DownloadDynamicIsland;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.resources.sounds.SoundInstance;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.*;

/** Music controls for the current game window only. No global hooks or keystroke history. */
public final class RuntimeControls {
    private static final System.Logger LOG=System.getLogger("MuoniumPlayer/Controls");
    private static final Map<String,String> saved=new HashMap<>();
    private static KeyMapping[] session;
    private static KeyMapping chat;
    private static Object chatCategory;
    private static Map<String,KeyMapping> registry;
    private static LegacyCategory ownedCategory;

    // 1.20.1 and 1.21.1 keep names and sort positions in separate registries.
    // KeyMapping inserts only the name. The installed Fabric helper supplies its rank.
    private record LegacyCategory(String id,Set<String> names,Map<String,Integer> order,
                                  boolean addedName,Integer addedRank) {
        @SuppressWarnings("unchecked")
        static LegacyCategory acquire()throws ReflectiveOperationException{
            String version=MuoniumPlayerClient.MC_VERSION;
            if(!version.equals("1.20.1") && !version.equals("1.21.1"))return null;
            boolean mapped=KeyMapping.class.getName().equals("net.minecraft.class_304");
            boolean srg=RuntimeHost.packMethod().equals("m_10525_");
            var categories=KeyMapping.class.getDeclaredField(mapped?"field_1652":srg?"f_90811_":"CATEGORIES");
            var ranking=KeyMapping.class.getDeclaredField(mapped?"field_1656":srg?"f_90812_":"CATEGORY_SORT_ORDER");
            if(!categories.trySetAccessible() || !ranking.trySetAccessible())
                throw new IllegalAccessException("Music key category is unavailable");
            var names=(Set<String>)categories.get(null);
            var order=(Map<String,Integer>)ranking.get(null);
            String id=(String)RuntimeHost.chatCategory();
            int highest=order.values().stream().mapToInt(Integer::intValue).max().orElse(0);
            Integer rank=highest==Integer.MAX_VALUE?highest:highest+1;
            if(order.putIfAbsent(id,rank)!=null)rank=null;
            return new LegacyCategory(id,names,order,!names.contains(id),rank);
        }
        void release(){
            for(var binding:registry.values())if(id.equals(binding.getCategory()))return;
            if(addedRank!=null)order.remove(id,addedRank);
            if(addedName)names.remove(id);
        }
    }
    private static void releaseCategory(){
        if(ownedCategory!=null)ownedCategory.release();
        ownedCategory=null;
    }
    private static boolean stoppedCurrentMusic,forwardingScroll;

    private RuntimeControls() {}

    /** KeyMapping's constructor registers the name and input key immediately. The options
     * screen is already built in an existing game, so its array is extended only on read. */
    @SuppressWarnings("unchecked")
    static void open(Minecraft mc,Class<?> irc) throws ReflectiveOperationException {
        if(session!=null)return;
        String name=KeyMapping.class.getName().equals("net.minecraft.class_304")?"field_1657":
                RuntimeHost.packMethod().equals("m_10525_")?"f_90809_":"ALL";
        var field=KeyMapping.class.getDeclaredField(name);
        if(!field.trySetAccessible())throw new IllegalAccessException("KeyMapping registry is unavailable");
        registry=(Map<String,KeyMapping>)field.get(null);
        RuntimeHost.resetMouse();
        var old=new LinkedHashMap<>(registry);
        try{
            ownedCategory=LegacyCategory.acquire();
            List<KeyMapping> bindings=new ArrayList<>(MuoniumPlayerClient.createKeyMappings());
            if(irc!=null){
                if(chatCategory==null)chatCategory=RuntimeHost.chatCategory();
                chat=(KeyMapping)irc.getMethod("createKey",chatCategory.getClass()).invoke(null,chatCategory);
                bindings.add(chat);
            }
            for(var binding:bindings){
                String id=binding.getName();
                if(old.containsKey(id))throw new IllegalStateException("Music key already registered: "+id);
                if(!id.startsWith("key.muonium.") || registry.get(id)!=binding)
                    throw new IllegalStateException("Unexpected player key registration");
            }
            loadPreferences(mc,bindings);
            session=bindings.toArray(KeyMapping[]::new);
            KeyMapping.resetMapping();
        }catch(ReflectiveOperationException|RuntimeException|LinkageError failure){
            // Roll back just our namespace. Never reset a foreign mod's registry.
            registry.entrySet().removeIf(e->e.getKey().startsWith("key.muonium.")&&!old.containsKey(e.getKey()));
            old.forEach((id,key)->{if(id.startsWith("key.muonium."))registry.put(id,key);});
            releaseCategory();
            KeyMapping.resetMapping();
            MusicKeybindDispatch.reset();
            session=null;
            chat=null;
            throw failure;
        }
    }

    private static void loadPreferences(Minecraft mc,List<KeyMapping> bindings) {
        var file=mc.gameDirectory.toPath().resolve("options.txt");
        if(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)){
            try(var reader=Files.newBufferedReader(file)){
                for(String line;(line=reader.readLine())!=null;){
                    if(!line.startsWith("key_key.muonium."))continue;
                    int split=line.indexOf(':');
                    if(split>4)saved.putIfAbsent(line.substring(4,split),line.substring(split+1));
                }
            }catch(IOException problem){LOG.log(System.Logger.Level.WARNING,"Could not read music key preferences");}
        }
        for(KeyMapping key:bindings){
            var binding=saved.get(key.getName());
            if(binding==null)continue;
            try{key.setKey(InputConstants.getKey(binding));}
            catch(IllegalArgumentException invalid){LOG.log(System.Logger.Level.WARNING,"Unknown music key for "+key.getName());}
        }
    }

    static void close() {
        if(session==null)return;
        for(var key:session){
            saved.put(key.getName(),key.saveString());
            key.setDown(false);
            registry.remove(key.getName(),key);
        }
        session=null;
        chat=null;
        releaseCategory();
        registry=null;
        stoppedCurrentMusic=false;
        forwardingScroll=false;
        RuntimeHost.resetMouse();
        KeyMapping.resetMapping();
        MusicKeybindDispatch.reset();
    }

    /** The installed guide keeps its normal policy. A temporary session can resolve conflicts
     * inside the player but must never unbind keys belonging to an unrelated installed mod. */
    public static KeyMapping[] shortcuts(KeyMapping[] installed) {
        return session==null?installed:session;
    }

    public static Object options(Object value) {
        if(!RuntimePlayer.active() || session==null)return value;
        var existing=(KeyMapping[])value;
        for(var key:existing)if(key==session[0])return existing;
        var all=Arrays.copyOf(existing,existing.length+session.length);
        System.arraycopy(session,0,all,existing.length,session.length);
        return all;
    }

    private static boolean ourWindow(long window) {
        return RuntimePlayer.active() && window!=0L && window==Display.getWindowHandle();
    }

    public static void musicKey(long window,int key,int scan,int action,Object event) {
        if(!ourWindow(window))return;
        var mc=Minecraft.getInstance();
        if(!mc.isWindowActive())return;
        var screen=RuntimeHost.screen(mc);
        if(screen==null)CineProbe.onKey(RuntimeHost.keyCode(key,event),action);
        if(action!=1 || RuntimeHost.typing(screen) || MusicKeybindDispatch.suppressesHotkeys(screen))return;
        String name=RuntimeHost.bindingName(key,scan,event);
        if(screen instanceof TitleScreen && chat!=null && name.equals(chat.saveString())){
            RuntimePlayer.openIrcFromTitle(mc);
            return;
        }
        // The old 1.20.1 client already runs its own MusicKeyPolling in onClientTick.
        if("1.20.1".equals(MuoniumPlayerClient.MC_VERSION))return;
        boolean inWorld=mc.level!=null && mc.player!=null;
        if(inWorld && screen==null)MuoniumPlayerClient.getInstance().onShortcutPress(name);
        MusicKeybindDispatch.onKeyPressed(name,screen,inWorld);
    }
    public static boolean musicCard(long window,int button,Object event,int action) {
        if(!ourWindow(window))return false;
        int code=RuntimeHost.buttonCode(button,event);
        if(code<0)return false;
        CineProbe.onButton(code,action);
        int mapped=RuntimeHost.mouseButton(code,action);
        return !RuntimeChat.foreground() && DownloadDynamicIsland.handleMusicCardMouseButton(mapped,action);
    }
    public static void scroll(long window,double x,double y) {
        if(!ourWindow(window))return;
        forwardingScroll=true;
        if(y!=0.0)com.muoniumplayer.compat.lwjgl2.Mouse.pushScrollNotches(y);
        CineProbe.onScroll(x,y);
    }
    public static void endScroll(){forwardingScroll=false;}
    public static boolean handlingScroll(){return forwardingScroll;}
    public static void move(long window,double x,double y,boolean relative) {
        if(!ourWindow(window) || RuntimeHost.screen(Minecraft.getInstance())!=null)return;
        if(relative)CineProbe.onRelativeMove(x,y);
        else CineProbe.onMove(x,y);
    }
    // Same gate as MusicManagerDuckMixin. No change to the game's music volume slider.
    public static boolean vanillaMusic(Object sound) {
        if(!RuntimePlayer.active() || !VanillaMusicDucker.active()){
            stoppedCurrentMusic=false;
            return false;
        }
        if(!stoppedCurrentMusic){
            if(sound!=null)Minecraft.getInstance().getSoundManager().stop((SoundInstance)sound);
            stoppedCurrentMusic=true;
        }
        return true;
    }
}
