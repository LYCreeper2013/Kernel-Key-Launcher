package cn.lycreeper.version;

import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Minecraft 版本号比较。快照号和加载器版本号按数字段、字母段逐段比。
 */
public final class VersionOrder {

    private static final Pattern TOKEN = Pattern.compile("\\d+|[a-zA-Z]+");

    private VersionOrder() {
    }

    /** 升序，旧的返回负数。 */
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
                // 数字段和字母段混着比，数字那边算新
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

    /** 降序，新的在前。 */
    public static final Comparator<String> DESCENDING = (a, b) -> compare(b, a);

    /** 24w14a、1.20-pre1、1.20.2-rc1 这类算快照或预发布。 */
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

    /** 是不是 1.20.1 这种正式版。 */
    public static boolean isReleaseLike(String versionId) {
        return versionId != null && versionId.matches("^1\\.\\d+(\\.\\d+)?$");
    }

    /** 1.20.1 拆成 [20, 1]，分组展示用。 */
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
