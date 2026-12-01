package cn.lycreeper.version;

import cn.lycreeper.core.LauncherPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 版本继承（inheritsFrom）解析。子版本只写差异，其余字段从父版本合并。
 */
public final class VersionResolver {

    private final Path gameDir;

    public VersionResolver(Path gameDir) {
        this.gameDir = gameDir;
    }

    public Path gameDir() {
        return gameDir;
    }

    public Path jsonPath(String versionId) {
        return LauncherPaths.versionDir(gameDir, versionId).resolve(versionId + ".json");
    }

    public boolean isInstalled(String versionId) {
        return versionId != null && Files.isRegularFile(jsonPath(versionId));
    }

    /** 原始 JSON（不合并）。 */
    public JsonObject readRaw(String versionId) throws IOException {
        Path file = jsonPath(versionId);
        if (!Files.isRegularFile(file)) {
            throw new IOException("版本配置文件不存在: " + file);
        }
        try {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("版本 JSON 解析失败: " + file, e);
        }
    }

    /** 合并后的模型对象。 */
    public VersionJson resolve(String versionId) throws IOException {
        return VersionJson.fromJson(resolveRaw(versionId));
    }

    /** 合并后的原始 JSON。 */
    public JsonObject resolveRaw(String versionId) throws IOException {
        return loadMerged(versionId, new LinkedHashSet<>());
    }

    /** 继承链，从自身到最底层原版，日志和兼容判断用。 */
    public List<String> inheritanceChain(String versionId) {
        var chain = new java.util.ArrayList<String>();
        String current = versionId;
        Set<String> guard = new LinkedHashSet<>();
        while (current != null && guard.add(current)) {
            chain.add(current);
            try {
                JsonObject raw = readRaw(current);
                current = getString(raw, "inheritsFrom");
            } catch (IOException e) {
                break;
            }
        }
        return chain;
    }

    /** 继承链最底层的原版版本号。 */
    public String baseVersion(String versionId) {
        List<String> chain = inheritanceChain(versionId);
        return chain.isEmpty() ? versionId : chain.get(chain.size() - 1);
    }

    // ==================== 深度解析 ====================

    /** MC 版本号的形状：1.20.1、1.7.10、26.3 这种，允许带 1.21.1-pre1 后缀 */
    private static final java.util.regex.Pattern MC_VERSION =
            java.util.regex.Pattern.compile("^(\\d+\\.\\d+(?:\\.\\d+)?)(?:[-_.]?(?:pre|rc|snapshot)\\d*)?$",
                    java.util.regex.Pattern.CASE_INSENSITIVE);

    /** 从一段文字里抽出 MC 版本号，抽不到返回 null */
    public static String extractMcVersion(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        // 先试整串就是这个版本号
        String trimmed = text.trim();
        if (MC_VERSION.matcher(trimmed).matches()) {
            return trimmed;
        }
        // 再按分隔符切开逐个试：1.20.1-Forge、forge-1.20.1-47.4.28
        for (String token : trimmed.split("[^0-9.]+")) {
            if (token.isBlank()) {
                continue;
            }
            if (MC_VERSION.matcher(token).matches()) {
                return token;
            }
        }
        return null;
    }

    /**
     * 深度解析版本对应的 Minecraft 版本号。
     *
     * <p>只看 inheritsFrom 是不够的：聚合包常见三种结构——</p>
     * <ol>
     *   <li>标准继承：{@code inheritsFrom: "1.20.1"}</li>
     *   <li>PCL 导出的 root 版本：没有 inheritsFrom，但有
     *       {@code clientVersion: "1.20.1"} 和 {@code patches[]}，
     *       patch 里 id 为 {@code game} 的项 version 才是真实版本</li>
     *   <li>只有 jar 字段，例如 {@code jar: "1.20.1-Forge"}</li>
     * </ol>
     *
     * <p>递归往下找，任何一层拿到合法版本号就返回。</p>
     */
    public String deepBaseVersion(String versionId) {
        return deepBaseVersion(versionId, new LinkedHashSet<>());
    }

