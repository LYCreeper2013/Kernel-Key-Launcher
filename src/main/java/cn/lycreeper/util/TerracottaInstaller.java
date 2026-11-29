package cn.lycreeper.util;

import cn.lycreeper.net.Http;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 陶瓦安装包的下载与安装，逻辑对齐 HMCL 的 TerracottaBundle：
 *
 * <ul>
 *   <li>按顺序试下载镜像（国内环境先试 Gitee / cnb.cool / alist）；</li>
 *   <li>整包校验 SHA-512，对不上就换下一个镜像；</li>
 *   <li>只解出清单里列的文件，每个文件再校验一次 SHA-512；</li>
 *   <li>安装到 {@code Kernel/terracotta/<版本>}，装完清掉旧版本目录。</li>
 * </ul>
 */
public final class TerracottaInstaller {

    private static final HexFormat HEX = HexFormat.of();
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private TerracottaInstaller() {
    }

    /**
     * 下载并安装当前平台的最新陶瓦。
     *
     * @param log 进度输出
     * @return 安装好的主程序路径
     */
    public static Path downloadAndInstall(Consumer<String> log) throws IOException {
        if (!TerracottaMetadata.supported()) {
            throw new IOException("当前平台（" + TerracottaMetadata.classifier()
                    + "）没有对应的陶瓦安装包");
        }
        List<String> urls = TerracottaMetadata.downloadUrls();
        if (urls.isEmpty()) {
            throw new IOException("没有配置下载地址（resources/terracotta.json）");
        }

        IOException last = null;
        for (String url : urls) {
            try {
                say(log, "正在下载 " + shortUrl(url));
                Path archive = downloadArchive(url, log);
                try {
                    install(archive, log);
                    return TerracottaMetadata.executable();
                } finally {
                    Files.deleteIfExists(archive);
                }
            } catch (IOException e) {
                last = e;
                say(log, "这个源不行：" + e.getMessage());
            }
        }
        throw last != null ? last : new IOException("所有下载源都失败了");
    }

