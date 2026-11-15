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
 * 把原生库（LWJGL、JInput 等 {@code .dll/.so/.dylib}）解压到版本目录下的
 * {@code <version>-natives} 中。
 *
 * <p><b>原实现完全没有这一步</b>：它只是检查 natives 目录是否存在，
 * 存在就加 {@code -Djava.library.path}。但那个目录<u>从来没有被创建过</u>，
 * 于是任何真实启动都会以 {@code UnsatisfiedLinkError: no lwjgl in java.library.path}
 * 结束。</p>
 *
 * <p>这里额外做两件事：把"已解压内容"记到一个标记文件里，只有原生库集合变化时
 * 才重新解压（避免每次启动都做几百次文件拷贝）；解压时拒绝 {@code ../} 这类
 * 越出目标目录的条目。</p>
 */
public final class NativesExtractor {

    private static final String MARKER = ".kkmcl-natives";

    private NativesExtractor() {
    }

    /**
     * 确保原生库已解压到 {@code nativesDir}。
     *
     * @param force 为 true 时无条件重新解压
     */
    public static void extract(List<LibraryResolver.NativeJar> natives, Path nativesDir,
                               boolean force, TaskMonitor monitor) throws IOException {
        extract(natives, nativesDir, nativesDir, force, monitor);
    }

    /**
     * 确保原生库已解压。
     *
     * @param nativesDir   原生库根目录（占位符 {@code ${natives_directory}} 指向这里，
     *                     标记文件也放在这里）
     * @param extractionDir 实际释放目录。26.x 的版本 JSON 用
     *                     {@code -Djava.library.path=${natives_directory}/java}，
     *                     此时 DLL 必须释放到 {@code <natives>/java}，与 HMCL 一致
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
        // 内容会变化，先清空避免残留旧版本 dll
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

    /**
     * 从 natives 目录反推游戏目录：{@code <gameDir>/versions/<id>/<id>-natives}
     * 的祖父目录就是 {@code <gameDir>}。
     */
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
                // 原生 jar 内部常常是 windows/x64/org/lwjgl/lwjgl.dll 这种层级，
                // 而 JVM 只在 -Djava.library.path 的目录根部找 dll，
                // 所以必须按文件名拍平，不能保留 jar 里的子目录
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

    /** 原生库集合的指纹，用于判断是否需要重新解压。 */
    private static String fingerprint(List<LibraryResolver.NativeJar> natives, String subdir) {
        List<String> parts = new ArrayList<>();
        // 解压布局变了就改这一行，旧缓存会被判失效并重新解压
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

    /** 删除已解压的原生库（修复模式用）。 */
    public static void clean(Path nativesDir) throws IOException {
        if (Files.isDirectory(nativesDir)) {
            cn.lycreeper.version.VersionManager.deleteRecursively(nativesDir);
        }
    }
}
