package io.github.chance722.modelgen.core;

import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Java 类型 → TypeScript 类型映射 + 嵌套类型展开（java2jsMap：Java → JSON Schema → TS）。
 *
 * <p>对请求/响应类型做 DFS 展开：record component / POJO 字段逐个映射为 interface 字段；
 * 嵌套自定义类型递归生成独立 interface（同一文件内联，对齐 json-schema-to-typescript 的 definitions 行为）；
 * 循环引用靠「已注册类型名集合」复用，不无限递归。
 *
 * <p>映射规则（对齐 grilling 确认的决策）：
 * <ul>
 *   <li>{@code byte/short/int/long/float/double/char/String/date} → {@code number | string}</li>
 *   <li>{@code boolean} → {@code boolean}</li>
 *   <li>{@code BigDecimal} → {@code string | number}</li>
 *   <li>{@code List/Set<T>} → {@code T[]}（递归）</li>
 *   <li>{@code Map<K,V>} → {@code Record<string, V>}</li>
 *   <li>枚举 → 字符串联合类型（可配切回 {@code string | number}）</li>
 *   <li>{@code Optional<T>} / {@code @Nullable} → {@code T | null} 且字段 optional</li>
 *   <li>{@code DataResult<T>} 等参数化自定义类型 → 按原始类生成 interface，字段上的类型变量 {@code T} 解析为实际类型实参（不再是 any）</li>
 * </ul>
 */
public final class JavaTypeToTs {

    /** 每个生成文件一份实例，持有已注册类型（防循环引用、类型名去重）。 */
    public JavaTypeToTs(GenOptions options) {
        this.options = options;
    }

    private final GenOptions options;
    private final List<TsInterface> interfaces = new ArrayList<>();
    private final Map<Class<?>, String> nameByClass = new HashMap<>();
    private final Map<String, Class<?>> classByName = new HashMap<>();
    private final Map<Class<?>, String> nameOverrides = new HashMap<>();

    /**
     * 参数化自定义类型（如 {@code DataResult<T>}）的实际类型参数缓存：类 → 具体类型实参。
     * 用于把字段上的 TypeVariable（如 {@code T data}）解析为实际类型，否则会退化为 any。
     */
    private final Map<Class<?>, Type[]> typeArgsByClass = new HashMap<>();

    /** 已生成的嵌套 interface 列表。 */
    public List<TsInterface> interfaces() {
        return interfaces;
    }

    /**
     * 把任意 Java 类型映射为 TS 类型表达式；副作用：object 类型注册为 interface。
     */
    public String toTs(Type type) {
        return toTs(type, new HashSet<>());
    }

    /**
     * 顶层类型入口：若 type 是 object 类，用 {@code rootName} 命名主 interface（返回 rootName）；
     * 若是数组/标量，返回类型表达式（由调用方生成 {@code export type}）。
     */
    public String toTsRoot(Type type, String rootName) {
        if (type instanceof Class<?> c) {
            if (!c.isArray() && !c.isEnum() && scalarOf(c) == null) {
                nameOverrides.put(c, rootName);
                return toTs(c);
            }
            return toTs(type);
        }
        if (type instanceof ParameterizedType pt) {
            Class<?> raw = (Class<?>) pt.getRawType();
            if (!isArrayLike(raw) && !isMapLike(raw) && raw != Optional.class && !isAsyncWrapper(raw)) {
                nameOverrides.put(raw, rootName);
            }
        }
        return toTs(type);
    }

    /** 判断顶层是否为数组形状（生成 {@code export type X = T[]} 而非 interface）。 */
    public static boolean isArrayShape(Type type) {
        if (type instanceof Class<?> c) {
            return c.isArray();
        }
        if (type instanceof GenericArrayType) {
            return true;
        }
        if (type instanceof ParameterizedType pt) {
            return isArrayLike((Class<?>) pt.getRawType());
        }
        return false;
    }

    /** 判断顶层是否为标量形状（生成 {@code export type X = ...} 而非 interface）。 */
    public static boolean isScalarShape(Type type) {
        if (type instanceof Class<?> c) {
            return c.isEnum() || scalarOf(c) != null;
        }
        return false;
    }

    private String toTs(Type type, Set<Class<?>> visiting) {
        if (type instanceof ParameterizedType pt) {
            return parameterized(pt, visiting);
        }
        if (type instanceof GenericArrayType gat) {
            return arrayOf(toTs(gat.getGenericComponentType(), visiting));
        }
        if (type instanceof Class<?> c) {
            return klass(c, visiting);
        }
        if (type instanceof WildcardType wt) {
            Type[] lower = wt.getLowerBounds();
            Type[] upper = wt.getUpperBounds();
            if (lower.length > 0 && lower[0] != null) {
                return toTs(lower[0], visiting);
            }
            if (upper.length > 0 && upper[0] != Object.class) {
                return toTs(upper[0], visiting);
            }
            return "any";
        }
        if (type instanceof TypeVariable<?> tv) {
            return typeVariable(tv, visiting);
        }
        // 其他未知 → any
        return "any";
    }

