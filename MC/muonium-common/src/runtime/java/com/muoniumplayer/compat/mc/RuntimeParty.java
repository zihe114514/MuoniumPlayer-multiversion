package com.muoniumplayer.compat.mc;

import com.muoniumplayer.party.MpHost;
import com.muoniumplayer.party.MpPartyClient;
import com.muoniumplayer.party.direct.MpHostRouter;
import com.muoniumplayer.party.lan.LanMpParty;
import com.muoniumplayer.party.lan.LanMpPlatform;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import yun.shan.mpsync.platform.MpPlatform;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Session ownership for the existing room client, direct/relay router and LAN engine.
 * Only a supported registration supplied by the loader may send external play payloads.
 * Within an integrated world the owner can use the same protocol on the two game executors.
 */
public final class RuntimeParty implements MpHost {
    private static final System.Logger LOG=System.getLogger("MuoniumPlayer/Party");
    private record Adapter(MpHost host,Supplier<Runnable> listen,Function<MinecraftServer,LanMpPlatform> peers){}
    private static Adapter installed;
    private static volatile RuntimeParty current;
    private static volatile Local retiring;
    private static volatile CompletableFuture<Void> retired=CompletableFuture.completedFuture(null);
    static CompletableFuture<Void> afterStop(){return retired;}
    private final Minecraft minecraft;
    private final Path config;
    private final MpHost route;
    private final Runnable unsubscribe;
    private volatile Object connection;
    private volatile Local local;

    public static void configure(MpHost host,Supplier<Runnable> listen,Function<MinecraftServer,LanMpPlatform> peers){
        if((listen==null)!=(peers==null))throw new IllegalArgumentException("Incomplete play transport");
        installed=new Adapter(Objects.requireNonNull(host),listen,peers);
    }

    private RuntimeParty(Minecraft minecraft,Path config) {
        this.minecraft=minecraft;
        this.config=config;
        Runnable release=null;
        if(installed.listen()!=null){
            try{release=installed.listen().get();}
            catch(IllegalArgumentException|IllegalStateException unavailable){
                LOG.log(System.Logger.Level.WARNING,"Play channel unavailable. Local, direct and relay rooms remain available.",unavailable);
            }
        }
        unsubscribe=release;
        route=MpHostRouter.wrap(this);
    }

    static void open(Minecraft mc,Path config){
        if(current!=null || installed==null)throw new IllegalStateException("Room lifecycle mismatch");
        RuntimeParty session=new RuntimeParty(mc,config);
        current=session;
        MpPartyClient.bind(session.route);
        update(mc);
    }

    static void update(Minecraft mc){
        var session=current;
        if(session==null)return;
        Object next=mc.player==null?null:mc.getConnection();
        var server=mc.getSingleplayerServer();
        var previous=session.local;
        if(session.connection==next && (next==null || (previous==null?server==null:previous.server==server)))return;
        session.leave();
        if(next==null)return;
        UUID owner=session.selfUuid();
        if(owner==null)return;
        if(server!=null)session.local=session.new Local(server,owner);
        session.connection=next;
        if(server==null && session.unsubscribe!=null)MpPartyClient.onWorldJoin();
    }

    private void leave(){
        var old=local;
        var had=connection;
        connection=null;
        local=null;
        try{if(old!=null)old.retire();}
        finally{if(had!=null)MpPartyClient.onDisconnect();}
    }

    static void stop(){
        var session=current;
        if(session==null)return;
        current=null;
        try{session.leave();}
        finally{
            try{if(session.unsubscribe!=null)session.unsubscribe.run();}
            finally{MpPartyClient.releaseSession(session.route);}
        }
    }

    /** These two loader listeners are installed once. Unmounted sessions have no engine. */
    public static void serverTick(MinecraftServer server){
        var session=current;
        var world=session==null?null:session.local;
        if(world!=null && world.server==server)world.advance();
    }
    public static void serverStopped(MinecraftServer server){
        var pending=retiring;
        if(pending!=null && pending.server==server)pending.close();
        var session=current;
        var world=session==null?null:session.local;
        if(world!=null && world.server==server)world.close();
    }

    public static void fromServer(byte[] frame){
        var session=current;
        if(session==null || !session.connected() || session.unsubscribe==null || session.local!=null)return;
        Object origin=session.connection;
        session.minecraft.execute(()->{
            if(session.connected() && session.connection==origin && session.local==null)MpPartyClient.onFrame(frame);
        });
    }
    public static void fromPlayer(MinecraftServer server,ServerPlayer player,byte[] frame){
        var session=current;
        var world=session==null?null:session.local;
        if(world==null || world.server!=server || session.unsubscribe==null || player==null)return;
        server.execute(()->{
            if(world.active() && server.getPlayerList().getPlayer(player.getUUID())==player)
                LanMpParty.onC2sFrame(player.getUUID(),frame);
        });
    }

