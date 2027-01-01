package com.muoniumplayer.vip;

/**
 * Reference rules for the signed downloader. The protected build translates only
 * these primitive-only predicates to JNI. The server still authorizes every request.
 */
final class DownloadPolicy {
    private DownloadPolicy() {}
    static boolean authorized(boolean canUpdate,boolean firstInstall,boolean canInstall){
        return canUpdate && (!firstInstall || canInstall);
    }
    static boolean refreshRequired(long remainingMs){
        return remainingMs<30_000;
    }
    static boolean leaseWindow(long ttlMs,long intervalMs){
        return ttlMs>=10_000 && ttlMs<=120_000 && intervalMs>=3_000 && intervalMs<=60_000
            && intervalMs+intervalMs<=ttlMs;
    }
    static boolean renewLease(boolean issued,boolean sameCredential,long remainingNanos){
        return issued && sameCredential && remainingNanos>0;
    }
    static boolean releaseRecord(boolean validSignature,boolean validId){
        return validSignature && validId;
    }
    static boolean platform(boolean schema,boolean sponsor,boolean minecraft,boolean fabric){
        return schema && sponsor && minecraft && fabric;
    }
    static boolean packageSize(long size,boolean validHash){
        return size>0 && size<=536870912L && validHash;
    }
    static boolean requiresUpdate(boolean initial,int versionOrder){
        return initial || versionOrder>0;
    }
    static boolean validTransfer(long received,long declared,long elapsedMs){
        return received>=0 && declared>0 && declared<=536870912L && received<=declared && elapsedMs>=0 && elapsedMs<240000;
    }
    static boolean confirmed(boolean sameRelease,boolean sameOperation){
        return sameRelease && sameOperation;
    }
}
