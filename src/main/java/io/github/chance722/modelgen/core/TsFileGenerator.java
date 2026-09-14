package io.github.chance722.modelgen.core;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * TypeScript 声明文件生成器：把端点列表生成 req/res/*.ts + requests.ts + fetchers.ts。
 *
 * <p>按 {@code biz} 模板分派（默认 {@code axios}，{@code yy} 兼容旧接入方）：
 * <ul>
 *   <li>每端点 {@code req/<title>.ts}、{@code res/<title>.ts}（嵌套类型同文件内联）</li>
 *   <li>{@code requests.ts}：axios 版用 {@code AxiosInstance} 工厂；yy 版为 {@code @yy/fetcher} 兼容模板</li>
 *   <li>{@code fetchers.ts} 聚合入口：axios 版创建 axios 实例；yy 版为 {@code @yy/fetcher} 兼容模板</li>
 * </ul>
 */
public final class TsFileGenerator {

    public static final String BANNER = "/* eslint-disable */\n/* tslint:disable */\n// @ts-nocheck\n";

    /** 业务模板：axios（默认，前端需安装 axios）。 */
    public static final String BIZ_AXIOS = "axios";

    /** 业务模板：yy（@yy/fetcher，兼容旧接入方）。 */
    public static final String BIZ_YY = "yy";

    private final GenOptions reqOptions;
    private final GenOptions resOptions;
    private final String proDomain;             // 空 = 相对路径模式
    private final String testDomain;
    private final boolean generateFetchersFile;
    private final String biz;                   // 模板：axios / yy
    private final List<String> warnings = new ArrayList<>();

    /** 兼容构造器：biz 固定 yy（旧调用方/单测沿用）。 */
    public TsFileGenerator(GenOptions reqOptions, GenOptions resOptions,
                           String proDomain, String testDomain, boolean generateFetchersFile) {
        this(reqOptions, resOptions, proDomain, testDomain, generateFetchersFile, BIZ_YY);
    }

    public TsFileGenerator(GenOptions reqOptions, GenOptions resOptions,
                           String proDomain, String testDomain, boolean generateFetchersFile, String biz) {
        this.reqOptions = reqOptions;
        this.resOptions = resOptions;
        this.proDomain = proDomain == null ? "" : proDomain;
        this.testDomain = testDomain == null ? "" : testDomain;
        this.generateFetchersFile = generateFetchersFile;
        this.biz = (biz == null || biz.isBlank()) ? BIZ_AXIOS : biz;
    }

    public List<String> warnings() {
        return warnings;
    }

    /**
     * 生成全部文件。返回 key 为相对 output-dir 的路径，value 为文件内容。
     */
    public Map<String, String> generate(List<ApiEndpoint> endpoints) {
        Map<String, String> files = new LinkedHashMap<>();
        List<ResolvedEndpoint> resolved = resolveTitles(endpoints);

        for (ResolvedEndpoint r : resolved) {
            files.put("req/" + r.title + ".ts", renderReq(r));
            if (r.endpoint.hasResponse()) {
                files.put("res/" + r.title + ".ts", renderRes(r));
            } else {
                warnings.add("skip res (no normal response type, SSE/void): " + r.endpoint);
            }
        }
        files.put("requests.ts", renderRequests(resolved));
        if (generateFetchersFile) {
            files.put("fetchers.ts", renderFetchers());
        }
        return files;
    }

    private static final class ResolvedEndpoint {
        final String title;
        final ApiEndpoint endpoint;

        ResolvedEndpoint(String title, ApiEndpoint endpoint) {
            this.title = title;
            this.endpoint = endpoint;
        }
    }

