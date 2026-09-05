package io.github.chance722.modelgen.core;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 字符串安全化工具：
 * toSafeString / sanitizeApiUri / sanitizeFileName / getUriRestfulInfo / httpMethods / prettierConfig。
 *
 * <p>命名规则（toSafeString）：
 * <ol>
 *   <li>非字母数字字符替换为空格（首字符非字母也替换）</li>
 *   <li>{@code _x} → {@code X}（snake_case 转驼峰）</li>
 *   <li>数字/{@code $} 后接字母 → 大写</li>
 *   <li>空格后首字母大写、去空格</li>
 *   <li>整体 {@code upperFirst}</li>
 * </ol>
 */
public final class ToSafeString {

    private ToSafeString() {
    }

    /**
     * 支持的 HTTP 方法集合。
     */
    public static final List<String> HTTP_METHODS = List.of(
            "GET", "POST", "HEAD", "PUT", "DELETE", "CONNECT", "OPTIONS", "TRACE", "PATCH");

    /**
     * 生成 TS 的格式化常量（对齐 Prettier 默认风格）。
     */
    public static final String PRETTIER_INDENT = "  ";
    public static final boolean PRETTIER_SEMI = false;
    public static final boolean PRETTIER_SINGLE_QUOTE = true;
    public static final boolean PRETTIER_TRAILING_COMMA = false;
    public static final int PRETTIER_PRINT_WIDTH = 100;

    /**
     * sanitizeApiUri：移除引号、{@code ${}、反斜杠 u 等潜在注入字符。
     */
    public static String sanitizeApiUri(String uri) {
        if (uri == null || uri.isEmpty()) {
            return "/";
        }
        return uri.replace("'", "")
                .replace("\"", "")
                .replace("`", "")
                .replace("${", "")
                .replace("\\" + "u", "");
    }

    /**
     * sanitizeFileName：去路径分隔符与 Windows 非法字符，防路径遍历；空则回退 untitled。
     */
    public static String sanitizeFileName(String fileName) {
        if (fileName == null) {
            return "untitled";
        }
        String sanitized = fileName.replaceAll("[\\\\/]", "")
                .replace("\0", "")
                .replaceAll("[<>:\"|?*]", "");
        if (sanitized.isEmpty()) {
            return "untitled";
        }
        return sanitized;
    }

    /**
     * getUriRestfulInfo：把 {@code {xxx}} 转成 {@code ${req.xxx}} 模板串，
     * 并返回占位参数名。
     *
     * @return 数组首元素为模板 URL，其余为 restful 占位参数名；无占位时只含原串
     */
    public static String[] getUriRestfulInfo(String uri) {
        if (uri == null) {
            return new String[]{""};
        }
        Matcher matcher = RESTFUL_PATTERN.matcher(uri);
        List<String> props = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            sb.append(uri, last, matcher.start());
            String name = matcher.group(1);
            props.add(name);
            sb.append("${req.").append(name).append("}");
            last = matcher.end();
        }
        sb.append(uri.substring(last));
        if (props.isEmpty()) {
            return new String[]{uri};
        }
        String[] result = new String[props.size() + 1];
        result[0] = sb.toString();
        for (int i = 0; i < props.size(); i++) {
            result[i + 1] = props.get(i);
        }
        return result;
    }

    private static final Pattern RESTFUL_PATTERN = Pattern.compile("\\{(\\w+)\\}");

    /**
     * toSafeString：非标识符字符替换为空格并驼峰化。
     */
    public static String toSafeString(String string) {
        if (string == null) {
            return "";
        }
        String s = deburr(string);
        // 首字符非字母/下划线/美元，或任意非标识符字符 → 空格
        s = s.replaceAll("(^\\s*[^a-zA-Z_$])|([^a-zA-Z_$0-9])", " ");
        // 前导 _x → _X
        s = Pattern.compile("^_[a-z]").matcher(s).replaceFirst(m -> m.group().toUpperCase());
        // snake_case → camelCase（_x → X）
        s = Pattern.compile("_[a-z]").matcher(s).replaceAll(m -> m.group().substring(1).toUpperCase());
        // 数字/$ 后接字母 → 大写
        s = Pattern.compile("([0-9$]+[a-zA-Z])").matcher(s).replaceAll(m -> m.group().toUpperCase());
        // 空格后首字母大写
        s = Pattern.compile("\\s+([a-zA-Z])").matcher(s).replaceAll(m -> m.group().substring(m.group().length() - 1).toUpperCase());
        // 去剩余空白
        s = s.replaceAll("\\s", "");
        return upperFirst(s);
    }

    /**
     * lodash {@code deburr} 的近似实现：拉丁字符拆 base + 组合标记，去掉组合标记。
     */
    private static String deburr(String string) {
        return Normalizer.normalize(string, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
    }

    /**
     * lodash {@code upperFirst}：仅首字符大写，其余不变。
     */
    private static String upperFirst(String string) {
        if (string == null || string.isEmpty()) {
            return string;
        }
        return Character.toUpperCase(string.charAt(0)) + string.substring(1);
    }
}
