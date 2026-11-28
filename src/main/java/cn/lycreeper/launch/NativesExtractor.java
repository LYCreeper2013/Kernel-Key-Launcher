package cn.lycreeper.launch;

import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.version.LibraryResolver;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 把版本目录下的原生库解压出来。
 */
public final class NativesExtractor {

    private static final String MARKER = ".kkmcl-natives";

    private NativesExtractor() {
    }

    /**
     * 确保原生库已解压
     *
     * @param force true 时强制重解压
     */
    public static void extract(List<LibraryResolver.NativeJar> natives, Path nativesDir,
                               boolean force, TaskMonitor monitor) throws IOException {
        extract(natives, nativesDir, nativesDir, force, monitor);
    }

    /**
     * 确保原生库已解压
     *
     * @param nativesDir 原生库根目录，标记文件也放这
     * @param extractionDir 实际释放目录，26.x 会指向 natives/java
     */
    public static void extract(List<LibraryResolver.NativeJar> natives, Path nativesDir,
                               Path extractionDir, boolean force, TaskMonitor monitor) throws IOException {
        if (natives == null || natives.isEmpty()) {
            if (Files.isDirectory(nativesDir)) {
                monitor.log("该版本没有原生库，跳过解压");
            }
            return;
        }

        Path effectiveDir = extractionDir == null ? nativesDir : extractionDir;
        String subdir = nativesDir.relativize(effectiveDir).toString().replace('\\', '/');
        String fingerprint = fingerprint(natives, subdir);
        Path markerFile = nativesDir.resolve(MARKER);
        if (!force && Files.isDirectory(effectiveDir) && Files.isRegularFile(markerFile)) {
            try {
                if (fingerprint.equals(Files.readString(markerFile, StandardCharsets.UTF_8).trim())) {
                    return;
                }
            } catch (IOException ignored) {
                // 标记文件读不到就当作需要重新解压
            }
        }

        monitor.status("正在释放原生库 ...");
        // 先清空，免得留下旧版本的 dll
        if (Files.isDirectory(nativesDir)) {
            cn.lycreeper.version.VersionManager.deleteRecursively(nativesDir);
        }
        LauncherPaths.createDirectories(effectiveDir);

        int extracted = 0;
        for (LibraryResolver.NativeJar nativeJar : natives) {
            if (nativeJar.artifact() == null || nativeJar.artifact().path == null) {
                continue;
            }
            Path jarPath = LauncherPaths.librariesDir(nativesDirRoot(nativesDir))
                    .resolve(nativeJar.artifact().path);
            if (!Files.isRegularFile(jarPath)) {
                monitor.log("原生库文件缺失，跳过: " + nativeJar.artifact().path);
                continue;
            }
            extracted += extractJar(jarPath, effectiveDir, nativeJar.library().extract == null
                    ? List.of() : nativeJar.library().extract.exclude);
        }

        try {
            Files.writeString(markerFile, fingerprint, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // 写不了标记只是导致下次重复解压
        }
        monitor.log("已释放 " + extracted + " 个原生库文件到 " + effectiveDir);
    }

    /** 从 natives 目录往上三层反推游戏目录 */
    private static Path nativesDirRoot(Path nativesDir) {
        Path versionDir = nativesDir.getParent();
        Path versionsDir = versionDir == null ? null : versionDir.getParent();
        Path gameDir = versionsDir == null ? null : versionsDir.getParent();
        return gameDir == null ? nativesDir : gameDir;
    }

    private static int extractJar(Path jarPath, Path targetDir, List<String> excludes) {
        int count = 0;
        List<String> normalizedExcludes = excludes == null ? List.of()
                : excludes.stream().map(s -> s.replace('\\', '/')).collect(Collectors.toList());
        try (ZipFile zip = new ZipFile(jarPath.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("/") || name.contains("..")) {
                    continue;
                }
                if (isExcluded(name, normalizedExcludes)) {
                    continue;
                }
                // jar 里是分层目录，JVM 只在根目录找 dll，按文件名拍平
                Path target = targetDir.resolve(Path.of(name).getFileName().toString()).normalize();
                if (!target.startsWith(targetDir.normalize())) {
                    continue;
                }
                try {
                    Path parent = target.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }
                    try (InputStream in = zip.getInputStream(entry)) {
                        Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                    count++;
                } catch (IOException ignored) {
                    // 单个文件失败不放弃整批
                }
            }
        } catch (IOException ignored) {
            // jar 损坏时跳过
        }
        return count;
    }

    private static boolean isExcluded(String name, List<String> excludes) {
        if (name.startsWith("META-INF/")) {
            return true;
        }
        for (String exclude : excludes) {
            if (exclude.isEmpty()) {
                continue;
            }
            if (name.startsWith(exclude) || name.contains(exclude)) {
                return true;
            }
        }
        return false;
    }

    /** 原生库集合的指纹，用来判断要不要重解压 */
    private static String fingerprint(List<LibraryResolver.NativeJar> natives, String subdir) {
        List<String> parts = new ArrayList<>();
        // 布局变了就改这个，旧缓存会重新解压
        parts.add("layout=flat-v2");
        parts.add("extractDir=" + (subdir == null ? "" : subdir));
        for (LibraryResolver.NativeJar nativeJar : natives) {
            String path = nativeJar.artifact() == null ? "?" : nativeJar.artifact().path;
            String classifier = nativeJar.classifier() == null ? "" : nativeJar.classifier();
            parts.add(path + "|" + classifier);
        }
        parts.sort(String::compareTo);
        return String.join("\n", parts);
    }

    /** 删掉已解压的原生库，修复模式用 */
    public static void clean(Path nativesDir) throws IOException {
        if (Files.isDirectory(nativesDir)) {
            cn.lycreeper.version.VersionManager.deleteRecursively(nativesDir);
        }
    }
}
