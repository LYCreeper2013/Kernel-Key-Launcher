package cn.lycreeper.util;

import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.core.TaskMonitor;
import cn.lycreeper.net.Http;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 自动下载并安装 Java 运行时（对齐 HMCL 的「自动下载 Java」能力）。
 *
 * <p>下载源为 Eclipse Adoptium（Temurin）的官方 API，选择 JRE 镜像：
 * Minecraft 只需要 JRE，体积比完整 JDK 小一半左右。安装位置是启动器
 * 数据目录下的 {@code java/<发行版名>}，不污染系统环境，也不需要管理员权限。</p>
 *
 * <p>下载完成后会用 API 返回的 SHA-256 校验压缩包，再安全解压（拒绝
 * {@code ../} 越界条目）。解压出的 {@code bin/java} 会被 {@link JavaUtil}
 * 在后续扫描中自动发现。</p>
 */
public final class JavaDownloadService {

    /** 一个可下载的 Java 发行版。 */
    public record Release(int major, String archiveName, String url, long size, String sha256) {

        /** 例如 {@code Java 21 · 39.9 MB}。 */
        public String displayName() {
            double mb = size <= 0 ? 0 : size / 1024.0 / 1024.0;
            return size <= 0
                    ? "Java " + major
                    : String.format(Locale.ROOT, "Java %d · %.1f MB", major, mb);
        }
    }

    private static final String API = "https://api.adoptium.net/v3/assets/latest/%d/hotspot"
            + "?architecture=%s&image_type=jre&os=%s&vendor=eclipse";

    private JavaDownloadService() {
    }

    /** 查询指定大版本的最新 Temurin JRE。 */
    public static Release resolve(int major) throws IOException {
        String url = String.format(API, major, architecture(), operatingSystem());
        String json;
        try {
            json = Http.getString(url);
            JsonArray array = JsonParser.parseString(json).getAsJsonArray();
            if (array == null || array.isEmpty()) {
                throw new IOException("没有找到适用于当前系统的 Java " + major + " 运行时");
            }
            JsonObject binary = array.get(0).getAsJsonObject().getAsJsonObject("binary");
            JsonObject pkg = binary.getAsJsonObject("package");
            String link = pkg.get("link").getAsString();
            String name = pkg.get("name").getAsString();
            long size = pkg.has("size") && !pkg.get("size").isJsonNull()
                    ? pkg.get("size").getAsLong() : 0L;
            String checksum = pkg.has("checksum") && !pkg.get("checksum").isJsonNull()
                    ? pkg.get("checksum").getAsString() : null;
            return new Release(major, name, link, size, checksum);
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IOException("解析 Java 下载信息失败: " + e.getMessage(), e);
        }
    }

