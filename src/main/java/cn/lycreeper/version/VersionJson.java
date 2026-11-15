package cn.lycreeper.version;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Minecraft 版本 JSON 的完整模型。
 *
 * <p>原代码只映射了 version json 里的一小部分字段，直接后果是：</p>
 * <ul>
 *   <li>没有 {@code arguments}（1.13+ 的 jvm/game 参数模板）→ Forge / NeoForge
 *       需要的 {@code -p}、{@code --add-modules}、{@code -DignoreList} 等全都没传，
 *       所以"装得上、跑不起来"；</li>
 *   <li>没有 {@code logging}（log4j 配置）→ 1.12+ 缺日志配置；</li>
 *   <li>继承时丢掉 {@code downloads} / {@code assetIndex} → 资源索引只能靠硬编码哈希猜。</li>
 * </ul>
 *
 * <p>这里按官方规范把整个结构补齐，并保留 {@code inheritsFrom} 的原始 JSON，
 * 交给 {@link VersionResolver} 做真正的继承合并。</p>
 */
public class VersionJson {

    // ==================== 顶层字段 ====================

    public String id;
    public String inheritsFrom;
    /** release / snapshot / old_beta / old_alpha */
    public String type;
    public String mainClass;
    public String assets;
    /** 指定使用哪个版本的客户端 jar（Forge/Fabric 会用它指向原版 jar）。 */
    public String jar;
    /** 1.6 之前的旧格式启动参数模板。 */
    public String minecraftArguments;
    public String time;
    public String releaseTime;
    public Integer complianceLevel;

    public AssetIndex assetIndex;
    public JavaVersion javaVersion;
    public VersionDownloads downloads;
    public Logging logging;
    public Arguments arguments;
    public List<Library> libraries;

    // ==================== 内部类型 ====================

    public static class AssetIndex {
        public String id;
        public String sha1;
        public long size;
        public long totalSize;
        public String url;
    }

    public static class JavaVersion {
        public String component;
        public int majorVersion;
    }

    /** 版本自身的下载项（客户端/服务端 jar）。 */
    public static class VersionDownloads {
        public Artifact client;
        public Artifact server;
        public Artifact client_mappings;
        public Artifact server_mappings;
    }

    public static class Artifact {
        /** log4j 配置等场景下用它表示文件名。 */
        public String id;
        public String path;
        public String sha1;
        public long size;
        public String url;

        public boolean isUsable() {
            return url != null && !url.isBlank();
        }
    }

    public static class LibraryDownloads {
        public Artifact artifact;
        public Map<String, Artifact> classifiers;
    }

    /** 原生库解压规则。 */
    public static class Extract {
        public List<String> exclude;
    }

    public static class Library {
        public String name;
        /** 非官方仓库的 maven 根地址。 */
        public String url;
        public LibraryDownloads downloads;
        /** 旧格式：操作系统 -> 分类器名（可能含 ${arch}）。 */
        public Map<String, String> natives;
        public Extract extract;
        public List<Rule> rules;

        /** Forge 旧版元数据里的标记位。 */
        public Boolean clientreq;
        public Boolean serverreq;

        private String[] coordinates() {
            return name == null || name.isBlank() ? new String[0] : name.split(":");
        }

        public String groupId() {
            String[] c = coordinates();
            return c.length > 0 ? c[0] : null;
        }

        public String artifactId() {
            String[] c = coordinates();
            return c.length > 1 ? c[1] : null;
        }

        public String version() {
            String[] c = coordinates();
            if (c.length <= 2) {
                return null;
            }
            String v = c[2];
            int at = v.indexOf('@');
            return at >= 0 ? v.substring(0, at) : v;
        }

        /** 扩展名，默认 jar。 */
        public String extension() {
            String[] c = coordinates();
            if (c.length > 3) {
                int at = c[3].indexOf('@');
                if (at >= 0) {
                    return c[3].substring(at + 1);
                }
            }
            if (c.length > 2) {
                int at = c[2].indexOf('@');
                if (at >= 0) {
                    return c[2].substring(at + 1);
                }
            }
            return "jar";
        }

        /** maven 分类器（name 的第 4 段），没有则为 null。 */
        public String classifier() {
            String[] c = coordinates();
            if (c.length <= 3) {
                return null;
            }
            String classifier = c[3];
            int at = classifier.indexOf('@');
            return at >= 0 ? classifier.substring(0, at) : classifier;
        }

