package cn.lycreeper.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * 陶瓦的安装信息，读的是 resources/terracotta.json。
 *
 * <p>结构和 HMCL 的 terracotta.json 一致：版本号、各平台的安装包与文件哈希、
 * 下载镜像（国内镜像排在前面）、发布页链接。安装目录是
 * {@code Kernel/terracotta/<版本>}，和 HMCL 的 {@code dependencies/terracotta/<版本>} 一个思路。</p>
 */
public final class TerracottaMetadata {

    /** 安装状态，跟 HMCL 的 provider status 对齐 */
    public enum Status {
        NOT_EXIST,
        LEGACY_VERSION,
        READY
    }

    public record Package(String hash, Map<String, String> files) {
    }

    public record Link(String desc, String url) {
    }

    private static final HexFormat HEX = HexFormat.of();
    /** 校验本地文件时最多读这么多字节，避免卡在超大文件上 */
    private static final long MAX_VERIFY_BYTES = 50L * 1024 * 1024;

    private static JsonObject config;
    private static boolean configFailed;

    private TerracottaMetadata() {
    }

    // ==================== 配置 ====================

    private static synchronized JsonObject config() {
        if (config == null && !configFailed) {
            try (InputStream in = TerracottaMetadata.class.getResourceAsStream("/terracotta.json")) {
                if (in == null) {
                    throw new IOException("resources 里没有 terracotta.json");
                }
                config = JsonParser.parseString(
                        new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (IOException | RuntimeException e) {
                configFailed = true;
                return null;
            }
        }
        return config;
    }

    public static String version() {
        JsonObject root = config();
        return root == null ? "" : str(root, "version_latest");
    }

    /** 形如 windows-x86_64 / macos-arm64 */
    public static String classifier() {
        return osName() + "-" + archName();
    }

    /** 安装包文件名：terracotta-0.4.2-windows-x86_64-pkg.tar.gz */
    public static String packageName() {
        return "terracotta-" + version() + "-" + classifier() + "-pkg.tar.gz";
    }

    public static Package packageForCurrentPlatform() {
        JsonObject root = config();
        if (root == null || !root.has("packages")) {
            return null;
        }
        JsonObject packages = root.getAsJsonObject("packages");
        String classifier = classifier();
        if (!packages.has(classifier) || !packages.get(classifier).isJsonObject()) {
            return null;
        }
        JsonObject pkg = packages.getAsJsonObject(classifier);
        Map<String, String> files = new LinkedHashMap<>();
        if (pkg.has("files") && pkg.get("files").isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : pkg.getAsJsonObject("files").entrySet()) {
                files.put(entry.getKey(), entry.getValue().getAsString());
            }
        }
        return new Package(str(pkg, "hash"), files);
    }

    /** 这个平台有没有可用的安装包 */
    public static boolean supported() {
        return packageForCurrentPlatform() != null;
    }

    /** 下载地址，国内优先用国内镜像 */
    public static List<String> downloadUrls() {
        JsonObject root = config();
        if (root == null) {
            return List.of();
        }
        List<String> cn = strings(root, "downloads_CN");
        List<String> global = strings(root, "downloads");
        List<String> ordered = new ArrayList<>();
        if (isChineseRegion()) {
            ordered.addAll(cn);
            ordered.addAll(global);
        } else {
            ordered.addAll(global);
            ordered.addAll(cn);
        }
        List<String> result = new ArrayList<>();
        for (String template : ordered) {
            result.add(fill(template));
        }
        return result;
    }

    private static String fill(String template) {
        return template.replace("${version}", version())
                .replace("${classifier}", classifier());
    }

    public static List<Link> links() {
        JsonObject root = config();
        List<Link> links = new ArrayList<>();
        if (root == null || !root.has("links") || !root.get("links").isJsonArray()) {
            return links;
        }
        for (JsonElement element : root.getAsJsonArray("links")) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject link = element.getAsJsonObject();
            String desc = "";
            if (link.has("desc") && link.get("desc").isJsonObject()) {
                JsonObject descriptions = link.getAsJsonObject("desc");
                desc = str(descriptions, "zh");
                if (desc.isBlank()) {
                    desc = str(descriptions, "default");
                }
            }
            links.add(new Link(desc, fill(str(link, "link"))));
        }
        return links;
    }

    /** 国内环境：语言或时区在中国大陆 */
    public static boolean isChineseRegion() {
        String country = Locale.getDefault().getCountry();
        if ("CN".equalsIgnoreCase(country)) {
            return true;
        }
        String zone = TimeZone.getDefault().getID();
        return "Asia/Shanghai".equals(zone) || "Asia/Chongqing".equals(zone)
                || "Asia/Harbin".equals(zone) || "Asia/Urumqi".equals(zone);
    }