    /**
     * 下载并安装，返回 {@code java} 可执行文件路径。
     *
     * <p>可以重复调用：已经安装过的版本会直接复用。</p>
     */
    public static String install(Release release, TaskMonitor monitor) throws IOException {
        Path javaRoot = LauncherPaths.javaDir();
        Files.createDirectories(javaRoot);

        String folderName = release.archiveName()
                .replaceFirst("\\.(zip|tar\\.gz)$", "")
                .replaceAll("[^A-Za-z0-9._+-]", "_");
        Path target = javaRoot.resolve(folderName);
        String existing = findJavaExecutable(target);
        if (existing != null) {
            monitor.log("该 Java 已安装: " + existing);
            monitor.progress(1.0);
            return existing;
        }

        boolean zip = release.archiveName().toLowerCase(Locale.ROOT).endsWith(".zip");
        Path archive = Files.createTempFile(javaRoot, ".kkmcl-java-", zip ? ".zip" : ".tar.gz");
        Path tempDir = javaRoot.resolve("." + folderName + ".tmp");
        try {
            monitor.status("正在下载 " + release.archiveName() + " ...");
            Http.download(release.url(), archive, null, release.size(), monitor, 0.0, 0.8);
            monitor.checkCancelled();

            if (release.sha256() != null && !release.sha256().isBlank()) {
                monitor.status("正在校验 Java 安装包 ...");
                String actual = digest(archive, "SHA-256");
                if (!actual.equalsIgnoreCase(release.sha256().trim())) {
                    throw new IOException("Java 安装包校验失败（SHA-256 不匹配），请重试");
                }
            }

            deleteRecursively(tempDir);
            Files.createDirectories(tempDir);
            try {
                monitor.status("正在解压 Java ...");
                if (zip) {
                    unzip(archive, tempDir, monitor);
                } else {
                    untarGz(archive, tempDir, monitor);
                }
                monitor.checkCancelled();
            } catch (IOException e) {
                deleteRecursively(tempDir);
                throw e;
            }

            Path extractedRoot = singleDirectory(tempDir);
            Path source = extractedRoot == null ? tempDir : extractedRoot;
            deleteRecursively(target);
            try {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new IOException("无法移动到安装目录: " + target + "（" + e.getMessage() + "）", e);
            }
        } finally {
            try {
                Files.deleteIfExists(archive);
            } catch (IOException ignored) {
                // 临时文件删不掉不影响安装
            }
            deleteRecursively(tempDir);
        }

        String executable = findJavaExecutable(target);
        if (executable == null) {
            throw new IOException("Java 解压完成，但没有找到 bin/java 可执行文件: " + target);
        }
        JavaUtil.invalidateCache();
        monitor.progress(1.0);
        monitor.log("Java 安装完成: " + executable);
        return executable;
    }

    // ==================== 平台/解压 ====================

