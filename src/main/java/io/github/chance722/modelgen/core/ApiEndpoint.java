package io.github.chance722.modelgen.core;

import java.lang.reflect.Type;
import java.util.List;

/**
 * 一个 HTTP 端点的抽象表示，由 {@link EndpointCollector} 采集、core 生成层消费。
 *
 * <p>类型用 {@link java.lang.reflect.Type}（已解析泛型，如 {@code List<Foo>}、{@code Map<String, Foo>}），
 * 由 Spring 反射层解析后传入；core 本身只依赖 JDK 反射类型，不依赖 Spring。
 */
public final class ApiEndpoint {

    private final String method;          // HTTP 方法，如 GET/POST（大写）
    private final String uri;             // 完整路径，如 /api/chat/sessions，路径变量保留 {xxx}
    private final String description;     // 接口说明，用于生成的注释
    private final String requestBodyName; // @RequestBody 参数名，可为 null
    private final Type requestBodyType;   // @RequestBody 参数类型（已解析泛型），可为 null
    private final List<ApiParam> params;  // @RequestParam / @PathVariable 参数
    private final Type responseType;      // 解包后的响应类型，可为 null（void/SSE 等）
    private final boolean hasResponse;    // 是否有 res 文件（SSE / void 为 false）
    private final String source;          // 来源，形如 "ChatController#sendMessage"，用于日志/注释

    public ApiEndpoint(String method, String uri, String description,
                       String requestBodyName, Type requestBodyType,
                       List<ApiParam> params, Type responseType,
                       boolean hasResponse, String source) {
        this.method = method;
        this.uri = uri;
        this.description = description == null ? "" : description;
        this.requestBodyName = requestBodyName;
        this.requestBodyType = requestBodyType;
        this.params = params == null ? List.of() : List.copyOf(params);
        this.responseType = responseType;
        this.hasResponse = hasResponse;
        this.source = source == null ? "" : source;
    }

    public String method() {
        return method;
    }

    public String uri() {
        return uri;
    }

    public String description() {
        return description;
    }

    public String requestBodyName() {
        return requestBodyName;
    }

    public Type requestBodyType() {
        return requestBodyType;
    }

    public List<ApiParam> params() {
        return params;
    }

    public Type responseType() {
        return responseType;
    }

    public boolean hasResponse() {
        return hasResponse;
    }

    public String source() {
        return source;
    }

    @Override
    public String toString() {
        return method + " " + uri + " (" + source + ")";
    }
}
