package cn.lycreeper.launch;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 启动结束后查找本次启动产生的崩溃报告。
 *
 * <p>HMCL 在游戏异常退出后会分析崩溃日志并给出原因；这里做轻量版：
 * 只捡起本次启动之后生成的 {@code crash-reports/crash-*.txt} 或
 * {@code hs_err_pid*.log}，提取 {@code Description:} 和日志开头，
 * 交给界面弹窗展示，不猜测原因、不自动修改游戏文件。</p>
 */
public final class CrashReport {

    /** 一份崩溃报告。 */
    public record Report(Path file, String kind, String description, String preview) {

        public String copyText() {
            return kind + "\n" + description + "\n\n报告文件: " + file;
        }
    }

    private CrashReport() {
    }

    /**
     * 查找 {@code sinceMillis} 之后修改过的最新崩溃报告。
     *
     * @param gameDir     游戏目录
     * @param sinceMillis 本次启动开始的时间戳；{@code <=0} 表示不限制
     */
    public static Optional<Report> findLatest(Path gameDir, long sinceMillis) {
        if (gameDir == null) {
            return Optional.empty();
        }
        long threshold = sinceMillis > 0 ? sinceMillis - 5_000L : 0L;
        List<Path> candidates = new ArrayList<>();
        collect(gameDir.resolve("crash-reports"), "crash-", ".txt", threshold, candidates);
        collect(gameDir, "hs_err_pid", ".log", threshold, candidates);
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        candidates.sort(Comparator.comparingLong(CrashReport::lastModified).reversed());
        try {
            return Optional.of(parse(candidates.get(0)));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private static void collect(Path directory, String prefix, String suffix, long threshold,
                                List<Path> target) {
        if (directory == null || !Files.isDirectory(directory)) {
            return;
        }
        try (var stream = Files.list(directory)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                        return name.startsWith(prefix) && name.endsWith(suffix);
                    })
                    .filter(path -> threshold <= 0 || lastModified(path) >= threshold)
                    .forEach(target::add);
        } catch (IOException ignored) {
            // 目录不可读就当作没有崩溃报告
        }
    }

    private static long lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            return 0L;
        }
    }

    private static Report parse(Path file) throws IOException {
        String fileName = file.getFileName().toString().toLowerCase(Locale.ROOT);
        boolean jvmCrash = fileName.startsWith("hs_err_pid");
        String kind = jvmCrash ? "JVM 崩溃日志" : "Minecraft 崩溃报告";

        List<String> lines = new ArrayList<>();
        String description = null;
        StringBuilder preview = new StringBuilder();
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            int count = 0;
            while ((line = reader.readLine()) != null && count < 80) {
                count++;
                if (preview.length() < 8_000) {
                    preview.append(line).append('\n');
                }
                if (lines.size() < 40) {
                    lines.add(line);
                }
                if (description == null) {
                    if (line.startsWith("Description:")) {
                        description = line.substring("Description:".length()).trim();
                    } else if (jvmCrash && line.startsWith("#") && line.contains("EXCEPTION")) {
                        description = line.replace("#", "").trim();
                    }
                }
            }
        }

        if (description == null || description.isBlank()) {
            description = lines.stream()
                    .filter(line -> line.startsWith("//"))
                    .findFirst()
                    .map(line -> line.substring(2).trim())
                    .orElse(jvmCrash ? "游戏进程异常退出（JVM 崩溃）" : "游戏异常退出，未找到具体原因");
        }
        if (description.length() > 400) {
            description = description.substring(0, 400) + "…";
        }
        return new Report(file.toAbsolutePath(), kind, description, preview.toString().stripTrailing());
    }
}
