package io.github.chance722.modelgen.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ToSafeStringTest {

    @Test
    void toSafeString_basicUri() {
        assertEquals("POSTApiChatSessions", ToSafeString.toSafeString("POST/api/chat/sessions"));
        assertEquals("GETApiChatSessionsRecent", ToSafeString.toSafeString("GET/api/chat/sessions/recent"));
    }

    @Test
    void toSafeString_dashBecomesSpace() {
        // '-' → 空格 → ' X' → 'X'
        assertEquals("GETApiXY", ToSafeString.toSafeString("GET/api/x-y"));
    }

    @Test
    void toSafeString_leadingNonLetterReplaced() {
        // 首字符非字母替换为空格 → 数字 '1' 被丢弃
        String s = ToSafeString.toSafeString("123/abc");
        assertEquals("23Abc", s);
    }

    @Test
    void toSafeString_snakeCaseToCamel() {
        assertEquals("FooBar", ToSafeString.toSafeString("foo_bar"));
    }

    @Test
    void toSafeString_digitFollowedByLetter() {
        // 数字后接字母 → 大写
        assertEquals("AB1C2D", ToSafeString.toSafeString("aB1c2d"));
    }

    @Test
    void toSafeString_upperFirstOnlyFirstChar() {
        assertEquals("Abc", ToSafeString.toSafeString("abc"));
    }

    @Test
    void sanitizeApiUri_removesInjectionChars() {
        assertEquals("/api/chat/sessions", ToSafeString.sanitizeApiUri("/api/chat/sessions"));
        assertEquals("/api/chat/sessions", ToSafeString.sanitizeApiUri("`/api/chat/sessions`"));
        assertEquals("/api/abc", ToSafeString.sanitizeApiUri("/api/a'b\"c"));
        assertEquals("/api/a}c", ToSafeString.sanitizeApiUri("/api/${a" + "\\" + "u" + "}c"));
        assertEquals("/", ToSafeString.sanitizeApiUri(""));
    }

    @Test
    void sanitizeFileName_stripsUnsafeChars() {
        assertEquals("abc", ToSafeString.sanitizeFileName("a/b\\c"));
        assertEquals("ab", ToSafeString.sanitizeFileName("a<>:\"|?*b"));
        assertEquals("untitled", ToSafeString.sanitizeFileName("///"));
    }

    @Test
    void getUriRestfulInfo_singleVar() {
        String[] info = ToSafeString.getUriRestfulInfo("/api/chat/sessions/{sessionId}");
        assertEquals("/api/chat/sessions/${req.sessionId}", info[0]);
        assertEquals("sessionId", info[1]);
    }

    @Test
    void getUriRestfulInfo_multipleVars() {
        String[] info = ToSafeString.getUriRestfulInfo("/api/users/{userId}/posts/{postId}");
        assertEquals("/api/users/${req.userId}/posts/${req.postId}", info[0]);
        assertEquals("userId", info[1]);
        assertEquals("postId", info[2]);
    }

    @Test
    void getUriRestfulInfo_noVar() {
        String[] info = ToSafeString.getUriRestfulInfo("/api/chat/sessions");
        assertArrayEquals(new String[]{"/api/chat/sessions"}, info);
    }
}
