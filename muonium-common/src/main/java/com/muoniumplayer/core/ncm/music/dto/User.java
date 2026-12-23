package com.muoniumplayer.core.ncm.music.dto;

import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import lombok.Data;
import com.muoniumplayer.core.ncm.netease.CloudMusicApi;
import com.muoniumplayer.core.utils.Location;
import com.muoniumplayer.core.utils.json.JsonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 用户对象
 */
@Data
public class User {

    @SerializedName("userId")
    private final long id;
    @SerializedName("nickname")
    private final String name;
    @SerializedName("signature")
    private final String signature;
    @SerializedName("vipType")
    private final int vip;
    @SerializedName("avatarUrl")
    private final String avatarUrl;

    public final Location getAvatarLocation() {
        return Location.of("muonium/textures/user/" + this.id + "/avatar.png");
    }

    /**
     * 网易云通过登录状态 profile.vipType 暴露账号会员。
     * 这只是身份标志；实际播放权限仍是逐曲目确定的。
     */
    public boolean isVipMember() {
        return vip > 0;
    }

    /**
     * 用户歌单
     *
     * @return 歌单列表
     */
    public List<PlayList> playLists(int page, int limit) {
        if (limit == 0) {
            limit = 30;
        }

        JsonObject data = CloudMusicApi.userPlaylist(this.id, limit, limit * page).toJsonObject();

        List<PlayList> playLists = new ArrayList<>();
        data.get("playlist").getAsJsonArray().forEach(playList -> {
            JsonObject obj = playList.getAsJsonObject();
            // 修复缺失的 @SerializedName(..., alternate = {})
            if (obj.has("picUrl")) {
                obj.addProperty("coverImgUrl", obj.get("picUrl").getAsString());
            }

            if (obj.has("playcount")) {
                obj.addProperty("playCount", obj.get("playcount").getAsLong());
            }

            PlayList parse = JsonUtils.parse(obj, PlayList.class);
            playLists.add(parse);
        });

        return playLists;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        User user = (User) o;
        return id == user.id;
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }
}
