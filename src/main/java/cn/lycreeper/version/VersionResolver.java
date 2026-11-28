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
