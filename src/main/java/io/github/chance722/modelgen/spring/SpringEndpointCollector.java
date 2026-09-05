package io.github.chance722.modelgen.spring;

import io.github.chance722.modelgen.core.ApiEndpoint;
import io.github.chance722.modelgen.core.ApiParam;
import io.github.chance722.modelgen.core.EndpointCollector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.GenericTypeResolver;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.condition.PathPatternsRequestCondition;
import org.springframework.web.servlet.mvc.condition.PatternsRequestCondition;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Spring 采集器：注入 {@link RequestMappingHandlerMapping} 扫 {@code @RestController}，
 * 把每个端点转成 core 的 {@link ApiEndpoint}。
 *
 * <p>过滤规则：
 * <ul>
 *   <li>只扫 {@code @RestController}（页面/视图 {@code @Controller} 不采集）</li>
 *   <li>{@code include-packages} 配置后只扫匹配包前缀</li>
 *   <li>{@code exclude-uris} 前缀匹配排除（默认 {@code /error}）</li>
 *   <li>SSE 端点（{@code SseEmitter}）标记为无响应类型</li>
 * </ul>
 */
public class SpringEndpointCollector implements EndpointCollector {

    private static final Logger log = LoggerFactory.getLogger(SpringEndpointCollector.class);

    private final RequestMappingHandlerMapping mapping;
    private final ModelgenProperties props;
    private JavadocIndex javadocIndex; // 懒加载：仅当源码目录存在且需要注释时才解析

    public SpringEndpointCollector(RequestMappingHandlerMapping mapping, ModelgenProperties props) {
        this.mapping = mapping;
        this.props = props;
    }

    /** 注释来源：源码 Javadoc 解析（懒加载，source-root 缺省自动探测 src/main/java）。 */
    private JavadocIndex javadocIndex() {
        JavadocIndex local = javadocIndex;
        if (local == null) {
            synchronized (this) {
                local = javadocIndex;
                if (local == null) {
                    local = new JavadocIndex(resolveSourceRoot());
                    javadocIndex = local;
                }
            }
        }
        return local;
    }

    private Path resolveSourceRoot() {
        Path cwd = Path.of("").toAbsolutePath();
        String configured = props.getSourceRoot();
        if (configured != null && !configured.isBlank()) {
            Path p = Path.of(configured);
            return p.isAbsolute() ? p.normalize() : cwd.resolve(p).normalize();
        }
        Path auto = cwd.resolve("src/main/java");
        return Files.isDirectory(auto) ? auto : null;
    }