    /**
     * title = toSafeString(METHOD + sanitizeApiUri(uri))；冲突时后缀数字（对齐决策 Q12）。
     */
    private List<ResolvedEndpoint> resolveTitles(List<ApiEndpoint> endpoints) {
        Map<String, Integer> used = new LinkedHashMap<>();
        List<ResolvedEndpoint> result = new ArrayList<>();
        for (ApiEndpoint ep : endpoints) {
            String base = ToSafeString.toSafeString(
                    ep.method().toUpperCase() + ToSafeString.sanitizeApiUri(ep.uri()));
            String title = base;
            int count = used.merge(base, 1, Integer::sum);
            if (count > 1) {
                title = base + count;
                warnings.add("title conflict: '" + base + "' (from " + ep + "), deduped to '" + title + "'");
            }
            String safe = ToSafeString.sanitizeFileName(title);
            if (!safe.equals(title)) {
                title = safe;
            }
            result.add(new ResolvedEndpoint(title, ep));
        }
        return result;
    }

    /** req/<title>.ts：主 interface = Title，字段 = query/路径参数 + body 字段，嵌套类型同文件内联。 */
    private String renderReq(ResolvedEndpoint r) {
        JavaTypeToTs jt = new JavaTypeToTs(reqOptions);
        List<TsField> fields = new ArrayList<>();
        for (ApiParam p : r.endpoint.params()) {
            fields.add(new TsField(p.name(), jt.toTs(p.type()), p.required(), ""));
        }
        if (r.endpoint.requestBodyType() != null) {
            fields.add(new TsField(r.endpoint.requestBodyName(), jt.toTs(r.endpoint.requestBodyType()), true, ""));
        }
        TsInterface root = new TsInterface(r.title, fields, reqOptions.additionalProperties);
        StringBuilder sb = new StringBuilder(BANNER).append("\n");
        sb.append(root.render(0));
        for (TsInterface nested : jt.interfaces()) {
            sb.append("\n").append(nested.render(0));
        }
        return sb.toString();
    }

    /** res/<title>.ts：主类型名 = TitleRes；object → interface，数组/标量 → export type。 */
    private String renderRes(ResolvedEndpoint r) {
        JavaTypeToTs jt = new JavaTypeToTs(resOptions);
        Type rt = r.endpoint.responseType();
        String rootName = r.title + "Res";
        String tsExpr = jt.toTsRoot(rt, rootName);
        StringBuilder sb = new StringBuilder(BANNER).append("\n");
        if (JavaTypeToTs.isArrayShape(rt) || JavaTypeToTs.isScalarShape(rt)) {
            sb.append("export type ").append(rootName).append(" = ").append(tsExpr).append("\n");
            for (TsInterface nested : jt.interfaces()) {
                sb.append("\n").append(nested.render(0));
            }
            return sb.toString();
        }
        // object：主 interface（已注册为 rootName）放最前，嵌套随后
        boolean rootRendered = false;
        for (TsInterface itf : jt.interfaces()) {
            if (itf.name().equals(rootName)) {
                sb.append(itf.render(0));
                rootRendered = true;
                break;
            }
        }
        if (!rootRendered) {
            // 防御：理论上 object 顶层必然注册了主 interface
            sb.append("export type ").append(rootName).append(" = ").append(tsExpr).append("\n");
        }
        for (TsInterface itf : jt.interfaces()) {
            if (!itf.name().equals(rootName)) {
                sb.append("\n").append(itf.render(0));
            }
        }
        return sb.toString();
    }

