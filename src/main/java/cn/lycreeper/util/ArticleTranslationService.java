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

/** 把 Minecraft.net 的英文文章翻成中文 */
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

    // 纯中文和代码标识符不用再送去翻译
    private static boolean shouldTranslate(String text) {
        if (text == null) {
            return false;
        }
        String value = text.strip();
        if (value.length() < 2 || containsChinese(value)) {
            return false;
        }
        // minecraft:consumable 这类标识符保持原样
        // 注意：不能把所有“由单词和空格组成”的英文句子都当成标识符，
        // 否则 New Features 这种标题会被误判成标识符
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
