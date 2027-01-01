package com.muoniumplayer.vip;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static com.muoniumplayer.vip.Safe.*;

record Release(String id,String ticket,String operation,String version,String digest,long size,String notes) {
    private static String[] parts(String s) throws Problem {
        require(s.matches("(0|[1-9]\\d{0,4})(\\.(0|[1-9]\\d{0,4})){2}(-[\\w-]+(\\.[\\w-]+)*)?(\\+[\\w.-]+)?")
            && !s.contains("_") && s.length()<=64,"版本格式无法识别，已阻止替换。");
        return s.split("\\+",2)[0].split("-",2);
    }
    static int compare(String a,String b) throws Problem {
        String[] x=parts(a),y=parts(b);
        for(int i=0;i<3;i++){
            int d=Integer.parseInt(x[0].split("\\.")[i])-Integer.parseInt(y[0].split("\\.")[i]);
            if(d!=0)return d;
        }
        if(x.length!=y.length || x.length==1)return y.length-x.length;
        String[] u=x[1].split("\\."),v=y[1].split("\\.");
        for(int i=0;i<Math.min(u.length,v.length);i++){
            boolean n=u[i].matches("\\d+"),m=v[i].matches("\\d+");
            int d=n!=m?(n?-1:1):n?new java.math.BigInteger(u[i]).compareTo(new java.math.BigInteger(v[i])):u[i].compareTo(v[i]);
            if(d!=0)return d;
        }
        return u.length-v.length;
    }
    static JsonObject metadata(ZipFile z) throws Exception {
        return Descriptor.read(z);
    }
    void verify(Path p) throws Exception {
        require(Files.size(p)==size && hash(p).equals(digest),"文件完整性验证失败，已保留原文件。");
        try(var z=new ZipFile(p.toFile())){
            var j=metadata(z);
            require(str(j,"id").equals("muonium") && str(j,"version").equals(version),"播放器标识或版本不匹配。");
            Descriptor.validate(z,j);
            for(String item:List.of("muonium.mixins.json","com/muoniumplayer/vip/Early.class","com/muoniumplayer/vip/Worker.class",
                    "com/muoniumplayer/vip/DownloadPolicy.class","com/muoniumplayer/vip/native/win-x64.dll",
                    "com/muoniumplayer/vip/native/win-arm64.dll"))
                require(z.getEntry(item)!=null,"发行包缺少必要组件。");
        }
    }
    @Override public String toString(){return Target.LABEL+" "+version;}
}
