package cn.lycreeper.util;

import cn.lycreeper.core.LauncherPaths;
import cn.lycreeper.util.translation.BatchTranslationService;
import cn.lycreeper.util.translation.BingTranslationProvider;
import cn.lycreeper.util.translation.TranslationCache;
import cn.lycreeper.util.translation.TranslationGlossary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 将 Minecraft.net 的英文版本文章翻译成中文。
 *
 * <p>本类只负责“文章遍历、缓存命中、译文回填”三件事；网络请求、批处理、
 * 术语归一化和缓存落盘分别由 {@code cn.lycreeper.util.translation} 包中的
 * 独立类完成。这样替换翻译提供方时不必改动 UI 或文章模型。</p>
 *
 * <p>翻译结果按原文 SHA-256 缓存在启动器 cache 目录中。文章抓取和翻译都在
 * {@code SwingWorker} 后台线程执行，不会阻塞 EDT。翻译失败时原样返回英文，
 * 不影响杂志页加载。</p>
 *
 * <p>默认使用 Bing 网页翻译接口，因为它无需 API Key、支持长文本，且项目
 * 本身只依赖 JDK HttpClient 和 Gson。若后续用于正式发布，建议换成百度翻译
 * 或腾讯云机器翻译等有 SLA 的官方接口，只需替换
 * {@link BingTranslationProvider}，缓存和 UI 集成都不需要改动。</p>
 */
public final class ArticleTranslationService {

    private static final String CACHE_FILE_NAME = "magazine-translations.json";
    private static final int MAX_BATCH_CHARS = 3000;
    private static final String BATCH_SEPARATOR = "<<<KKMCL_SEP>>>";
    private static final Pattern IDENTIFIER_PATTERN = Pattern.compile("[A-Za-z0-9_.:/-]+");

    private static final TranslationCache CACHE = new TranslationCache(
            LauncherPaths.cacheDir().resolve(CACHE_FILE_NAME));
    private static final BatchTranslationService BATCH_TRANSLATOR = new BatchTranslationService(
            new BingTranslationProvider(), MAX_BATCH_CHARS, 3, BATCH_SEPARATOR);

    private ArticleTranslationService() {
    }

    /**
     * 翻译文章标题、导语和正文。翻译失败时原样返回，不影响杂志页加载。
     */
    public static MinecraftNewsService.Article translate(MinecraftNewsService.Article article) {
        if (article == null) {
            return null;
        }
        try {
            LinkedHashSet<String> requested = collectText(article);
            if (requested.isEmpty()) {
                return article;
            }
            Map<String, String> translations = translateAll(requested);
            if (translations.isEmpty()) {
                return article;
            }
            return applyTranslations(article, translations);
        } catch (RuntimeException e) {
            // 翻译是增强功能：网络、页面结构变化或解析失败时保留英文原文。
            return article;
        }
    }

    private static LinkedHashSet<String> collectText(MinecraftNewsService.Article article) {
        LinkedHashSet<String> requested = new LinkedHashSet<>();
        addIfTranslatable(requested, article.title());
        addIfTranslatable(requested, article.subtitle());
        addIfTranslatable(requested, article.intro());
        List<MinecraftNewsService.Block> blocks = article.blocks();
        if (blocks != null) {
            for (MinecraftNewsService.Block block : blocks) {
                addIfTranslatable(requested, block.text());
            }
        }
        return requested;
    }

    private static Map<String, String> translateAll(Set<String> requested) {
        Map<String, String> translations = new HashMap<>();
        List<String> pending = new ArrayList<>();
        for (String text : requested) {
            String cached = CACHE.get(text);
            if (cached != null && !cached.isBlank()) {
                translations.put(text, TranslationGlossary.normalize(cached));
            } else {
                pending.add(text);
            }
        }
        if (pending.isEmpty()) {
            return translations;
        }

        Map<String, String> fresh = BATCH_TRANSLATOR.translate(pending);
        if (!fresh.isEmpty()) {
            for (Map.Entry<String, String> entry : fresh.entrySet()) {
                CACHE.put(entry.getKey(), entry.getValue());
                translations.put(entry.getKey(), TranslationGlossary.normalize(entry.getValue()));
            }
            CACHE.save();
        }
        return translations;
    }

    private static MinecraftNewsService.Article applyTranslations(
            MinecraftNewsService.Article article,
            Map<String, String> translations) {
        String title = translated(translations, article.title());
        String subtitle = translated(translations, article.subtitle());
        String intro = translated(translations, article.intro());
        List<MinecraftNewsService.Block> blocks = new ArrayList<>();
        if (article.blocks() != null) {
            for (MinecraftNewsService.Block block : article.blocks()) {
                blocks.add(new MinecraftNewsService.Block(
                        block.type(), block.level(), translated(translations, block.text())));
            }
        }

        return new MinecraftNewsService.Article(
                article.versionId(),
                article.versionType(),
                title,
                subtitle,
                article.category(),
                article.published(),
                article.imageUrl(),
                intro,
                List.copyOf(blocks),
                article.url(),
                article.image(),
                true);
    }

    private static String translated(Map<String, String> translations, String text) {
        return text == null ? null : translations.getOrDefault(text, text);
    }

    private static void addIfTranslatable(Set<String> result, String text) {
        if (shouldTranslate(text)) {
            result.add(text);
        }
    }

    /**
     * 避免把纯中文、纯命名空间/代码标识符再次送去翻译。
     */
    private static boolean shouldTranslate(String text) {
        if (text == null) {
            return false;
        }
        String value = text.strip();
        if (value.length() < 2 || containsChinese(value)) {
            return false;
        }
        // minecraft:consumable、minecraft:login_finished 这类标识符保留原文。
        // 注意：不能把所有“由单词和空格组成”的英文句子都当成标识符，
        // 否则 "New Features"、"The Data Pack version..." 会被错误跳过。
        if (!value.contains(" ")
                && IDENTIFIER_PATTERN.matcher(value).matches()
                && (value.indexOf(':') >= 0 || value.indexOf('_') >= 0)) {
            return false;
        }
        return true;
    }

    private static boolean containsChinese(String text) {
        return text.codePoints().anyMatch(codePoint ->
                Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN);
    }
}