        /** 由坐标推出的 maven 相对路径，例如 {@code org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar}。 */
        public String mavenPath() {
            String[] c = coordinates();
            if (c.length < 3) {
                return null;
            }
            String group = c[0].replace('.', '/');
            String artifact = c[1];
            String version = version();
            String classifier = classifier();
            String extension = extension();
            if (version == null || artifact.isEmpty()) {
                return null;
            }
            StringBuilder file = new StringBuilder()
                    .append(artifact).append('-').append(version);
            if (classifier != null && !classifier.isEmpty()) {
                file.append('-').append(classifier);
            }
            file.append('.').append(extension);
            return group + "/" + artifact + "/" + version + "/" + file;
        }

        /** 默认仓库地址（downloads 里没给 url 时使用）。 */
        public String repository() {
            return url == null || url.isBlank() ? "https://libraries.minecraft.net/" : url;
        }

        /** 是否是需要在启动前解压的原生库。 */
        public boolean isNative() {
            if (extract != null) {
                return true;
            }
            if (natives != null && !natives.isEmpty()) {
                return true;
            }
            String classifier = classifier();
            return classifier != null && classifier.startsWith("natives");
        }
    }

    /** 规则（用于按系统/特性过滤库与参数）。 */
    public static class Rule {
        public String action;
        public Os os;
        public Map<String, Boolean> features;
    }

    public static class Os {
        public String name;
        public String version;
        public String arch;
    }

    /** 现代参数模板里的一项（可能是纯字符串，也可能是带规则的对象）。 */
    public static class Argument {
        public List<Rule> rules = new ArrayList<>();
        public List<String> value = new ArrayList<>();
    }

    public static class Arguments {
        public List<Argument> game;
        public List<Argument> jvm;
    }

    /** log4j 日志配置（1.12+ 版本会带）。 */
    public static class Logging {
        public LoggingClient client;
    }

    public static class LoggingClient {
        public String argument;
        public Artifact file;
        public String type;
    }

    // ==================== 解析 ====================

    private static final Gson GSON = new GsonBuilder()
            .registerTypeAdapter(Argument.class, new ArgumentDeserializer())
            .create();

    public static VersionJson parse(String json) {
        try {
            return fromJson(com.google.gson.JsonParser.parseString(json).getAsJsonObject());
        } catch (JsonParseException | IllegalStateException e) {
            throw new IllegalArgumentException("版本 JSON 解析失败: " + e.getMessage(), e);
        }
    }

    public static VersionJson fromJson(JsonObject object) {
        VersionJson version = GSON.fromJson(object, VersionJson.class);
        if (version == null) {
            throw new IllegalArgumentException("版本 JSON 为空");
        }
        if (version.libraries == null) {
            version.libraries = new ArrayList<>();
        }
        return version;
    }

    public static VersionJson read(Path file) throws IOException {
        return parse(Files.readString(file, StandardCharsets.UTF_8));
    }

    public static Gson gson() {
        return GSON;
    }

    /** 该版本需要的 Java 大版本；老版本 JSON 没有这个字段时返回 8（最保守）。 */
    public int requiredJavaMajor() {
        if (javaVersion != null && javaVersion.majorVersion > 0) {
            return javaVersion.majorVersion;
        }
        String lower = id == null ? "" : id.toLowerCase();
        if (lower.startsWith("1.20.5") || lower.startsWith("1.20.6") || lower.startsWith("1.21")) {
            return 21;
        }
        if (lower.startsWith("1.18") || lower.startsWith("1.19") || lower.startsWith("1.20")) {
            return 17;
        }
        return 8;
    }

    public List<Library> librariesOrEmpty() {
        return libraries == null ? List.of() : libraries;
    }

    /**
     * {@code arguments} 里的元素既可能是字符串，也可能是
     * {@code {"rules": [...], "value": "..." | ["..."]}}，因此需要自定义解析。
     */
    private static final class ArgumentDeserializer implements JsonDeserializer<Argument> {

        @Override
        public Argument deserialize(JsonElement json, Type type, JsonDeserializationContext context)
                throws JsonParseException {
            Argument argument = new Argument();
            if (json == null || json.isJsonNull()) {
                return argument;
            }
            if (json.isJsonPrimitive()) {
                argument.value.add(json.getAsString());
                return argument;
            }
            if (!json.isJsonObject()) {
                return argument;
            }
            JsonObject object = json.getAsJsonObject();
            if (object.has("rules") && object.get("rules").isJsonArray()) {
                Rule[] rules = context.deserialize(object.get("rules"), Rule[].class);
                argument.rules = rules == null ? new ArrayList<>() : new ArrayList<>(List.of(rules));
            }
            if (object.has("value")) {
                JsonElement value = object.get("value");
                if (value.isJsonArray()) {
                    JsonArray array = value.getAsJsonArray();
                    for (JsonElement element : array) {
                        if (!element.isJsonNull()) {
                            argument.value.add(element.getAsString());
                        }
                    }
                } else if (!value.isJsonNull()) {
                    argument.value.add(value.getAsString());
                }
            }
            return argument;
        }
    }
}
