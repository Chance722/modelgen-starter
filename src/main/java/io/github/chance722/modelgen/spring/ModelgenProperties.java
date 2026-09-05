package io.github.chance722.modelgen.spring;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * {@code modelgen} 配置项。
 *
 * <p>默认值对齐 grilling 会话确认的决策：
 * <ul>
 *   <li>{@code output.fetchers-file} = true（聚合入口 fetchers.ts）</li>
 *   <li>{@code output.req/res.additional-properties} = true</li>
 *   <li>{@code biz} = axios（默认；{@code yy} 保留 @yy/fetcher 兼容旧接入方）</li>
 *   <li>{@code exclude-uris} 默认排除 /error</li>
 * </ul>
 */
@ConfigurationProperties(prefix = "modelgen")
public class ModelgenProperties {

    /** 是否启用；默认 true，未配置也生效。 */
    private boolean enabled = true;

    /** 输出目录（相对项目根目录）；空 = 固定默认 frontend/src/models（无则自动创建）。 */
    private String outputDir;

    /** 源码根目录（相对项目根目录），用于解析 Controller Javadoc 作为中文注释；空 = 自动探测 src/main/java。 */
    private String sourceRoot;

    /** 业务模板：axios（默认，前端需安装 axios）或 yy（@yy/fetcher，兼容旧接入方）。 */
    private String biz = "axios";

    /** true 时无 @Nullable 的字段即必填；false 时有校验注解才必填。 */
    private boolean requiredByDefault = false;

    /** 枚举映射为字符串联合类型；false 时简并为 string | number。 */
    private boolean enumAsUnion = true;

    /** 扫描包范围；空 = 扫全部 @RestController。 */
    private List<String> includePackages = new ArrayList<>();

    /** 排除的端点 URI（前缀匹配），默认排除 /error。 */
    private List<String> excludeUris = new ArrayList<>(List.of("/error"));

    /** 生产域名；空 = 相对路径模式（前后端同域）。 */
    private String proDomain = "";

    /** 测试域名；空 = 相对路径模式。 */
    private String testDomain = "";

    /** 内容变化时直接覆盖，不询问（启动场景无交互）。 */
    private boolean isSilent = true;

    private final Output output = new Output();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getOutputDir() {
        return outputDir;
    }

    public void setOutputDir(String outputDir) {
        this.outputDir = outputDir;
    }

    public String getSourceRoot() {
        return sourceRoot;
    }

    public void setSourceRoot(String sourceRoot) {
        this.sourceRoot = sourceRoot;
    }

    public String getBiz() {
        return biz;
    }

    public void setBiz(String biz) {
        this.biz = biz;
    }

    public boolean isRequiredByDefault() {
        return requiredByDefault;
    }

    public void setRequiredByDefault(boolean requiredByDefault) {
        this.requiredByDefault = requiredByDefault;
    }

    public boolean isEnumAsUnion() {
        return enumAsUnion;
    }

    public void setEnumAsUnion(boolean enumAsUnion) {
        this.enumAsUnion = enumAsUnion;
    }

    public List<String> getIncludePackages() {
        return includePackages;
    }

    public void setIncludePackages(List<String> includePackages) {
        this.includePackages = includePackages;
    }

    public List<String> getExcludeUris() {
        return excludeUris;
    }

    public void setExcludeUris(List<String> excludeUris) {
        this.excludeUris = excludeUris;
    }

    public String getProDomain() {
        return proDomain;
    }

    public void setProDomain(String proDomain) {
        this.proDomain = proDomain;
    }

    public String getTestDomain() {
        return testDomain;
    }

    public void setTestDomain(String testDomain) {
        this.testDomain = testDomain;
    }

    public boolean isSilent() {
        return isSilent;
    }

    public void setSilent(boolean silent) {
        isSilent = silent;
    }

    public Output getOutput() {
        return output;
    }

    /**
     * 输出子配置。
     */
    public static class Output {

        /** 是否生成 fetchers.ts（biz=yy 聚合入口）。 */
        private boolean fetchersFile = true;

        /** req 类型是否允许扩展（[k: string]: any）。 */
        private boolean reqAdditionalProperties = true;

        /** res 类型是否允许扩展（[k: string]: any）。 */
        private boolean resAdditionalProperties = true;

        public boolean isFetchersFile() {
            return fetchersFile;
        }

        public void setFetchersFile(boolean fetchersFile) {
            this.fetchersFile = fetchersFile;
        }

        public boolean isReqAdditionalProperties() {
            return reqAdditionalProperties;
        }

        public void setReqAdditionalProperties(boolean reqAdditionalProperties) {
            this.reqAdditionalProperties = reqAdditionalProperties;
        }

        public boolean isResAdditionalProperties() {
            return resAdditionalProperties;
        }

        public void setResAdditionalProperties(boolean resAdditionalProperties) {
            this.resAdditionalProperties = resAdditionalProperties;
        }
    }
}
