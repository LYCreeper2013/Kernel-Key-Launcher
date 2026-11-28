package cn.lycreeper.util;

import cn.lycreeper.net.Http;
import cn.lycreeper.version.VersionManifest;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从 Minecraft.net 抓最新正式版的更新文章 */
public final class MinecraftNewsService {

    private static final String ARTICLE_BASE =
            "https://www.minecraft.net/zh-hans/article/minecraft-";
    /**
     * minecraft.net 对非浏览器 UA 会直接挂起连接而不是返回 403，
     * 所以文章和头图请求必须使用常见浏览器 UA。
     */
    private static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";
    private static final long CACHE_MILLIS = 5 * 60 * 1000L;
    /** 找文章时最多试几个版本号，免得一路试到几年前的版本 */
    private static final int MAX_ARTICLE_CANDIDATES = 6;
    private static final Object CACHE_LOCK = new Object();

    private static final Pattern META_PATTERN =
            Pattern.compile("(?is)<meta\\b[^>]*>");
    private static final Pattern DIV_TAG_PATTERN =
            Pattern.compile("(?is)<div\\b[^>]*>|</div\\s*>");
    private static final Pattern PARAGRAPH_PATTERN =
            Pattern.compile("(?is)<p\\b[^>]*>(.*?)</p>");
    private static final Pattern BLOCK_PATTERN =
            Pattern.compile("(?is)<(h[1-4]|p|li|blockquote|figcaption)\\b[^>]*>(.*?)</\\1>");
    private static final Pattern ENTITY_PATTERN =
            Pattern.compile("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);");

    private static volatile CachedArticle cache;

    private MinecraftNewsService() {
    }

    /** 文章正文中的一个段落块。 */
    public enum BlockType {
        HEADING,
        PARAGRAPH,
        BULLET
    }

    /** 完整正文里的一个块；level 仅对标题有意义。 */
    public record Block(BlockType type, int level, String text) {
    }

    /** 一次抓取的结果。image 可能为 null（例如头图加载失败）。 */
    public record Article(String versionId,
                          String versionType,
                          String title,
                          String subtitle,
                          String category,
                          String published,
                          String imageUrl,
                          String intro,
                          List<Block> blocks,
                          String url,
                          BufferedImage image,
                          boolean translated) {
    }

    /**
     * 获取最新正式版的更新文章。
     *
     * @param force true 表示忽略 5 分钟缓存，强制重新请求
     */
    public static Article fetchLatest(boolean force) throws IOException {
        CachedArticle cached = cache;
        if (!force && cached != null
                && System.currentTimeMillis() - cached.time < CACHE_MILLIS) {
            return cached.article;
        }

        synchronized (CACHE_LOCK) {
            cached = cache;
            if (!force && cached != null
                    && System.currentTimeMillis() - cached.time < CACHE_MILLIS) {
                return cached.article;
            }
            Article article = loadLatest();
            cache = new CachedArticle(article, System.currentTimeMillis());
            return article;
        }
    }

    public static void clearCache() {
        cache = null;
    }

    private static Article loadLatest() throws IOException {
        VersionManifest.Snapshot manifest = VersionManifest.fetch();

        // 优先最新正式版；但正式版不一定有对应文章（比如 26.3 就没有），
        // 所以往后逐个尝试：正式版 → 快照 → 更早的正式版，取第一个拿得到的。
        List<String> candidates = new ArrayList<>();
        addCandidate(candidates, manifest.latestRelease());
        addCandidate(candidates, manifest.latestSnapshot());
        for (VersionManifest.ManifestVersion version : manifest.versions()) {
            if (candidates.size() >= MAX_ARTICLE_CANDIDATES) {
                break;
            }
            if (version.isRelease()) {
                addCandidate(candidates, version.id());
            }
        }
        if (candidates.isEmpty()) {
            throw new IOException("Mojang 版本清单中没有可用的版本号");
        }

        IOException failure = null;
        for (String versionId : candidates) {
            try {
                return loadArticle(versionId);
            } catch (IOException e) {
                // 这篇没有就试下一个
                failure = e;
            }
        }
        throw new IOException("找不到能打开的更新文章，最后试的是 "
                + candidates.get(candidates.size() - 1)
                + (failure == null ? "" : "（" + failure.getMessage() + "）"), failure);
    }

    private static void addCandidate(List<String> candidates, String versionId) {
        if (versionId != null && !versionId.isBlank() && !candidates.contains(versionId)) {
            candidates.add(versionId);
        }
    }

