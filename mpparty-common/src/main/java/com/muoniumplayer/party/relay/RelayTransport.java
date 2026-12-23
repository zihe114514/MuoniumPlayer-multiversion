package com.muoniumplayer.party.relay;

/**
 * 一条中继连接的最小抽象：连上、发一帧文本、断开。
 *
 * <p>把它抽出来的唯一理由是<b>可测</b>：真实实现走 {@code java.net.http.WebSocket}
 * （JDK 11+，Java 17 基线可用，零依赖），而纯 JVM 冒烟测试可以用一个内存里的假实现
 * 把 {@link RelayClient} 的收发逻辑跑一遍，不必真的起服务器。</p>
 *
 * <p>契约：</p>
 * <ul>
 *   <li>{@link #connect} 阻塞到握手完成或超时，失败抛异常；成功后监听器开始收帧。</li>
 *   <li>{@link #send} 可以在任意线程调用；实现负责串行化。</li>
 *   <li>{@link #close} 幂等；调用后监听器不会再收到任何回调。</li>
 * </ul>
 */
public interface RelayTransport {

    /** 连接的生命周期回调。全部在<b>传输层自己的线程</b>上触发，调用方负责切线程。 */
    interface Listener {
        /** 收到一帧文本。 */
        void onText(String text);

        /** 连接终结（对端关闭、网络错误、本地 close）。只回调一次。 */
        void onClosed(String reason);
    }

    /**
     * 建立连接并开始收帧。
     *
     * @param url      {@code wss://host/party}
     * @param listener 收帧与断开回调
     * @throws Exception 连接失败（DNS、TLS、握手被拒、超时）
     */
    void connect(String url, Listener listener) throws Exception;

    /** 发一帧文本。连接已断时静默失败（断开由 onClosed 统一通知）。 */
    void send(String text);

    boolean isOpen();

    void close();
}
