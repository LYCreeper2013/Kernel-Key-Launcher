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
 * Minecraft 版本 JSON 的完整模型，字段按官方规范补齐。
 */
public class VersionJson {

    // ========== 顶层字段 ==========

    public String id;
    public String inheritsFrom;
    /** release / snapshot / old_beta / old_alpha */
    public String type;
    public String mainClass;
    public String assets;
    /** 用哪个客户端 jar，Forge / Fabric 会指向原版 jar。 */
    public String jar;
    /** 1.6 及更早版本的启动参数模板。 */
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

    // ========== 内部类型 ==========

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

    /** 客户端和服务端 jar 的下载项。 */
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
        /** 旧格式，系统名到分类器名，里面可能有 ${arch}。 */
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

        /** maven 分类器，name 的第 4 段。 */
        public String classifier() {
            String[] c = coordinates();
            if (c.length <= 3) {
                return null;
            }
            String classifier = c[3];
            int at = classifier.indexOf('@');
            return at >= 0 ? classifier.substring(0, at) : classifier;
        }

        /** 坐标推出的 maven 相对路径。 */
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

        /** 默认仓库地址，downloads 没给 url 时用。 */
        public String repository() {
            return url == null || url.isBlank() ? "https://libraries.minecraft.net/" : url;
        }

        /** 是不是启动前要解压的原生库。 */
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

    /** 规则，按系统和特性过滤库和参数。 */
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

    /** 参数模板里的一项，可能是字符串，也可能带规则。 */
    public static class Argument {
        public List<Rule> rules = new ArrayList<>();
        public List<String> value = new ArrayList<>();
    }

    public static class Arguments {
        public List<Argument> game;
        public List<Argument> jvm;
    }

    /** log4j 日志配置，1.12+ 会带。 */
    public static class Logging {
        public LoggingClient client;
    }

    public static class LoggingClient {
        public String argument;
        public Artifact file;
        public String type;
    }

    // ========== 解析 ==========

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

    /** 这个版本要的 Java 大版本，JSON 没写就按 8 算。 */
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
     * arguments 里的元素可能是字符串，也可能带 rules 和 value。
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
