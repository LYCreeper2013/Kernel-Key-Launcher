package cn.lycreeper.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * {@code mods} 目录的轻量管理。
 *
 * <p>启用 / 禁用不解析模组元数据，只通过文件名的 {@code .disabled} 后缀切换：
 * 这样对 Fabric / Forge / NeoForge 的 {@code .jar} 都通用，也不会破坏模组文件本身。</p>
 */
public final class ModManager {

    private static final String JAR_SUFFIX = ".jar";
    private static final String DISABLED_SUFFIX = ".disabled";

    private ModManager() {
    }

    /** 一个模组文件。{@code enabled} 表示参与下次启动。 */
    public record ModFile(Path path, boolean enabled, long size, long modifiedAt) {

        public String fileName() {
            return path.getFileName().toString();
        }

        /** 去掉 {@code .jar} / {@code .disabled} 后的展示名。 */
        public String displayName() {
            String name = fileName();
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(DISABLED_SUFFIX)) {
                name = name.substring(0, name.length() - DISABLED_SUFFIX.length());
            }
            if (name.toLowerCase(Locale.ROOT).endsWith(JAR_SUFFIX)) {
                name = name.substring(0, name.length() - JAR_SUFFIX.length());
            }
            return name;
        }
    }

    public static Path modsDir(Path gameDir) {
        return gameDir.resolve("mods");
    }

    /** 扫描 mods 目录，按"启用的在前、名称升序"排序。 */
    public static List<ModFile> list(Path modsDir) throws IOException {
        List<ModFile> result = new ArrayList<>();
        if (!Files.isDirectory(modsDir)) {
            return result;
        }
        try (var stream = Files.list(modsDir)) {
            for (Path file : (Iterable<Path>) stream::iterator) {
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                boolean enabled;
                if (name.endsWith(JAR_SUFFIX)) {
                    enabled = true;
                } else if (name.endsWith(JAR_SUFFIX + DISABLED_SUFFIX)) {
                    enabled = false;
                } else {
                    continue;
                }
                long size = 0L;
                long modified = 0L;
                try {
                    size = Files.size(file);
                } catch (IOException ignored) {
                    // 大小读不到不影响管理
                }
                try {
                    modified = Files.getLastModifiedTime(file).toMillis();
                } catch (IOException ignored) {
                    // 时间读不到不影响管理
                }
                result.add(new ModFile(file, enabled, size, modified));
            }
        }
        result.sort(Comparator.comparing(ModFile::enabled).reversed()
                .thenComparing(m -> m.displayName().toLowerCase(Locale.ROOT)));
        return result;
    }

    /** 切换启用状态（重命名），返回重命名后的路径。 */
    public static Path toggle(ModFile mod) throws IOException {
        Path source = mod.path();
        String name = source.getFileName().toString();
        Path target;
        if (mod.enabled()) {
            target = source.resolveSibling(name + DISABLED_SUFFIX);
        } else {
            if (!name.toLowerCase(Locale.ROOT).endsWith(JAR_SUFFIX + DISABLED_SUFFIX)) {
                throw new IOException("无法识别的模组文件名: " + name);
            }
            target = source.resolveSibling(name.substring(0, name.length() - DISABLED_SUFFIX.length()));
        }
        if (Files.exists(target)) {
            throw new IOException("目标文件已存在: " + target.getFileName());
        }
        Files.move(source, target);
        return target;
    }

    public static void delete(ModFile mod) throws IOException {
        Files.delete(mod.path());
    }
}