    private static String operatingSystem() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return "windows";
        }
        if (os.contains("mac")) {
            return "mac";
        }
        return "linux";
    }

    private static String architecture() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            return "aarch64";
        }
        if (arch.equals("x86") || arch.contains("i386") || arch.contains("i686")) {
            return "x86";
        }
        return "x64";
    }

    private static void unzip(Path archive, Path destination, TaskMonitor monitor) throws IOException {
        byte[] buffer = new byte[1 << 16];
        try (ZipInputStream zip = new ZipInputStream(
                new BufferedInputStream(Files.newInputStream(archive)), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                monitor.checkCancelled();
                Path output = safeResolve(destination, entry.getName());
                if (entry.isDirectory()) {
                    Files.createDirectories(output);
                } else {
                    Files.createDirectories(output.getParent());
                    try (OutputStream out = Files.newOutputStream(output)) {
                        int read;
                        while ((read = zip.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                        }
                    }
                    makeExecutable(output);
                }
                zip.closeEntry();
            }
        }
    }

    /** 极简 tar.gz 解压：JDK 发行包只包含普通文件/目录，足够使用。 */
    private static void untarGz(Path archive, Path destination, TaskMonitor monitor) throws IOException {
        byte[] header = new byte[512];
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = new GZIPInputStream(
                new BufferedInputStream(Files.newInputStream(archive)))) {
            while (readFully(in, header)) {
                if (isEmptyBlock(header)) {
                    break;
                }
                monitor.checkCancelled();
                String name = readString(header, 0, 100);
                String prefix = readString(header, 345, 155);
                if (!prefix.isEmpty()) {
                    name = prefix + "/" + name;
                }
                long size = parseOctal(header, 124, 12);
                char type = (char) (header[156] & 0xFF);

                if (type == 'x' || type == 'g' || type == 'L') {
                    // PAX 扩展头 / GNU 长文件名：内容不是文件数据，跳过
                    skipFully(in, size);
                } else if (type == '5' || name.endsWith("/")) {
                    Files.createDirectories(safeResolve(destination, name));
                } else if (type == '0' || type == 0 || type == '7') {
                    Path output = safeResolve(destination, name);
                    Files.createDirectories(output.getParent());
                    try (OutputStream out = Files.newOutputStream(output)) {
                        long remaining = size;
                        while (remaining > 0) {
                            int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                            if (read < 0) {
                                throw new IOException("tar 包数据不完整: " + name);
                            }
                            out.write(buffer, 0, read);
                            remaining -= read;
                        }
                    }
                    makeExecutable(output);
                } else {
                    // 符号链接等类型直接跳过内容
                    skipFully(in, size);
                }

                long padding = (512 - (size % 512)) % 512;
                skipFully(in, padding);
            }
        }
    }

    private static Path safeResolve(Path root, String entryName) throws IOException {
        String normalized = entryName.replace('\\', '/');
        Path output = root.resolve(normalized).normalize();
        if (!output.startsWith(root)) {
            throw new IOException("压缩包内存在非法路径: " + entryName);
        }
        return output;
    }

    private static boolean readFully(InputStream in, byte[] buffer) throws IOException {
        int offset = 0;
        while (offset < buffer.length) {
            int read = in.read(buffer, offset, buffer.length - offset);
            if (read < 0) {
                return false;
            }
            offset += read;
        }
        return true;
    }

    private static void skipFully(InputStream in, long bytes) throws IOException {
        long remaining = bytes;
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped <= 0) {
                if (in.read() < 0) {
                    return;
                }
                skipped = 1;
            }
            remaining -= skipped;
        }
    }

    private static boolean isEmptyBlock(byte[] block) {
        for (byte b : block) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    private static String readString(byte[] block, int offset, int length) {
        int end = offset;
        while (end < offset + length && block[end] != 0) {
            end++;
        }
        return new String(block, offset, end - offset, StandardCharsets.UTF_8).trim();
    }

    private static long parseOctal(byte[] block, int offset, int length) {
        long value = 0;
        for (int i = offset; i < offset + length; i++) {
            int c = block[i] & 0xFF;
            if (c == 0 || c == ' ') {
                continue;
            }
            if (c < '0' || c > '7') {
                break;
            }
            value = value * 8 + (c - '0');
        }
        return value;
    }

    private static Path singleDirectory(Path dir) throws IOException {
        try (var stream = Files.list(dir)) {
            List<Path> entries = stream.toList();
            if (entries.size() == 1 && Files.isDirectory(entries.get(0))) {
                return entries.get(0);
            }
            return null;
        }
    }

    private static String findJavaExecutable(Path root) {
        if (root == null || !Files.isDirectory(root)) {
            return null;
        }
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        String executable = windows ? "java.exe" : "java";
        Path direct = root.resolve("bin").resolve(executable);
        if (Files.isRegularFile(direct)) {
            return direct.toAbsolutePath().toString();
        }
        // macOS 的包结构是 Contents/Home/bin/java
        Path mac = root.resolve("Contents").resolve("Home").resolve("bin").resolve(executable);
        if (Files.isRegularFile(mac)) {
            return mac.toAbsolutePath().toString();
        }
        try (var stream = Files.walk(root, 6)) {
            return stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().equalsIgnoreCase(executable))
                    .filter(path -> path.getParent() != null
                            && path.getParent().getFileName().toString().equals("bin"))
                    .map(path -> path.toAbsolutePath().toString())
                    .findFirst()
                    .orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    private static void makeExecutable(Path file) {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            return;
        }
        try {
            file.toFile().setExecutable(true, false);
        } catch (RuntimeException ignored) {
            // 权限设置失败时交给系统默认值
        }
    }

    private static String digest(Path file, String algorithm) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("当前 JVM 不支持 " + algorithm, e);
        }
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = in.read(buffer)) != -1) {
                md.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(md.digest());
    }

    private static void deleteRecursively(Path path) {
        if (path == null || !Files.exists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder()).forEach(item -> {
                try {
                    Files.deleteIfExists(item);
                } catch (IOException ignored) {
                    // 清理失败不影响主流程
                }
            });
        } catch (IOException ignored) {
            // 同上
        }
    }
}
