package io.github.chance722.modelgen.core;

import java.lang.reflect.Type;

/**
 * 请求参数（query 参数、restful 路径变量、header、cookie），并入请求类型。
 *
 * <p>header/cookie 参数（{@link Kind#HEADER}/{@link Kind#COOKIE}）只进 req 类型；
 * header 发送时用 {@link #headerName()}（注解值，如 {@code X-Trace-Id}），cookie 由浏览器自动携带、不产出调用。
 */
public final class ApiParam {

    /** 参数位置。 */
    public enum Kind { QUERY, PATH, HEADER, COOKIE }

    private final String name;          // 参数名（TS 字段名）
    private final String headerName;    // header/cookie 的发送名（注解值），其他位置为 null
    private final Type type;            // 参数类型（已解析泛型）
    private final boolean required;     // @RequestParam/@RequestHeader/@CookieValue required，或 @PathVariable（必填）
    private final Kind kind;            // 参数位置

    /** 兼容旧构造器：pathVariable 决定 PATH/QUERY，headerName 为 null。 */
    public ApiParam(String name, Type type, boolean required, boolean pathVariable) {
        this(name, null, type, required, pathVariable ? Kind.PATH : Kind.QUERY);
    }

    public ApiParam(String name, String headerName, Type type, boolean required, Kind kind) {
        this.name = name;
        this.headerName = headerName;
        this.type = type;
        this.required = required;
        this.kind = kind;
    }

    public String name() {
        return name;
    }

    /** header/cookie 的发送名（注解值）；QUERY/PATH 为 null。 */
    public String headerName() {
        return headerName;
    }

    public Type type() {
        return type;
    }

    public boolean required() {
        return required;
    }

    public Kind kind() {
        return kind;
    }

    public boolean pathVariable() {
        return kind == Kind.PATH;
    }
}
