package cn.lycreeper.version;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Minecraft 版本 JSON 里的 {@code rules} 求值。
 *
 * <p>规则语义（与官方启动器一致）：</p>
 * <ol>
 *   <li>没有规则 → 允许；</li>
 *   <li>有规则 → 默认拒绝，按顺序求值，命中的规则把结果覆盖为它的 action；</li>
 *   <li>规则命中要求 {@code os} 与 {@code features} 全部匹配。</li>
 * </ol>
 *
 * <p>原实现有两个问题：{@code rule.os.get("name").toString()} 在只有
 * {@code os.version} 时会 NPE；并且完全忽略了 {@code arch} 与 {@code features}，
 * 导致 32/64 位、以及 {@code has_custom_resolution} 这类条件失效。</p>
 */
public final class RuleEvaluator {

    private static final String RAW_OS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    private static final String RAW_ARCH = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
    private static final String RAW_OS_VERSION = System.getProperty("os.version", "");

    private static final String OS_NAME = detectOsName();
    private static final String OS_ARCH = detectArch();
    private static final String ARCH_BITS = RAW_ARCH.contains("64") ? "64" : "32";

    private RuleEvaluator() {
    }

    /** Mojang 规范里的系统名：windows / osx / linux。 */
    public static String osName() {
        return OS_NAME;
    }

    /** Mojang 规范里的架构名：x86 / x86_64 / arm64 / arm32。 */
    public static String archName() {
        return OS_ARCH;
    }

    /** 用于替换分类器里的 {@code ${arch}}：32 或 64。 */
    public static String archBits() {
        return ARCH_BITS;
    }

    /**
     * 分类器是否属于当前 CPU 架构。
     *
     * <p>版本 JSON 会同时列出 {@code natives-windows} 和 {@code natives-windows-arm64}，
     * 而规则里的 {@code os.arch} 不一定能把另一套过滤掉；两套都解压到同一个目录时，
     * arm64 的 {@code lwjgl.dll} 会和 x64 的重名，加载到错误架构的 dll 会直接崩。</p>
     */
    public static boolean isLocalArch(String classifier) {
        if (classifier == null || classifier.isBlank()) {
            return true;
        }
        String lower = classifier.toLowerCase(Locale.ROOT);
        boolean arm = RAW_ARCH.contains("aarch64") || RAW_ARCH.contains("arm");
        return !lower.contains("arm") || arm;
    }

    public static boolean isWindows() {
        return "windows".equals(OS_NAME);
    }

    public static boolean isMac() {
        return "osx".equals(OS_NAME);
    }

    public static boolean isLinux() {
        return "linux".equals(OS_NAME);
    }

    /** 求值一组规则。 */
    public static boolean isAllowed(List<VersionJson.Rule> rules, Map<String, Boolean> features) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        boolean allowed = false;
        for (VersionJson.Rule rule : rules) {
            if (matches(rule, features)) {
                allowed = "allow".equalsIgnoreCase(rule.action);
            }
        }
        return allowed;
    }

    private static boolean matches(VersionJson.Rule rule, Map<String, Boolean> features) {
        if (rule == null) {
            return false;
        }
        VersionJson.Os os = rule.os;
        if (os != null) {
            if (os.name != null && !os.name.isBlank() && !os.name.equalsIgnoreCase(OS_NAME)) {
                return false;
            }
            if (os.arch != null && !os.arch.isBlank() && !os.arch.equalsIgnoreCase(OS_ARCH)) {
                return false;
            }
            if (os.version != null && !os.version.isBlank() && !matchesOsVersion(os.version)) {
                return false;
            }
        }
        if (rule.features != null) {
            for (Map.Entry<String, Boolean> entry : rule.features.entrySet()) {
                boolean expected = Boolean.TRUE.equals(entry.getValue());
                boolean actual = features != null && Boolean.TRUE.equals(features.get(entry.getKey()));
                if (expected != actual) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean matchesOsVersion(String regex) {
        try {
            return Pattern.compile(regex).matcher(RAW_OS_VERSION).find();
        } catch (PatternSyntaxException e) {
            // 规则里的正则不合法时，按"不匹配"处理，避免整条链崩掉
            return false;
        }
    }

    private static String detectOsName() {
        if (RAW_OS.contains("win")) {
            return "windows";
        }
        if (RAW_OS.contains("mac") || RAW_OS.contains("darwin")) {
            return "osx";
        }
        return "linux";
    }

    private static String detectArch() {
        boolean arm = RAW_ARCH.contains("aarch64") || RAW_ARCH.contains("arm");
        boolean bits64 = RAW_ARCH.contains("64");
        if (arm) {
            return bits64 ? "arm64" : "arm32";
        }
        return bits64 ? "x86_64" : "x86";
    }
}
