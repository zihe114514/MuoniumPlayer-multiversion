package com.muoniumplayer.vip;

import com.google.gson.JsonObject;
import com.sun.jna.platform.win32.User32;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static com.muoniumplayer.vip.Safe.*;

public final class Worker {
    private final Screen ui;
    private final Path state,target,local;
    private final String current;
    private String phase="初始化";
    private boolean exiting;
    private Account account;
    private Api api;
    Worker(Screen ui,Path target,String current,Path local){
        this.ui=ui; this.target=target; this.current=current; this.local=local;
        state=target.getParent().getParent().resolve(".muonium-vip");
    }
    public static void main(String[] args){
        var view=new Screen();
        try {
            var w=new Worker(view,Path.of(args[0]),args[1],Path.of(System.getenv("LOCALAPPDATA")));
            var parent=ProcessHandle.current().parent().orElseThrow();
            require(Path.of("").toRealPath().equals(w.state),"实例路径不一致。");
            boolean manage=(User32.INSTANCE.GetAsyncKeyState(0x10)&0x8000)!=0;
            w.run(manage,()->{
                System.out.println("READY "+args[2]);
                System.out.flush();
                require(System.in.read()==1,"游戏未确认退出。");
                log(w.state,"EXIT_ACK");
                parent.onExit().get(60,TimeUnit.SECONDS);
                log(w.state,"GAME_EXITED");
            });
        } catch(Exception | LinkageError e){
            log(Path.of("."),"STOP "+e.getClass().getSimpleName());
        } finally {view.close();}
    }
    interface Exit {void await() throws Exception;}
    private boolean login() throws Exception {
        if(account.resume())return true;
        login: while(true){
            var input=ui.login();
            if(input==null)return false;
            phase=input.email()?"发送验证码":"密码登录";
            try {
                ui.busy(phase,"正在连接账号服务…",false);
                JsonObject j=account.login(input.qq(),input.password(),input.email(),input.consent());
                if(j.has("requestId")){
                    phase="邮箱验证";
                    String request=token(j,"requestId"),error="";
                    while(true){
                        String code=ui.code(input.qq(),error);
                        if(code==null)return false;
                        if(code.equals("back"))continue login;
                        if(!code.matches("\\d{6}")){error="请输入六位数字。";continue;}
                        ui.busy("正在验证","请稍候…",false);
                        try {j=account.confirm(request,code,input.email());break;}
                        catch(Problem e){
                            if(e.status!=403 || !e.getMessage().equals(Api.BAD_CODE))throw e;
                            error=e.getMessage();
                        }
                    }
                }
                account.accept(j,input.keep());
                return true;
            } catch(Problem e){
                log(state,"AUTH "+phase+" "+e.status+" "+(e.status>0?e.getMessage():""));
                if(ui.ask(phase+"失败",e.getMessage(),"返回登录","取消")!=0)return false;
            }
        }
    }
    private void redeem(JsonObject me) throws Exception {
        phase="卡密兑换";
        String error="";
        while(true){
            String card=ui.card(str(me,"name"),error);
            if(card==null)return;
            if(card.length()<8 || card.length()>64){error="请输入 8 至 64 位卡密。";continue;}
            ui.busy("正在兑换","正在核对账号和卡密…",false);
            try{
                var result=account.redeem(card);
                ui.ask("兑换成功",authorized(result)?"权益已生效，将继续检查更新。":"已兑换，但当前仍无所需的安装或更新权限。","确定");
            }catch(Problem e){
                if(e.status==403){error=e.getMessage();continue;}
                if(e.status==401)throw e;
                ui.ask("兑换未确认",e.getMessage()+"\n请先核对权益，再决定是否重试。","返回");
            }catch(java.io.IOException e){
                ui.ask("兑换结果待确认","网络异常，将重新查询权益，请勿重复提交。","返回");
            }
            return;
        }
    }
    private boolean authorized(JsonObject me) throws Exception {
        boolean first=current.isEmpty();
        return DownloadPolicy.authorized(Account.allowed(me,"update"),first,first && Account.allowed(me,"install"));
    }
    void run(boolean manage,Exit exit) throws Exception {
        log(state,"START "+Target.MC+" "+Target.LOADER+" "+(current.isEmpty()?"bootstrap":current));
        Path user=local.resolve("MuoniumLoader");
        Files.createDirectories(user);
        try(var instance=lock(state.resolve("update.lock")).channel();
            var global=lock(user.resolve("vip-account.lock")).channel()){
            // Initialize the policy library before opening the credential store.
            try {
                if(DownloadPolicy.authorized(false,true,true) || !DownloadPolicy.authorized(true,true,true))
                    throw new LinkageError("policy self-test");
            } catch(LinkageError failed){
                log(state,"NATIVE UNAVAILABLE "+failed.getClass().getSimpleName());
                ui.ask("无法验证下载组件","请重新安装与当前 Windows 和 Java 匹配的完整更新器。未读取账号或更改模组。","继续游戏");
                return;
            }
            api=new Api();
            account=new Account(api,local);
            Install install=new Install(target,state);
            while(true){
                try{
                    phase="登录";
                    if(!login())return;
                    phase="同步权益";
                    var me=account.me();
                    if(manage){
                        manage=false;
                        int action=ui.ask("更新账号",str(me,"name"),"继续检查","兑换卡密","换账号");
                        if(action<0)return;
                        if(action==1){redeem(me);continue;}
                        if(action==2){account.logout(true);continue;}
                    }
                    if(!authorized(me)){
                        String why=!Account.allowed(me,"update")?"暂无更新权限。":"首次安装还需要安装权限。";
                        int action=ui.ask("账号权益",why+"已安装的版本仍可使用。","兑换卡密","重试","换账号","关闭");
                        if(action==0)redeem(me);
                        else if(action==2)account.logout(true);
                        else if(action!=1)return;
                        continue;
                    }
                    phase="检查版本";
                    Release release=api.resolve(account.access(),"update");
                    if(!DownloadPolicy.requiresUpdate(current.isEmpty(),current.isEmpty()?0:Release.compare(release.version(),current))){
                        log(state,"CURRENT "+current);
                        return;
                    }
                    if(current.isEmpty() && ui.ask("安装 MuoniumPlayer "+release.version(),
                        Target.LABEL+"    %.1f MB".formatted(release.size()/1e6)+"\n安装时游戏会退出，完成后请重新启动。"
                        +"\n以后启动游戏时自动更新，下载时可取消。","安装","取消")!=0)return;
                    update(install,release,exit);
                    return;
                } catch(CancellationException e){log(state,"CANCEL");return;}
                  catch(Exception e){
                    log(state,"FAIL "+phase+" "+e.getClass().getSimpleName());
                    String msg=e instanceof Problem?e.getMessage():"请检查网络、服务器连接和本地文件权限。";
                    if(exiting){
                        ui.ask("未完成安装",msg+"\n请检查原文件和 .muonium-vip 备份后重新启动。","关闭");
                        return;
                    }
                    if(e instanceof Problem p && p.status==401)account.logout(false);
                    int n=ui.ask(phase+"失败",msg+"\n未替换当前文件。","重试","重新登录","跳过");
                    if(n==1)account.logout(false);
                    else if(n!=0)return;
                }
            }
        } catch(Exception e){
            log(state,"BLOCK "+e.getClass().getSimpleName());
            ui.ask("更新暂不可用",e instanceof Problem?e.getMessage():"请检查目录和账号存储，已保留原文件。","关闭");
        }
    }
    private FileChannel exclusiveAfterExit() throws Exception {
        // On Windows process completion may precede release of a file lock.
        // A second active instance must still prevent installation.
        for(int i=0;i<30;i++){
            try{return lock(state.resolve("active.lock")).channel();}
            catch(Problem | OverlappingFileLockException busy){Thread.sleep(100);}
        }
        throw new Problem("其他游戏实例仍在运行，已保留原版。请退出同目录的其他实例后重试。");
    }
    private void update(Install install,Release r,Exit exit) throws Exception {
        phase="安装授权";
        Release first=null;
        if(current.isEmpty()){
            first=api.resolve(account.access(),"install");
            require(first.id().equals(r.id()),"版本已变更，请重试。");
        }
        install.verifyCurrent(current);
        install.preflight(r);
        Path stage=Files.createTempFile(state,"package-",".part");
        try {
            phase="下载";
            ui.busy(current.isEmpty()?"正在下载 "+r.version():current+"  →  "+r.version(),"正在连接分发服务…",true);
            api.download(account.access(),r,stage,ui::progress);
            if(ui.cancelled())throw new CancellationException();
            phase="校验更新";
            ui.busy("检查签名与内容","正在验证完整性、入口和兼容性…",false);
            try {r.verify(stage);}
            catch(Problem e){
                if(!"主包缺少更新入口。".equals(e.getMessage()) && !"发行包缺少必要组件。".equals(e.getMessage()))throw e;
                log(state,"INCOMPATIBLE "+Target.LABEL+" "+r.version());
                ui.ask("主包暂不支持自动更新",Target.LABEL+"  "+r.version()+"\n"+e.getMessage()+"请等待管理员发布兼容版本。\n无需重新登录，当前文件已保留。","关闭");
                return;
            }
            require(hash(target).equals(install.old),"原文件已改变。");
            require(authorized(account.me()),"授权已变更，已取消安装。");
            phase="复核下载授权";
            api.heartbeat();
            if(first!=null)api.confirm(account.access(),first);
            api.confirm(account.access(),r);
            log(state,"VERIFIED "+r.version());
            phase="等待游戏退出";
            ui.busy("等待游戏退出","只等待启动本次更新的游戏进程，请勿重复启动。",false);
            exiting=true;
            exit.await();
            phase="等待实例解锁";
            try(var exclusive=exclusiveAfterExit()){
                phase="安装";
                ui.busy("安装新版本","正在备份并替换文件，请保持窗口开启。",false);
                install.commit(r,stage);
            }
            ui.ask("安装完成","已安装 "+r.version()+"，请从原启动器重新启动游戏。\n启动时按住 Shift 可切换更新账号。","完成");
        } finally {Files.deleteIfExists(stage);}
    }
}
