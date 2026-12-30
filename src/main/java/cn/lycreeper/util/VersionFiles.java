package cn.lycreeper.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * mods / resourcepacks / shaderpacks 目录通用管理。
 *
 * <p>启用 / 禁用通过文件或目录名末尾的 {@code .disabled} 切换，
 * 不解析内容、不改文件本身；游戏会忽略带该后缀的包。</p>
 */
public final class VersionFiles {

    public static final String DISABLED_SUFFIX = ".disabled";

    private VersionFiles() {
    }

    /** 目录里的一项：一个模组 jar、一个资源包 / 光影包（文件或文件夹）。 */
    public record Entry(Path path, boolean enabled, boolean directory, long size, long modifiedAt) {

        public String fileName() {
            return path.getFileName().toString();
        }

        /** 去掉 .disabled 与 .zip / .jar 后缀后的展示名。 */
        public String displayName() {
            String name = fileName();
            if (name.toLowerCase(Locale.ROOT).endsWith(DISABLED_SUFFIX)) {
                name = name.substring(0, name.length() - DISABLED_SUFFIX.length());
            }
            if (!directory) {
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".zip")) {
                    name = name.substring(0, name.length() - 4);
                } else if (lower.endsWith(".jar")) {
                    name = name.substring(0, name.length() - 4);
                }
            }
            return name;
        }
    }

    /** 列出目录里的项：文件夹 + .zip / .jar（含 .disabled 版本），启用的在前。 */
    public static List<Entry> list(Path dir) throws IOException {
        return list(dir, true);
    }

    /** 同上；includeDirectories 为 false 时只列文件（mods 目录用）。 */
    public static List<Entry> list(Path dir, boolean includeDirectories) throws IOException {
        List<Entry> result = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return result;
        }
        try (var stream = Files.list(dir)) {
            for (Path path : (Iterable<Path>) stream::iterator) {
                String name = path.getFileName().toString();
                boolean directory = Files.isDirectory(path);
                if (directory && !includeDirectories) {
                    continue;
                }
                if (!directory && !isPackFile(name)) {
                    continue;
                }
                boolean enabled = !name.toLowerCase(Locale.ROOT).endsWith(DISABLED_SUFFIX);
                long size = 0L;
                long modified = 0L;
                try {
                    modified = Files.getLastModifiedTime(path).toMillis();
                } catch (IOException ignored) {
                    // 时间读不到不影响管理
                }
                if (!directory) {
                    try {
                        size = Files.size(path);
                    } catch (IOException ignored) {
                        // 大小读不到不影响管理
                    }
                }
                result.add(new Entry(path, enabled, directory, size, modified));
            }
        }
        result.sort(Comparator.comparing((Entry e) -> !e.enabled())
                .thenComparing(e -> e.displayName().toLowerCase(Locale.ROOT)));
        return result;
    }

    private static boolean isPackFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(DISABLED_SUFFIX)) {
            lower = lower.substring(0, lower.length() - DISABLED_SUFFIX.length());
        }
        return lower.endsWith(".jar") || lower.endsWith(".zip");
    }

    /** 切换启用状态（重命名），返回改名后的路径。 */
    public static Path toggle(Entry entry) throws IOException {
        Path source = entry.path();
        String name = source.getFileName().toString();
        Path target;
        if (entry.enabled()) {
            target = source.resolveSibling(name + DISABLED_SUFFIX);
        } else {
            if (!name.toLowerCase(Locale.ROOT).endsWith(DISABLED_SUFFIX)) {
                throw new IOException("无法识别的文件名: " + name);
            }
            target = source.resolveSibling(name.substring(0, name.length() - DISABLED_SUFFIX.length()));
        }
        if (Files.exists(target)) {
            throw new IOException("目标名称已存在: " + target.getFileName());
        }
        moveWithRetry(source, target);
        return target;
    }

    /**
     * 重命名文件。
     *
     * <p>列表可能还在后台读这个 jar 的元数据，Windows 上文件被占用时
     * 重命名会失败；这里短暂重试几次，等读取结束再改名。</p>
     */
    private static void moveWithRetry(Path source, Path target) throws IOException {
        IOException failure = null;
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                Files.move(source, target);
                return;
            } catch (IOException e) {
                failure = e;
                try {
                    Thread.sleep(80L * (attempt + 1));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw failure == null ? new IOException("重命名失败: " + source) : failure;
    }

    /** 删除一项（文件夹会递归删除）。 */
    public static void delete(Entry entry) throws IOException {
        deleteRecursively(entry.path());
    }

    /** 递归删除目录或文件，倒序删保证子项先删。 */
    public static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        if (!Files.isDirectory(root)) {
            Files.deleteIfExists(root);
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
}
