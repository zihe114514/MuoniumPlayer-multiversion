package com.muoniumplayer.core.utils.network;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;

/**
 * 国内镜像源的基址与 TLS 信任。
 *
 * <p>镜像由自有分发服务提供公开下载：{@code <BASE><目录>/<文件名>}。服务使用私有
 * CA 签发的服务器证书（IP SAN 含本机地址），不在 JVM 默认信任库内；这里只对匹配
 * 该主机的 HTTPS 连接挂上钉住证书的 {@link SSLSocketFactory}，其余主机仍走默认信任
 * 与默认主机名校验，不关闭任何校验。证书更换时需同步更新
 * {@code /muonium/mirror-server.pem}。</p>
 */
public final class MirrorSource {
    public static final String BASE = "https://123.57.233.241:18443/files/fenfa/";
    private static final String HOST = "123.57.233.241";
    private static final int PORT = 18443;
    private static final String CERTIFICATE_RESOURCE = "/muonium/mirror-server.pem";

    private static volatile SSLSocketFactory socketFactory;

    private MirrorSource() { }

    /** 某个镜像目录（如 {@code skija-companion}）的前缀，末尾带斜杠。 */
    public static String directory(String name) {
        return BASE + name + "/";
    }

    /** 打开下载连接；命中镜像主机时启用钉住的证书信任，其余主机保持默认。 */
    public static HttpURLConnection open(URL url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        apply(connection, url);
        return connection;
    }

    /** 对已打开的连接应用镜像 TLS 配置（重定向跟随时每跳都会重新判断）。 */
    public static void apply(HttpURLConnection connection, URL url) throws IOException {
        if (!(connection instanceof HttpsURLConnection https)) return;
        if (!matches(url)) return;
        https.setSSLSocketFactory(socketFactory());
    }

    static boolean matches(URL url) {
        if (!"https".equalsIgnoreCase(url.getProtocol())) return false;
        if (!HOST.equalsIgnoreCase(url.getHost())) return false;
        int port = url.getPort() < 0 ? 443 : url.getPort();
        return port == PORT;
    }

    private static SSLSocketFactory socketFactory() throws IOException {
        SSLSocketFactory current = socketFactory;
        if (current != null) return current;
        synchronized (MirrorSource.class) {
            if (socketFactory != null) return socketFactory;
            try (InputStream input = MirrorSource.class.getResourceAsStream(CERTIFICATE_RESOURCE)) {
                if (input == null) throw new IOException("缺少镜像证书资源：" + CERTIFICATE_RESOURCE);
                Certificate certificate = CertificateFactory.getInstance("X.509").generateCertificate(input);
                KeyStore trustStore = KeyStore.getInstance(KeyStore.getDefaultType());
                trustStore.load(null, null);
                trustStore.setCertificateEntry("muonium-mirror", certificate);
                TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
                factory.init(trustStore);
                SSLContext context = SSLContext.getInstance("TLS");
                context.init(null, factory.getTrustManagers(), null);
                socketFactory = context.getSocketFactory();
                return socketFactory;
            } catch (GeneralSecurityException failure) {
                throw new IOException("无法初始化镜像证书信任", failure);
            }
        }
    }
}
