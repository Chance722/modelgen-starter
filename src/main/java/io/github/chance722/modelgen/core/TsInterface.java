package io.github.chance722.modelgen.core;

import java.util.List;

/**
 * TypeScript interface 模型，含 prettier 风格渲染（2 空格缩进、无分号、单引号、无尾逗号）。
 */
public final class TsInterface {

    private final String name;
    private final List<TsField> fields;
    private final boolean additionalProperties;

    public TsInterface(String name, List<TsField> fields, boolean additionalProperties) {
        this.name = name;
        this.fields = fields == null ? List.of() : List.copyOf(fields);
        this.additionalProperties = additionalProperties;
    }

    public String name() {
        return name;
    }

    public List<TsField> fields() {
        return fields;
    }

    /**
     * 渲染为 {@code export interface Name { ... }}（prettier 风格，无分号）。
     *
     * @param indentLevel 顶层缩进层数（0 = 不缩进）
     */
    public String render(int indentLevel) {
        String pad = ToSafeString.PRETTIER_INDENT.repeat(indentLevel);
        StringBuilder sb = new StringBuilder();
        sb.append(pad).append("export interface ").append(name).append(" {\n");
        for (TsField f : fields) {
            if (!f.comment().isEmpty()) {
                sb.append(pad).append("  /** ").append(f.comment()).append(" */\n");
            }
            sb.append(pad).append("  ").append(f.name());
            if (!f.required()) {
                sb.append("?");
            }
            sb.append(": ").append(f.tsType()).append("\n");
        }
        // 索引签名追加到末尾（对齐 json-schema-to-typescript 输出）
        if (additionalProperties) {
            sb.append(pad).append("  [k: string]: any\n");
        }
        sb.append(pad).append("}\n");
        return sb.toString();
    }
}
