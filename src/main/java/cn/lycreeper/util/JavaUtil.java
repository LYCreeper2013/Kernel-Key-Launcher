package cn.lycreeper.util;

import cn.lycreeper.core.LauncherPaths;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 探测系统中的 Java 运行时。
 *
 * <p>重写要点：</p>
 * <ul>
 *   <li>原来的注册表扫描<b>完全是死代码</b>：它先记住 {@code JavaHome}，再等一行
 *       "包含 java.exe" 的行 —— 而 {@code reg query} 的输出里根本没有这种行，
 *       所以注册表里一个 Java 都找不出来；而且它用空白切分路径，
 *       {@code C:\Program Files\...} 会被截断成 {@code C:\Program}。
 *       现在用正则提取 {@code JavaHome REG_SZ <路径>}，并同时查
 *       JDK / JRE / 32 位 / 64 位几处注册表位置。</li>
 *   <li>常见安装目录补上了 Adoptium、Zulu、Corretto、Microsoft OpenJDK、
 *       BellSoft Liberica、JetBrains Runtime、sdkman、以及启动器自带的 runtime。</li>
 *   <li>加了 5 分钟缓存 —— 之前每次调用都会为每个候选各起一个
 *       {@code java -version} 子进程，界面上点一下就要等好几秒。</li>
 * </ul>
 */
public final class JavaUtil {

    private static final Pattern VERSION_OUTPUT =
            Pattern.compile("version \"(\\d+)(?:\\.(\\d+))?[^\"]*\"");
    private static final Pattern REG_JAVA_HOME =
            Pattern.compile("JavaHome\\s+REG_SZ\\s+(.+)", Pattern.CASE_INSENSITIVE);

    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;

    private static volatile List<JavaInfo> cache;
    private static volatile long cacheTime;

    private JavaUtil() {
    }

    /** 一个 Java 运行时。 */
    public static class JavaInfo {

        public final String path;
        public final int version;
        public final String type;
        /** 是否包含 javac（JDK 而不是 JRE）。 */
        public final boolean jdk;

        public JavaInfo(String path, int version, String type, boolean jdk) {
            this.path = path;
            this.version = version;
            this.type = type;
            this.jdk = jdk;
        }

        /** 例如 {@code Java 21 (JDK)}。 */
        public String label() {
            return "Java " + version + " (" + type + ")";
        }

        public String directory() {
            Path bin = Paths.get(path).getParent();
            return bin == null ? path : bin.getParent() == null ? path : bin.getParent().toString();
        }

