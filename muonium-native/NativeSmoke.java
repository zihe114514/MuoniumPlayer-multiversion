package com.muoniumplayer.core.ncm.music;
import java.nio.*;
import java.nio.file.Path;
class NativeSmoke {
    public static void main(String[] args) throws Exception {
        SmtcNativeLoader.load(Path.of(args[0]));
        for (int i=0; i<3; i++) {
            SmtcNativeBridge.initialize();
            try {
                var b=ByteBuffer.allocateDirect(1048576).order(ByteOrder.LITTLE_ENDIAN);
                if(!SmtcNativeBridge.snapshot(b,true)) throw new AssertionError();
                System.out.println("sessions="+b.getInt(0));
                if(SmtcNativeBridge.command("pubOn","",0,0,null)) {
                    check("pubMeta","测试🎵\0Muonium\0Album\0Artist\0");
                    check("pubTime","");
                    check("pubState","Paused");
                    SmtcNativeBridge.pump();
                    check("pubOff","");
                    System.out.println("publication OK");
                } else throw new AssertionError("publisher occupied");
            } finally {SmtcNativeBridge.shutdown();}
        }
    }
    static void check(String name,String value) {
        if(!SmtcNativeBridge.command(name,value,10,1000,null)) throw new AssertionError(name);
    }
}