    private boolean connected(){return this==current && connection!=null && RuntimePlayer.active();}
    public boolean canProbe(){
        var world=local;
        return connected() && (world!=null?world.active():unsubscribe!=null);
    }
    public boolean canSend(){return canProbe() && (local!=null || installed.host().canSend());}
    public UUID selfUuid(){return installed.host().selfUuid();}
    public String selfName(){return installed.host().selfName();}
    public void chat(String text){if(this==current)installed.host().chat(text);}
    public void send(byte[] frame){
        var world=local;
        if(!connected())throw new IllegalStateException("Room session ended");
        if(world!=null && world.active()){
            world.server.execute(()->{
                if(world.active())LanMpParty.onC2sFrame(world.owner,frame);
            });
        }else if(world==null && unsubscribe!=null && minecraft.getConnection()==connection)
            installed.host().send(frame);
        else throw new IllegalStateException("No negotiated room transport");
    }

    private final class Local {
        final MinecraftServer server;
        final UUID owner;
        private final Lease platform=new Lease();
        private final CompletableFuture<Void> ended=new CompletableFuture<>();
        private final Set<UUID> known=new HashSet<>();
        private boolean closed;
        private volatile boolean mounted;

        Local(MinecraftServer server,UUID owner){this.server=server;this.owner=owner;}
        boolean active(){return connected() && local==this && mounted && LanMpParty.isActive();}

        synchronized void advance(){
            if(closed || !connected() || local!=this || !retired.isDone())return;
            if(!mounted) {
                ServerPlayer player=server.getPlayerList().getPlayer(owner);
                // The original LAN host assigns ownership to the first join. Never let
                // a connected guest take that slot when mounting an already open world.
                if(player==null || server.isDedicatedServer() || server.getSingleplayerProfile()==null ||
                        !server.getSingleplayerProfile().equals(player.getGameProfile()))return;
                var peers=unsubscribe==null?null:installed.peers().apply(server);
                platform.delegate=new LanMpPlatform(server,
                        p->active() && (owner.equals(p.getUUID()) || peers!=null && peers.canSend(p.getUUID())),
                        (p,data)->{
                            if(!active())return;
                            if(owner.equals(p.getUUID()))minecraft.execute(()->{
                                if(active())MpPartyClient.onFrame(data);
                            });
                            else if(peers!=null && peers.canSend(p.getUUID()))peers.sendRaw(p.getUUID(),data);
                        });
                mounted=true;
                try{
                    LanMpParty.onServerStarting(true,platform,config);
                    LanMpParty.onPlayerJoin(owner);
                    known.add(owner);
                }catch(RuntimeException|LinkageError failure){
                    close();
                    LOG.log(System.Logger.Level.ERROR,"Could not mount the integrated room engine",failure);
                    return;
                }
                minecraft.execute(()->{if(active())MpPartyClient.onWorldJoin();});
            }
            if(unsubscribe!=null){
                var players=server.getPlayerList();
                for(ServerPlayer player:players.getPlayers()){
                    if(known.add(player.getUUID()))LanMpParty.onPlayerJoin(player.getUUID());
                }
                known.removeIf(id->{
                    if(players.getPlayer(id)!=null)return false;
                    LanMpParty.onPlayerQuit(id);
                    return true;
                });
            }
            LanMpParty.tick();
        }

        synchronized void retire(){
            if(closed)return;
            if(!mounted){close();return;}
            // Stop delivering frames immediately, then finish on the server's own
            // executor. Do not block the render thread waiting for a game tick.
            retired=ended;
            retiring=this;
            if(server.isSameThread() || !server.isRunning())close();
            else server.execute(this::close);
        }

        synchronized void close(){
            if(closed)return;
            closed=true;
            Throwable failure=null;
            try{if(mounted)LanMpParty.onServerStopped();}
            catch(RuntimeException|LinkageError problem){
                failure=problem;
                LOG.log(System.Logger.Level.ERROR,"Integrated room teardown failed",problem);
            }finally{
                mounted=false;
                platform.delegate=null;
                known.clear();
                if(retiring==this)retiring=null;
            }
            if(failure==null)ended.complete(null);else ended.completeExceptionally(failure);
        }
    }

    /** The shared room engine can hold its last platform after shutdown. Do not retain the world. */
    private static final class Lease implements MpPlatform {
        volatile LanMpPlatform delegate;
        public String nameOf(UUID id){var p=delegate;return p==null?null:p.nameOf(id);}
        public UUID uuidByName(String name){var p=delegate;return p==null?null:p.uuidByName(name);}
        public Collection<UUID> onlinePlayers(){var p=delegate;return p==null?List.of():p.onlinePlayers();}
        public boolean canSend(UUID id){var p=delegate;return p!=null && p.canSend(id);}
        public void sendRaw(UUID id,byte[] data){var p=delegate;if(p!=null)p.sendRaw(id,data);}
        public void chat(UUID id,String text){var p=delegate;if(p!=null)p.chat(id,text);}
        public void execute(Runnable task){var p=delegate;if(p!=null)p.execute(()->{if(p==delegate)task.run();});}
        public void warn(String text,Throwable cause){LOG.log(System.Logger.Level.WARNING,text,cause);}
    }
}