    /** 下载整包到临时文件，校验通过才返回 */
    private static Path downloadArchive(String url, Consumer<String> log) throws IOException {
        TerracottaMetadata.Package pkg = TerracottaMetadata.packageForCurrentPlatform();
        Path temp = Files.createTempFile("kkmcl-terracotta-", ".tar.gz");
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(300))
                .header("User-Agent", Http.USER_AGENT)
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = CLIENT.send(request,
                    HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                throw new IOException("HTTP " + response.statusCode());
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-512");
            long total = 0;
            try (InputStream in = response.body();
                 OutputStream out = Files.newOutputStream(temp,
                         StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
                byte[] buffer = new byte[1 << 16];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    total += read;
                }
            }
            String hash = HEX.formatHex(digest.digest());
            if (!hash.equalsIgnoreCase(pkg.hash())) {
                throw new IOException("安装包哈希不对（拿到 " + hash.substring(0, 16) + "…）");
            }
            say(log, "下载完成，" + (total / 1024 / 1024) + " MB，校验通过");
            return temp;
        } catch (IOException | InterruptedException | RuntimeException
                | java.security.NoSuchAlgorithmException e) {
            Files.deleteIfExists(temp);
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw e instanceof IOException io ? io : new IOException(e);
        }
    }

    /** 把安装包解到 Kernel/terracotta/<版本>，只取清单里的文件并逐个校验 */
    public static void install(Path archive, Consumer<String> log) throws IOException {
        TerracottaMetadata.Package pkg = TerracottaMetadata.packageForCurrentPlatform();
        if (pkg == null) {
            throw new IOException("当前平台没有安装包信息");
        }
        Path target = TerracottaMetadata.installDir();
        cleanDirectory(target);
        Files.createDirectories(target);

        Map<String, String> wanted = pkg.files();
        boolean tar = !archive.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip");
        try {
            if (tar) {
                extractTarGz(archive, target, wanted);
            } else {
                extractZip(archive, target, wanted);
            }
            for (Map.Entry<String, String> entry : wanted.entrySet()) {
                Path file = target.resolve(entry.getKey());
                if (!Files.isRegularFile(file)) {
                    throw new IOException("安装包里缺少 " + entry.getKey());
                }
                String hash = sha512(file);
                if (!hash.equalsIgnoreCase(entry.getValue())) {
                    throw new IOException(entry.getKey() + " 校验失败（拿到 "
                            + hash.substring(0, 16) + "…）");
                }
            }
        } catch (IOException e) {
            cleanDirectory(target);
            throw e;
        }
        TerracottaMetadata.removeLegacyVersions();
        say(log, "安装完成：" + target);
    }

    // ==================== 解压 ====================

    private static void extractTarGz(Path archive, Path target,
                                     Map<String, String> wanted) throws IOException {
        try (InputStream gz = new GZIPInputStream(
                new BufferedInputStream(Files.newInputStream(archive), 1 << 16))) {
            byte[] header = new byte[512];
            while (true) {
                int read = readFully(gz, header, 512);
                if (read < 512 || isZeroBlock(header)) {
                    break;
                }
                String name = readString(header, 0, 100);
                String prefix = readString(header, 345, 155);
                String fullName = prefix.isEmpty() ? name : prefix + "/" + name;
                long size = readOctal(header, 124, 12);
                char type = (char) header[156];

                if (wanted.containsKey(fullName) && (type == '0' || type == 0)) {
                    Path out = target.resolve(fullName);
                    Files.createDirectories(out.getParent());
                    writeEntry(gz, out, size);
                } else {
                    skip(gz, size);
                }
                skipPadding(gz, size);
            }
        }
    }

    private static void extractZip(Path archive, Path target,
                                   Map<String, String> wanted) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(
                new BufferedInputStream(Files.newInputStream(archive)))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory() || !wanted.containsKey(entry.getName())) {
                    continue;
                }
                Path out = target.resolve(entry.getName());
                Files.createDirectories(out.getParent());
                try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(out))) {
                    zip.transferTo(os);
                }
            }
        }
    }

    /** 边写盘边算 SHA-512，省得再读一遍；校验在调用方统一做 */
    private static void writeEntry(InputStream in, Path out, long size) throws IOException {
        try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(out), 1 << 15)) {
            copy(in, os, size);
        }
    }

    private static int readFully(InputStream in, byte[] buffer, int length) throws IOException {
        int total = 0;
        while (total < length) {
            int read = in.read(buffer, total, length - total);
            if (read < 0) {
                break;
            }
            total += read;
        }
        return total;
    }

    private static boolean isZeroBlock(byte[] block) {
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
        return new String(block, offset, end - offset, java.nio.charset.StandardCharsets.UTF_8).trim();
    }

    private static long readOctal(byte[] block, int offset, int length) {
        String text = readString(block, offset, length).trim();
        if (text.isEmpty()) {
            return 0;
        }
        try {
            return Long.parseLong(text, 8);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void copy(InputStream in, OutputStream out, long length) throws IOException {
        byte[] buffer = new byte[1 << 15];
        long remaining = length;
        while (remaining > 0) {
            int read = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
            if (read < 0) {
                break;
            }
            out.write(buffer, 0, read);
            remaining -= read;
        }
    }

    private static void skip(InputStream in, long length) throws IOException {
        long remaining = length;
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

    private static void skipPadding(InputStream in, long size) throws IOException {
        long pad = (512 - size % 512) % 512;
        if (pad > 0) {
            skip(in, pad);
        }
    }

    private static void cleanDirectory(Path dir) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (var stream = Files.list(dir)) {
            for (Path path : (Iterable<Path>) stream::iterator) {
                try {
                    if (Files.isDirectory(path)) {
                        try (var inner = Files.walk(path)) {
                            inner.sorted((a, b) -> b.getNameCount() - a.getNameCount())
                                    .forEach(p -> {
                                        try {
                                            Files.deleteIfExists(p);
                                        } catch (IOException ignored) {
                                            // 跳过
                                        }
                                    });
                        }
                    } else {
                        Files.deleteIfExists(path);
                    }
                } catch (IOException ignored) {
                    // 跳过
                }
            }
        } catch (IOException ignored) {
            // 跳过
        }
    }

    private static String sha512(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-512");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    digest.update(buffer, 0, read);
                }
            }
            return HEX.formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static String shortUrl(String url) {
        int slash = url.lastIndexOf('/');
        return slash >= 0 ? url.substring(slash + 1) : url;
    }

    private static void say(Consumer<String> log, String message) {
        if (log != null) {
            log.accept(message);
        }
    }
}