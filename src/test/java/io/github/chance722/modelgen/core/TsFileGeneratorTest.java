package io.github.chance722.modelgen.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TsFileGeneratorTest {

    // ---------- 测试用类型 ----------

    enum ChatStatus { OPEN, CLOSED }

    record ChatMessage(String content, ChatStatus status) {
    }

    record ChatSession(long id, String title, List<ChatMessage> messages) {
    }

    record CreateSessionRequest(String audience, @jakarta.validation.constraints.NotNull String title) {
    }

    /** 通用响应包装（对齐宿主项目 DataResult<T>，data 字段为泛型变量 T）。 */
    static class DataResult<T> {
        int code;
        String message;
        T data;
    }

    static class EpisodeOption {
        Long episodeId;
        String episodeName;
    }

    /** 用于反射获取 {@code DataResult<List<EpisodeOption>>} 作为端点响应类型。 */
    @SuppressWarnings("unused")
    static class EpisodesResponseHolder {
        DataResult<List<EpisodeOption>> episodes;
    }

    // ---------- 端点构造 ----------

    private static ApiEndpoint getSessions() {
        return new ApiEndpoint("GET", "/api/chat/sessions", "会话列表", null, null,
                List.of(), ChatSession.class, true, "ChatController#listSessions");
    }

    private static ApiEndpoint getSession() {
        return new ApiEndpoint("GET", "/api/chat/sessions/{sessionId}", "会话详情", null, null,
                List.of(new ApiParam("sessionId", String.class, true, true)),
                ChatSession.class, true, "ChatController#getSession");
    }

    private static ApiEndpoint createSession() {
        return new ApiEndpoint("POST", "/api/chat/sessions", "创建会话", "createSessionRequest",
                CreateSessionRequest.class, List.of(), ChatSession.class, true, "ChatController#createSession");
    }

    private static ApiEndpoint createSessionWithHeader() {
        return new ApiEndpoint("POST", "/api/chat/sessions", "创建会话", "createSessionRequest",
                CreateSessionRequest.class,
                List.of(new ApiParam("traceId", "X-Trace-Id", String.class, false, ApiParam.Kind.HEADER)),
                ChatSession.class, true, "ChatController#createSession");
    }

    private static ApiEndpoint createSessionWithCookie() {
        return new ApiEndpoint("POST", "/api/chat/sessions", "创建会话", "createSessionRequest",
                CreateSessionRequest.class,
                List.of(new ApiParam("session", "session", String.class, false, ApiParam.Kind.COOKIE)),
                ChatSession.class, true, "ChatController#createSession");
    }

    private static ApiEndpoint streamMessage() {
        // SSE：无普通响应类型
        return new ApiEndpoint("POST", "/api/chat/sessions/{sessionId}/messages", "流式生成", "streamRequest",
                ChatMessage.class,
                List.of(new ApiParam("sessionId", String.class, true, true)),
                null, false, "ChatController#sendMessage");
    }

    /** 路径参数 + @RequestBody：这类接口最容易踩「把整个 req 当 body」的坑（2026-09-15 修）。 */
    private static ApiEndpoint archiveSession() {
        return new ApiEndpoint("POST", "/api/chat/sessions/{sessionId}/archive", "归档会话", "archiveRequest",
                CreateSessionRequest.class,
                List.of(new ApiParam("sessionId", String.class, true, true)),
                ChatSession.class, true, "ChatController#archiveSession");
    }

    /** 无路径参数的 PUT + @RequestBody：以前把整个 req（含嵌套的 body 字段）当 body 发。 */
    private static ApiEndpoint updateProfile() {
        return new ApiEndpoint("PUT", "/api/profile", "更新资料", "updateProfileRequest",
                CreateSessionRequest.class, List.of(), ChatSession.class, true, "ProfileController#update");
    }

    private static GenOptions opts() {
        return new GenOptions();
    }

    private static TsFileGenerator generator(boolean fetchers) {
        return new TsFileGenerator(opts(), opts(), "", "", fetchers);
    }

    private static TsFileGenerator axiosGenerator(boolean fetchers) {
        return new TsFileGenerator(opts(), opts(), "", "", fetchers, "axios");
    }

    // ---------- req/res 文件 ----------

    @Test
    void generatesReqAndResFiles() {
        Map<String, String> files = generator(false).generate(List.of(getSessions()));

        assertNotNull(files.get("req/GETApiChatSessions.ts"));
        assertNotNull(files.get("res/GETApiChatSessions.ts"));

        String res = files.get("res/GETApiChatSessions.ts");
        assertTrue(res.startsWith(TsFileGenerator.BANNER));
        assertTrue(res.contains("export interface GETApiChatSessionsRes {"));
        // 字段默认 optional（无校验注解）→ 带 ?
        assertTrue(res.contains("id?: number | string"));
        assertTrue(res.contains("messages?: ChatMessage[]"));
        assertTrue(res.contains("export interface ChatMessage {"));

        String req = files.get("req/GETApiChatSessions.ts");
        assertTrue(req.contains("export interface GETApiChatSessions {"));
    }

    @Test
    void reqIncludesBodyAndNestedTypes() {
        Map<String, String> files = generator(false).generate(List.of(createSession()));
        String req = files.get("req/POSTApiChatSessions.ts");
        assertTrue(req.contains("createSessionRequest: CreateSessionRequest"));
        assertTrue(req.contains("export interface CreateSessionRequest {"));
        assertTrue(req.contains("title: number | string"));
    }

    @Test
    void sseEndpointSkipsResFile() {
        TsFileGenerator gen = generator(false);
        Map<String, String> files = gen.generate(List.of(streamMessage()));
        assertTrue(files.containsKey("req/POSTApiChatSessionsSessionIdMessages.ts"));
        assertFalse(files.keySet().stream().anyMatch(p -> p.startsWith("res/")));
        assertTrue(gen.warnings().stream().anyMatch(w -> w.contains("skip res")));
    }

    // ---------- requests.ts ----------

    @Test
    void requestsFileAlignedToYyTemplate() {
        Map<String, String> files = generator(true).generate(List.of(getSessions(), getSession(), createSession()));
        String requests = files.get("requests.ts");

        assertTrue(requests.startsWith(TsFileGenerator.BANNER));
        assertTrue(requests.contains("import Fetcher from '@yy/fetcher';"));
        assertTrue(requests.contains("import type { GETApiChatSessions } from './req/GETApiChatSessions';"));
        assertTrue(requests.contains("import type { GETApiChatSessionsRes } from './res/GETApiChatSessions';"));
        assertTrue(requests.contains("interface ApiModels {"));
        assertTrue(requests.contains("'GET/api/chat/sessions': {"));
        assertTrue(requests.contains("req: GETApiChatSessions"));
        assertTrue(requests.contains("res: GETApiChatSessionsRes"));
        assertTrue(requests.contains("export default getFetchers;"));
        // 对象字面量各项之间逗号分隔，最后一项无尾逗号
        assertTrue(requests.contains("    res: GETApiChatSessionsRes\n  },\n  /**"), "ApiModels 各项间应有逗号");
        assertTrue(requests.contains("  }\n}\n"), "ApiModels 最后一项不应有尾逗号");
        assertTrue(requests.contains("    },\n    /**\n     * 会话详情"), "getFetchers 各项间应有逗号");
        // 相对路径模式
        assertTrue(requests.contains("let locationPrefix = '';"));
        // restful fetcher
        assertTrue(requests.contains("locationPrefix + `/api/chat/sessions/${req.sessionId}`"));
        assertTrue(requests.contains("omit(req, ['sessionId'])"));
        // POST body JSON fetcher
        assertTrue(requests.contains("req?.createSessionRequest"));
        assertTrue(requests.contains("'Content-Type': 'application/json'"));
    }

    @Test
    void requestsFileWithDomainsUsesLocationPrefix() {
        TsFileGenerator gen = new TsFileGenerator(opts(), opts(), "game.yy.com", "test.game.yy.com", false);
        String requests = gen.generate(List.of(getSessions())).get("requests.ts");
        assertTrue(requests.contains("let locationPrefix = '//game.yy.com';"));
        assertTrue(requests.contains("locationPrefix = '//test.game.yy.com';"));
    }

    // ---------- body 字段不能整包发（2026-09-15 修） ----------

    @Test
    void restfulWithBodySendsBodyFieldYy() {
        // 带路径参数 + @RequestBody：body 必须是 req?.<bodyName>
        String requests = generator(true).generate(List.of(archiveSession(), getSession())).get("requests.ts");

        assertTrue(requests.contains("req?.archiveRequest"), "有 body 时应发 req?.<bodyName>");
        assertTrue(requests.contains("'Content-Type': 'application/json'"));
        // 没有 body 的 restful（GET 详情）保持 omit(req, ['sessionId'])
        assertTrue(requests.contains("omit(req, ['sessionId'])"));
        // 带 body 的那个接口块里不该再出现 omit(req, ...)
        int archiveAt = requests.indexOf("`/api/chat/sessions/${req.sessionId}/archive`");
        assertTrue(archiveAt > 0);
        String archiveBlock = requests.substring(archiveAt, Math.min(requests.length(), archiveAt + 400));
        assertFalse(archiveBlock.contains("omit(req,"), "带 body 的 restful 接口不该把整个 req 当 body");
    }

    @Test
    void restfulWithBodySendsBodyFieldAxios() {
        String requests = axiosGenerator(true).generate(List.of(archiveSession())).get("requests.ts");

        assertTrue(requests.contains("req?.archiveRequest"));
        assertTrue(requests.contains("'Content-Type': 'application/json'"));
        assertFalse(requests.contains("omit(req,"));
    }

    @Test
    void putWithBodySendsBodyField() {
        // 无路径参数的 PUT：以前把整个 req（含嵌套 body 字段）当 body 发，服务端字段全空
        String axiosRequests = axiosGenerator(true).generate(List.of(updateProfile())).get("requests.ts");
        assertTrue(axiosRequests.contains("req?.updateProfileRequest"));

        String yyRequests = generator(true).generate(List.of(updateProfile())).get("requests.ts");
        assertTrue(yyRequests.contains("req?.updateProfileRequest"));
    }

    @Test
    void sseEndpointExcludedFromRequests() {
        Map<String, String> files = generator(false).generate(List.of(getSessions(), streamMessage()));
        String requests = files.get("requests.ts");
        assertTrue(requests.contains("'GET/api/chat/sessions'"));
        assertFalse(requests.contains("/api/chat/sessions/{sessionId}/messages"));
    }

    // ---------- fetchers.ts ----------

    @Test
    void fetchersFileGeneratedWhenEnabled() {
        Map<String, String> files = generator(true).generate(List.of(getSessions()));
        String fetchers = files.get("fetchers.ts");
        assertNotNull(fetchers);
        assertTrue(fetchers.contains("import Fetcher from '@yy/fetcher'"));
        assertTrue(fetchers.contains("import requests from './requests'"));
        assertTrue(fetchers.contains("new Fetcher({"));
        assertTrue(fetchers.contains("withCredentials: true"));
        assertTrue(fetchers.contains("...requests(fetcher)"));
    }

    @Test
    void fetchersFileSkippedWhenDisabled() {
        Map<String, String> files = generator(false).generate(List.of(getSessions()));
        assertFalse(files.containsKey("fetchers.ts"));
    }

    // ---------- axios 模板 ----------

    @Test
    void axiosRequestsFileUsesAxiosInstanceFactory() {
        Map<String, String> files = axiosGenerator(true).generate(List.of(getSessions(), createSession()));
        String requests = files.get("requests.ts");

        assertTrue(requests.startsWith(TsFileGenerator.BANNER));
        assertTrue(requests.contains("import type { AxiosInstance } from 'axios';"));
        assertTrue(requests.contains("const getFetchers = (request: AxiosInstance) => {"));
        // GET：query 走 params
        assertTrue(requests.contains("return request.get("));
        assertTrue(requests.contains("params: req"));
        // 响应统一 .then((r) => r.data)
        assertTrue(requests.contains(").then((r) => r.data) as Promise<ApiModels[\"GET/api/chat/sessions\"][\"res\"]>"));
        // POST：body 走第二参数 + JSON headers
        assertTrue(requests.contains("return request.post("));
        assertTrue(requests.contains("req?.createSessionRequest"));
        assertTrue(requests.contains("'Content-Type': 'application/json'"));
    }

    @Test
    void axiosFetchersFileCreatesAxiosInstance() {
        Map<String, String> files = axiosGenerator(true).generate(List.of(getSessions()));
        String fetchers = files.get("fetchers.ts");

        assertNotNull(fetchers);
        assertTrue(fetchers.contains("import axios from 'axios'"));
        assertTrue(fetchers.contains("import requests, { LocationPrefix } from './requests'"));
        assertTrue(fetchers.contains("export const request = axios.create({"));
        assertTrue(fetchers.contains("baseURL: LocationPrefix,"));
        assertTrue(fetchers.contains("withCredentials: true"));
        assertTrue(fetchers.contains("...requests(request)"));
    }

    @Test
    void axiosHeaderParamEmittedInConfigHeaders() {
        Map<String, String> files = axiosGenerator(false).generate(List.of(createSessionWithHeader()));
        String requests = files.get("requests.ts");
        String req = files.get("req/POSTApiChatSessions.ts");

        // header 参数进 req 类型（可选字段）
        assertTrue(req.contains("traceId?: number | string"));
        // 调用时产出 headers，发送名用注解值 X-Trace-Id
        assertTrue(requests.contains("headers: {"));
        assertTrue(requests.contains("'X-Trace-Id': req?.traceId"));
    }

    @Test
    void cookieParamOnlyInReqTypeNotInCall() {
        Map<String, String> files = axiosGenerator(false).generate(List.of(createSessionWithCookie()));
        String requests = files.get("requests.ts");
        String req = files.get("req/POSTApiChatSessions.ts");

        // cookie 参数进 req 类型（可选字段）
        assertTrue(req.contains("session?: number | string"));
        // 不在调用里产出（浏览器自动携带 cookie）
        assertFalse(requests.contains("req?.session"));
    }

    // ---------- 类型名冲突去重 ----------

    @Test
    void titleCollisionGetsNumberedSuffix() {
        ApiEndpoint a = new ApiEndpoint("GET", "/api/x-y", "a", null, null, List.of(), ChatSession.class, true, "A#a");
        ApiEndpoint b = new ApiEndpoint("GET", "/api/x/y", "b", null, null, List.of(), ChatSession.class, true, "B#b");
        TsFileGenerator gen = generator(false);
        Map<String, String> files = gen.generate(List.of(a, b));

        assertTrue(files.containsKey("req/GETApiXY.ts"));
        assertTrue(files.containsKey("req/GETApiXY2.ts"));
        assertTrue(gen.warnings().stream().anyMatch(w -> w.contains("title conflict")));
    }

    @Test
    void genericWrapperDataFieldKeepsTypedModel() throws Exception {
        // 端点返回 DataResult<List<EpisodeOption>>：data 字段类型变量 T 应展开为 EpisodeOption[]，而不是 any
        Type responseType = EpisodesResponseHolder.class.getDeclaredField("episodes").getGenericType();
        ApiEndpoint ep = new ApiEndpoint("GET", "/api/material/generation/dramas/{dramaId}/episodes", "查询剧集列表",
                null, null,
                List.of(new ApiParam("dramaId", Long.class, true, true)),
                responseType, true, "MaterialGenerationController#episodes");
        Map<String, String> files = generator(false).generate(List.of(ep));

        String res = files.get("res/GETApiMaterialGenerationDramasDramaIdEpisodes.ts");
        assertTrue(res.contains("export interface GETApiMaterialGenerationDramasDramaIdEpisodesRes {"), res);
        assertTrue(res.contains("data?: EpisodeOption[]"), "data 字段应解析为 EpisodeOption[]，实际:\n" + res);
        assertFalse(res.contains("data?: any"), "data 字段不应退化为 any:\n" + res);
        // 嵌套 EpisodeOption 已展开为独立 interface
        assertTrue(res.contains("export interface EpisodeOption {"), res);
        assertTrue(res.contains("episodeId?: number | string"), res);
    }

    // ---------- 顶层数组/标量响应 ----------

    @Test
    void arrayResponseBecomesTypeAlias() {
        // 参数化类型：List<ChatSession>
        java.lang.reflect.ParameterizedType pt = new java.lang.reflect.ParameterizedType() {
            @Override
            public Type[] getActualTypeArguments() {
                return new Type[]{ChatSession.class};
            }

            @Override
            public Type getRawType() {
                return List.class;
            }

            @Override
            public Type getOwnerType() {
                return null;
            }
        };
        ApiEndpoint list = new ApiEndpoint("GET", "/api/chat/sessions/recent", "最近会话", null, null,
                List.of(), pt, true, "ChatController#listRecent");
        Map<String, String> files = generator(false).generate(List.of(list));
        String res = files.get("res/GETApiChatSessionsRecent.ts");
        assertTrue(res.contains("export type GETApiChatSessionsRecentRes = ChatSession[]"));
        assertTrue(res.contains("export interface ChatSession {"));
    }
}