    @Override
    public List<ApiEndpoint> collect() {
        List<ApiEndpoint> endpoints = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mapping.getHandlerMethods().entrySet()) {
            try {
                ApiEndpoint endpoint = toEndpoint(entry.getKey(), entry.getValue());
                if (endpoint != null) {
                    endpoints.add(endpoint);
                }
            } catch (Exception ex) {
                log.warn("[modelgen] endpoint collection failed {}: {}", entry.getValue(), ex.toString());
            }
        }
        return endpoints;
    }

    private ApiEndpoint toEndpoint(RequestMappingInfo info, HandlerMethod handler) {
        Class<?> beanType = handler.getBeanType();
        // 只扫 @RestController
        if (!beanType.isAnnotationPresent(RestController.class)) {
            return null;
        }
        if (!included(beanType)) {
            return null;
        }
        String path = firstPattern(info);
        if (path == null) {
            return null;
        }
        if (excluded(path)) {
            return null;
        }

        String method = firstMethod(info);
        // 注释优先级：@Operation/@ApiOperation → 源码 Javadoc → source（ChatController#method）
        String description = descriptionOf(handler.getMethod());
        if (description.isEmpty()) {
            description = javadocIndex().comment(beanType.getSimpleName(), handler.getMethod().getName());
        }
        if (description.isEmpty()) {
            description = beanType.getSimpleName() + "#" + handler.getMethod().getName();
        }

        // 参数：@RequestBody + @RequestParam / @PathVariable / @RequestHeader / @CookieValue
        String bodyName = null;
        Type bodyType = null;
        List<ApiParam> params = new ArrayList<>();
        for (MethodParameter mp : handler.getMethodParameters()) {
            if (mp.hasParameterAnnotation(RequestBody.class)) {
                bodyName = paramName(mp, "");
                bodyType = resolveParamType(mp, beanType);
            } else if (mp.hasParameterAnnotation(RequestParam.class)) {
                RequestParam rp = mp.getParameterAnnotation(RequestParam.class);
                params.add(new ApiParam(paramName(mp, rp.value()), resolveParamType(mp, beanType), rp.required(), false));
            } else if (mp.hasParameterAnnotation(PathVariable.class)) {
                PathVariable pv = mp.getParameterAnnotation(PathVariable.class);
                params.add(new ApiParam(paramName(mp, pv.value()), resolveParamType(mp, beanType), true, true));
            } else if (mp.hasParameterAnnotation(RequestHeader.class)) {
                // 跳过 Map / HttpHeaders 整包采集（用户不采集整包形式）
                if (!Map.class.isAssignableFrom(mp.getParameterType())) {
                    RequestHeader rh = mp.getParameterAnnotation(RequestHeader.class);
                    params.add(new ApiParam(paramName(mp, ""), headerSendName(mp, rh.value()),
                            resolveParamType(mp, beanType), rh.required(), ApiParam.Kind.HEADER));
                }
            } else if (mp.hasParameterAnnotation(CookieValue.class)) {
                if (!Map.class.isAssignableFrom(mp.getParameterType())) {
                    CookieValue cv = mp.getParameterAnnotation(CookieValue.class);
                    params.add(new ApiParam(paramName(mp, ""), headerSendName(mp, cv.value()),
                            resolveParamType(mp, beanType), cv.required(), ApiParam.Kind.COOKIE));
                }
            }
        }

        // 响应：解包 ResponseEntity / Mono / CompletableFuture 等包裹
        Type rawReturn = GenericTypeResolver.resolveType(handler.getMethod().getGenericReturnType(), beanType);
        Type response = unwrap(rawReturn);
        boolean hasResponse = !isVoidLike(response) && !isSseLike(response);
        if (!hasResponse) {
            response = null;
        }

        return new ApiEndpoint(
                method, path, description, bodyName, bodyType, params, response, hasResponse,
                beanType.getSimpleName() + "#" + handler.getMethod().getName());
    }

    private boolean included(Class<?> beanType) {
        if (props.getIncludePackages().isEmpty()) {
            return true;
        }
        String pkg = beanType.getPackageName();
        for (String prefix : props.getIncludePackages()) {
            if (prefix != null && !prefix.isEmpty() && pkg.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private boolean excluded(String path) {
        for (String prefix : props.getExcludeUris()) {
            if (prefix == null || prefix.isEmpty()) {
                continue;
            }
            if (path.equals(prefix) || path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static String firstPattern(RequestMappingInfo info) {
        PathPatternsRequestCondition pp = info.getPathPatternsCondition();
        if (pp != null) {
            Set<String> values = pp.getPatternValues();
            if (!values.isEmpty()) {
                return values.iterator().next();
            }
        }
        PatternsRequestCondition pc = info.getPatternsCondition();
        if (pc != null) {
            Set<String> values = pc.getPatterns();
            if (!values.isEmpty()) {
                return values.iterator().next();
            }
        }
        return null;
    }

    private static String firstMethod(RequestMappingInfo info) {
        Set<org.springframework.web.bind.annotation.RequestMethod> methods =
                info.getMethodsCondition().getMethods();
        if (methods.isEmpty()) {
            return "GET";
        }
        return methods.iterator().next().name();
    }

    private static Type resolveParamType(MethodParameter mp, Class<?> beanType) {
        return GenericTypeResolver.resolveType(mp.getGenericParameterType(), beanType);
    }

    private static String paramName(MethodParameter mp, String annotationValue) {
        if (annotationValue != null && !annotationValue.isEmpty()) {
            return annotationValue;
        }
        String name = mp.getParameterName();
        if (name == null || name.isEmpty()) {
            // 兜底：部分 Spring 版本 HandlerMethod 不注入参数名 discoverer，直接反射（依赖宿主 -parameters 编译）
            name = reflectParamName(mp);
        }
        if (name != null && !name.isEmpty()) {
            return name;
        }
        return "arg" + mp.getParameterIndex();
    }

    /** header/cookie 发送名：注解 value 优先（如 {@code X-Trace-Id}），空则用参数名；TS 字段名始终用参数名。 */
    private static String headerSendName(MethodParameter mp, String annotationValue) {
        String v = annotationValue == null ? "" : annotationValue.trim();
        return v.isEmpty() ? paramName(mp, "") : v;
    }

    private static String reflectParamName(MethodParameter mp) {
        try {
            java.lang.reflect.Parameter p = mp.getMethod().getParameters()[mp.getParameterIndex()];
            if (p.isNamePresent()) {
                return p.getName();
            }
        } catch (Exception ignored) {
            // 反射失败走默认
        }
        return null;
    }

    /**
     * 解包响应包裹类型：ResponseEntity / Mono / Flux / CompletableFuture / Future / CompletionStage。
     * Flux 保留（core 侧识别为数组形状）。
     */
    private static Type unwrap(Type type) {
        if (type instanceof ParameterizedType pt) {
            Class<?> raw = (Class<?>) pt.getRawType();
            if (raw == org.springframework.http.ResponseEntity.class
                    || raw == java.util.concurrent.CompletableFuture.class
                    || raw == java.util.concurrent.Future.class
                    || raw == java.util.concurrent.CompletionStage.class
                    || raw.getName().equals("reactor.core.publisher.Mono")) {
                return unwrap(pt.getActualTypeArguments()[0]);
            }
        }
        return type;
    }

    private static boolean isVoidLike(Type type) {
        return type == void.class || type == Void.class;
    }

    private static boolean isSseLike(Type type) {
        return type instanceof Class<?> c && c == SseEmitter.class;
    }

    /**
     * 从方法注解（swagger Operation/ApiOperation）提取接口说明；没有则返回空串（生成层回退到 source）。
     */
    private static String descriptionOf(Method method) {
        for (var annotation : method.getAnnotations()) {
            String simple = annotation.annotationType().getSimpleName();
            if (simple.equals("Operation") || simple.equals("ApiOperation")) {
                for (String attr : List.of("summary", "value")) {
                    try {
                        Object v = annotation.annotationType().getMethod(attr).invoke(annotation);
                        if (v != null && !v.toString().isBlank()) {
                            return v.toString();
                        }
                    } catch (Exception ignored) {
                        // 注解没有该属性就跳过
                    }
                }
            }
        }
        return "";
    }
}
