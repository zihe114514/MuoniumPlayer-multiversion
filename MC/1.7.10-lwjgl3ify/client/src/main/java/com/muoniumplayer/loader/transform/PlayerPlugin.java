package com.muoniumplayer.loader.transform;

import cpw.mods.fml.relauncher.IFMLLoadingPlugin;
import java.util.Map;

/** Run after FML deobfuscation. Never resolve game classes during coremod discovery. */
@IFMLLoadingPlugin.MCVersion("1.7.10")
@IFMLLoadingPlugin.SortingIndex(1001)
@IFMLLoadingPlugin.TransformerExclusions("com.muoniumplayer.loader.transform.")
public final class PlayerPlugin implements IFMLLoadingPlugin {
    public String[] getASMTransformerClass() { return new String[]{"com.muoniumplayer.loader.transform.PlayerTransformer"}; }
    public String getModContainerClass() { return null; }
    public String getSetupClass() { return null; }
    public String getAccessTransformerClass() { return null; }
    public void injectData(Map<String,Object> data) { }
}