    private static Article loadArticle(String versionId) throws IOException {
        String url = articleUrl(versionId);
        String html;
        try {
            html = Http.getString(url, Duration.ofSeconds(30), BROWSER_UA);
        } catch (IOException e) {
            throw new IOException("无法获取 " + versionId + " 的更新文章（" + e.getMessage() + "）", e);
        }

        Map<String, String> meta = parseMeta(html);
        String title = clean(meta.getOrDefault("og:title", ""));
        if (title.isBlank()) {
            title = "Minecraft " + versionId;
        }
        String description = clean(meta.getOrDefault("og:description", ""));
        String published = formatDate(meta.getOrDefault("article:published_time", ""));
        String imageUrl = absoluteImageUrl(meta.getOrDefault("og:image", ""));

        String body = extractRichText(html);
        String introPart = body;
        int firstH2 = indexOfIgnoreCase(body, "<h2");
        if (firstH2 > 0) {
            introPart = body.substring(0, firstH2);
        }

        List<String> introParagraphs = extractParagraphs(introPart, 2);
        String intro = String.join("\n\n", introParagraphs);
        if (intro.isBlank() && !description.isBlank() && !description.equals(title)) {
            intro = description;
        }

        List<Block> blocks = extractBlocks(body);
        String subtitle = clean(extractByClass(html, "MC_articleHeroA_header_subheadline"));
        if (subtitle.isBlank()) {
            subtitle = description;
        }
        subtitle = localizeSubtitle(subtitle);

        String category = clean(extractByClass(html, "MC_articleHeroA_category"));
        category = localizeCategory(category);

        BufferedImage image = loadImage(imageUrl);

        return new Article(versionId, versionType(versionId), title, subtitle, category,
                published, imageUrl, intro, List.copyOf(blocks), url, image, false);
    }

    /** 把 26.4-snapshot-5 转成文章地址里的 26-4-snapshot-5。 */
    static String articleSlug(String versionId) {
        return versionId.toLowerCase(Locale.ROOT)
                .replace('.', '-')
                .replace(' ', '-');
    }

    private static String articleUrl(String versionId) {
        // 正式版文章地址带 java-edition：minecraft-java-edition-26-3
        // 快照则是 minecraft-26-4-pre-2，两者前缀不同
        String slug = articleSlug(versionId);
        boolean snapshot = "快照".equals(versionType(versionId));
        return ARTICLE_BASE + (snapshot ? "" : "java-edition-") + slug;
    }

    private static String versionType(String versionId) {
        String lower = versionId.toLowerCase(Locale.ROOT);
        return lower.contains("snapshot") || lower.contains("pre") || lower.contains("rc")
                ? "快照" : "正式版";
    }

    private static Map<String, String> parseMeta(String html) {
        Map<String, String> result = new LinkedHashMap<>();
        Matcher matcher = META_PATTERN.matcher(html);
        while (matcher.find()) {
            String tag = matcher.group();
            String property = attr(tag, "property");
            if (property == null || property.isBlank()) {
                property = attr(tag, "name");
            }
            String content = attr(tag, "content");
            if (property != null && content != null) {
                result.put(property.toLowerCase(Locale.ROOT), decodeEntities(content));
            }
        }
        return result;
    }

    private static String attr(String tag, String name) {
        Pattern pattern = Pattern.compile("(?is)(?:^|\\s)" + Pattern.quote(name)
                + "\\s*=\\s*(['\"])(.*?)\\1");
        Matcher matcher = pattern.matcher(tag);
        return matcher.find() ? matcher.group(2) : null;
    }

    /** 截取文章正文容器 <div class="MC_Link_Style_RichText">... 的内部 HTML。 */
    private static String extractRichText(String html) {
        int marker = html.indexOf("MC_Link_Style_RichText");
        if (marker < 0) {
            return "";
        }
        int openEnd = html.indexOf('>', marker);
        if (openEnd < 0) {
            return "";
        }
        int end = findMatchingDivEnd(html, openEnd + 1);
        return end > openEnd ? html.substring(openEnd + 1, end) : "";
    }

    private static int findMatchingDivEnd(String html, int from) {
        Matcher matcher = DIV_TAG_PATTERN.matcher(html);
        matcher.region(Math.max(0, from), html.length());
        int depth = 1;
        while (matcher.find()) {
            String tag = matcher.group();
            if (tag.endsWith("/>")) {
                continue;
            }
            if (tag.startsWith("</")) {
                depth--;
                if (depth == 0) {
                    return matcher.start();
                }
            } else {
                depth++;
            }
        }
        return html.length();
    }

    private static List<String> extractParagraphs(String html, int limit) {
        List<String> result = new ArrayList<>();
        Matcher matcher = PARAGRAPH_PATTERN.matcher(html);
        while (matcher.find() && result.size() < limit) {
            String text = clean(matcher.group(1));
            if (!text.isBlank()) {
                result.add(text);
            }
        }
        return result;
    }

