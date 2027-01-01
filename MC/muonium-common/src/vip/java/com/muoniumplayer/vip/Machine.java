package com.muoniumplayer.vip;

import com.sun.jna.Native;
import com.sun.jna.win32.StdCallLibrary;
import java.nio.*;
import java.util.*;
import static com.muoniumplayer.vip.Safe.*;

/** Same scoped device identity as Loader. Called only after explicit consent. */
final class Machine {
    interface Firmware extends StdCallLibrary { int GetSystemFirmwareTable(int provider,int id,byte[] bytes,int length); }
    static String read() throws Exception {
        var f=Native.load("kernel32",Firmware.class);
        int size=f.GetSystemFirmwareTable(0x52534d42,0,null,0);
        require(size>=12 && size<=4194304,"无法读取设备标识。");
        byte[] b=new byte[size];
        try {
            require(f.GetSystemFirmwareTable(0x52534d42,0,b,size)==size,"无法读取设备标识。");
            String board=null,system=null;
            for(int pos=8;pos+4<=size;){
                int t=b[pos]&255,len=b[pos+1]&255,end=pos+len;
                if(t==127 || len<4 || end>=size)break;
                while(end+1<size && (b[end]!=0 || b[end+1]!=0))end++;
                if(end+1>=size)break;
                if(t==1 && len>=24){
                    var raw=ByteBuffer.wrap(b,pos+8,16).order(ByteOrder.LITTLE_ENDIAN);
                    String id="%08x%04x%04x%016x".formatted(raw.getInt(),raw.getShort(),raw.getShort(),raw.order(ByteOrder.BIG_ENDIAN).getLong());
                    String hashed=scope(id);
                    if(hashed!=null)return hashed;
                }
                if((t==1 || t==2) && len>7){
                    int start=pos+len;
                    for(int i=1;i<=(b[pos+7]&255) && start<end;i++){
                        int k=start;
                        while(k<end && b[k]!=0)k++;
                        if(i==(b[pos+7]&255)){
                            String value=scope(new String(b,start,k-start,java.nio.charset.StandardCharsets.US_ASCII));
                            if(t==1)system=value; else board=value;
                        }
                        start=k+1;
                    }
                }
                pos=end+2;
            }
            require(board!=null || system!=null,"无法获取有效设备标识。");
            return board!=null?board:system;
        } finally {Arrays.fill(b,(byte)0);}
    }
    static String scope(String raw) throws Exception {
        String s=raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
        if(s.length()<8 || s.matches("0+|f+|1234567890?|unknown|defaultstring|systemserialnumber|tobefilledbyoem|notavailable|notapplicable"))return null;
        return sha("irc-install-v1\n"+sha("irc-install-v1\nhardware-v1\n"+s)+"\nwss://"+Profile.BASE.substring(8)+"/ws");
    }
}
