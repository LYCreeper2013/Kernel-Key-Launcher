package cn.lycreeper.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 麦块开放 API（bbs.minekuai.com/open-api）客户端。
 *
 * <p>只做一件事：给 Modrinth 的资源补上中文标题与简介。
 * 其它字段（下载量、图标、版本列表）仍以 Modrinth 为准，
 * 这里不参与下载流程，纯展示层补全。</p>
 *
 * <p>接口无需鉴权，直接 GET 即可。搜索结果按 slug 精确匹配后取用，
 * 因为按关键词搜出来的第一条未必就是要找的项目。</p>
 */
public final class MinekuaiService {

    /** 接口根地址，文档里写的是 api.minekuai.cn */
    private static final String BASE = "https://api.minekuai.cn/panel/public";

    /** 资源分组：模组 / 光影 / 资源包 / 整合包，对应文档里的 base 路径 */
    public enum Group {
        MOD("mc-mods", "模组"),
        SHADER("mc-shaders", "光影"),
        RESOURCEPACK("mc-resourcepacks", "资源包"),
        MODPACK("mc-modpacks", "整合包");

        public final String path;
        public final String label;

        Group(String path, String label) {
            this.path = path;
            this.label = label;
        }
    }

    /** 翻译结果 */
    public static final class Translation {
        public String slug;
        public String titleZh;
        public String descriptionZh;
        public String status;

        public boolean hasTitle() {
            return titleZh != null && !titleZh.isBlank();
        }

        public boolean hasDescription() {
            return descriptionZh != null && !descriptionZh.isBlank();
        }
    }

    /**
     * 麦块搜索命中的一条资源。
     *
     * <p>字段按需保留：下载结果最终以 Modrinth 为准确认版本，
     * 这里只负责把中文名和 slug 找出来。</p>
     */
    public static final class SearchHit {
        public String slug;
        public String title;
        public String titleZh;
        public String description;
        public String descriptionZh;
        public String iconUrl;
        public int downloads;
        public int follows;
        public List<String> gameVersions = new ArrayList<>();
        public List<String> loaders = new ArrayList<>();
        public List<String> categories = new ArrayList<>();

        /** 显示名：有中文用中文 */
        public String displayTitle() {
            return titleZh == null || titleZh.isBlank() ? title : titleZh;
        }

        public String displayDescription() {
            return descriptionZh == null || descriptionZh.isBlank() ? description : descriptionZh;
        }
    }

    /**
     * 判断查询词里是否含中文。
     *
     * <p>含中文时才走麦块搜索：Modrinth 对中文关键词的支持很差，
     * 例如「机械动力」只能命中 4 条，麦块能命中 1600 多条。</p>
     */
    public static boolean containsChinese(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (isChinese(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** 单个字符是否为中日韩统一表意文字 */
    public static boolean isChinese(char ch) {
        return (ch >= 0x4E00 && ch <= 0x9FFF)     // 基本汉字
                || (ch >= 0x3400 && ch <= 0x4DBF)  // 扩展 A
                || (ch >= 0xF900 && ch <= 0xFAFF); // 兼容表意文字
    }

    /**
     * 按关键词搜索资源（支持中文）。
     *
     * @param group 资源分组
     * @param query 关键词，中英文均可
     * @param limit 条数上限
     */
    public CompletableFuture<List<SearchHit>> searchAsync(Group group, String query, int limit) {
        if (query == null || query.isBlank()) {
            return CompletableFuture.completedFuture(new ArrayList<>());
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                String url = BASE + "/" + group.path
                        + "?q=" + URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
                        + "&limit=" + Math.max(1, Math.min(limit, 100));
                JsonObject root = getJson(url);
                return parseHits(root);
            } catch (Exception e) {
                // 麦块不可用时返回空列表，调用方回退到 Modrinth
                return new ArrayList<>();
            }
        });
    }

    /** 解析列表响应里的 items 数组 */
    private List<SearchHit> parseHits(JsonObject root) {
        List<SearchHit> hits = new ArrayList<>();
        if (root == null || !root.has("items") || !root.get("items").isJsonArray()) {
            return hits;
        }
        JsonArray items = root.getAsJsonArray("items");
        for (JsonElement element : items) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject item = element.getAsJsonObject();
            SearchHit hit = new SearchHit();
            hit.slug = getString(item, "slug");
            hit.title = getString(item, "title");
            hit.titleZh = getString(item, "title_zh");
            hit.description = getString(item, "description_en");
            hit.descriptionZh = getString(item, "description_zh");
            hit.iconUrl = getString(item, "icon_url");
            hit.downloads = getInt(item, "downloads");
            hit.follows = getInt(item, "follows");
            hit.gameVersions = getStringList(item, "game_versions");
            hit.loaders = getStringList(item, "loaders");
            hit.categories = getStringList(item, "categories");
            if (hit.slug != null && !hit.slug.isBlank()) {
                hits.add(hit);
            }
        }
        return hits;
    }

    private final HttpClient client;
    /** slug + 分组 到翻译的缓存，避免同一资源反复请求 */
    private final Map<String, Translation> cache = new ConcurrentHashMap<>();
    /** 取正文翻译的缓存 */
    private final Map<String, String> bodyCache = new ConcurrentHashMap<>();