    private String deepBaseVersion(String versionId, Set<String> visiting) {
        if (versionId == null || versionId.isBlank() || !visiting.add(versionId)) {
            return null;
        }
        JsonObject raw;
        try {
            raw = readRaw(versionId);
        } catch (IOException e) {
            return null;
        }

        // 1. patches 数组：PCL / 第三方启动器导出的聚合包
        String fromPatches = versionFromPatches(raw);
        if (fromPatches != null) {
            return fromPatches;
        }

        // 2. clientVersion：同样是聚合包常见字段
        String fromClientVersion = extractMcVersion(getString(raw, "clientVersion"));
        if (fromClientVersion != null) {
            return fromClientVersion;
        }

        // 3. jar 字段，例如 1.20.1-Forge
        String fromJar = extractMcVersion(getString(raw, "jar"));
        if (fromJar != null) {
            return fromJar;
        }

        // 4. 库里的版本号，例如 net.minecraftforge:fmlloader:1.20.1-47.4.28
        String fromLibraries = versionFromLibraries(raw);
        if (fromLibraries != null) {
            return fromLibraries;
        }

        // 5. 顺着 inheritsFrom 往下
        String parentId = getString(raw, "inheritsFrom");
        if (parentId != null && !parentId.isBlank()) {
            String parent = deepBaseVersion(parentId, visiting);
            if (parent != null) {
                return parent;
            }
            String fromParentId = extractMcVersion(parentId);
            if (fromParentId != null) {
                return fromParentId;
            }
        }

        // 6. 版本名本身
        return extractMcVersion(versionId);
    }

