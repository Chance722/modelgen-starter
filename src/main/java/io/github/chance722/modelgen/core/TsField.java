package io.github.chance722.modelgen.core;

/**
 * TypeScript 类型文件的字段模型。
 */
public final class TsField {

    private final String name;      // 字段名（TS 属性名，保留字也允许）
    private final String tsType;    // TS 类型表达式
    private final boolean required; // false → 输出 `name?: type`
    private final String comment;   // 字段注释（单行）

    public TsField(String name, String tsType, boolean required, String comment) {
        this.name = name;
        this.tsType = tsType;
        this.required = required;
        this.comment = comment == null ? "" : comment;
    }

    public String name() {
        return name;
    }

    public String tsType() {
        return tsType;
    }

    public boolean required() {
        return required;
    }

    public String comment() {
        return comment;
    }
}