    // ==================== 安装目录与状态 ====================

    /** Kernel/terracotta/<版本> */
    public static Path installDir() {
        return KernelAssets.dir().resolve("terracotta").resolve(version());
    }

    private static Path baseDir() {
        return KernelAssets.dir().resolve("terracotta");
    }

    /** 启动用的可执行文件；没装好返回 null */
    public static Path executable() {
        Package pkg = packageForCurrentPlatform();
        if (pkg == null) {
            return null;
        }
        String name = executableName(pkg);
        return name == null ? null : installDir().resolve(name);
    }

    /** 安装包里哪个文件是主程序 */
    public static String executableName(Package pkg) {
        if (pkg == null || pkg.files().isEmpty()) {
            return null;
        }
        for (String name : pkg.files().keySet()) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".dll") || lower.endsWith(".pkg") || lower.endsWith(".txt")) {
                continue;
            }
            if (osName().equals("windows")) {
                return lower.endsWith(".exe") ? name : null;
            }
            return name;
        }
        return null;
    }

    /** 本地安装状态 */
    public static Status status() {
        if (!supported()) {
            return Status.NOT_EXIST;
        }
        if (localBundleValid()) {
            return Status.READY;
        }
        if (hasLegacyVersions()) {
            return Status.LEGACY_VERSION;
        }
        return Status.NOT_EXIST;
    }

    private static boolean localBundleValid() {
        Package pkg = packageForCurrentPlatform();
        if (pkg == null) {
            return false;
        }
        Path dir = installDir();
        if (!Files.isDirectory(dir)) {
            return false;
        }
        long total = 0;
        byte[] buffer = new byte[8192];
        for (Map.Entry<String, String> entry : pkg.files().entrySet()) {
            Path file = dir.resolve(entry.getKey());
            if (!Files.isReadable(file)) {
                return false;
            }
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-512");
                try (InputStream in = Files.newInputStream(file)) {
                    int read;
                    while ((read = in.read(buffer)) >= 0) {
                        digest.update(buffer, 0, read);
                        total += read;
                        if (total >= MAX_VERIFY_BYTES) {
                            return false;
                        }
                    }
                }
                if (!HEX.formatHex(digest.digest()).equalsIgnoreCase(entry.getValue())) {
                    return false;
                }
            } catch (Exception e) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasLegacyVersions() {
        Path base = baseDir();
        if (!Files.isDirectory(base)) {
            return false;
        }
        try (var stream = Files.list(base)) {
            return stream.filter(Files::isDirectory)
                    .anyMatch(path -> !path.getFileName().toString().equals(version()));
        } catch (IOException e) {
            return false;
        }
    }

    /** 清掉旧版本的安装目录 */
    public static void removeLegacyVersions() {
        Path base = baseDir();
        if (!Files.isDirectory(base)) {
            return;
        }
        try (var stream = Files.list(base)) {
            for (Path path : (Iterable<Path>) stream::iterator) {
                if (Files.isDirectory(path)
                        && !path.getFileName().toString().equals(version())) {
                    deleteRecursively(path);
                }
            }
        } catch (IOException ignored) {
            // 删不掉就算了
        }
    }

    private static void deleteRecursively(Path path) {
        try (var stream = Files.walk(path)) {
            stream.sorted((a, b) -> b.getNameCount() - a.getNameCount()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // 同上
                }
            });
        } catch (IOException ignored) {
            // 同上
        }
    }

    // ==================== 小工具 ====================

    private static String osName() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return "windows";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return "macos";
        }
        if (os.contains("freebsd")) {
            return "freebsd";
        }
        return "linux";
    }

    private static String archName() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            return "arm64";
        }
        if (arch.contains("riscv")) {
            return "riscv64";
        }
        if (arch.contains("loongarch")) {
            return "loongarch64";
        }
        return "x86_64";
    }

    private static String str(JsonObject json, String key) {
        if (json == null || !json.has(key) || json.get(key).isJsonNull()) {
            return "";
        }
        try {
            return json.get(key).getAsString();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static List<String> strings(JsonObject json, String key) {
        List<String> result = new ArrayList<>();
        if (json == null || !json.has(key) || !json.get(key).isJsonArray()) {
            return result;
        }
        JsonArray array = json.getAsJsonArray(key);
        for (JsonElement element : array) {
            try {
                result.add(element.getAsString());
            } catch (RuntimeException ignored) {
                // 跳过坏项
            }
        }
        return result;
    }
}