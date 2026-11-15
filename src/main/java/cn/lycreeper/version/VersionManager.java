package cn.lycreeper.version;

import cn.lycreeper.core.LauncherPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 已安装版本的管理：枚举、识别加载器、删除。
 *
 * <p>原 {@code VersionManager} 同时承担了"版本模型 + 继承合并 + classpath 构建 +
 * 资源下载 + 加载器识别"五件事，而且 {@code detectModLoader} 不认识 NeoForge、
 * 把 Quilt 误报成原版。这里只保留"版本清单"这一件事，其余交给
 * {@link VersionResolver} / {@link VersionInstaller} / {@link LoaderInstaller}。</p>
 */
public final class VersionManager {

    private final Path gameDir;
    private final VersionResolver resolver;

    public VersionManager(Path gameDir) {
        this.gameDir = gameDir;
        this.resolver = new VersionResolver(gameDir);
    }

    public Path gameDir() {
        return gameDir;
    }

    public VersionResolver resolver() {
        return resolver;
    }

    public Path versionsDir() {
        return LauncherPaths.versionsDir(gameDir);
    }

    /** 一个已安装版本的概要信息（供 UI 展示）。 */
    public static final class InstalledVersion {

        public final String id;
        public final String baseVersion;
        public final String type;
        public final LoaderType loader;
        public final boolean hasJar;
        /** 版本 JSON 存在但解析失败（通常是安装被中断）。 */
        public final boolean broken;
        public final long modifiedAt;

        InstalledVersion(String id, String baseVersion, String type, LoaderType loader,
                         boolean hasJar, boolean broken, long modifiedAt) {
            this.id = id;
            this.baseVersion = baseVersion;
            this.type = type;
            this.loader = loader;
            this.hasJar = hasJar;
            this.broken = broken;
            this.modifiedAt = modifiedAt;
        }

        /** 例如 {@code 1.20.1 · Forge}。 */
        public String displayName() {
            if (loader == LoaderType.VANILLA) {
                return id;
            }
            return baseVersion + " · " + loader.displayName();
        }

        /** 下拉框等地方直接显示这个。 */
        @Override
        public String toString() {
            return displayName() + "　(" + id + ")";
        }

        public String detail() {
            StringBuilder sb = new StringBuilder();
            sb.append(loader.displayName());
            if ("snapshot".equals(type)) {
                sb.append(" · 快照");
            } else if (type != null && (type.startsWith("old_") || "old_beta".equals(type) || "old_alpha".equals(type))) {
                sb.append(" · 旧版本");
            }
            if (!hasJar) {
                sb.append(" · 警告：缺少客户端 jar");
            }
            if (broken) {
                sb.append(" · 警告：配置损坏");
            }
            return sb.toString();
        }
    }

    /** 枚举已安装版本，按原版版本号降序、加载器排序。 */
    public List<InstalledVersion> list() {
        List<InstalledVersion> result = new ArrayList<>();
        Path dir = versionsDir();
        if (!Files.isDirectory(dir)) {
            return result;
        }
        try (var stream = Files.list(dir)) {
            for (Path versionDir : (Iterable<Path>) stream::iterator) {
                if (!Files.isDirectory(versionDir)) {
                    continue;
                }
                String id = versionDir.getFileName().toString();
                if (!Files.isRegularFile(versionDir.resolve(id + ".json"))) {
                    continue;
                }
                result.add(describe(versionDir, id));
            }
        } catch (IOException e) {
            throw cn.lycreeper.core.LauncherException.of("读取版本目录 " + dir, e);
        }
        result.sort(Comparator
                .comparing((InstalledVersion v) -> v.baseVersion, VersionOrder.DESCENDING)
                .thenComparing(v -> v.loader.ordinal())
                .thenComparing(v -> v.id, VersionOrder.DESCENDING));
        return result;
    }

