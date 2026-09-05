package io.github.chance722.modelgen.spring;

import io.github.chance722.modelgen.core.ApiEndpoint;
import io.github.chance722.modelgen.core.EndpointCollector;
import io.github.chance722.modelgen.core.GenOptions;
import io.github.chance722.modelgen.core.SafeFileWriter;
import io.github.chance722.modelgen.core.TsFileGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 启动即生成：采集端点 → 生成声明文件 → 幂等写盘。
 * 生成失败只记日志，不阻断应用启动。
 */
public class ModelgenRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ModelgenRunner.class);

    private final EndpointCollector collector;
    private final ModelgenProperties props;
    private final SafeFileWriter fileWriter = new SafeFileWriter();

    public ModelgenRunner(EndpointCollector collector, ModelgenProperties props) {
        this.collector = collector;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!props.isEnabled()) {
            log.info("[modelgen] disabled (modelgen.enabled=false), skip generation");
            return;
        }
        long start = System.currentTimeMillis();
        try {
            List<ApiEndpoint> endpoints = collector.collect();
            if (endpoints.isEmpty()) {
                log.info("[modelgen] no endpoints collected, skip generation");
                return;
            }
            TsFileGenerator generator = new TsFileGenerator(
                    reqOptions(), resOptions(),
                    props.getProDomain(), props.getTestDomain(),
                    props.getOutput().isFetchersFile(), props.getBiz());
            Map<String, String> files = generator.generate(endpoints);

            Path outputDir = resolveOutputDir();
            SafeFileWriter.WriteResult result = fileWriter.write(outputDir, files);

            log.info("[modelgen] generated {} endpoints, {} files (created {}, updated {}, unchanged {}), {}ms, output {}",
                    endpoints.size(), result.total(),
                    result.created().size(), result.updated().size(), result.skipped().size(),
                    System.currentTimeMillis() - start, outputDir);
            for (String warning : generator.warnings()) {
                log.warn("[modelgen] {}", warning);
            }
            for (String f : result.created()) {
                log.info("[modelgen] created {}", f);
            }
            for (String f : result.updated()) {
                log.info("[modelgen] updated {}", f);
            }
        } catch (Exception e) {
            log.error("[modelgen] generation failed (does not block app startup)", e);
        }
    }

    private GenOptions reqOptions() {
        GenOptions o = new GenOptions();
        o.additionalProperties = props.getOutput().isReqAdditionalProperties();
        o.enumAsUnion = props.isEnumAsUnion();
        o.requiredByDefault = props.isRequiredByDefault();
        return o;
    }

    private GenOptions resOptions() {
        GenOptions o = new GenOptions();
        o.additionalProperties = props.getOutput().isResAdditionalProperties();
        o.enumAsUnion = props.isEnumAsUnion();
        o.requiredByDefault = props.isRequiredByDefault();
        return o;
    }

    /**
     * 解析输出目录：配置了 output-dir 用之（相对项目根目录，绝对路径直接用）；
     * 否则固定默认 fe/src/models（目录不存在由 SafeFileWriter 自动创建）。
     * 不探测本地已有目录，保证 Windows/Mac/CI 输出位置一致。
     */
    private Path resolveOutputDir() {
        Path cwd = Path.of("").toAbsolutePath();
        String configured = props.getOutputDir();
        if (configured != null && !configured.isBlank()) {
            Path p = Path.of(configured);
            return p.isAbsolute() ? p.normalize() : cwd.resolve(p).normalize();
        }
        return cwd.resolve("fe/src/models");
    }
}
