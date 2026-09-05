package io.github.chance722.modelgen.core;

import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaTypeToTsTest {

    // ---------- 测试用类型 ----------

    enum ChatStatus { OPEN, CLOSED }

    record ChatMessage(String content, ChatStatus status, LocalDateTime createdAt) {
    }

    record ChatSession(long id, String title, List<ChatMessage> messages,
                       Map<String, Object> attrs, Optional<String> note) {
    }

    record ValidatedRecord(@NotNull String name, String other) {
    }

    static class TreeNode {
        TreeNode parent;
        List<TreeNode> children;
        String name;
    }

    /** 通用响应包装，对齐宿主项目 DataResult<T>（data 字段为泛型变量 T）。 */
    static class DataResult<T> {
        int code;
        String message;
        T data;
    }

    static class Episode {
        Long episodeId;
        String episodeName;
    }

    /** 用于反射获取泛型字段类型。 */
    @SuppressWarnings("unused")
    static class GenericHolder {
        List<String> stringList;
        Map<String, ChatSession> sessionMap;
        Optional<ChatStatus> statusOpt;
        ChatMessage[] messageArray;
        DataResult<List<Episode>> episodeResult;
    }

    private static Type fieldType(String name) throws Exception {
        return GenericHolder.class.getDeclaredField(name).getGenericType();
    }

    // ---------- 基础类型映射 ----------

    @Test
    void primitiveAndWrapperMappings() {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        assertEquals("number | string", jt.toTs(long.class));
        assertEquals("number | string", jt.toTs(String.class));
        assertEquals("boolean", jt.toTs(boolean.class));
        assertEquals("string | number", jt.toTs(BigDecimal.class));
        assertEquals("number | string", jt.toTs(LocalDateTime.class));
        assertEquals("any", jt.toTs(Object.class));
    }

    @Test
    void enumMapsToUnionByDefault() {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        assertEquals("'OPEN' | 'CLOSED'", jt.toTs(ChatStatus.class));
    }

    @Test
    void enumMapsToStringNumberWhenDisabled() {
        GenOptions opts = new GenOptions();
        opts.enumAsUnion = false;
        JavaTypeToTs jt = new JavaTypeToTs(opts);
        assertEquals("string | number", jt.toTs(ChatStatus.class));
    }

    // ---------- 泛型映射 ----------

    @Test
    void listMapsToArray() throws Exception {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        assertEquals("(number | string)[]", jt.toTs(fieldType("stringList")));
    }

    @Test
    void mapMapsToRecord() throws Exception {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        assertEquals("Record<string, ChatSession>", jt.toTs(fieldType("sessionMap")));
    }

    @Test
    void optionalMapsToNullableUnion() throws Exception {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        assertEquals("'OPEN' | 'CLOSED' | null", jt.toTs(fieldType("statusOpt")));
    }

    @Test
    void javaArrayMapsToArray() throws Exception {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        assertEquals("ChatMessage[]", jt.toTs(fieldType("messageArray")));
    }

    @Test
    void genericWrapperResolvesTypeVariableToActualType() throws Exception {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        Type ft = GenericHolder.class.getDeclaredField("episodeResult").getGenericType();
        assertEquals("DataResult", jt.toTs(ft));

        TsInterface wrapper = jt.interfaces().get(0);
        assertEquals("DataResult", wrapper.name());
        // data 字段的类型变量 T 应解析为实际类型 List<Episode> → Episode[]，而不是 any
        assertTrue(wrapper.fields().stream().anyMatch(f -> f.name().equals("data") && f.tsType().equals("Episode[]")));
        assertTrue(wrapper.fields().stream().anyMatch(f -> f.name().equals("code") && f.tsType().equals("number | string")));
        // 嵌套 Episode 已展开为独立 interface
        assertTrue(jt.interfaces().stream().anyMatch(i -> i.name().equals("Episode")));
    }

    // ---------- 嵌套类型展开 ----------

    @Test
    void nestedInterfacesAreCollected() throws Exception {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        String ts = jt.toTs(ChatSession.class);
        assertEquals("ChatSession", ts);

        assertEquals(2, jt.interfaces().size());
        TsInterface session = jt.interfaces().get(0);
        assertEquals("ChatSession", session.name());
        assertTrue(session.fields().stream().anyMatch(f -> f.name().equals("id") && f.tsType().equals("number | string")));
        assertTrue(session.fields().stream().anyMatch(f -> f.name().equals("messages") && f.tsType().equals("ChatMessage[]")));
        assertTrue(session.fields().stream().anyMatch(f -> f.name().equals("attrs") && f.tsType().equals("Record<string, any>")));

        TsInterface message = jt.interfaces().get(1);
        assertEquals("ChatMessage", message.name());
    }

    @Test
    void circularReferenceDoesNotRecurseForever() {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        String ts = jt.toTs(TreeNode.class);
        assertEquals("TreeNode", ts);
        assertEquals(1, jt.interfaces().size());
        TsInterface tree = jt.interfaces().get(0);
        assertTrue(tree.fields().stream().anyMatch(f -> f.name().equals("parent") && f.tsType().equals("TreeNode")));
        assertTrue(tree.fields().stream().anyMatch(f -> f.name().equals("children") && f.tsType().equals("TreeNode[]")));
    }

    // ---------- required / optional ----------

    @Test
    void notNullFieldIsRequiredByDefault() throws Exception {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        jt.toTs(ValidatedRecord.class);
        TsInterface itf = jt.interfaces().get(0);
        assertTrue(itf.fields().stream().anyMatch(f -> f.name().equals("name") && f.required()));
        assertTrue(itf.fields().stream().anyMatch(f -> f.name().equals("other") && !f.required()));
    }

    @Test
    void optionalFieldIsAlwaysOptional() {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        jt.toTs(ChatSession.class);
        TsInterface session = jt.interfaces().get(0);
        assertTrue(session.fields().stream().anyMatch(f -> f.name().equals("note") && !f.required()));
    }

    // ---------- additionalProperties ----------

    @Test
    void additionalPropertiesAddsIndexSignature() {
        GenOptions opts = new GenOptions();
        opts.additionalProperties = true;
        JavaTypeToTs jt = new JavaTypeToTs(opts);
        jt.toTs(ChatMessage.class);
        String rendered = jt.interfaces().get(0).render(0);
        assertTrue(rendered.contains("[k: string]: any"));
        // 对齐 json-schema-to-typescript：索引签名在字段之后、右花括号之前
        int idxAny = rendered.indexOf("[k: string]: any");
        int idxContent = rendered.indexOf("content?");
        int idxClose = rendered.indexOf("\n}");
        assertTrue(idxContent >= 0 && idxAny > idxContent && idxAny < idxClose,
                "索引签名应位于字段之后、} 之前，实际:\n" + rendered);
    }

    @Test
    void interfaceRenderPrefersOptionalMarker() throws Exception {
        JavaTypeToTs jt = new JavaTypeToTs(new GenOptions());
        jt.toTs(ValidatedRecord.class);
        String rendered = jt.interfaces().get(0).render(0);
        assertTrue(rendered.contains("name: number | string"));
        assertTrue(rendered.contains("other?: number | string"));
        assertFalse(rendered.contains(";"));
    }
}