    private InstalledVersion describe(Path versionDir, String id) {
        boolean hasJar = Files.isRegularFile(versionDir.resolve(id + ".jar"));
        long modified = 0L;
        try {
            modified = Files.getLastModifiedTime(versionDir.resolve(id + ".json")).toMillis();
        } catch (IOException ignored) {
            // 读不到时间戳不影响展示
        }

        String baseVersion = id;
        String type = null;
        LoaderType loader = LoaderType.VANILLA;
        boolean broken = false;
        try {
            JsonObject raw = resolver.readRaw(id);
            String inherits = string(raw, "inheritsFrom");
            if (inherits != null && !inherits.isBlank()) {
                baseVersion = resolver.baseVersion(id);
            }
            type = string(raw, "type");
            String mainClass = string(raw, "mainClass");
            loader = LoaderType.detect(mainClass, libraryNames(raw), id);
        } catch (IOException | RuntimeException e) {
            broken = true;
            loader = LoaderType.detect(null, null, id);
        }
        return new InstalledVersion(id, baseVersion, type, loader, hasJar, broken, modified);
    }

    private static List<String> libraryNames(JsonObject raw) {
        List<String> names = new ArrayList<>();
        if (raw != null && raw.has("libraries") && raw.get("libraries").isJsonArray()) {
            JsonArray libraries = raw.getAsJsonArray("libraries");
            for (JsonElement element : libraries) {
                if (element.isJsonObject() && element.getAsJsonObject().has("name")) {
                    names.add(element.getAsJsonObject().get("name").getAsString());
                }
            }
        }
        return names;
    }

    private static String string(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) {
            return null;
        }
        return object.get(key).getAsString();
    }

    public Optional<InstalledVersion> find(String id) {
        return list().stream().filter(v -> v.id.equals(id)).findFirst();
    }

    public boolean isInstalled(String id) {
        return resolver.isInstalled(id);
    }

    public VersionJson resolve(String id) throws IOException {
        return resolver.resolve(id);
    }

    public Path jsonPath(String id) {
        return resolver.jsonPath(id);
    }

    public Path versionJar(String id) {
        return LauncherPaths.versionDir(gameDir, id).resolve(id + ".jar");
    }

    /**
     * 删除一个版本。同名原版版本被其他加载器版本继承时会被拒绝，
     * 否则删掉基础版本会让所有加载器版本一起失效。
     */
    public void delete(String id) throws IOException {
        Path versionDir = LauncherPaths.versionDir(gameDir, id);
        if (!Files.isDirectory(versionDir)) {
            return;
        }
        List<String> dependents = dependentsOf(id);
        if (!dependents.isEmpty()) {
            throw new IOException("无法删除 " + id + "：以下版本继承了它 —— " + String.join("、", dependents));
        }
        deleteRecursively(versionDir);
    }

    /** 找出继承了指定版本的其他版本。 */
    public List<String> dependentsOf(String id) {
        List<String> dependents = new ArrayList<>();
        for (InstalledVersion version : list()) {
            if (version.id.equals(id)) {
                continue;
            }
            try {
                JsonObject raw = resolver.readRaw(version.id);
                String inherits = string(raw, "inheritsFrom");
                if (id.equals(inherits)) {
                    dependents.add(version.id);
                }
            } catch (IOException | RuntimeException ignored) {
                // 读不出来的版本不算依赖
            }
        }
        return dependents;
    }

    /** 递归删除目录（倒序删除保证子项先被删掉）。 */
    public static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var walk = Files.walk(root)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            IOException failure = null;
            for (Path path : paths) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    failure = e;
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
    }

    /** 版本目录是否"看起来完整"（有 json）。 */
    public boolean hasVersionJson(String id) {
        return Files.isRegularFile(jsonPath(id));
    }

    /** 供 UI 判断某个版本名是否与已安装版本冲突（忽略大小写）。 */
    public boolean nameTaken(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        Path dir = LauncherPaths.versionDir(gameDir, name);
        if (Files.isDirectory(dir)) {
            return true;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        return list().stream().anyMatch(v -> v.id.toLowerCase(Locale.ROOT).equals(lower));
    }
}