    private String parameterized(ParameterizedType pt, Set<Class<?>> visiting) {
        Class<?> raw = (Class<?>) pt.getRawType();
        Type[] args = pt.getActualTypeArguments();
        if (isArrayLike(raw)) {
            return arrayOf(toTs(args[0], visiting));
        }
        if (isMapLike(raw)) {
            return "Record<string, " + toTs(args[1], visiting) + ">";
        }
        if (raw == Optional.class) {
            return toTs(args[0], visiting) + " | null";
        }
        if (isAsyncWrapper(raw)) {
            // 防御性解包：响应包裹类型本应由采集层解包
            String inner = toTs(args[0], visiting);
            if (isReactorFlux(raw)) {
                return arrayOf(inner);
            }
            return inner;
        }
        // 参数化自定义类型：记录实际类型参数供字段 TypeVariable 解析，按原始类生成 interface 引用
        typeArgsByClass.put(raw, args);
        return toRef(raw, visiting);
    }

    /**
     * 解析泛型类型变量：如 {@code DataResult<List<Foo>>} 中字段 {@code T data} 的 {@code T}，
     * 依据 {@link #typeArgsByClass} 映射到实际类型 {@code List<Foo>}；解析不到（raw 类型/未参数化）回退 any。
     */
    private String typeVariable(TypeVariable<?> tv, Set<Class<?>> visiting) {
        if (tv.getGenericDeclaration() instanceof Class<?> owner) {
            TypeVariable<?>[] params = owner.getTypeParameters();
            Type[] args = typeArgsByClass.get(owner);
            if (args != null && params.length == args.length) {
                for (int i = 0; i < params.length; i++) {
                    if (params[i].getName().equals(tv.getName())) {
                        return toTs(args[i], visiting);
                    }
                }
            }
        }
        return "any";
    }

    private String klass(Class<?> c, Set<Class<?>> visiting) {
        if (c.isArray()) {
            return arrayOf(toTs(c.getComponentType(), visiting));
        }
        if (c.isEnum()) {
            return enumToUnion(c);
        }
        String scalar = scalarOf(c);
        if (scalar != null) {
            return scalar;
        }
        return toRef(c, visiting);
    }

    /** 数组元素若是联合类型需加括号，避免 {@code number | string[]} 优先级错误。 */
    private static String arrayOf(String elementTs) {
        return elementTs.contains(" | ") ? "(" + elementTs + ")[]" : elementTs + "[]";
    }

    private String toRef(Class<?> clazz, Set<Class<?>> visiting) {
        String existing = nameByClass.get(clazz);
        if (existing != null) {
            return existing;
        }
        String name = assignName(clazz);
        nameByClass.put(clazz, name);
        if (visiting.contains(clazz)) {
            return name; // 循环引用：只引用不展开
        }
        Set<Class<?>> next = new HashSet<>(visiting);
        next.add(clazz);
        buildInterface(clazz, name, next);
        return name;
    }

    private String assignName(Class<?> clazz) {
        String override = nameOverrides.get(clazz);
        if (override != null) {
            classByName.put(override, clazz);
            return override;
        }
        String base = clazz.getSimpleName();
        if (base.isEmpty()) {
            base = "Anonymous";
        }
        String candidate = base;
        int i = 2;
        while (classByName.containsKey(candidate) && classByName.get(candidate) != clazz) {
            candidate = base + (i++);
        }
        classByName.put(candidate, clazz);
        return candidate;
    }

    private void buildInterface(Class<?> clazz, String name, Set<Class<?>> visiting) {
        List<TsField> fields = new ArrayList<>();
        for (Field field : fieldsOf(clazz)) {
            Type ft = field.getGenericType();
            boolean nullable = hasNullable(field) || isOptionalType(ft);
            String ts = toTs(ft, visiting);
            boolean required = !nullable && hasRequiredAnnotation(field);
            fields.add(new TsField(field.getName(), ts, required, commentOf(field)));
        }
        // 根 interface 插到最前，嵌套类型随后（字段展开时已先入列）
        interfaces.add(0, new TsInterface(name, fields, options.additionalProperties));
    }

