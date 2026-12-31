package com.muoniumplayer.party.relay;

import java.net.URI;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/** Optional IRC integration. Only JDK types cross the mod boundary. */
public final class RelayAccess {
    private record Provider(Supplier<String> endpoint, Function<String, CompletableFuture<String>> ticket) {}
    private static volatile Provider provider;
    private static volatile java.util.function.BooleanSupplier login;

    public static void registerLogin(java.util.function.BooleanSupplier signedIn) {
        login = signedIn;
    }

    public static boolean loggedIn() {
        var check = login;
        // Older IRC bridges prove sign-in through their ticket instead.
        return available() && (check == null || check.getAsBoolean());
    }

    private static volatile Supplier<javax.net.ssl.SSLContext> tls;
    public static void registerTls(Supplier<javax.net.ssl.SSLContext> supplier) { tls = supplier; }

    static java.net.http.HttpClient.Builder relayHttp(String url) {
        var builder = java.net.http.HttpClient.newBuilder();
        var supplier = tls;
        if (supplier != null && !defaultServer().isEmpty() && defaultServer().equals(normalize(url)))
            builder.sslContext(supplier.get());
        return builder;
    }

    private RelayAccess() {}

    /** The optional mod owns its screens, permissions and image cache. */
    private record RoomUi(Function<Boolean,String> issue, java.util.function.Consumer<String> open,
                          java.util.function.BiFunction<String,String,Object> image) {}
    private static volatile RoomUi ui;

    public static void registerRoomUi(Function<Boolean,String> issue, java.util.function.Consumer<String> open,
                                      java.util.function.BiFunction<String,String,Object> image) {
        ui = issue == null || open == null || image == null ? null : new RoomUi(issue, open, image);
    }

    public static boolean hasUi() { return ui != null; }

    public static String roomIssue(boolean host) {
        RoomUi current = ui;
        return current == null ? "" : current.issue.apply(host);
    }

    public static boolean openUi(String action) {
        RoomUi current = ui;
        if (current == null) return false;
        current.open.accept(action);
        return true;
    }

    static Object avatar(String account, String asset) {
        RoomUi current = ui;
        if (current == null || account == null || account.isBlank()) return null;
        return current.image.apply(account, asset);
    }

    public static void register(Supplier<String> endpoint, Function<String, CompletableFuture<String>> ticket) {
        login = null;
        provider = endpoint == null || ticket == null ? null : new Provider(endpoint, ticket);
    }

    /** Canonical origin and fixed path; an invite cannot supply credentials or change the target path. */
    public static String normalize(String value) {
        if (value == null || value.isBlank()) return "";
        try {
            URI uri = URI.create(value.strip());
            String host = uri.getHost();
            if (host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                    || uri.getRawFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535) return "";
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("ws") && !scheme.equals("wss")) return "";
            String path = uri.getRawPath();
            if (!path.matches("/(?:party|ws)/?|/?")) return "";
            int port = uri.getPort();
            if (port == (scheme.equals("ws") ? 80 : 443)) port = -1;
            return scheme + "://" + host.toLowerCase(Locale.ROOT) + (port < 0 ? "" : ":" + port) + "/party";
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return "";
        }
    }

    /**
     * True while the IRC mod has registered its bundled endpoint. Uninstalling the mod calls
     * {@link #register} with nulls, so the relay entry disappears again without a restart.
     */
    public static boolean available() {
        return !defaultServer().isEmpty();
    }

    public static String defaultServer() {
        Provider current = provider;
        return current == null ? "" : normalize(current.endpoint.get());
    }

    static CompletableFuture<String> ticket(String destination) {
        Provider current = provider;
        if (current == null || destination.isEmpty() || !destination.equals(normalize(current.endpoint.get()))) {
            return CompletableFuture.failedFuture(new IllegalStateException("请先登录 IRC 账号"));
        }
        return current.ticket.apply(destination);
    }
}
