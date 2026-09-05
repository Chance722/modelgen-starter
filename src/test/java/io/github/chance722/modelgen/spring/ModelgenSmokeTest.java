package io.github.chance722.modelgen.spring;

import io.github.chance722.modelgen.core.EndpointCollector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 冒烟测试：完整 Spring Boot 上下文 + 样例 Controller，
 * 验证「自动装配 → 采集端点 → 生成声明文件 → 幂等写盘」全链路。
 *
 * <p>ApplicationRunner 在 @SpringBootTest 下默认不触发，这里手动调用 {@link ModelgenRunner#run}。
 */
@SpringBootTest(properties = {
        "modelgen.output-dir=target/test-models",
        "modelgen.output.fetchers-file=true"
})
class ModelgenSmokeTest {

    @SpringBootApplication
    @Import(SampleController.class)
    static class TestApp {
    }

    @RestController
    static class SampleController {

        @GetMapping("/api/sample/hello")
        public String hello() {
            return "hi";
        }

        @PostMapping("/api/sample/create")
        public SampleResponse create(@RequestBody SampleRequest sampleRequest,
                                     @RequestHeader("X-Trace-Id") String traceId) {
            return null;
        }

        @GetMapping("/api/sample/{id}")
        public SampleResponse get(@PathVariable("id") Long id) {
            return null;
        }

        @GetMapping(value = "/api/sample/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        public SseEmitter stream() {
            return new SseEmitter();
        }
    }

    record SampleRequest(String name, int count, List<String> tags) {
    }

    record SampleResponse(long id, String message, Status status) {
    }

    enum Status {
        OK, FAIL
    }

    @Autowired
    private ModelgenRunner runner;

    @Autowired
    private EndpointCollector collector;

    @BeforeEach
    void cleanOutput() throws Exception {
        Path dir = Path.of("target", "test-models");
        if (Files.exists(dir)) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.delete(p);
                    } catch (Exception ignored) {
                        // 忽略删除失败
                    }
                });
            }
        }
    }

    @Test
    void autoConfigurationCollectsAndGenerates() throws Exception {
        assertEquals(4, collector.collect().size());

        ApplicationArguments args = new DefaultApplicationArguments(new String[0]);
        runner.run(args);

        Path models = Path.of("target", "test-models");
        Path reqHello = models.resolve("req/GETApiSampleHello.ts");
        Path resHello = models.resolve("res/GETApiSampleHello.ts");
        Path reqCreate = models.resolve("req/POSTApiSampleCreate.ts");
        Path resCreate = models.resolve("res/POSTApiSampleCreate.ts");
        Path requests = models.resolve("requests.ts");
        Path fetchers = models.resolve("fetchers.ts");

        assertTrue(Files.exists(reqHello), "缺少 req/GETApiSampleHello.ts");
        assertTrue(Files.exists(resHello), "缺少 res/GETApiSampleHello.ts");
        assertTrue(Files.exists(reqCreate), "缺少 req/POSTApiSampleCreate.ts");
        assertTrue(Files.exists(resCreate), "缺少 res/POSTApiSampleCreate.ts");
        assertTrue(Files.exists(requests), "缺少 requests.ts");
        assertTrue(Files.exists(fetchers), "缺少 fetchers.ts");

        String resHelloContent = Files.readString(resHello);
        assertTrue(resHelloContent.contains("export type GETApiSampleHelloRes = number | string"));

        String resCreateContent = Files.readString(resCreate);
        assertTrue(resCreateContent.contains("export interface POSTApiSampleCreateRes {"));
        assertTrue(resCreateContent.contains("status?: 'OK' | 'FAIL'"));

        String reqCreateContent = Files.readString(reqCreate);
        assertTrue(reqCreateContent.contains("sampleRequest: SampleRequest"));
        assertTrue(reqCreateContent.contains("export interface SampleRequest {"));
        // List<String> → (number | string)[]；字段 optional
        assertTrue(reqCreateContent.contains("tags?: (number | string)[]"));

        String requestsContent = Files.readString(requests);
        assertTrue(requestsContent.contains("'POST/api/sample/create'"));
        assertTrue(requestsContent.contains("'GET/api/sample/{id}'"));
        // 默认 biz=axios：AxiosInstance 工厂 + .then((r) => r.data)
        assertTrue(requestsContent.contains("import type { AxiosInstance } from 'axios'"));
        assertTrue(requestsContent.contains("const getFetchers = (request: AxiosInstance) => {"));
        assertTrue(requestsContent.contains(").then((r) => r.data)"));
        // @RequestHeader("X-Trace-Id") 进 req 类型（默认必填）并产出 headers
        assertTrue(reqCreateContent.contains("traceId: number | string"));
        assertTrue(requestsContent.contains("'X-Trace-Id': req?.traceId"));
        // SSE 端点不出现在 ApiModels / getFetchers
        assertFalse(requestsContent.contains("/api/sample/stream"));
        // restful fetcher
        assertTrue(requestsContent.contains("${req.id}"));
    }

    @Test
    void secondRunIsIdempotent() throws Exception {
        ApplicationArguments args = new DefaultApplicationArguments(new String[0]);
        runner.run(args);
        Path reqHello = Path.of("target", "test-models/req/GETApiSampleHello.ts");
        assertTrue(Files.exists(reqHello), "首次运行应生成文件");
        long mtime = Files.getLastModifiedTime(reqHello).toMillis();

        Thread.sleep(20);
        runner.run(args);

        assertEquals(mtime, Files.getLastModifiedTime(reqHello).toMillis(), "内容未变化时不应重写文件");
    }
}