    /** requests.ts：按 biz 模板生成（axios 默认；yy 兼容）。 */
    private String renderRequests(List<ResolvedEndpoint> resolved) {
        List<ResolvedEndpoint> withRes = resolved.stream()
                .filter(r -> r.endpoint.hasResponse())
                .toList();

        StringBuilder sb = new StringBuilder(BANNER).append("\n");
        if (BIZ_YY.equals(biz)) {
            sb.append("import Fetcher from '@yy/fetcher';\n");
        } else {
            sb.append("import type { AxiosInstance } from 'axios';\n");
        }
        for (ResolvedEndpoint r : resolved) {
            sb.append("import type { ").append(r.title).append(" } from './req/").append(r.title).append("';\n");
        }
        for (ResolvedEndpoint r : withRes) {
            sb.append("import type { ").append(r.title).append("Res } from './res/").append(r.title).append("';\n");
        }
        sb.append("\n").append(HELPERS).append("\n");
        sb.append(renderLocationPrefix()).append("\n");
        sb.append("interface ApiModels {\n");
        for (int i = 0; i < withRes.size(); i++) {
            ResolvedEndpoint r = withRes.get(i);
            String key = r.endpoint.method().toUpperCase() + ToSafeString.sanitizeApiUri(r.endpoint.uri());
            sb.append("  /** ").append(comment(r.endpoint)).append(" */\n");
            sb.append("  '").append(key).append("': {\n");
            sb.append("    req: ").append(r.title).append("\n");
            sb.append("    res: ").append(r.title).append("Res\n");
            sb.append("  }");
            // 对象字面量各项之间用逗号分隔，最后一项无尾逗号
            if (i < withRes.size() - 1) {
                sb.append(",");
            }
            sb.append("\n");
        }
        sb.append("}\n\n");
        sb.append("const getFetchers = (").append(BIZ_YY.equals(biz) ? "fetcher: Fetcher" : "request: AxiosInstance").append(") => {\n");
        sb.append("  return {\n");
        // 收集各 fetcher 语句，用逗号连接（无尾逗号）
        List<String> statements = new ArrayList<>();
        for (ResolvedEndpoint r : withRes) {
            String stmt = fetcherStatement(r);
            statements.add(stmt.endsWith("\n") ? stmt.substring(0, stmt.length() - 1) : stmt);
        }
        sb.append(String.join(",\n", statements)).append("\n");
        sb.append("  };\n");
        sb.append("};\n\n");
        sb.append("export default getFetchers;\n");
        return sb.toString();
    }

    /** fetchers.ts：按 biz 模板生成聚合入口（axios 实例 / @yy/fetcher）。 */
    private String renderFetchers() {
        return BIZ_YY.equals(biz) ? renderFetchersYy() : renderFetchersAxios();
    }

    /** fetchers.ts（yy 模板）：@yy/fetcher 兼容入口（requests.ts 即唯一入口）。 */
    private String renderFetchersYy() {
        return BANNER + "\n"
                + "import Fetcher from '@yy/fetcher'\n"
                + "import requests from './requests'\n\n"
                + "export const fetcher = new Fetcher({\n"
                + "  paths: {},\n"
                + "  axiosConfig: {\n"
                + "    withCredentials: true,\n"
                + "  },\n"
                + "});\n\n"
                + "const fetchers = {\n"
                + "  ...requests(fetcher)\n"
                + "}\n\n"
                + "export default fetchers;\n";
    }

    /** fetchers.ts（axios 模板）：创建 axios 实例（baseURL=LocationPrefix）作为聚合入口。 */
    private String renderFetchersAxios() {
        return BANNER + "\n"
                + "import axios from 'axios'\n"
                + "import requests, { LocationPrefix } from './requests'\n\n"
                + "export const request = axios.create({\n"
                + "  baseURL: LocationPrefix,\n"
                + "  withCredentials: true,\n"
                + "});\n\n"
                + "const fetchers = {\n"
                + "  ...requests(request)\n"
                + "}\n\n"
                + "export default fetchers;\n";
    }

    private String renderLocationPrefix() {
        if (proDomain.isEmpty()) {
            return "/**\n"
                    + " * 未配置 modelgen.pro-domain，使用相对路径（前后端同域）。\n"
                    + " */\n"
                    + "let locationPrefix = '';\n"
                    + "export const LocationPrefix = locationPrefix\n";
        }
        return "/**\n"
                + " * locationPrefix 来自 modelgen.pro-domain / modelgen.test-domain 配置。\n"
                + " */\n"
                + "let locationPrefix = '" + trimSlash(proDomain) + "';\n"
                + "if (process && process.env && (process.env.NODE_ENV === 'development' || process.env.mode === 'dev')) {\n"
                + "    locationPrefix = '" + trimSlash(testDomain) + "';\n"
                + "}\n"
                + "export const LocationPrefix = locationPrefix\n";
    }

    /** 域名统一为开头 // 相对协议。 */
    private static String trimSlash(String domain) {
        return "//" + domain.replaceAll("(^/+)", "").replaceAll("(/+$)", "");
    }

