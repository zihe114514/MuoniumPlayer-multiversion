package com.muoniumplayer.vip;

import com.google.gson.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.ZipFile;
import static java.nio.charset.StandardCharsets.UTF_8;
import static com.muoniumplayer.vip.Safe.*;

/** Validate the project's own signed metadata and its exact loader entrypoint. */
final class Descriptor {
    private static final String FILE=switch(Target.LOADER){
        case "fabric" -> "fabric.mod.json";
        case "neoforge" -> "META-INF/neoforge.mods.toml";
        case "forge" -> "META-INF/mods.toml";
        default -> throw new IllegalStateException();
    };
    private static String value(String block,String key) throws Exception {
        Matcher m=Pattern.compile("(?m)^\\h*"+Pattern.quote(key)+"\\h*=\\h*\"([^\"\\r\\n]+)\"\\h*(?:#.*)?$").matcher(block);
        require(m.find(),"缺少模组描述字段。");
        String result=m.group(1);
        require(!m.find(),"重复的模组描述字段。");
        return result;
    }
    static JsonObject read(ZipFile z)throws Exception{
        var e=z.getEntry(FILE);
        require(e!=null && e.getSize()>0 && e.getSize()<=262144,"无法识别加载器描述。");
        String text;
        try(var in=z.getInputStream(e)){text=new String(in.readNBytes(262145),UTF_8).replace("\r","");}
        if(Target.LOADER.equals("fabric"))return parseObject(text);
        var blocks=Pattern.compile("(?m)^\\h*\\[\\[mods]]\\h*(?:#.*)?$").split(text);
        require(blocks.length==2,"需要单一主模组。");
        String mod=blocks[1].split("(?m)^\\h*\\[",2)[0];
        String id=value(mod,"modId"),version=value(mod,"version");
        String range="";
        for(String part:text.split("(?m)^\\h*\\[\\[dependencies\\."+Pattern.quote(id)+"]]\\h*(?:#.*)?$")){
            if(!part.contains("\"minecraft\""))continue;
            String dep=part.split("(?m)^\\h*\\[",2)[0];
            if(value(dep,"modId").equals("minecraft")){
                require(range.isEmpty(),"重复的游戏版本范围。");
                range=value(dep,"versionRange");
            }
        }
        return obj("id",id,"version",version,"range",range);
    }
    static void validate(ZipFile z,JsonObject j)throws Exception{
        String game=Target.MC;
        if(Target.LOADER.equals("fabric")){
            require(str(j,"environment").equals("client") &&
                Set.of(game,"~"+game,"="+game).contains(str(j.getAsJsonObject("depends"),"minecraft")),
                "游戏版本或加载器不匹配。");
            var pre=j.getAsJsonObject("entrypoints").getAsJsonArray("preLaunch");
            require(pre!=null && pre.contains(new JsonPrimitive("com.muoniumplayer.vip.Early")),
                "主包缺少更新入口。");
            require(z.getEntry("com/muoniumplayer/MuoniumPlayerMod.class")!=null
                && z.getEntry("META-INF/jars/MuoniumIRC.jar")!=null,"缺少 Fabric 入口或 IRC 库。");
        }else{
            require(Set.of("["+game+"]","["+game+",)").contains(str(j,"range")),"游戏版本范围不匹配。");
            String loader=Target.LOADER.equals("neoforge")?"neoforge/MuoniumPlayerNeoForge":"forge/MuoniumPlayerForge";
            require(z.getEntry("com/muoniumplayer/loader/"+loader+".class")!=null
                && z.getEntry("META-INF/jarjar/MuoniumIRC.jar")!=null,"缺少加载器入口或 IRC 库。");
        }
    }
}
