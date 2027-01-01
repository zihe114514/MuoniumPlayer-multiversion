package com.muoniumplayer.core.ncm.youtube;

import com.google.gson.JsonObject;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.function.Function;
import java.util.function.Supplier;

/** The bundled IRC can parse shared public playlists without Mixin-added accessors.
 * The player builds only its existing public metadata request. No account session is copied. */
public final class RuntimePlaylistAccess {
    private RuntimePlaylistAccess() {}

    public static void connect(Class<?> irc) throws ReflectiveOperationException {
        var catalog=irc.getClassLoader().loadClass("com.muoniumplayer.irc.host.IrcYouTubeCatalog");
        if (catalog.getClassLoader()!=RuntimePlaylistAccess.class.getClassLoader())
            throw new IllegalStateException("Invalid playlist implementation");
        Function<JsonObject,String> next=YouTubeMusicService::findContinuationToken;
        Function<JsonObject,YouTubeMusicService.Track> track=YouTubeMusicService::parseListItem;
        Supplier<HttpRequest.Builder> browse=()->HttpRequest.newBuilder(URI.create(YouTubeSessionStore.ORIGIN
                + "/youtubei/v1/browse?prettyPrint=false&alt=json&key="+YouTubeSessionStore.INNERTUBE_API_KEY));
        catalog.getMethod("bindPlayer",Function.class,Function.class,Supplier.class).invoke(null,next,track,browse);
    }
}
