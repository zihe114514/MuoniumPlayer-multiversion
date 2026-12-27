package com.muoniumplayer.core.ncm.music.dto;

import com.muoniumplayer.core.utils.Tuple;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** 每个曲目实例只合并同一时刻的取流请求。短效地址不跨请求缓存，取消也不代表没有音源。 */
final class PlayUrlRequests {
    private static final class Request {
        final Object scope;
        Request(Object scope) { this.scope = scope; }
        final CountDownLatch finished = new CountDownLatch(1);
        Tuple<String, String> result;
        boolean cancelled;
    }

    private Request active;

    Tuple<String, String> resolve(Supplier<Tuple<String, String>> resolver, long waitSeconds) {
        return resolve(null, resolver, waitSeconds);
    }

    Tuple<String, String> resolve(Object scope, Supplier<Tuple<String, String>> resolver, long waitSeconds) {
        while (!Thread.currentThread().isInterrupted()) {
            Request request;
            boolean owner;
            synchronized (this) {
                owner = active == null;
                if (owner) active = new Request(scope);
                request = active;
            }
            if (owner) return run(request, resolver);
            try {
                if (!request.finished.await(waitSeconds, TimeUnit.SECONDS)) return null;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return null;
            }
            // Different quality / room requests share no result, but must serialize writes to this Music.
            if (!request.cancelled && java.util.Objects.equals(scope, request.scope)) return request.result;
        }
        return null;
    }

    private Tuple<String, String> run(Request request, Supplier<Tuple<String, String>> resolver) {
        boolean returned = false;
        try {
            request.result = resolver.get();
            returned = true;
            return request.result;
        } finally {
            request.cancelled = !returned || Thread.currentThread().isInterrupted();
            synchronized (this) {
                active = null;
                request.finished.countDown();
            }
        }
    }
}
