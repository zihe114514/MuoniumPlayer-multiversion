package com.muoniumplayer.vip;

import com.google.gson.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardOpenOption.*;

final class Safe {
    static final Gson JSON=new GsonBuilder().disableHtmlEscaping().create();
    static JsonObject parseObject(String data) throws IOException {
        try(var reader=new com.google.gson.stream.JsonReader(new StringReader(data))){
            reader.setLenient(false);
            var result=JSON.getAdapter(JsonObject.class).read(reader);
            require(result!=null && reader.peek()==com.google.gson.stream.JsonToken.END_DOCUMENT,"无效的 JSON 数据。");
            return result;
        } catch(JsonParseException invalid){throw new Problem("无效的 JSON 数据。");}
    }
    static final class Problem extends IOException {
        final int status;
        Problem(String message){this(message,0);}
        Problem(String message,int status){super(message);this.status=status;}
    }
    static void require(boolean ok,String why) throws Problem { if(!ok) throw new Problem(why); }
    static JsonObject obj(Object... values){
        JsonObject j=new JsonObject();
        for(int i=0;i<values.length;i+=2) j.add((String)values[i],JSON.toJsonTree(values[i+1]));
        return j;
    }
    static String str(JsonObject j,String key) throws Problem {
        var e=j.get(key);
        require(e instanceof JsonPrimitive p && p.isString(),"缺少必要字段 "+key);
        return e.getAsString();
    }
    static String token(JsonObject j,String key) throws Problem {
        String t=str(j,key);
        require(t.matches("[\\w-]{43}"),"凭据格式错误");
        return t;
    }
    static String sha(String s) throws Exception {return hex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(UTF_8)));}
    static String hex(byte[] b){return HexFormat.of().formatHex(b);}
    static String b64(byte[] b){return Base64.getEncoder().encodeToString(b);}
    static byte[] decode(String s){return Base64.getDecoder().decode(s);}
    static String hash(Path p) throws Exception {
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        try(var in=new DigestInputStream(Files.newInputStream(p,LinkOption.NOFOLLOW_LINKS),md)){
            in.transferTo(OutputStream.nullOutputStream());
        }
        return hex(md.digest());
    }
    static void write(Path target,byte[] bytes) throws IOException {
        Path tmp=Files.createTempFile(target.getParent(),"save-",".tmp");
        try {
            try(var out=FileChannel.open(tmp,WRITE)){
                var buf=java.nio.ByteBuffer.wrap(bytes);
                while(buf.hasRemaining())out.write(buf);
                out.force(true);
            }
            Files.move(tmp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }
    static FileLock lock(Path p) throws IOException {
        var ch=FileChannel.open(p,CREATE,READ,WRITE,LinkOption.NOFOLLOW_LINKS);
        try {
            var l=ch.tryLock();
            require(l!=null,"另一个实例正在使用，请稍后重试。");
            return l;
        } catch(IOException | RuntimeException e){ch.close();throw e;}
    }
    static void log(Path state,String event) {
        try {
            Path p=state.resolve("update.log");
            if(Files.exists(p) && Files.size(p)>262144) Files.move(p,state.resolve("previous.log"),StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(p,java.time.Instant.now()+" "+event+"\n",CREATE,APPEND,LinkOption.NOFOLLOW_LINKS);
        } catch(IOException ignored){}
    }
}