    /** 单个接口的 getFetcher 语句（按 biz 模板分派）。 */
    private String fetcherStatement(ResolvedEndpoint r) {
        return BIZ_YY.equals(biz) ? fetcherStatementYy(r) : fetcherStatementAxios(r);
    }

    /** header 参数产出行（追加进 headers 对象），如 "            'X-Trace-Id': req?.traceId,\n"；无则空串。 */
    private String headerParamLines(ApiEndpoint ep, String indent) {
        StringBuilder sb = new StringBuilder();
        for (ApiParam p : ep.params()) {
            if (p.kind() == ApiParam.Kind.HEADER) {
                sb.append(indent).append("            '").append(p.headerName()).append("': req?.").append(p.name()).append(",\n");
            }
        }
        return sb.toString();
    }

    /**
     * 单个接口的 getFetcher 语句（yy 模板的 GET/restful/POST 分支）。
     * header 参数只追加进已有的 headers 配置块（POST body/form-data）；GET/restful 不产出 config，header 仅入 req 类型。
     */
    private String fetcherStatementYy(ResolvedEndpoint r) {
        ApiEndpoint ep = r.endpoint;
        String method = ep.method().toLowerCase();
        String methodUppercase = ep.method().toUpperCase();
        String safeUri = ToSafeString.sanitizeApiUri(ep.uri());
        String key = methodUppercase + safeUri;
        String comment = comment(ep);
        String indent = "    ";

        if (safeUri.contains("{")) {
            /*
             * restful：{xxx} → ${req.xxx} 模板串。
             *
             * 2026-09-15 修（yy 模板）：原来这里**一律**把 `omit(req, [路径参数])` 当第二个参数（body）发出去，
             * 而生成的类型声明是 `{ id: ..., request: Body }` —— 「路径参数 + @RequestBody」的接口
             * （如 POST /api/moments/{id}/comments）会把 `{request:{...}}` 整个发出去，服务端拿不到 body 字段。
             * 现在与非 restful 的 JSON 分支对齐：有 body → `req?.<bodyName>`；没有 body 才 `omit(req, [...])`；
             * query 参数用 makeRequestUrl 拼到 URL 上（以前会被塞进 body）。
             */
            String[] info = ToSafeString.getUriRestfulInfo(safeUri);
            String params = "";
            if (info.length > 1) {
                List<String> ps = new ArrayList<>();
                for (int i = 1; i < info.length; i++) {
                    ps.add("'" + info[i] + "'");
                }
                params = String.join(",", ps);
            }
            boolean hasBody = ep.requestBodyType() != null && isBodyMethod(method);
            String urlExpr = "locationPrefix + `" + info[0] + "`";
            List<ApiParam> queryParams = ep.params().stream()
                    .filter(p -> p.kind() == ApiParam.Kind.QUERY)
                    .toList();
            if (!queryParams.isEmpty()) {
                String keysJson = queryParams.stream()
                        .map(p -> "'" + p.name() + "'")
                        .collect(Collectors.joining(","));
                urlExpr = "makeRequestUrl(" + urlExpr + ", pick(req, [" + keysJson + "]))";
            }
            if (hasBody) {
                return indent + "/**\n"
                        + indent + " * " + comment + "\n"
                        + indent + " */\n"
                        + indent + "\"" + key + "\": (req?: ApiModels[\"" + key + "\"][\"req\"]) => {\n"
                        + indent + "    return fetcher." + method + "(\n"
                        + indent + "        " + urlExpr + ",\n"
                        + indent + "        req?." + ep.requestBodyName() + ",\n"
                        + indent + "        {\n"
                        + indent + "          headers: {\n"
                        + indent + "            'Content-Type': 'application/json',\n"
                        + headerParamLines(ep, indent)
                        + indent + "          }\n"
                        + indent + "        }\n"
                        + indent + "    ) as Promise<ApiModels[\"" + key + "\"][\"res\"]>;\n"
                        + indent + "}\n";
            }
            return indent + "/**\n"
                    + indent + " * " + comment + "\n"
                    + indent + " */\n"
                    + indent + "\"" + key + "\": (req?: ApiModels[\"" + key + "\"][\"req\"]) => {\n"
                    + indent + "    return fetcher." + method + "(\n"
                    + indent + "        " + urlExpr + ",\n"
                    + indent + "        omit(req, [" + params + "])\n"
                    + indent + "    ) as Promise<ApiModels[\"" + key + "\"][\"res\"]>;\n"
                    + indent + "}\n";
        }

        if (method.equals("post")) {
            boolean hasBody = ep.requestBodyType() != null;
            List<ApiParam> queryParams = ep.params().stream()
                    .filter(p -> p.kind() == ApiParam.Kind.QUERY)
                    .toList();
            if (queryParams.isEmpty() && !hasBody) {
                // 无参数：默认 application/x-www-form-urlencoded
                return indent + "/**\n"
                        + indent + " * " + comment + "\n"
                        + indent + " */\n"
                        + indent + "\"" + key + "\": () => {\n"
                        + indent + "    return fetcher.post(\n"
                        + indent + "        locationPrefix + \"" + safeUri + "\",\n"
                        + indent + "    ) as Promise<ApiModels[\"" + key + "\"][\"res\"]>;\n"
                        + indent + "}\n";
            }
            if (hasBody) {
                List<String> requestParamKeys = queryParams.stream().map(ApiParam::name).toList();
                String keysJson = requestParamKeys.stream()
                        .map(k -> "'" + k + "'")
                        .collect(Collectors.joining(","));
                if (!requestParamKeys.isEmpty()) {
                    // requestBody + requestParam 组合：makeRequestUrl + pick + req?.<body>
                    return indent + "/**\n"
                            + indent + " * " + comment + "\n"
                            + indent + " */\n"
                            + indent + "\"" + key + "\": (req?: ApiModels[\"" + key + "\"][\"req\"]) => {\n"
                            + indent + "    return fetcher.post(\n"
                            + indent + "        makeRequestUrl(locationPrefix + \"" + safeUri + "\", pick(req, [" + keysJson + "])),\n"
                            + indent + "        req?." + ep.requestBodyName() + ",\n"
                            + indent + "        {\n"
                            + indent + "          headers: {\n"
                            + indent + "            'Content-Type': 'application/json',\n"
                            + headerParamLines(ep, indent)
                            + indent + "          }\n"
                            + indent + "        }\n"
                            + indent + "    ) as Promise<ApiModels[\"" + key + "\"][\"res\"]>;\n"
                            + indent + "}\n";
                }
                // 有 body 无 requestParam：JSON
                return indent + "/**\n"
                        + indent + " * " + comment + "\n"
                        + indent + " */\n"
                        + indent + "\"" + key + "\": (req?: ApiModels[\"" + key + "\"][\"req\"]) => {\n"
                        + indent + "    return fetcher.post(\n"
                        + indent + "        locationPrefix + \"" + safeUri + "\",\n"
                        + indent + "        req?." + ep.requestBodyName() + ",\n"
                        + indent + "        {\n"
                        + indent + "          headers: {\n"
                        + indent + "            'Content-Type': 'application/json',\n"
                        + headerParamLines(ep, indent)
                        + indent + "          }\n"
                        + indent + "        }\n"
                        + indent + "    ) as Promise<ApiModels[\"" + key + "\"][\"res\"]>;\n"
                        + indent + "}\n";
            }
            // 有参数无 body：makeFormData
            return indent + "/**\n"
                    + indent + " * " + comment + "\n"
                    + indent + " */\n"
                    + indent + "\"" + key + "\": (req?: ApiModels[\"" + key + "\"][\"req\"]) => {\n"
                    + indent + "    return fetcher.post(\n"
                    + indent + "        locationPrefix + \"" + safeUri + "\",\n"
                    + indent + "        makeFormData(req),\n"
                    + indent + "        {\n"
                    + indent + "          headers: {\n"
                    + indent + "            'Content-Type': 'multipart/form-data',\n"
                    + headerParamLines(ep, indent)
                    + indent + "          }\n"
                    + indent + "        }\n"
                    + indent + "    ) as Promise<ApiModels[\"" + key + "\"][\"res\"]>;\n"
                    + indent + "}\n";
        }

        // 其余方法：GET/DELETE 直传 req（query）；PUT/PATCH 有 @RequestBody 时发 req?.<bodyName>
        // （2026-09-15 修：以前 PUT/PATCH 把整个 req 当 body，服务端同样是 `{request:{...}}` 拿不到字段）
        if (isBodyMethod(method) && ep.requestBodyType() != null) {
            return indent + "/**\n"
                    + indent + " * " + comment + "\n"
                    + indent + " */\n"
                    + indent + "\"" + key + "\": (req?: ApiModels[\"" + key + "\"][\"req\"]) => {\n"
                    + indent + "    return fetcher." + method + "(\n"
                    + indent + "        locationPrefix + \"" + safeUri + "\",\n"
                    + indent + "        req?." + ep.requestBodyName() + ",\n"
                    + indent + "        {\n"
                    + indent + "          headers: {\n"
                    + indent + "            'Content-Type': 'application/json',\n"
                    + headerParamLines(ep, indent)
                    + indent + "          }\n"
                    + indent + "        }\n"
                    + indent + "    ) as Promise<ApiModels[\"" + key + "\"][\"res\"]>;\n"
                    + indent + "}\n";
        }
        return indent + "/**\n"
                + indent + " * " + comment + "\n"
                + indent + " */\n"
                + indent + "\"" + key + "\": (req?: ApiModels[\"" + key + "\"][\"req\"]) => {\n"
                + indent + "    return fetcher." + method + "(\n"
                + indent + "        locationPrefix + \"" + safeUri + "\",\n"
                + indent + "        req\n"
                + indent + "    ) as Promise<ApiModels[\"" + key + "\"][\"res\"]>;\n"
                + indent + "}\n";
    }

