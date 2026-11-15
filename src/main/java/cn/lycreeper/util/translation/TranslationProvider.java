package cn.lycreeper.util.translation;

import java.io.IOException;

/**
 * 机器翻译服务的最小抽象。
 *
 * <p>文章翻译逻辑只依赖这个接口，因此以后把 Bing 网页接口替换成百度、腾讯云
 * 等正式 API 时，不需要改动缓存、分批或 UI 代码。</p>
 */
@FunctionalInterface
public interface TranslationProvider {

    /**
     * 把一段英文翻译成简体中文。
     *
     * @throws IOException 网络错误、接口结构变化或返回内容不可用时抛出
     */
    String translate(String text) throws IOException;
}
