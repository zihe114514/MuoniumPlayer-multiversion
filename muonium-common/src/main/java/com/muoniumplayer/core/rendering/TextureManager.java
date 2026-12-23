package com.muoniumplayer.core.rendering;

import com.google.common.collect.Maps;
import lombok.Getter;
import com.muoniumplayer.core.rendering.texture.AnimatedCoverTexture;
import com.muoniumplayer.core.rendering.texture.DynamicTexture;
import com.muoniumplayer.core.rendering.texture.ITextureObject;
import com.muoniumplayer.core.utils.Location;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 */
public class TextureManager {

    @Getter
    private static final TextureManager instance = new TextureManager();

    public final Map<Location, ITextureObject> mapTextureObjects = new ConcurrentHashMap<>(512);
    private final Map<String, Integer> mapTextureCounters = Maps.newHashMap();
    private final AtomicLong revision = new AtomicLong();

    /** Includes direct installs and deletions, which never pass through the async upload counter. */
    public long revision() {
        return revision.get();
    }

    public ITextureObject getTexture(Location textureLocation) {
        return this.mapTextureObjects.get(textureLocation);
    }

    public Location getDynamicTextureLocation(String name, DynamicTexture texture) {
        Integer integer = this.mapTextureCounters.get(name);

        if (integer == null) {
            integer = 1;
        } else {
            integer = integer + 1;
        }

        this.mapTextureCounters.put(name, integer);
        Location resourcelocation = Location.of(String.format("dynamic/%s_%d", name, integer));
        this.loadTexture(resourcelocation, texture);
        return resourcelocation;
    }

    public void deleteTexture(Location textureLocation) {
        ITextureObject itextureobject = this.mapTextureObjects.remove(textureLocation);
        if (itextureobject == null) return;
        revision.incrementAndGet();
        if (itextureobject instanceof AnimatedCoverTexture animation) {
            animation.deleteTexture();
        } else {
            TextureUtil.deleteTexture(itextureobject.getGlTextureId());
        }
    }

    public void loadTexture(Location img, ITextureObject textureObj) {
        if (this.mapTextureObjects.put(img, textureObj) != textureObj) revision.incrementAndGet();
    }

    public void bindTexture(Location location) {
        ITextureObject itextureobject = this.mapTextureObjects.get(location);

        if (itextureobject == null) {
            itextureobject = new DynamicTexture(location);
            this.loadTexture(location, itextureobject);
        }

        TextureUtil.bindTexture(itextureobject.getGlTextureId());
    }
}