    /**
     * 单个接口的 getFetcher 语句（axios 模板）。
     * GET/DELETE 的 query 走 config.params，POST/PUT/PATCH 的 body 走第二参数；
     * header 参数产入 config.headers；响应统一 .then((r) => r.data)。
     */
    private String fetcherStatementAxios(ResolvedEndpoint r) {
        ApiEndpoint ep = r.endpoint;
        String method = ep.method().toLowerCase();
        String methodUppercase = ep.method().toUpperCase();
        String safeUri = ToSafeString.sanitizeApiUri(ep.uri());
        String key = methodUppercase + safeUri;
        String comment = comment(ep);
        String indent = "    ";
        String thenData = ").then((r) => r.data) as Promise<ApiModels[\"" + key + "\"][\"res\"]>";

        if (safeUri.contains("{")) {
            /*
             * restful：{xxx} → ${req.xxx} 模板串。
             *
             * 2026-09-15 修（axios 模板）：原来 POST/PUT/PATCH 一律把 `omit(req, [路径参数])` 当 body 发，
             * 而类型声明是 `{ id, request: Body }` → 服务端收到的是 `{request:{...}}`，body 字段全空
             * （duoyu-blog 的评论回复就是这么坏的）。有 @RequestBody 时改成 `req?.<bodyName>`，
             * query 参数进 config.params；只有「没有 body 的 POST/PUT/PATCH」才保持原来的 omit 当 body。
             */
            String[] info = ToSafeString.getUriRestfulInfo(safeUri);
            String omitArg = restfulOmitArg(info);
            String open = indent + "/**\n"
                    + indent + " * " + comment + "\n"
                    + indent + " */\n"
                    + indent + "\"" + key + "\": (req?: ApiModels[\"" + key + "\"][\"req\"]) => {\n"
                    + indent + "    return request." + method + "(\n"
                    + indent + "        locationPrefix + `" + info[0] + "`,\n";
            if (isBodyMethod(method) && ep.requestBodyType() != null) {
                List<String> queryKeys = ep.params().stream()
                        .filter(p -> p.kind() == ApiParam.Kind.QUERY)
                        .map(ApiParam::name)
                        .toList();
                String paramsExpr = queryKeys.isEmpty() ? null
                        : "pick(req, [" + queryKeys.stream()
                        .map(k -> "'" + k + "'")
                        .collect(Collectors.joining(",")) + "])";
                String config = axiosConfig(ep, "application/json", paramsExpr, indent);
                return open
                        + indent + "        req?." + ep.requestBodyName() + ",\n"
                        + (config != null ? config + ",\n" : "")
                        + indent + "    " + thenData + ";\n"
                        + indent + "}\n";
            }
            if (isBodyMethod(method)) {
                // 没有 body 的 POST/PUT/PATCH：omit 后的 req 作为 body（保持原行为）
                String config = axiosConfig(ep, null, null, indent);
                return open
                        + indent + "        " + omitArg + ",\n"
                        + (config != null ? config + ",\n" : "")
                        + indent + "    " + thenData + ";\n"
                        + indent + "}\n";
            }
            // GET/DELETE：omit 后的 req 作为 params
            String config = axiosConfig(ep, null, omitArg, indent);
            return open
                    + (config != null ? config + ",\n" : "")
                    + indent + "    " + thenData + ";\n"
                    + indent + "}\n";
        }

        if (method.equals("post")) {
            boolean hasBody = ep.requestBodyType() != null;
            List<ApiParam> queryParams = ep.params().stream()
                    .filter(p -> p.kind() == ApiParam.Kind.QUERY)
                    .toList();
            String open = indent + "/**\n"
                    + indent + " * " + comment + "\n"
                    + indent + " */\n"
                    + indent + "\"" + key + "\": (req?: ApiModels[\"" + key + "\"][\"req\"]) => {\n"
                    + indent + "    return request.post(\n";
            if (queryParams.isEmpty() && !hasBody) {
                // 无参数：仅可能带 header
                String config = axiosConfig(ep, null, null, indent);
                if (config == null) {
                    return open
                            + indent + "        locationPrefix + \"" + safeUri + "\",\n"
                            + indent + "    " + thenData + ";\n"
                            + indent + "}\n";
                }
                return open
                        + indent + "        locationPrefix + \"" + safeUri + "\",\n"
                        + indent + "        undefined,\n"
                        + config + ",\n"
                        + indent + "    " + thenData + ";\n"
                        + indent + "}\n";
            }
            if (hasBody) {
                List<String> requestParamKeys = queryParams.stream().map(ApiParam::name).toList();
                String urlExpr = "locationPrefix + \"" + safeUri + "\"";
                if (!requestParamKeys.isEmpty()) {
                    // requestBody + requestParam 组合：makeRequestUrl + pick + req?.<body>
                    String keysJson = requestParamKeys.stream()
                            .map(k -> "'" + k + "'")
                            .collect(Collectors.joining(","));
                    urlExpr = "makeRequestUrl(locationPrefix + \"" + safeUri + "\", pick(req, [" + keysJson + "]))";
                }
                // 有 body：JSON
                String config = axiosConfig(ep, "application/json", null, indent);
                return open
                        + indent + "        " + urlExpr + ",\n"
                        + indent + "        req?." + ep.requestBodyName() + ",\n"
                        + (config != null ? config + ",\n" : "")
                        + indent + "    " + thenData + ";\n"
                        + indent + "}\n";
            }
            // 有参数无 body：makeFormData
            String config = axiosConfig(ep, "multipart/form-data", null, indent);
            return open
                    + indent + "        locationPrefix + \"" + safeUri + "\",\n"
                    + indent + "        makeFormData(req),\n"
                    + (config != null ? config + ",\n" : "")
                    + indent + "    " + thenData + ";\n"
                    + indent + "}\n";
        }

        // GET/DELETE：query 走 params；PUT/PATCH：req 为 body
        String open = indent + "/**\n"
                + indent + " * " + comment + "\n"
                + indent + " */\n"
                + indent + "\"" + key + "\": (req?: ApiModels[\"" + key + "\"][\"req\"]) => {\n"
                + indent + "    return request." + method + "(\n"
                + indent + "        locationPrefix + \"" + safeUri + "\",\n";
        if (isGetOrDelete(method)) {
            String config = axiosConfig(ep, null, "req", indent);
            return open
                    + (config != null ? config + ",\n" : "")
                    + indent + "    " + thenData + ";\n"
                    + indent + "}\n";
        }
        // PUT/PATCH：有 @RequestBody 时发 req?.<bodyName>（2026-09-15 修，原因同 restful 分支）
        if (ep.requestBodyType() != null) {
            String bodyConfig = axiosConfig(ep, "application/json", null, indent);
            return open
                    + indent + "        req?." + ep.requestBodyName() + ",\n"
                    + (bodyConfig != null ? bodyConfig + ",\n" : "")
                    + indent + "    " + thenData + ";\n"
                    + indent + "}\n";
        }
        String config = axiosConfig(ep, null, null, indent);
        return open
                + indent + "        req,\n"
                + (config != null ? config + ",\n" : "")
                + indent + "    " + thenData + ";\n"
                + indent + "}\n";
    }

