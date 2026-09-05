package io.github.chance722.modelgen.core;

/**
 * 类型生成选项。
 *
 * <p>默认值对齐 grilling 会话确认的决策：
 * <ul>
 *   <li>{@link #additionalProperties} = true（interface 追加 [k: string]: any）</li>
 *   <li>{@link #enumAsUnion} = true（枚举生成字符串联合类型 'A' | 'B'；false 时简并为 string | number）</li>
 *   <li>{@link #requiredByDefault} = false（有校验注解才必填）</li>
 * </ul>
 */
public final class GenOptions {

    /** 生成 interface 时是否追加 {@code [k: string]: any}。 */
    public boolean additionalProperties = true;

    /** 枚举映射为字符串联合类型 {@code 'A' | 'B'}；false 时简并为 {@code string | number}。 */
    public boolean enumAsUnion = true;

    /** true 时无 {@code @Nullable} 的字段即必填；false 时有校验注解才必填。 */
    public boolean requiredByDefault = false;
}