        @Override
        public String toString() {
            return path + " (" + label() + ")";
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof JavaInfo other)) {
                return false;
            }
            return path.equalsIgnoreCase(other.path);
        }

        @Override
        public int hashCode() {
            return path.toLowerCase(Locale.ROOT).hashCode();
        }
    }

    // ==================== 对外 API ====================

    /** 扫描全部 Java（带缓存）。 */
    public static List<JavaInfo> findJavaInstallationsCached() {
        List<JavaInfo> local = cache;
        if (local != null && System.currentTimeMillis() - cacheTime < CACHE_TTL_MS) {
            return local;
        }
        synchronized (JavaUtil.class) {
            if (cache != null && System.currentTimeMillis() - cacheTime < CACHE_TTL_MS) {
                return cache;
            }
            List<JavaInfo> scanned = scan();
            cache = scanned;
            cacheTime = System.currentTimeMillis();
            return scanned;
        }
    }

    /** 无条件重新扫描。 */
    public static List<JavaInfo> findJavaInstallations() {
        List<JavaInfo> scanned = scan();
        cache = scanned;
        cacheTime = System.currentTimeMillis();
        return scanned;
    }

    /** 清空缓存。 */
    public static void invalidateCache() {
        cache = null;
        cacheTime = 0L;
    }

    /** 挑一个满足最低版本要求的 Java（优先版本最低的合格项）。 */
    public static Optional<JavaInfo> findAtLeast(int majorVersion) {
        return findJavaInstallationsCached().stream()
                .filter(info -> info.version >= majorVersion)
                .min(Comparator.comparingInt(info -> info.version));
    }

    /** 检查一个路径是不是可用的 java 可执行文件。 */
    public static boolean isUsableJava(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        try {
            Path candidate = Paths.get(path);
            if (Files.isRegularFile(candidate)) {
                return true;
            }
            // 用户可能填的是 JAVA_HOME / jdk 目录
            return findExecutable(candidate.toString()) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ==================== 扫描 ====================

    private static List<JavaInfo> scan() {
        Map<String, JavaInfo> found = new LinkedHashMap<>();

        // 启动器自动下载的 Java（<数据目录>/java/<runtime>）优先登记
        addManagedRuntimes(found);

        addCandidate(found, System.getenv("JAVA_HOME"));
        addCandidate(found, System.getenv("JDK_HOME"));

        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String dir : pathEnv.split(Pattern.quote(File.pathSeparator))) {
                if (dir.isBlank()) {
                    continue;
                }
                addCandidate(found, dir);
            }
        }

        for (String home : home("java.home")) {
            addCandidate(found, home);
        }

        if (isWindows()) {
            for (String javaHome : scanWindowsRegistry()) {
                addCandidate(found, javaHome);
            }
        }

        for (String base : commonBaseDirectories()) {
            Path basePath = Paths.get(base);
            if (!Files.isDirectory(basePath)) {
                continue;
            }
            try (var stream = Files.list(basePath)) {
                stream.filter(Files::isDirectory)
                        .filter(JavaUtil::looksLikeJavaDirectory)
                        .forEach(dir -> addCandidate(found, dir.toString()));
            } catch (IOException ignored) {
                // 目录读不到就跳过
            }
        }

        List<JavaInfo> result = new ArrayList<>(found.values());
        result.sort(Comparator.comparingInt((JavaInfo info) -> info.version).reversed());
        return List.copyOf(result);
    }

    private static List<String> home(String property) {
        String value = System.getProperty(property);
        return value == null || value.isBlank() ? List.of() : List.of(value);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean looksLikeJavaDirectory(Path dir) {
        String name = dir.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.contains("jdk") || name.contains("jre") || name.contains("java")
                || name.contains("jbr") || name.contains("corretto") || name.contains("zulu")
                || name.contains("liberica") || name.contains("temurin") || name.contains("graalvm")
                || name.matches("\\d+(\\.\\d+)*");
    }

    private static List<String> commonBaseDirectories() {
        List<String> bases = new ArrayList<>();
        String home = System.getProperty("user.home", ".");
        if (isWindows()) {
            bases.add("C:\\Program Files\\Java");
            bases.add("C:\\Program Files (x86)\\Java");
            bases.add("C:\\Program Files\\Eclipse Adoptium");
            bases.add("C:\\Program Files\\Zulu");
            bases.add("C:\\Program Files\\Amazon Corretto");
            bases.add("C:\\Program Files\\Microsoft");
            bases.add("C:\\Program Files\\BellSoft");
            bases.add("C:\\Program Files\\Semeru");
            bases.add(home + "\\.jdks");
            bases.add(home + "\\.gradle\\jdks");
            // IntelliJ 自带的 JBR 常常是机器上唯一的新版 Java
            bases.add(System.getenv("LOCALAPPDATA") + "\\Programs");
        } else if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")) {
            bases.add("/Library/Java/JavaVirtualMachines");
            bases.add(home + "/Library/Java/JavaVirtualMachines");
            bases.add("/opt/homebrew/opt");
            bases.add("/usr/local/opt");
        } else {
            bases.add("/usr/lib/jvm");
            bases.add("/usr/java");
            bases.add("/opt/java");
            bases.add(home + "/.sdkman/candidates/java");
            bases.add(home + "/.jdks");
        }
        return bases;
    }

    /** 登记启动器自己下载到 {@code <数据目录>/java} 下的运行时。 */
    private static void addManagedRuntimes(Map<String, JavaInfo> found) {
        Path root = LauncherPaths.javaDir();
        if (!Files.isDirectory(root)) {
            return;
        }
        try (var stream = Files.list(root)) {
            stream.filter(Files::isDirectory)
                    .forEach(dir -> addCandidate(found, dir.toString()));
        } catch (IOException ignored) {
            // 读不到就当作没有托管运行时
        }
    }

    /**
     * 从一个目录/可执行文件路径里找出 java 可执行文件并登记。
     * 兼容用户填写 JAVA_HOME、{@code .../bin}、甚至直接写 java.exe 的情况。
     */
    private static void addCandidate(Map<String, JavaInfo> found, String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return;
        }
        String executable = findExecutable(rawPath.trim());
        if (executable == null) {
            return;
        }
        String key = executable.toLowerCase(Locale.ROOT);
        if (found.containsKey(key)) {
            return;
        }
        JavaInfo info = probe(executable);
        if (info != null) {
            found.put(key, info);
        }
    }

    /** 把各种输入形式解析成 java 可执行文件路径。 */
    private static String findExecutable(String rawPath) {
        String exeName = isWindows() ? "java.exe" : "java";
        try {
            Path path = Paths.get(rawPath);
            if (Files.isRegularFile(path)) {
                String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                // 指向 .../bin 里的 java 才算
                return name.equals(exeName) || name.equals("java") ? path.toAbsolutePath().toString() : null;
            }
            if (!Files.isDirectory(path)) {
                return null;
            }
            Path direct = path.resolve(exeName);
            if (Files.isRegularFile(direct)) {
                return direct.toAbsolutePath().toString();
            }
            Path inBin = path.resolve("bin").resolve(exeName);
            if (Files.isRegularFile(inBin)) {
                return inBin.toAbsolutePath().toString();
            }
            // macOS 的 .jdk/Contents/Home 结构
            Path macHome = path.resolve("Contents").resolve("Home").resolve("bin").resolve(exeName);
            if (Files.isRegularFile(macHome)) {
                return macHome.toAbsolutePath().toString();
            }
            // 再往下一层找（例如 C:\Program Files\Java 这种父目录）
            try (var stream = Files.list(path)) {
                Optional<String> nested = stream
                        .filter(Files::isDirectory)
                        .map(dir -> {
                            String name = dir.getFileName().toString().toLowerCase(Locale.ROOT);
                            return name.contains("jdk") || name.contains("jre") || name.contains("jbr")
                                    || name.contains("java") || name.contains("corretto")
                                    || name.contains("zulu") ? dir : null;
                        })
                        .filter(java.util.Objects::nonNull)
                        .map(dir -> findExecutable(dir.toString()))
                        .filter(java.util.Objects::nonNull)
                        .findFirst();
                return nested.orElse(null);
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 运行 {@code java -version} 读取版本。 */
    private static JavaInfo probe(String javaPath) {
        Process process = null;
        try {
            process = new ProcessBuilder(javaPath, "-version")
                    .redirectErrorStream(true)
                    .start();
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                    if (output.length() > 8192) {
                        break;
                    }
                }
            }
            if (!process.waitFor(8, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            if (process.exitValue() != 0) {
                return null;
            }
            int version = parseJavaVersion(output.toString());
            if (version <= 0) {
                return null;
            }
            Path bin = Paths.get(javaPath).getParent();
            boolean jdk = bin != null && Files.isRegularFile(bin.resolve(isWindows() ? "javac.exe" : "javac"));
            String type = jdk ? "JDK" : "JRE";
            return new JavaInfo(javaPath, version, type, jdk);
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    /** 解析 {@code java -version} 输出的大版本号（兼容 1.8.0_xxx 形式）。 */
    public static int parseJavaVersion(String output) {
        if (output == null) {
            return 0;
        }
        Matcher matcher = VERSION_OUTPUT.matcher(output);
        if (matcher.find()) {
            try {
                int first = Integer.parseInt(matcher.group(1));
                if (first == 1 && matcher.group(2) != null) {
                    return Integer.parseInt(matcher.group(2));
                }
                return first;
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }

    // ==================== Windows 注册表 ====================

    private static List<String> scanWindowsRegistry() {
        List<String> homes = new ArrayList<>();
        String[] keys = {
                "HKLM\\SOFTWARE\\JavaSoft\\Java Development Kit",
                "HKLM\\SOFTWARE\\JavaSoft\\Java Runtime Environment",
                "HKLM\\SOFTWARE\\JavaSoft\\JRE",
                "HKLM\\SOFTWARE\\JavaSoft\\JDK",
                "HKLM\\SOFTWARE\\WOW6432Node\\JavaSoft\\Java Development Kit",
                "HKLM\\SOFTWARE\\WOW6432Node\\JavaSoft\\Java Runtime Environment",
                "HKLM\\SOFTWARE\\Eclipse Adoptium\\JDK",
                "HKLM\\SOFTWARE\\Azul Systems\\Zulu",
                "HKLM\\SOFTWARE\\Amazon Corretto",
        };
        for (String key : keys) {
            for (String home : queryRegistry(key)) {
                if (!homes.contains(home)) {
                    homes.add(home);
                }
            }
        }
        return homes;
    }

    private static List<String> queryRegistry(String key) {
        List<String> result = new ArrayList<>();
        Process process = null;
        try {
            process = new ProcessBuilder("reg", "query", key, "/s")
                    .redirectErrorStream(true)
                    .start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    Matcher matcher = REG_JAVA_HOME.matcher(line.trim());
                    if (matcher.find()) {
                        String home = matcher.group(1).trim();
                        // REG_SZ 后的路径用空白切分会截断，这里直接取整段
                        while (home.endsWith("\\")) {
                            home = home.substring(0, home.length() - 1);
                        }
                        if (!home.isEmpty()) {
                            result.add(home);
                        }
                    }
                }
            }
            process.waitFor(6, TimeUnit.SECONDS);
        } catch (IOException e) {
            // 没有这个注册表项（reg 会返回非 0），属正常情况
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
        return result;
    }
}
