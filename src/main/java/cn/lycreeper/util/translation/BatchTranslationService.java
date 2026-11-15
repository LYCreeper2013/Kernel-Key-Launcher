package cn.lycreeper.util.translation;

import cn.lycreeper.core.Async;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

/**
 * 把文章段落合批后交给 {@link TranslationProvider}，并负责失败降级。
 *
 * <p>短段落用固定分隔符拼成一批，减少请求数；超长段落按句子或空格切分。
 * 当分隔符被翻译服务改写时，自动退回逐段翻译。某一批失败不会影响其它批次，
 * 失败段落会保留英文原文。</p>
 */
public final class BatchTranslationService {

    private final TranslationProvider provider;
    private final int maxBatchChars;
    private final int workerCount;
    private final String separator;

    public BatchTranslationService(TranslationProvider provider,
                                   int maxBatchChars,
                                   int workerCount,
                                   String separator) {
        if (provider == null) {
            throw new IllegalArgumentException("provider 不能为空");
        }
        if (maxBatchChars < 1 || workerCount < 1) {
            throw new IllegalArgumentException("批量大小和线程数必须大于 0");
        }
        if (separator == null || separator.isBlank()) {
            throw new IllegalArgumentException("分隔符不能为空");
        }
        this.provider = provider;
        this.maxBatchChars = maxBatchChars;
        this.workerCount = workerCount;
        this.separator = separator;
    }

    /**
     * 翻译一组不重复的文本。返回结果只包含成功翻译的条目，顺序不稳定；
     * 调用方应按原文查找，不能依赖迭代顺序。
     */
    public Map<String, String> translate(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return Map.of();
        }
        List<List<String>> batches = makeBatches(texts);
        Map<String, String> result = new LinkedHashMap<>();
        if (batches.size() <= 1) {
            for (List<String> batch : batches) {
                result.putAll(translateBatch(batch));
            }
            return result;
        }

        // 文章通常被切成 5~8 批。串行请求需要二十多秒，这里用少量线程并发，
        // 既缩短等待时间，又不会对免费接口造成过大压力。
        ExecutorService executor = Executors.newFixedThreadPool(
                Math.min(workerCount, batches.size()),
                Async.daemonFactory("kkmcl-translator"));
        try {
            List<Future<Map<String, String>>> futures = new ArrayList<>();
            for (List<String> batch : batches) {
                futures.add(executor.submit(() -> translateBatch(batch)));
            }
            for (Future<Map<String, String>> future : futures) {
                try {
                    result.putAll(future.get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (ExecutionException ignored) {
                    // 某一批失败时保留这些段落的英文原文。
                }
            }
        } finally {
            executor.shutdownNow();
        }
        return result;
    }

    private Map<String, String> translateBatch(List<String> group) {
        Map<String, String> result = new LinkedHashMap<>();
        if (group.size() == 1 && group.get(0).length() > maxBatchChars) {
            String translated = translateLongText(group.get(0));
            if (translated != null && !translated.isBlank()) {
                result.put(group.get(0), translated);
            }
            return result;
        }
        try {
            // 用固定分隔符而不是单纯换行：Bing 有时会把连续短行合并，
            // 但实测会原样保留这个分隔符，因此可以稳定还原每一段。
            String input = group.size() == 1
                    ? group.get(0)
                    : String.join("\n" + separator + "\n", group);
            String translated = provider.translate(input);
            String[] lines = translated
                    .replace("\r\n", "\n")
                    .replace('\r', '\n')
                    .split("\\s*" + Pattern.quote(separator) + "\\s*", -1);
            if (lines.length == group.size()) {
                for (int i = 0; i < group.size(); i++) {
                    String value = lines[i].strip();
                    if (!value.isBlank()) {
                        result.put(group.get(i), value);
                    }
                }
                return result;
            }
            // 某些语言/页面版本可能改写分隔符，退回逐段翻译。
            return translateIndividually(group);
        } catch (IOException | RuntimeException e) {
            // 一个批次失败不应该影响其他批次。
            return translateIndividually(group);
        }
    }

    private String translateLongText(String text) {
        List<String> parts = splitLongText(text);
        List<String> translatedParts = new ArrayList<>();
        for (String part : parts) {
            try {
                translatedParts.add(provider.translate(part));
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }
        return translatedParts.isEmpty() ? null : String.join(" ", translatedParts);
    }

    private Map<String, String> translateIndividually(List<String> texts) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String text : texts) {
            if (text.length() > maxBatchChars) {
                String translated = translateLongText(text);
                if (translated != null && !translated.isBlank()) {
                    result.put(text, translated);
                }
                continue;
            }
            try {
                String translated = provider.translate(text);
                if (!translated.isBlank()) {
                    result.put(text, translated.strip());
                }
            } catch (IOException | RuntimeException ignored) {
                // 保留原文，稍后刷新文章时可以再次尝试。
            }
        }
        return result;
    }

    private List<List<String>> makeBatches(List<String> texts) {
        List<List<String>> batches = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentSize = 0;
        for (String text : texts) {
            if (text.length() >= maxBatchChars) {
                if (!current.isEmpty()) {
                    batches.add(current);
                    current = new ArrayList<>();
                    currentSize = 0;
                }
                batches.add(List.of(text));
                continue;
            }
            if (!current.isEmpty() && currentSize + 1 + text.length() > maxBatchChars) {
                batches.add(current);
                current = new ArrayList<>();
                currentSize = 0;
            }
            current.add(text);
            currentSize += (currentSize == 0 ? 0 : 1) + text.length();
        }
        if (!current.isEmpty()) {
            batches.add(current);
        }
        return batches;
    }

    /**
     * 超长段落按句子/空格切开，避免超过翻译接口的单次长度限制。
     */
    private List<String> splitLongText(String text) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + maxBatchChars, text.length());
            if (end < text.length()) {
                int sentence = text.lastIndexOf(". ", end);
                if (sentence > start + 500) {
                    end = sentence + 1;
                } else {
                    int space = text.lastIndexOf(' ', end);
                    if (space > start + 500) {
                        end = space;
                    }
                }
            }
            String part = text.substring(start, end).strip();
            if (!part.isEmpty()) {
                parts.add(part);
            }
            start = end;
        }
        return parts;
    }
}