    public MinekuaiService() {
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * 按 slug 查一个资源的中文翻译。
     *
     * <p>查不到、超时或接口报错都返回一个空结果，调用方按「没有翻译」处理，
     * 界面继续显示原文，不因为翻译服务不可用而影响使用。</p>
     */
    public CompletableFuture<Translation> translateAsync(Group group, String slug) {
        if (slug == null || slug.isBlank()) {
            return CompletableFuture.completedFuture(new Translation());
        }
        String key = group.path + "|" + slug;
        Translation cached = cache.get(key);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }

        return CompletableFuture.supplyAsync(() -> {
            try {
                String url = BASE + "/" + group.path + "?q="
                        + URLEncoder.encode(slug, StandardCharsets.UTF_8) + "&limit=10";
                JsonObject root = getJson(url);
                Translation translation = pickBySlug(root, slug);
                cache.put(key, translation);
                return translation;
            } catch (Exception e) {
                // 失败的也缓存，避免每次滚动都去撞一次超时
                Translation empty = new Translation();
                empty.slug = slug;
                cache.put(key, empty);
                return empty;
            }
        });
    }

    /**
     * 批量补全：给一批资源查翻译，全部完成后一次性回调。
     *
     * <p>按 slug 逐个请求，并发度由调用方控制（一次搜索结果通常只有十几个）。</p>
     */
    public CompletableFuture<Map<String, Translation>> translateAllAsync(
            Group group, List<String> slugs) {
        Map<String, Translation> result = new LinkedHashMap<>();
        if (slugs == null || slugs.isEmpty()) {
            return CompletableFuture.completedFuture(result);
        }

        List<CompletableFuture<Translation>> futures = new ArrayList<>();
        List<String> valid = new ArrayList<>();
        for (String slug : slugs) {
            if (slug == null || slug.isBlank() || result.containsKey(slug)) {
                continue;
            }
            valid.add(slug);
            futures.add(translateAsync(group, slug));
        }

        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .thenApply(ignored -> {
                    for (int i = 0; i < valid.size(); i++) {
                        Translation translation;
                        try {
                            translation = futures.get(i).join();
                        } catch (Exception e) {
                            translation = new Translation();
                        }
                        result.put(valid.get(i), translation);
                    }
                    return result;
                });
    }

    /**
     * 取资源详情页的中文正文（Markdown）。
     *
     * <p>只对确实需要长简介的地方调用，列表页不需要，避免多余请求。</p>
     */
    public CompletableFuture<String> translateBodyAsync(Group group, String slug) {
        if (slug == null || slug.isBlank()) {
            return CompletableFuture.completedFuture("");
        }
        String key = group.path + "|" + slug;
        String cached = bodyCache.get(key);
        if (cached != null) {
            return CompletableFuture.completedFuture(cached);
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                String url = BASE + "/" + group.path + "/detail/"
                        + URLEncoder.encode(slug, StandardCharsets.UTF_8);
                JsonObject detail = getJson(url);
                String body = getString(detail, "body_zh");
                if (body == null || body.isBlank()) {
                    body = getString(detail, "body_en");
                }
                String result = body == null ? "" : body;
                bodyCache.put(key, result);
                return result;
            } catch (Exception e) {
                bodyCache.put(key, "");
                return "";
            }
        });
    }

    /** Modrinth 的 project_type 转成麦块的分组 */
    public static Group groupOf(String projectType) {
        if (projectType == null) {
            return Group.MOD;
        }
        return switch (projectType.toLowerCase(Locale.ROOT)) {
            case "shader" -> Group.SHADER;
            case "resourcepack" -> Group.RESOURCEPACK;
            case "modpack" -> Group.MODPACK;
            default -> Group.MOD;
        };
    }

    /** 从搜索结果里挑出 slug 完全一致的那一条 */
    private Translation pickBySlug(JsonObject root, String slug) {
        Translation translation = new Translation();
        translation.slug = slug;

        JsonArray items = root.has("items") && root.get("items").isJsonArray()
                ? root.getAsJsonArray("items") : null;
        if (items == null) {
            return translation;
        }

        JsonObject matched = null;
        for (JsonElement element : items) {
            JsonObject item = element.getAsJsonObject();
            if (slug.equalsIgnoreCase(getString(item, "slug"))) {
                matched = item;
                break;
            }
        }
        if (matched == null) {
            return translation;
        }

        translation.titleZh = getString(matched, "title_zh");
        translation.descriptionZh = getString(matched, "description_zh");
        translation.status = getString(matched, "translation_status");
        return translation;
    }

    private JsonObject getJson(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", "KKMCL/1.3.0 (Minecraft Launcher)")
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("HTTP " + response.statusCode());
        }
        JsonElement parsed = JsonParser.parseString(response.body());
        return parsed.isJsonObject() ? parsed.getAsJsonObject() : new JsonObject();
    }

    private static String getString(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull()
                ? object.get(key).getAsString() : null;
    }

    private static int getInt(JsonObject object, String key) {
        try {
            return object.has(key) && !object.get(key).isJsonNull()
                    ? object.get(key).getAsInt() : 0;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static List<String> getStringList(JsonObject object, String key) {
        List<String> values = new ArrayList<>();
        if (!object.has(key) || object.get(key).isJsonNull()) {
            return values;
        }
        JsonElement element = object.get(key);
        if (!element.isJsonArray()) {
            return values;
        }
        for (JsonElement item : element.getAsJsonArray()) {
            if (!item.isJsonNull()) {
                values.add(item.getAsString());
            }
        }
        return values;
    }
}