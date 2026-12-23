package com.muoniumplayer.core.ncm.music.dto;

import com.muoniumplayer.core.utils.Tuple;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** 每个曲目实例只合并同一时刻的取流请求。短效地址不跨请求缓存，取消也不代表没有音源。 */
final class PlayUrlRequests {
    private static final class Request {
        final CountDownLatch finished = new CountDownLatch(1);
        Tuple<String, String> result;
        boolean cancelled;
    }

    private Request active;

    Tuple<String, String> resolve(Supplier<Tuple<String, String>> resolver, long waitSeconds) {
        while (true) {
            Request request;
            boolean owner;
            synchronized (this) {
                owner = active == null;
                if (owner) active = new Request();
                request = active;
            }
            if (owner) return run(request, resolver);
            try {
                if (!request.finished.await(waitSeconds, TimeUnit.SECONDS)) return null;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return null;
            }
            if (!request.cancelled) return request.result;
        }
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