    /** 从 record component 或 POJO 声明字段（含父类）提取字段。 */
    private static List<Field> fieldsOf(Class<?> clazz) {
        List<Field> fields = new ArrayList<>();
        if (clazz.isRecord()) {
            for (RecordComponent rc : clazz.getRecordComponents()) {
                try {
                    fields.add(clazz.getDeclaredField(rc.getName()));
                } catch (NoSuchFieldException ignored) {
                    // 理论上 record component 必有对应字段
                }
            }
            return fields;
        }
        Class<?> cur = clazz;
        while (cur != null && cur != Object.class) {
            for (Field f : cur.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) {
                    continue;
                }
                fields.add(f);
            }
            cur = cur.getSuperclass();
        }
        return fields;
    }

    private static boolean isOptionalType(Type type) {
        return type instanceof ParameterizedType pt && pt.getRawType() == Optional.class;
    }

    private static boolean isReactorFlux(Class<?> raw) {
        return raw.getName().equals("reactor.core.publisher.Flux");
    }

    private static boolean isReactorMono(Class<?> raw) {
        return raw.getName().equals("reactor.core.publisher.Mono");
    }

    private static boolean isArrayLike(Class<?> raw) {
        return List.class.isAssignableFrom(raw)
                || Set.class.isAssignableFrom(raw)
                || java.util.Collection.class.isAssignableFrom(raw)
                || Iterable.class.isAssignableFrom(raw)
                || isReactorFlux(raw);
    }

    private static boolean isMapLike(Class<?> raw) {
        return Map.class.isAssignableFrom(raw);
    }

    private static boolean isAsyncWrapper(Class<?> raw) {
        return raw == java.util.concurrent.CompletableFuture.class
                || raw == java.util.concurrent.Future.class
                || raw == java.util.concurrent.CompletionStage.class
                || isReactorMono(raw)
                || isReactorFlux(raw)
                || raw == org.springframework.http.ResponseEntity.class;
    }

    private String enumToUnion(Class<?> clazz) {
        if (!options.enumAsUnion) {
            return "string | number";
        }
        Object[] consts = clazz.getEnumConstants();
        if (consts == null || consts.length == 0) {
            return "string | number";
        }
        StringBuilder sb = new StringBuilder();
        for (Object c : consts) {
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append('\'').append(((Enum<?>) c).name()).append('\'');
        }
        return sb.toString();
    }

    private static final Set<Class<?>> NUMBER_OR_STRING = Set.of(
            byte.class, short.class, int.class, long.class, float.class, double.class, char.class,
            Byte.class, Short.class, Integer.class, Long.class, Float.class, Double.class, Character.class,
            String.class);

    private static final Set<Class<?>> TIME_OR_STRING = Set.of(
            java.util.Date.class, java.sql.Date.class, java.sql.Timestamp.class,
            java.time.LocalDate.class, java.time.LocalDateTime.class, java.time.Instant.class,
            java.time.OffsetDateTime.class, java.time.ZonedDateTime.class);

    private static String scalarOf(Class<?> c) {
        if (c == boolean.class || c == Boolean.class) {
            return "boolean";
        }
        if (NUMBER_OR_STRING.contains(c)) {
            return "number | string";
        }
        if (c == java.math.BigDecimal.class) {
            return "string | number";
        }
        if (TIME_OR_STRING.contains(c)) {
            return "number | string";
        }
        if (c == Object.class) {
            return "any";
        }
        return null;
    }

    private static final Set<String> REQUIRED_ANNOTATIONS = Set.of(
            "jakarta.validation.constraints.NotNull",
            "javax.validation.constraints.NotNull",
            "jakarta.validation.constraints.NotBlank",
            "javax.validation.constraints.NotBlank",
            "jakarta.validation.constraints.NotEmpty",
            "javax.validation.constraints.NotEmpty");

    private boolean hasRequiredAnnotation(Field field) {
        if (options.requiredByDefault) {
            return !hasNullable(field);
        }
        for (var a : field.getAnnotations()) {
            if (REQUIRED_ANNOTATIONS.contains(a.annotationType().getName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNullable(Field field) {
        for (var a : field.getAnnotations()) {
            if (a.annotationType().getSimpleName().equals("Nullable")) {
                return true;
            }
        }
        return false;
    }

    private static String commentOf(Field field) {
        String comment = "";
        for (var a : field.getAnnotations()) {
            String simple = a.annotationType().getSimpleName();
            if (simple.equals("ApiModelProperty") || simple.equals("Schema")) {
                try {
                    Object v = a.annotationType().getMethod("value").invoke(a);
                    if (v != null) {
                        comment = v.toString();
                        break;
                    }
                } catch (Exception ignored) {
                    // 拿不到注释就忽略
                }
            }
        }
        return comment.replaceAll("[\\r\\n]+", " ").replace("*/", "* /").trim();
    }
}