    private static boolean isBodyMethod(String method) {
        return method.equals("post") || method.equals("put") || method.equals("patch");
    }

    private static boolean isGetOrDelete(String method) {
        return method.equals("get") || method.equals("delete");
    }

    private static String restfulOmitArg(String[] info) {
        if (info.length <= 1) {
            return "req";
        }
        List<String> ps = new ArrayList<>();
        for (int i = 1; i < info.length; i++) {
            ps.add("'" + info[i] + "'");
        }
        return "omit(req, [" + String.join(",", ps) + "])";
    }

    /**
     * axios 模板的 config 参数块：GET/DELETE 时含 {@code params}；有 header 参数或 Content-Type 时产出 headers 对象。
     * 无需 config 时返回 null。
     */
    private String axiosConfig(ApiEndpoint ep, String contentType, String paramsExpr, String indent) {
        List<String> headers = new ArrayList<>();
        if (contentType != null) {
            headers.add("'Content-Type': '" + contentType + "'");
        }
        for (ApiParam p : ep.params()) {
            if (p.kind() == ApiParam.Kind.HEADER) {
                headers.add("'" + p.headerName() + "': req?." + p.name());
            }
        }
        if (paramsExpr == null && headers.isEmpty()) {
            return null;
        }
        List<String> top = new ArrayList<>();
        if (paramsExpr != null) {
            top.add("params: " + paramsExpr);
        }
        if (!headers.isEmpty()) {
            String entries = headers.stream()
                    .collect(Collectors.joining(",\n" + indent + "            "));
            top.add("headers: {\n" + indent + "            " + entries + ",\n" + indent + "          }");
        }
        StringBuilder sb = new StringBuilder();
        sb.append(indent).append("        {\n");
        for (int i = 0; i < top.size(); i++) {
            sb.append(indent).append("          ").append(top.get(i));
            sb.append(i < top.size() - 1 ? ",\n" : "\n");
        }
        sb.append(indent).append("        }");
        return sb.toString();
    }

