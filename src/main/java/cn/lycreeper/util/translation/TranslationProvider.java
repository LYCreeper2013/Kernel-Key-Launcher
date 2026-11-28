package cn.lycreeper.util.translation;

import java.io.IOException;

/**
 * 机器翻译服务的最小抽象，换实现不用改缓存、分批和 UI。
 */
@FunctionalInterface
public interface TranslationProvider {

    /**
     * 把一段英文翻译成简体中文。
     *
     * @throws IOException 网络错误或返回内容不可用时抛出
     */
    String translate(String text) throws IOException;
}
