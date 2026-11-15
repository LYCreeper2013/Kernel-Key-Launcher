package cn.lycreeper.version;

import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minecraft 版本号比较。
 *
 * <p>原实现的 {@code compareVersions} 用 {@code split(".")} +
 * {@code Integer.parseInt}，遇到快照号（{@code 24w14a}）或加载器版本号
 * （{@code 1.20.1-forge-47.2.0}）就抛 {@code NumberFormatException}，
 * 然后直接 return —— 于是排序是错的。这里改成按"数字段/字母段"逐段比较。</p>
 */
public final class VersionOrder {

    private static final Pattern TOKEN = Pattern.compile("\\d+|[a-zA-Z]+");

    private VersionOrder() {
    }

    /** 升序：较旧的版本返回负数。 */
    public static int compare(String left, String right) {
        if (left == null && right == null) {
            return 0;
        }
        if (left == null) {
            return -1;
        }
        if (right == null) {
            return 1;
        }
        var leftTokens = tokenize(left);
        var rightTokens = tokenize(right);
        int count = Math.min(leftTokens.size(), rightTokens.size());
        for (int i = 0; i < count; i++) {
            String a = leftTokens.get(i);
            String b = rightTokens.get(i);
            int result;
            boolean aNumeric = Character.isDigit(a.charAt(0));
            boolean bNumeric = Character.isDigit(b.charAt(0));
            if (aNumeric && bNumeric) {
                result = Long.compare(Long.parseLong(a), Long.parseLong(b));
            } else if (aNumeric != bNumeric) {
                // 正式版（纯数字开头，但整段可能是 "1" 这种数字）与快照（数字+w）
                // 这类混合情况：数字段视为更新
                result = aNumeric ? 1 : -1;
            } else {
                result = a.compareToIgnoreCase(b);
            }
            if (result != 0) {
                return result;
            }
        }
        return Integer.compare(leftTokens.size(), rightTokens.size());
    }

    /** 降序（新的在前）。 */
    public static final Comparator<String> DESCENDING = (a, b) -> compare(b, a);

    /** 形如 {@code 24w14a} / {@code 1.20-pre1} / {@code 1.20.2-rc1} 视为快照/预发布。 */
    public static boolean isSnapshot(String versionId) {
        if (versionId == null) {
            return false;
        }
        String lower = versionId.toLowerCase(Locale.ROOT);
        return lower.matches("^\\d{2}w\\d{2}[a-z]$")
                || lower.contains("-pre")
                || lower.contains("-rc")
                || lower.contains("snapshot")
                || lower.startsWith("b1.")
                || lower.startsWith("a1.");
    }

    /** 像正式版（{@code 1.20.1}）还是旧版（{@code 1.7.10}）。 */
    public static boolean isReleaseLike(String versionId) {
        return versionId != null && versionId.matches("^1\\.\\d+(\\.\\d+)?$");
    }

    /** {@code 1.20.1} → 1201 这样的比较键，仅用于分组展示。 */
    public static int[] numericParts(String versionId) {
        if (versionId == null) {
            return new int[0];
        }
        Matcher matcher = Pattern.compile("^1\\.(\\d+)(?:\\.(\\d+))?").matcher(versionId);
        if (!matcher.find()) {
            return new int[0];
        }
        int minor = Integer.parseInt(matcher.group(1));
        int patch = matcher.group(2) == null ? 0 : Integer.parseInt(matcher.group(2));
        return new int[]{minor, patch};
    }

    private static java.util.List<String> tokenize(String value) {
        var tokens = new java.util.ArrayList<String>();
        Matcher matcher = TOKEN.matcher(value);
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        if (tokens.isEmpty()) {
            tokens.add(value);
        }
        return tokens;
    }
}
