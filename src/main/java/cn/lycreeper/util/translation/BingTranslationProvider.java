package cn.lycreeper.util.translation;

import cn.lycreeper.net.Http;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 使用 Bing 网页翻译接口的 {@link TranslationProvider}。
 *
 * <p>这里调用的是无需 API Key 的公开页面接口，适合个人启动器，但没有 SLA，
 * 页面结构或 token 规则可能随时变化。正式发布时建议替换为百度翻译或腾讯云
 * 机器翻译等有官方协议的实现；{@link BatchTranslationService} 和缓存层无需改动。</p>
 *
 * <p>会话 token 默认缓存 45 分钟。请求失败时会丢弃当前会话并重新获取一次，
 * 以处理 token 过期或页面刷新。</p>
 */
public final class BingTranslationProvider implements TranslationProvider {

    private static final String PAGE_URL = "https://cn.bing.com/translator";
    private static final String TRANSLATE_URL =
            "https://cn.bing.com/ttranslatev3?isVertical=1&&IG=%s&IID=%s";
    private static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final long SESSION_TTL_MILLIS = 45 * 60 * 1000L;

    private static final Pattern PARAMS_PATTERN = Pattern.compile(
            "params_AbusePreventionHelper\\s*=\\s*\\[\\s*(\\d+)\\s*,\\s*\"([^\"]+)\"");
    private static final Pattern IG_PATTERN = Pattern.compile("IG:\"([^\"]+)\"");
    private static final Pattern IID_PATTERN = Pattern.compile("data-iid=\"([^\"]+)\"");

    private final Object sessionLock = new Object();
    private volatile Session session;

    @Override
    public String translate(String text) throws IOException {
        Session current = session();
        try {
            return request(current, text);
        } catch (IOException first) {
            // 只让失败的那次会话失效；并发请求可能已经换上了新 token。
            invalidate(current);
            return request(session(), text);
        }
    }

    private void invalidate(Session failed) {
        synchronized (sessionLock) {
            if (session == failed) {
                session = null;
            }
        }
    }

    private Session session() throws IOException {
        Session current = session;
        if (isFresh(current)) {
            return current;
        }
        synchronized (sessionLock) {
            current = session;
            if (isFresh(current)) {
                return current;
            }
            current = loadSession();
            session = current;
            return current;
        }
    }

    private static boolean isFresh(Session candidate) {
        return candidate != null
                && System.currentTimeMillis() - candidate.createdAt() < SESSION_TTL_MILLIS;
    }

    private static Session loadSession() throws IOException {
        String html = Http.getString(PAGE_URL, TIMEOUT, BROWSER_UA);
        Matcher params = PARAMS_PATTERN.matcher(html);
        Matcher ig = IG_PATTERN.matcher(html);
        if (!params.find() || !ig.find()) {
            throw new IOException("Bing 翻译页面结构已变化");
        }
        Matcher iid = IID_PATTERN.matcher(html);
        String iidValue = iid.find() ? iid.group(1) : "translator.5023";
        return new Session(params.group(1), params.group(2), ig.group(1), iidValue,
                System.currentTimeMillis());
    }

    private static String request(Session session, String text) throws IOException {
        String form = "fromLang=en"
                + "&text=" + encode(text)
                + "&to=zh-Hans"
                + "&token=" + encode(session.token())
                + "&key=" + encode(session.key());
        String url = String.format(TRANSLATE_URL, session.ig(), session.iid());
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(TIMEOUT)
                .header("User-Agent", BROWSER_UA)
                .header("Referer", PAGE_URL)
                .header("Origin", "https://cn.bing.com")
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = Http.client().send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Bing 翻译请求被中断", e);
        }
        if (response.statusCode() != 200 || response.body() == null
                || response.body().isBlank()) {
            throw new IOException("Bing 翻译请求失败: HTTP " + response.statusCode());
        }
        try {
            JsonArray array = JsonParser.parseString(response.body()).getAsJsonArray();
            String translated = array.get(0).getAsJsonObject()
                    .getAsJsonArray("translations")
                    .get(0).getAsJsonObject()
                    .get("text").getAsString();
            if (translated.isBlank()) {
                throw new IOException("Bing 翻译结果为空");
            }
            return translated;
        } catch (RuntimeException e) {
            throw new IOException("Bing 翻译响应格式异常", e);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private record Session(String key, String token, String ig, String iid, long createdAt) {
    }
}
