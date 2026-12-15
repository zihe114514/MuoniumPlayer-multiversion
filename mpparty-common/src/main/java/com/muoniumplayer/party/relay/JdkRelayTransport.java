package com.muoniumplayer.party.relay;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@link RelayTransport} 的真实实现：JDK 自带 WebSocket。
 *
 * <h2>为什么用 {@code java.net.http.WebSocket} 而不是第三方库</h2>
 * 最老的车道是 1.20.1（Java 17），JDK 11 起就有这个 API，零依赖、零打包体积。
 * 聊天那边（MuoniumChat 的 {@code ChatTransport}）用的也是同一个类，做法已经验证过。
 *
 * <h2>线程</h2>
 * JDK 的 WebSocket 回调跑在它自己的 executor 上（这里是 HttpClient 的默认线程池）。
 * 本类不切线程 —— 调用方（{@link RelayClient}）负责把帧投递到引擎线程。
 *
 * <h2>关闭</h2>
 * 主动 close 与对端 close 都会走到 {@link #notifyClosed}，且只通知一次。
 */
public final class JdkRelayTransport implements RelayTransport {

    /** 建连预算：TCP + TLS + HTTP 升级。比 mpsync 直连的 8 秒略宽，因为有 TLS。 */
    private static final int CONNECT_TIMEOUT_MS = 10_000;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private volatile WebSocket socket;
    private volatile Listener listener;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    /** 写方向串行化：WebSocket.sendText 不允许并发调用。 */
    private final Object writeLock = new Object();
    private CompletableFuture<?> writes = CompletableFuture.completedFuture(null);

    @Override
    public void connect(String url, Listener sink) throws Exception {
        this.listener = sink;
        CompletableFuture<WebSocket> pending = http.newWebSocketBuilder()
                .connectTimeout(Duration.ofMillis(CONNECT_TIMEOUT_MS))
                .buildAsync(URI.create(url), new Handler());
        WebSocket ws;
        try {
            ws = pending.get(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new java.io.IOException(describe(cause), cause);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new java.io.IOException("连接超时", e);
        }
        this.socket = ws;
        if (closed.get()) {
            ws.abort();
            throw new java.io.IOException("连接已取消");
        }
    }

    @Override
    public void send(String text) {
        WebSocket ws = socket;
        if (ws == null || closed.get() || text == null) return;
        synchronized (writeLock) {
            // Keep writes ordered without blocking either the render or engine thread.
            writes = writes.thenCompose(done -> ws.sendText(text, true)).orTimeout(8, TimeUnit.SECONDS)
                    .whenComplete((done, error) -> {
                        if (error != null) {
                            ws.abort();
                            notifyClosed("房间连接已中断");
                        }
                    });
        }
    }

    @Override
    public boolean isOpen() {
        WebSocket ws = socket;
        return ws != null && !closed.get() && !ws.isOutputClosed();
    }

    @Override
    public void close() {
        WebSocket ws = socket;
        socket = null;
        if (ws != null) ws.abort();
        notifyClosed("local close");
    }

    private void notifyClosed(String reason) {
        if (!closed.compareAndSet(false, true)) return;
        Listener sink = listener;
        listener = null;
        if (sink != null) {
            try {
                sink.onClosed(reason);
            } catch (Throwable ignored) {
            }
        }
    }

    private static String describe(Throwable t) {
        if (t == null) return "连接失败";
        String msg = t.getMessage();
        if (msg == null || msg.isEmpty()) return t.getClass().getSimpleName();
        // 握手被拒时 JDK 会带状态码，但信息里往往只有一句英文；把最常见的两种翻译一下。
        if (t instanceof java.net.http.WebSocketHandshakeException) {
            int status = ((java.net.http.WebSocketHandshakeException) t).getResponse().statusCode();
            if (status == 403) return "服务器拒绝连接（403）";
            if (status == 429) return "连接太频繁，请稍后再试（429）";
            return "服务器拒绝连接（" + status + "）";
        }
        if (t instanceof java.net.UnknownHostException) return "找不到服务器：" + msg;
        if (t instanceof java.net.ConnectException) return "连不上服务器：" + msg;
        if (t instanceof javax.net.ssl.SSLException) return "TLS 握手失败：" + msg;
        return msg;
    }

    /** JDK WebSocket 的回调适配。 */
    private final class Handler implements WebSocket.Listener {
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public void onOpen(WebSocket ws) {
            ws.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String text = buffer.toString();
                buffer.setLength(0);
                Listener sink = listener;
                if (sink != null) {
                    try {
                        sink.onText(text);
                    } catch (Throwable ignored) {
                        // 一帧处理失败不该把连接带走。
                    }
                }
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
            notifyClosed(reason == null || reason.isEmpty() ? "closed " + statusCode : reason);
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            notifyClosed(describe(error));
        }
    }
}