    private static String comment(ApiEndpoint ep) {
        String c = ep.description().isEmpty() ? ep.source() : ep.description();
        return c.replaceAll("[\\r\\n]+", " ").replace("\"", "'").replace("*/", "* /").trim();
    }

    /** 生成 requests.ts 的 helper 函数块。 */
    private static final String HELPERS = """
            // helper 函数
            interface PlatObject {
              [k: string]: any
            }
            const makeFormData = (req: any) => {
              if (!req) return;

              const formData = new FormData();
              for (const key in req) {
                if (Object.prototype.hasOwnProperty.call(req, key)) {
                  const element = req[key];
                  formData.append(key, element);
                }
              }
              return formData;
            };
            const omit = (originalObject = {}, keysToOmit: string[] = []) => {
              const clonedObject: PlatObject = { ...originalObject };
              for (const path of keysToOmit) {
                delete clonedObject[path];
              }
              return clonedObject;
            };
            const makeRequestUrl = (url: string, params?: Record<string, any>) => {
              if (typeof params !== "undefined") {
                return url + "?" + new URLSearchParams(params);
              }
              return url;
            };
            const pick = (originalObject: Record<string, any> = {}, keysToPick: string[]) => {
              return keysToPick.reduce((acc, key) => {
                if (key in originalObject) {
                  return { ...acc, [key]: originalObject[key] };
                }
                return acc;
              }, {});
            }
            """;
}