    /** 从 patches 数组取游戏版本：优先 id 为 game 的那一项 */
    private String versionFromPatches(JsonObject raw) {
        if (!raw.has("patches") || !raw.get("patches").isJsonArray()) {
            return null;
        }
        JsonArray patches = raw.getAsJsonArray("patches");
        String fallback = null;
        for (JsonElement element : patches) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject patch = element.getAsJsonObject();
            String id = getString(patch, "id");
            String version = extractMcVersion(getString(patch, "version"));
            if (version == null) {
                continue;
            }
            if ("game".equalsIgnoreCase(id) || "minecraft".equalsIgnoreCase(id)) {
                return version;
            }
            // 没有 game 项时，取第一个像样的
            if (fallback == null && !"forge".equalsIgnoreCase(id)
                    && !"neoforge".equalsIgnoreCase(id)
                    && !"fabric".equalsIgnoreCase(id)
                    && !"quilt".equalsIgnoreCase(id)) {
                fallback = version;
            }
        }
        return fallback;
    }

    /**
     * 从库清单里挖 MC 版本。
     *
     * <p>只认那些「版本号必然以 MC 版本开头」的构件，例如
     * {@code net.minecraftforge:fmlloader:1.20.1-47.4.28}、
     * {@code net.fabricmc:intermediary:1.20.1}。
     * 像 {@code accesstransformers:8.0.4} 这种纯数字版本的构件必须排除，
     * 否则会把 8.0.4 当成 MC 版本。</p>
     */
    private String versionFromLibraries(JsonObject raw) {
        if (!raw.has("libraries") || !raw.get("libraries").isJsonArray()) {
            return null;
        }
        JsonArray libraries = raw.getAsJsonArray("libraries");
        for (JsonElement element : libraries) {
            if (!element.isJsonObject()) {
                continue;
            }
            String name = getString(element.getAsJsonObject(), "name");
            if (name == null) {
                continue;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            // artifact 名必须是这几个之一，它们的版本号一定带 MC 前缀
            boolean relevant = lower.contains(":fmlloader:")
                    || lower.contains(":javafmllanguage:")
                    || lower.contains(":mclanguage:")
                    || lower.contains(":lowcodelanguage:")
                    || lower.contains(":intermediary:")
                    || lower.contains(":minecraft:")
                    || lower.contains(":neoforge:");
            if (!relevant) {
                continue;
            }
            String[] parts = name.split(":");
            if (parts.length < 3) {
                continue;
            }
            // 版本号必须形如「MC版本-其它」或就是 MC 版本，单独的 8.0.4 这种不要
            String versionPart = parts[2];
            String version = extractMcVersion(versionPart);
            if (version == null) {
                continue;
            }
            // 要求版本号里带连字符（FMLLoader 是 1.20.1-47.4.28）
            // 或者整段就是 MC 版本（intermediary 只写 1.20.1）
            if (versionPart.contains("-") || versionPart.equals(version)) {
                return version;
            }
        }
        return null;
    }

    /**
     * 深度解析加载器类型。
     *
     * <p>聚合包的主类与库可能只在 patches 里，所以要连 patches 一起看。</p>
     */
    public LoaderType deepLoaderType(String versionId) {
        return deepLoaderType(versionId, new LinkedHashSet<>());
    }

    private LoaderType deepLoaderType(String versionId, Set<String> visiting) {
        if (versionId == null || versionId.isBlank() || !visiting.add(versionId)) {
            return null;
        }
        JsonObject raw;
        try {
            raw = readRaw(versionId);
        } catch (IOException e) {
            return null;
        }

        LoaderType fromSelf = loaderFromJson(raw, versionId);
        if (fromSelf != null && fromSelf != LoaderType.VANILLA) {
            return fromSelf;
        }

        // patches 里找
        if (raw.has("patches") && raw.get("patches").isJsonArray()) {
            for (JsonElement element : raw.getAsJsonArray("patches")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                LoaderType fromPatch = loaderFromJson(element.getAsJsonObject(), versionId);
                if (fromPatch != null && fromPatch != LoaderType.VANILLA) {
                    return fromPatch;
                }
            }
        }

        // 顺 inheritsFrom 往下
        String parentId = getString(raw, "inheritsFrom");
        if (parentId != null && !parentId.isBlank()) {
            LoaderType parent = deepLoaderType(parentId, visiting);
            if (parent != null && parent != LoaderType.VANILLA) {
                return parent;
            }
        }

        return fromSelf == null ? LoaderType.VANILLA : fromSelf;
    }

    /** 从单个 JSON 对象判断加载器 */
    private LoaderType loaderFromJson(JsonObject raw, String versionId) {
        if (raw == null) {
            return null;
        }
        String mainClass = getString(raw, "mainClass");
        List<String> libraryNames = new java.util.ArrayList<>();
        if (raw.has("libraries") && raw.get("libraries").isJsonArray()) {
            for (JsonElement element : raw.getAsJsonArray("libraries")) {
                if (element.isJsonObject()) {
                    String name = getString(element.getAsJsonObject(), "name");
                    if (name != null) {
                        libraryNames.add(name);
                    }
                }
            }
        }
        return LoaderType.detect(mainClass, libraryNames, versionId);
    }

    private JsonObject loadMerged(String versionId, Set<String> visiting) throws IOException {
        if (!visiting.add(versionId)) {
            throw new IOException("版本继承出现循环: " + String.join(" -> ", visiting) + " -> " + versionId);
        }
        JsonObject child = readRaw(versionId);
        String parentId = getString(child, "inheritsFrom");

        JsonObject merged;
        if (parentId == null || parentId.isBlank()) {
            merged = child.deepCopy();
        } else {
            JsonObject parent = loadMerged(parentId, visiting);
            merged = merge(parent, child);
        }

        // 合并后不保留继承关系，id 用请求的版本名
        merged.addProperty("id", versionId);
        merged.remove("inheritsFrom");
        visiting.remove(versionId);
        return merged;
    }

    /** 把子版本合并到父版本之上。 */
    public static JsonObject merge(JsonObject parent, JsonObject child) {
        JsonObject merged = parent.deepCopy();
        for (Map.Entry<String, JsonElement> entry : child.entrySet()) {
            String key = entry.getKey();
            switch (key) {
                case "libraries" -> merged.add("libraries", mergeLibraries(parent, child));
                case "arguments" -> merged.add("arguments", mergeArguments(parent, child));
                case "inheritsFrom" -> {
                    // 丢掉，合并结果不需要继承信息
                }
                default -> merged.add(key, entry.getValue().deepCopy());
            }
        }
        return merged;
    }

    private static JsonArray mergeLibraries(JsonObject parent, JsonObject child) {
        JsonArray result = new JsonArray();
        Set<String> seen = new LinkedHashSet<>();
        addLibraries(result, seen, child);
        addLibraries(result, seen, parent);
        return result;
    }

    private static void addLibraries(JsonArray target, Set<String> seen, JsonObject source) {
        if (source == null || !source.has("libraries") || !source.get("libraries").isJsonArray()) {
            return;
        }
        for (JsonElement element : source.getAsJsonArray("libraries")) {
            String name = libraryName(element);
            if (name != null && !seen.add(name)) {
                continue;
            }
            target.add(element.deepCopy());
        }
    }

    private static String libraryName(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        return object.has("name") && !object.get("name").isJsonNull() ? object.get("name").getAsString() : null;
    }

    private static JsonObject mergeArguments(JsonObject parent, JsonObject child) {
        JsonObject result = new JsonObject();
        for (String section : new String[]{"game", "jvm"}) {
            JsonArray array = new JsonArray();
            appendArguments(array, child, section);
            appendArguments(array, parent, section);
            if (array.size() > 0) {
                result.add(section, array);
            }
        }
        return result;
    }

    private static void appendArguments(JsonArray target, JsonObject source, String section) {
        if (source == null || !source.has("arguments") || !source.get("arguments").isJsonObject()) {
            return;
        }
        JsonObject arguments = source.getAsJsonObject("arguments");
        if (!arguments.has(section) || !arguments.get(section).isJsonArray()) {
            return;
        }
        for (JsonElement element : arguments.getAsJsonArray(section)) {
            target.add(element.deepCopy());
        }
    }

    private static String getString(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
            return null;
        }
        return object.get(key).getAsString();
    }

    /** 版本名里是否带某个加载器关键字，回退用。 */
    static boolean idMentions(String versionId, String keyword) {
        return versionId != null && versionId.toLowerCase(Locale.ROOT).contains(keyword);
    }
}
