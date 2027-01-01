package com.muoniumplayer.vip;

import com.google.gson.*;
import com.sun.jna.platform.win32.Crypt32Util;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static com.muoniumplayer.vip.Safe.*;

/** A single serialized account owner per Windows user. Never rotate the desktop app's tokens. */
final class Account {
    private final Path dir;
    private final Api api;
    private final KeyPair device;
    private JsonObject session;
    private boolean remember;
    private String hardware;
    Account(Api api,Path local) throws Exception {
        this.api=api;
        api.attach(this);
        String base=sha(Profile.BASE);
        dir=local.resolve("MuoniumLoader/vip-"+base.substring(0,16));
        Files.createDirectories(dir);
        require(dir.toRealPath().equals(dir.toAbsolutePath().normalize()),"账号存储目录异常。");
        JsonObject key=load("device");
        if(key==null){
            device=generate();
            save("device",keys(device));
        } else {
            var f=KeyFactory.getInstance("EC");
            device=new KeyPair(f.generatePublic(new X509EncodedKeySpec(decode(str(key,"publicKey")))),
                f.generatePrivate(new PKCS8EncodedKeySpec(decode(str(key,"signingKey")))));
        }
    }
    private static KeyPair generate() throws Exception {
        var g=KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }
    private static JsonObject keys(KeyPair pair){
        return obj("publicKey",b64(pair.getPublic().getEncoded()),"signingKey",b64(pair.getPrivate().getEncoded()));
    }
    private static byte[] encrypted(JsonObject data,String entropy){
        byte[] plain=JSON.toJson(data).getBytes(UTF_8);
        try {return Crypt32Util.cryptProtectData(plain,entropy.getBytes(UTF_8),1,"Muonium VIP",null);}
        finally {Arrays.fill(plain,(byte)0);}
    }
    private void save(String name,JsonObject value) throws Exception {
        write(dir.resolve(name+".bin"),encrypted(value,dir+"/"+name));
    }
    private JsonObject load(String name) throws Exception {
        Path path=dir.resolve(name+".bin");
        if(!Files.exists(path))return null;
        require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) && Files.size(path)<=65536,"本地登录状态损坏。");
        byte[] clear=Crypt32Util.cryptUnprotectData(Files.readAllBytes(path),(dir+"/"+name).getBytes(UTF_8),1,null);
        try{return parseObject(new String(clear,UTF_8));}
        finally{Arrays.fill(clear,(byte)0);}
    }
    private JsonObject proof(String purpose,String subject) throws Exception {
        String pub=b64(device.getPublic().getEncoded());
        String binding=sha(hardware==null || purpose.equals("download")?subject:subject+"\n"+hardware);
        var data=api.call("challenge",obj("publicKey",pub,"purpose",purpose,"binding",binding),null,null);
        String nonce=token(data,"nonce");
        var sig=Signature.getInstance("SHA256withECDSA");
        sig.initSign(device.getPrivate());
        sig.update(String.join("\n","MuoniumLoader/v1",purpose,nonce,binding).getBytes(UTF_8));
        var j=obj("nonce",nonce,"publicKey",pub,"signature",b64(sig.sign()));
        if(hardware!=null) j.addProperty("hardware",hardware);
        return j;
    }
    String installationId() throws Exception {
        return sha("MuoniumDevice/v1\n"+b64(device.getPublic().getEncoded())).substring(0,32);
    }
    String hardwareDigest(){return hardware;}
    String downloadProof(String access,String action) throws Exception {
        var signed=proof("download","MuoniumDownload/v1\n"+access+"\n"+action);
        return token(signed,"nonce")+"."+str(signed,"signature");
    }
    JsonObject login(String qq,char[] password,boolean byEmail,boolean consent) throws Exception {
        try{
            require(qq.matches("[1-9]\\d{4,10}"),"请填写已验证的 QQ 号。");
            hardware=consent?Machine.read():null;
            var b=proof(byEmail?"email":"login","downloader\n"+(byEmail?qq:qq+"\n"));
            b.addProperty("downloader",true);
            b.addProperty("qq",qq);
            if(!byEmail)b.addProperty("password",new String(password));
            return api.call(byEmail?"email/request":"login",b,null,null);
        } finally {Arrays.fill(password,'\0');}
    }
    JsonObject confirm(String id,String code,boolean email) throws Exception {
        require(code.matches("\\d{6}"),"请输入六位验证码。");
        var b=email?proof("email-confirm",id):obj();
        b.addProperty("requestId",id);
        b.addProperty("qqCode",code);
        return api.call(email?"email/confirm":"confirm",b,null,null);
    }
    void accept(JsonObject j,boolean keep) throws Exception {
        require(str(j,"scope").equals("desktop") && protectedSession(j),"服务端未启用下载器设备保护。");
        token(j,"accessToken"); token(j,"refreshToken");
        api.invalidate();
        remember=keep;
        if(keep) save("login",obj("session",j,"consent",hardware!=null));
        else Files.deleteIfExists(dir.resolve("login.bin"));
        session=j;
    }
    private static boolean protectedSession(JsonObject j){
        return j!=null && new JsonPrimitive(true).equals(j.get("downloader"));
    }
    boolean resume() throws Exception {
        if(session!=null)return true;
        JsonObject data=load("login");
        if(data==null || !protectedSession(data.getAsJsonObject("session")))return false;
        hardware=data.get("consent").getAsBoolean()?Machine.read():null;
        remember=true;
        session=data.getAsJsonObject("session");
        return session!=null;
    }
    String access() throws Exception {
        require(session!=null,"请登录。");
        if(DownloadPolicy.refreshRequired(session.get("accessUntil").getAsLong()-System.currentTimeMillis())){
            String refresh=token(session,"refreshToken");
            var b=proof("refresh",refresh);
            b.addProperty("refreshToken",refresh);
            var fresh=api.call("refresh",b,null,null);
            require(str(fresh,"accountId").equals(str(session,"accountId")),"登录身份已改变。");
            accept(fresh,remember);
        }
        return token(session,"accessToken");
    }
    JsonObject redeem(String card) throws Exception {
        var result=api.call("redeem",obj("activationCode",card),access(),null);
        require(str(result,"accountId").equals(str(session,"accountId")),"兑换结果账号不匹配，请核对权益。");
        api.invalidate();
        return result;
    }
    JsonObject me() throws Exception {
        var result=api.call("me",null,access(),null);
        require(protectedSession(result),"请重新登录受保护的下载器。");
        require(str(result,"accountId").equals(str(session,"accountId")),"账号不匹配。");
        return result;
    }
    static boolean allowed(JsonObject me,String op) throws Problem {
        var perms=me.getAsJsonObject("permissions");
        require(perms!=null && perms.has(op),"暂时无法确认权益。");
        var val=perms.getAsJsonObject(op).get("allowed");
        require(val instanceof JsonPrimitive p && p.isBoolean(),"授权状态未知。");
        return val.getAsBoolean();
    }
    void logout(boolean revoke) throws Exception {
        api.invalidate();
        var previous=session;
        session=null;
        hardware=null;
        Files.deleteIfExists(dir.resolve("login.bin"));
        if(revoke && previous!=null)api.call("logout",obj(),token(previous,"accessToken"),null);
    }
}
