package com.muoniumplayer.core.ncm;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.muoniumplayer.core.utils.json.JsonUtils;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 网易云响应体解析的整数保真守卫。
 *
 * <p>2026-11-27 实测：上游把歌手/专辑/歌单 id 当纯整数下发（{@code "id":6452}、
 * {@code "picId":109951169164936450}，不带 {@code *_str}）。响应体要读成通用 Object 树、
 * 再序列化成文本、再读回 JsonObject；若读入时用 Gson 默认的 DOUBLE 数字策略，
 * 整数在那一刻就存成了 Double，{@code 6452} 变成 {@code "6452.0"}，超出 2^53 的 id
 * 在读入时即丢精度。表现为 SPlayer 搜索能搜到歌手，但进主页报「网易云歌手 ID 无效」，
 * 从搜索打开专辑报 {@code NumberFormatException}。这里不联网，只锁住解析层的数字策略。</p>
 */
class RequestUtilNumberFidelityTest {
    /** 形态取自真实响应：整数 id、超出 2^53 的大整数 id、九位专辑 id、小数、字符串数字、嵌套对象。 */
    private static final String UPSTREAM = "{\"code\":200,\"id\":6452,\"picId\":109951169164936450,"
            + "\"albumId\":400164573,\"price\":9.99,"
            + "\"sid\":\"6452\",\"n\":-3,\"zero\":0,\"nested\":{\"id\":400164573}}";

    /** 修复前的往返方式：默认 Gson 读成 Object 树，数字全部过一遍 double。只作对照组。 */
    private static JsonObject legacyRoundTrip(String json) {
        Object legacy = new Gson().fromJson(json, Object.class);
        return JsonParser.parseString(JsonUtils.toJsonString(legacy)).getAsJsonObject();
    }

    /** RequestAnswer.toString() -> toJsonObject()，即各服务读取响应的路径。 */
    private static JsonObject roundTrip(Object body) {
        return JsonParser.parseString(JsonUtils.toJsonString(body)).getAsJsonObject();
    }

    @Test
    void legacyDoubleRoundTripIsTheDefectBeingGuarded() {
        // 对照组：证明其余断言不是恒真——默认策略确实会把 id 弄坏。
        JsonObject legacy = legacyRoundTrip(UPSTREAM);

        assertEquals("6452.0", text(legacy, "id"), "默认 DOUBLE 策略下整数 id 带小数点");
        assertFalse(text(legacy, "picId").equals("109951169164936450"), "默认策略下大整数 id 丢精度");
        assertEquals("4.00164573E8", text(legacy, "albumId"), "默认策略下专辑 id 变成科学计数法");
    }

    @Test
    void parseTreeKeepsIntegerIdsAsIntegerText() {
        JsonObject tree = roundTrip(JsonUtils.parseTree(UPSTREAM));

        assertEquals("6452", text(tree, "id"), "整数 id 不得变成 6452.0");
        assertEquals("109951169164936450", text(tree, "picId"), "超出 2^53 的 id 必须逐位保真");
        assertEquals("400164573", text(tree, "albumId"), "专辑 id 不得变成科学计数法");
        assertEquals("400164573", text(tree.get("nested").getAsJsonObject(), "id"), "嵌套对象同样保真");
        assertEquals("0", text(tree, "zero"));
        assertEquals("-3", text(tree, "n"));
        assertEquals("9.99", text(tree, "price"), "小数仍是小数");
        assertEquals("6452", text(tree, "sid"), "字符串字段保持字符串");
        assertTrue(tree.get("price").getAsJsonPrimitive().isNumber());
        assertTrue(tree.get("sid").getAsJsonPrimitive().isString());
    }

    @Test
    void integerIdsPassTheProviderIdGuards() {
        // CloudMusicApi.artistInfo/artistAlbums/artistSongs 用 [0-9]+ 守卫 id；带小数点的文本会被判「歌手 ID 无效」。
        JsonObject tree = roundTrip(JsonUtils.parseTree(UPSTREAM));
        for (String key : new String[]{"id", "picId", "albumId"}) {
            assertTrue(text(tree, key).matches("[0-9]+"), key + " 应通过数字 id 守卫，实际=" + text(tree, key));
        }
        // loadAlbumSongs / numericId 用 Long.parseLong 读专辑 id；"18909.0" 会抛 NumberFormatException。
        assertEquals(6452L, Long.parseLong(text(tree, "id")));
        assertEquals(109951169164936450L, Long.parseLong(text(tree, "picId")));
    }

    @Test
    void bodyStaysAMapSoLoginCookieInjectionStillWorks() {
        // CloudMusicApi.loginQrCheck 把 body 强转成 Map 再 put("cookie", ...)；body 的容器类型不能变。
        Object body = JsonUtils.parseTree(UPSTREAM);

        assertTrue(body instanceof Map, "响应体根节点必须仍是 Map");
        assertTrue(((Map<?, ?>) body).get("nested") instanceof Map, "嵌套对象必须仍是 Map");
        assertEquals(6452L, ((Map<?, ?>) body).get("id"), "Object 树里的整数是 Long，不是 Double");
        assertEquals(Double.class, ((Map<?, ?>) body).get("price").getClass(), "带小数的值仍是 Double，不能被截断成 Long");
    }

    @Test
    void fractionsAreStillReadAsFractions() {
        // LONG_OR_DOUBLE：整数给 Long，带小数的仍给 Double；不能为了保整数把小数截断。
        Object body = JsonUtils.parseTree(UPSTREAM);
        @SuppressWarnings("unchecked")
        Map<String, Object> tree = (Map<String, Object>) body;

        assertEquals(9.99, (Double) tree.get("price"), 1e-9);
        assertEquals(200L, tree.get("code"));
        assertEquals(6452L, tree.get("id"));
    }

    private static String text(JsonObject parent, String key) {
        JsonElement element = parent.get(key);
        return element == null || element.isJsonNull() ? "" : element.getAsString();
    }
}
