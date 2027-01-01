package com.muoniumplayer.vip;

import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.CertificateFactory;
import java.security.spec.*;
import javax.net.ssl.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static com.muoniumplayer.vip.Safe.*;

final class Api {
    private final SSLSocketFactory tls;
    private Account signer;
    private String lease,credential;
    private long renewAt,expires;
    void attach(Account device){signer=device;invalidate();}
    void invalidate(){lease=credential=null;expires=renewAt=0;}

    // A short verification lease is kept in this worker only. The server rotates it on every heartbeat.
    private String verify(String access,boolean force) throws Exception {
        require(signer!=null,"请重新登录。");
        long now=System.nanoTime();
        boolean renew=DownloadPolicy.renewLease(lease!=null,access.equals(credential),expires-now);
        if(renew && !force && now<renewAt)return lease;
        String uuid=signer.installationId(),machine=signer.hardwareDigest();
        JsonObject body=obj("uuid",uuid);
        if(machine!=null)body.addProperty("hardware",machine);
        if(renew)body.addProperty("lease",lease);
        invalidate();
        var result=call(renew?"/api/verify/heartbeat":"/api/verify/login",body,access,null);
        require(uuid.equals(str(result,"uuid")),"下载器设备验证不一致。");
        long ttl=result.get("ttlMs").getAsBigDecimal().longValueExact();
        long interval=result.get("heartbeatMs").getAsBigDecimal().longValueExact();
        require(DownloadPolicy.leaseWindow(ttl,interval),"验证时间窗口不正确。");
        lease=token(result,"lease");
        credential=access;
        renewAt=now+interval*1_000_000L;
        expires=now+ttl*1_000_000L;
        return lease;
    }
    void heartbeat() throws Exception {verify(signer.access(),true);}
    Api() throws Exception {
        KeyStore trust=KeyStore.getInstance("PKCS12");
        trust.load(null,null);
        var ca=CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(decode(Profile.CA)));
        var certificate=(java.security.cert.X509Certificate)ca;
        certificate.checkValidity();
        require(certificate.getBasicConstraints()>=0,"无效的服务器信任证书。");
        trust.setCertificateEntry("irc",ca);
        var managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);
        var context=SSLContext.getInstance("TLS");
        context.init(null,managers.getTrustManagers(),null);
        tls=context.getSocketFactory();
    }
    static final String BAD_CODE="验证码错误，请重新输入，不用重新获取。";
    private static Problem failure(HttpsURLConnection c,String path,int code){
        // Only map known server messages. Never display arbitrary response text or tokens.
        String reason="";int retry=0;
        try(var in=c.getErrorStream()){
            if(in!=null){
                var body=parseObject(new String(in.readNBytes(4096),UTF_8));
                var error=body.has("error") && body.get("error").isJsonObject()?body.getAsJsonObject("error"):body;
                reason=str(error,"message");
                if(error.has("retryAfterMs"))retry=(int)Math.ceil(error.get("retryAfterMs").getAsDouble()/1000);
            }
        }catch(Exception ignored){}
        if(reason.matches("账号已封禁至 [0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}（北京时间）"))return new Problem(reason,code);
        String message=switch(reason){
            case "该 QQ 下的设备已冻结","设备已冻结","此设备已被冻结，请联系管理员解冻" -> "设备已冻结，请联系管理员解冻。";
            case "该 QQ 已达到在线设备上限，请先退出其他设备","该 QQ 设备名额已满，请先解绑旧设备",
                 "该 QQ 换绑过于频繁，请稍后重试","此设备已解绑，请重新登录并验证 QQ",
                 "此设备已被封禁，请联系管理员","账号已封禁，未设解封时间，请联系管理员",
                 "账号已停用或受限，请在 IRC 核对","账号或绑定设备已被限制，请联系管理员",
                 "账号凭据已变更，请重新登录并验证 QQ","此登录会话已被撤销，请重新登录",
                 "请先验证 QQ 邮箱","卡密无效、已使用或已过期","IRC 已永久开通，该卡未包含可新增的 Loader 权益",
                 "需要有效赞助","此设备需要重新授权" -> reason+"。";
            case "下载验证已失效，请重新检查","下载器设备验证失败，请重新登录" -> "下载验证失效，请重试。";
            case "该 QQ 已绑定其他下载设备，请联系管理员换绑" -> "该账号已绑定另一台下载设备。换机请联系管理员重置下载器绑定。";
            case "设备信息已变化，请重置设备授权后重新验证" -> "设备信息已变化，请检查设备识别授权或联系管理员。";
            case "QQ 号或密码错误" -> "QQ 号或密码错误。正版账号请改用邮箱验证。";
            case "验证码错误，请核对邮件","mail code incorrect" -> BAD_CODE;
            case "验证码失效，请重新获取","验证码已过期，请重新获取","验证请求已失效" -> "验证码已失效，请返回重新获取。";
            case "该邮箱未绑定可用的 IRC 账号，请先在游戏内登录 IRC 并验证 QQ 邮箱" ->
                "该邮箱未绑定可用的 IRC 账号。请先在游戏内登录 IRC 并验证 QQ 邮箱。";
            case "请升级客户端并授权设备识别","请更新客户端并授权设备识别" -> "服务端要求设备验证，请勾选允许发送设备识别摘要。";
            case "设备验证失败，请重试","请在申请验证码的设备上完成登录","验证地区已变化，请重新获取验证码" ->
                "设备或地区验证失败，请在同一设备上重新获取验证码。";
            default -> switch(code){
                case 401 -> path.endsWith("/login")?"密码验证失败。正版玩家请使用邮箱验证。":
                    path.endsWith("/confirm") && path.startsWith("/api/")?"请检查 QQ 邮箱绑定状态，或重新获取验证码。":"登录已失效，请重新登录。";
                case 403 -> "服务器拒绝了请求（403），未识别具体原因。请联系管理员核对记录。";
                case 404 -> "该组合暂无生效版本或服务地址不可用。";
                case 409,410 -> "发布已变更或许可过期，请重新检查。";
                case 429 -> {
                    int wait=c.getHeaderFieldInt("Retry-After",retry);
                    yield wait>0 && wait<=86400?"请求过于频繁，请 "+wait+" 秒后再试。":"请求过于频繁，请稍后再试。";
                }
                default -> "请求未完成，服务器返回 "+code+"。";
            };
        };
        return new Problem(message,code);
    }
    private HttpsURLConnection open(String path,String access,String ticket,JsonObject body) throws Exception {
        var c=(HttpsURLConnection)URI.create(Profile.BASE+path).toURL().openConnection();
        c.setSSLSocketFactory(tls);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(6000);
        c.setReadTimeout(12000);
        if(access!=null)c.setRequestProperty("Authorization","Bearer "+access);
        if(ticket!=null)c.setRequestProperty("x-loader-ticket",ticket);
        if(access!=null && path.startsWith("/api/verify/")){
            String action=String.join(":","verify",path.endsWith("/heartbeat")?"heartbeat":"login",
                str(body,"uuid"),body.has("hardware")?str(body,"hardware"):"-",body.has("lease")?token(body,"lease"):"-");
            c.setRequestProperty("x-downloader-proof",signer.downloadProof(access,action));
        }
        if(access!=null && path.startsWith("/v1/")){
            String action=switch(path){
                case "/v1/resolve" -> String.join(":","resolve",str(body,"operation"),str(body,"mc"),str(body,"loader"));
                case "/v1/file" -> "file:"+sha(ticket);
                case "/v1/confirm" -> "confirm:"+sha(ticket);
                default -> throw new Problem("未知下载操作。");
            };
            require(signer!=null,"请重新登录。");
            String permit=verify(access,false);
            c.setRequestProperty("x-downloader-proof",signer.downloadProof(access,action+":"+permit)+"."+permit);
        }
        try {
            if(body!=null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/json; charset=utf-8");
                byte[] bytes=JSON.toJson(body).getBytes(UTF_8);
                // Keep small JSON requests buffered. HttpURLConnection drops the 401
                // response body in streaming mode, hiding the account-specific error.
                require(bytes.length<=12288,"请求内容过大。");
                try(var out=c.getOutputStream()){out.write(bytes);}
                finally {java.util.Arrays.fill(bytes,(byte)0);}
            }
            int code=c.getResponseCode();
            if(code!=200){
                if(code==401 || code==403)invalidate();
                throw failure(c,path,code);
            }
            return c;
        } catch(Exception e){c.disconnect();throw e;}
    }
    JsonObject call(String route,JsonObject body,String access,String ticket) throws Exception {
        var c=open(route.startsWith("/")?route:"/api/v1/loader/"+route,access,ticket,body);
        try(var input=c.getInputStream()){
            byte[] raw=input.readNBytes(65537);
            require(raw.length<=65536,"服务器响应过大");
            JsonObject data=parseObject(new String(raw,UTF_8)).getAsJsonObject("data");
            require(data!=null,"服务器未返回有效数据");
            return data;
        } finally { c.disconnect(); }
    }
    Release resolve(String access,String operation) throws Exception {
        var data=call("/v1/resolve",obj("operation",operation,"mc",Target.MC,"loader",Target.LOADER),access,null);
        String record=str(data,"record");
        var verify=Signature.getInstance("SHA256withECDSA");
        verify.initVerify(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(decode(Profile.KEY))));
        verify.update(("MuoniumLoader/v1\n"+record).getBytes(UTF_8));
        require(DownloadPolicy.releaseRecord(verify.verify(decode(str(data,"signature"))),sha(record).equals(str(data,"id"))),"发行签名或清单摘要无效。");
        var j=parseObject(record);
        require(DownloadPolicy.platform(j.get("schema").getAsString().equals("1"),str(j,"channel").equals("sponsor"),
            str(j,"mc").equals(Target.MC),str(j,"loader").equals(Target.LOADER)),"发布平台或通道不匹配。");
        long size=j.get("size").getAsBigDecimal().longValueExact();
        require(DownloadPolicy.packageSize(size,str(j,"sha256").matches("[a-f0-9]{64}")),"无效的发行文件。");
        String version=str(j,"version");
        Release.compare(version,version);
        return new Release(str(data,"id"),token(data,"ticket"),operation,version,str(j,"sha256"),size,str(j,"notes"));
    }
    void confirm(String access,Release r) throws Exception {
        var data=call("/v1/confirm",obj(),access,r.ticket());
        require(DownloadPolicy.confirmed(str(data,"id").equals(r.id()),str(data,"operation").equals(r.operation())),"安装许可与发布不匹配。");
    }
    interface Progress { boolean accept(long now,long total,long elapsedMs); }
    void download(String access,Release r,Path path,Progress progress) throws Exception {
        long start=System.nanoTime();
        var c=open("/v1/file",access,r.ticket(),null);
        try(var input=c.getInputStream();
            var channel=java.nio.channels.FileChannel.open(path,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING,LinkOption.NOFOLLOW_LINKS);
            var out=java.nio.channels.Channels.newOutputStream(channel)){
            require(c.getContentLengthLong()<0 || c.getContentLengthLong()==r.size(),"文件长度异常。");
            byte[] buf=new byte[65536];
            long count=0;
            for(int n;(n=input.read(buf))!=-1;){
                count+=n;
                long ms=(System.nanoTime()-start)/1000000;
                require(DownloadPolicy.validTransfer(count,r.size(),ms),"下载超过大小或时间限制，请重试。");
                if(!progress.accept(count,r.size(),ms)) throw new java.util.concurrent.CancellationException();
                if(System.nanoTime()>=renewAt)heartbeat();
                out.write(buf,0,n);
            }
            require(count==r.size(),"下载中断，请重试。");
            channel.force(true);
        } finally {c.disconnect();}
    }
}
