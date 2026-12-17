package com.agentguard.risk;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 敏感信息（PII）检测与脱敏。
 *
 * <p>用于两处：
 * <ul>
 *     <li>请求侧：Agent 把身份证号、手机号传进来时做风险识别</li>
 *     <li>响应侧：资源标记了 piiMasking 时，网关在返回给 Agent 之前把敏感字段打码</li>
 * </ul>
 */
public final class PiiDetector {

    private static final Pattern PHONE = Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)");
    private static final Pattern ID_CARD = Pattern.compile("(?<!\\d)\\d{17}[\\dXx](?!\\d)");
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern BANK_CARD = Pattern.compile("(?<!\\d)\\d{16,19}(?!\\d)");

    private PiiDetector() {
    }

    public static boolean contains(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        return PHONE.matcher(text).find()
                || ID_CARD.matcher(text).find()
                || EMAIL.matcher(text).find()
                || BANK_CARD.matcher(text).find();
    }

    /** 保留可辨识的前后缀，中间打码 */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = replace(ID_CARD, text, m -> m.group().substring(0, 6) + "********" + m.group().substring(14));
        result = replace(BANK_CARD, result, m -> m.group().substring(0, 4) + "****" + m.group().substring(m.group().length() - 4));
        result = replace(PHONE, result, m -> m.group().substring(0, 3) + "****" + m.group().substring(7));
        result = replace(EMAIL, result, m -> {
            String value = m.group();
            int at = value.indexOf('@');
            return value.charAt(0) + "***" + value.substring(at);
        });
        return result;
    }

    private static String replace(Pattern pattern, String input, java.util.function.Function<Matcher, String> mapper) {
        Matcher matcher = pattern.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(sb, Matcher.quoteReplacement(mapper.apply(matcher)));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
}
