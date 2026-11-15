package cn.lycreeper.util;

import cn.lycreeper.core.TaskMonitor;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 存档（{@code saves} 目录）的扫描与备份。
 *
 * <p>备份只是把世界目录打成 zip 放到 {@code backups}，不做增量、不改动原目录；
 * 备份过程中会跳过 {@code session.lock}，避免游戏正在运行时被文件锁卡住。</p>
 */
public final class WorldManager {

    private WorldManager() {
    }

    /** 一个世界存档。 */
    public record World(Path dir, String name, long sizeBytes, long modifiedAt) {
    }

    public static Path savesDir(Path gameDir) {
        return gameDir.resolve("saves");
    }

    public static Path backupsDir(Path gameDir) {
        return gameDir.resolve("backups");
    }

    /** 列出所有世界，按最近修改时间倒序。 */
    public static List<World> list(Path savesDir) throws IOException {
        List<World> result = new ArrayList<>();
        if (!Files.isDirectory(savesDir)) {
            return result;
        }
        try (var stream = Files.list(savesDir)) {
            for (Path dir : (Iterable<Path>) stream::iterator) {
                if (!Files.isDirectory(dir)) {
                    continue;
                }
                Path level = dir.resolve("level.dat");
                long modified = 0L;
                try {
                    modified = Files.getLastModifiedTime(Files.isRegularFile(level) ? level : dir).toMillis();
                } catch (IOException ignored) {
                    // 时间读不到不影响备份
                }
                result.add(new World(dir, dir.getFileName().toString(), directorySize(dir), modified));
            }
        }
        result.sort(Comparator.comparingLong(World::modifiedAt).reversed());
        return result;
    }

    /** 递归统计目录大小；读不到的文件按 0 计算。 */
    public static long directorySize(Path dir) {
        long[] total = {0L};
        try (var walk = Files.walk(dir)) {
            walk.filter(Files::isRegularFile).forEach(file -> {
                try {
                    total[0] += Files.size(file);
                } catch (IOException ignored) {
                    // 单个文件读不到就跳过
                }
            });
        } catch (IOException ignored) {
            // 目录不可读时返回已统计部分
        }
        return total[0];
    }

    /**
     * 把世界打包成 zip。
     *
     * <p>失败或取消时会删除写了一半的 zip，不会在 backups 里留下坏文件。</p>
     */
    public static Path backup(World world, Path backupsDir, TaskMonitor monitor) throws IOException {
        Files.createDirectories(backupsDir);
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
        Path target = uniqueTarget(backupsDir.resolve(safeName(world.name()) + "-" + stamp + ".zip"));

        List<Path> files = new ArrayList<>();
        try (var walk = Files.walk(world.dir())) {
            walk.filter(Files::isRegularFile)
                    .filter(path -> !"session.lock".equals(path.getFileName().toString()))
                    .forEach(files::add);
        }
        monitor.status("正在备份 " + world.name() + "（" + files.size() + " 个文件）");

        try (ZipOutputStream zip = new ZipOutputStream(
                Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE))) {
            byte[] buffer = new byte[8192];
            int done = 0;
            for (Path file : files) {
                monitor.checkCancelled();
                String relative = world.dir().relativize(file).toString().replace('\\', '/');
                zip.putNextEntry(new ZipEntry(relative));
                try (InputStream in = Files.newInputStream(file)) {
                    int read;
                    while ((read = in.read(buffer)) >= 0) {
                        zip.write(buffer, 0, read);
                    }
                }
                zip.closeEntry();
                done++;
                if (!files.isEmpty()) {
                    monitor.progress(done / (double) files.size());
                }
            }
        } catch (IOException | RuntimeException e) {
            // 取消或失败时清理不完整的文件
            Files.deleteIfExists(target);
            throw e;
        }
        return target;
    }

    private static String safeName(String raw) {
        String name = raw == null ? "" : raw.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        return name.isBlank() ? "world" : name;
    }

    private static Path uniqueTarget(Path target) {
        if (!Files.exists(target)) {
            return target;
        }
        String name = target.getFileName().toString();
        String base = name.endsWith(".zip") ? name.substring(0, name.length() - 4) : name;
        for (int i = 2; i < 1000; i++) {
            Path candidate = target.resolveSibling(base + "-" + i + ".zip");
            if (!Files.exists(candidate)) {
                return candidate;
            }
        }
        return target;
    }
}