    /** 按文档顺序取正文块，标题、段落、列表都保留 */
    private static List<Block> extractBlocks(String body) {
        List<Block> result = new ArrayList<>();
        Matcher matcher = BLOCK_PATTERN.matcher(body);
        while (matcher.find()) {
            String tag = matcher.group(1).toLowerCase(Locale.ROOT);
            String text = clean(matcher.group(2));
            if (text.isBlank()) {
                continue;
            }
            if (tag.startsWith("h")) {
                int level;
                try {
                    level = Integer.parseInt(tag.substring(1));
                } catch (NumberFormatException e) {
                    level = 2;
                }
                result.add(new Block(BlockType.HEADING, level, text));
            } else if ("li".equals(tag)) {
                result.add(new Block(BlockType.BULLET, 0, text));
            } else {
                result.add(new Block(BlockType.PARAGRAPH, 0, text));
            }
        }
        return result;
    }

    private static String extractByClass(String html, String className) {
        Pattern pattern = Pattern.compile("(?is)<(p|div)\\b[^>]*class\\s*=\\s*['\"][^'\"]*"
                + Pattern.quote(className) + "[^'\"]*['\"][^>]*>(.*?)</\\1>");
        Matcher matcher = pattern.matcher(html);
        return matcher.find() ? clean(matcher.group(2)) : "";
    }

    private static String clean(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String text = html
                .replaceAll("(?is)<br\\s*/?>", "\n")
                .replaceAll("(?is)</p\\s*>", "\n")
                .replaceAll("(?is)<[^>]+>", " ");
        text = decodeEntities(text);
        return text.replace('\u00A0', ' ')
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String decodeEntities(String text) {
        if (text == null || text.indexOf('&') < 0) {
            return text == null ? "" : text;
        }
        Matcher matcher = ENTITY_PATTERN.matcher(text);
        StringBuilder result = new StringBuilder(text.length());
        int last = 0;
        while (matcher.find()) {
            result.append(text, last, matcher.start());
            last = matcher.end();
            String entity = matcher.group(1);
            switch (entity.toLowerCase(Locale.ROOT)) {
                case "amp" -> result.append('&');
                case "lt" -> result.append('<');
                case "gt" -> result.append('>');
                case "quot" -> result.append('"');
                case "apos" -> result.append('\'');
                case "nbsp" -> result.append(' ');
                case "hellip" -> result.append('…');
                case "mdash" -> result.append('—');
                case "ndash" -> result.append('–');
                case "rsquo" -> result.append('’');
                case "lsquo" -> result.append('‘');
                case "ldquo" -> result.append('“');
                case "rdquo" -> result.append('”');
                default -> {
                    try {
                        int codePoint;
                        if (entity.startsWith("#x") || entity.startsWith("#X")) {
                            codePoint = Integer.parseInt(entity.substring(2), 16);
                        } else if (entity.startsWith("#")) {
                            codePoint = Integer.parseInt(entity.substring(1));
                        } else {
                            result.append(matcher.group());
                            continue;
                        }
                        result.appendCodePoint(codePoint);
                    } catch (RuntimeException e) {
                        result.append(matcher.group());
                    }
                }
            }
        }
        result.append(text, last, text.length());
        return result.toString();
    }

    private static String absoluteImageUrl(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        if (url.startsWith("//")) {
            return "https:" + url;
        }
        if (url.startsWith("/")) {
            return "https://www.minecraft.net" + url;
        }
        return url;
    }

    private static String formatDate(String iso) {
        if (iso == null || iso.isBlank()) {
            return "";
        }
        try {
            return OffsetDateTime.parse(iso)
                    .atZoneSameInstant(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("yyyy年M月d日"));
        } catch (RuntimeException e) {
            return iso;
        }
    }

    private static String localizeSubtitle(String subtitle) {
        if (subtitle == null) {
            return "";
        }
        String lower = subtitle.toLowerCase(Locale.ROOT);
        if (lower.contains("snapshot")) {
            return "Minecraft Java 版快照";
        }
        if (lower.contains("release")) {
            return "Minecraft Java 版正式版";
        }
        return subtitle;
    }

    private static String localizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return "新闻";
        }
        if ("news".equalsIgnoreCase(category)) {
            return "新闻";
        }
        return category;
    }

    private static BufferedImage loadImage(String imageUrl) {
        if (imageUrl == null || imageUrl.isBlank()) {
            return null;
        }
        try {
            byte[] bytes = Http.getBytes(imageUrl, Duration.ofSeconds(30), BROWSER_UA);
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static int indexOfIgnoreCase(String text, String needle) {
        return text.toLowerCase(Locale.ROOT).indexOf(needle.toLowerCase(Locale.ROOT));
    }

    private record CachedArticle(Article article, long time) {
    }
}
