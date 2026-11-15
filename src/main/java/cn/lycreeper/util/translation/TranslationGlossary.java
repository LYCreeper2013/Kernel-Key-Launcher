package cn.lycreeper.util.translation;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把机器翻译中常见的 Minecraft 术语统一为 Minecraft Wiki 中文标准译名。
 *
 * <p>规则按声明顺序执行，因此更具体的短语必须放在通用替换之前。字面量规则
 * 会自动转义，正则规则只用于确实需要排除前缀的场景。</p>
 */
public final class TranslationGlossary {

    private static final List<Rule> RULES = List.of(
            literal("矿难愉快", "挖矿愉快"),
            literal("采矿愉快", "挖矿愉快"),
            literal("祝你挖矿愉快", "挖矿愉快"),
            literal("石切机", "切石机"),
            // “石匠”本身是村民职业，只有当前这类“用石匠制作/在石匠中使用”的误译才替换。
            literal("用石匠还可以", "用切石机还可以"),
            literal("石匠还", "切石机还"),
            literal("在石匠中", "在切石机中"),
            literal("石匠中", "切石机中"),
            literal("填充浮冰砖", "浮冰砖"),
            literal("压缩冰砖", "浮冰砖"),
            literal("紧凑冰砖", "浮冰砖"),
            literal("压实冰砖", "浮冰砖"),
            literal("封装冰块", "浮冰砖"),
            literal("实心冰砖", "浮冰砖"),
            literal("填充冰", "浮冰"),
            literal("压缩冰", "浮冰"),
            literal("紧凑冰", "浮冰"),
            literal("压实冰", "浮冰"),
            literal("封装冰", "浮冰"),
            literal("浮冰块", "浮冰"),
            literal("压实的冰砖", "浮冰砖"),
            literal("压实的浮冰砖", "浮冰砖"),
            literal("压实的浮冰", "浮冰"),
            literal("雕刻的浮冰", "錾制浮冰"),
            literal("板式、楼梯式、墙体式", "台阶、楼梯、墙"),
            literal("浮冰砖板", "浮冰砖台阶"),
            literal("冰砖板", "浮冰砖台阶"),
            regex("(?<!浮)冰砖楼梯", "浮冰砖楼梯"),
            regex("(?<!浮)冰砖墙", "浮冰砖墙"),
            regex("(?<!浮)冰砖", "浮冰砖"),
            literal("属于快速滑动硫磺立方体的典型", "属于快速滑动硫磺立方体类型"),
            literal("偏好DXGI呈现", "优先使用 DXGI 呈现"),
            literal("默认设置关闭", "默认关闭"),
            literal("带选项的包", "携带选项的数据包"),
            literal("普通冰块增加环境音效", "普通冰块添加环境音效"),
            literal("横向各方向（东西、北、南）", "水平方向（东、西、北、南）"),
            literal("冒险进展", "进度"),
            literal("冒险进度", "进度"),
            literal("新进展", "新进度"),
            literal("进展", "进度"),
            literal("因果相传", "还掷其身"),
            literal("善有善报", "还掷其身"),
            literal("冻伤者", "冻尸"),
            literal("冻伤虫", "冻尸"),
            literal("霜冻僵尸", "冻尸"),
            literal("Frostbite", "冻尸"),
            literal("点唱机", "唱片机"),
            literal("火石和打火石", "打火石"),
            literal("尖锐滴水石", "滴水石锥"),
            literal("装饰锅", "饰纹陶罐"),
            literal("冰洞", "冰封洞穴"),
            literal("再生效果", "生命恢复效果"),
            literal("凋零效应", "凋零效果"),
            literal("雕纹浮冰", "錾制浮冰"),
            literal("雕花浮冰", "錾制浮冰"),
            literal("雕刻浮冰", "錾制浮冰"),
            literal("凿刻浮冰", "錾制浮冰"),
            literal("凿形", "錾制"),
            literal("怪物现在可以", "生物现在可以"),
            literal("装饰陶罐", "饰纹陶罐"),
            literal("合唱花", "紫颂花"),
            literal("钟乳石块", "钟乳石"),
            literal("设置为虚假", "设置为 false"),
            literal("设为虚假", "设为 false"),
            literal("携携带", "携带"),
            literal("客户端绑定", "客户端方向"),
            literal("服务器绑定", "服务器方向"),
            literal("怪物可以生成", "生物可以生成"),
            literal("怪物发射", "生物发射"),
            literal("minecraft：", "minecraft:"),
            literal("Minecraft：", "Minecraft:")
    );

    private TranslationGlossary() {
    }

    public static String normalize(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String value = text;
        for (Rule rule : RULES) {
            value = rule.apply(value);
        }
        return value;
    }

    private record Rule(Pattern pattern, String replacement) {

        private String apply(String text) {
            return pattern.matcher(text).replaceAll(replacement);
        }
    }

    private static Rule literal(String from, String to) {
        return new Rule(Pattern.compile(Pattern.quote(from)), Matcher.quoteReplacement(to));
    }

    private static Rule regex(String from, String to) {
        return new Rule(Pattern.compile(from), Matcher.quoteReplacement(to));
    }
}
