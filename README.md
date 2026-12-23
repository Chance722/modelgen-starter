# modelgen-starter

**可复用的 Spring Boot Starter**：任意 Spring Boot MVC 项目启动时，自动扫描本服务的 `@RestController`，生成 TypeScript 接口声明文件到前端目录，避免前端手写 `types.ts` / `api.ts`。

## 工作原理

```
Spring Boot 启动
  → 读到 AutoConfiguration.imports
  → ModelgenAutoConfiguration 生效（宿主有 @RestController + MVC）
  → 装配 SpringEndpointCollector（注入 RequestMappingHandlerMapping）
  → ModelgenRunner（ApplicationRunner）执行：
      collect() 扫所有 Controller          ← 反射，不依赖源码布局
      → TsFileGenerator 生成 req/res/requests/fetchers（按 biz 模板，默认 axios）
      → SafeFileWriter 幂等写盘（内容不变不覆盖）
```

- `core` 包（`io.github.chance722.modelgen.core.*`）纯 Java、不认识 Spring，可单独单测；
- `spring` 包（`io.github.chance722.modelgen.spring.*`）负责采集与触发；
- 产物结构：`req/<Title>.ts`、`res/<Title>.ts`、`requests.ts`、`fetchers.ts`；请求模板默认 `biz=axios`（前端用 axios），`biz=yy`（`@yy/fetcher`）兼容旧接入方。

## 依赖坐标

```xml
<dependency>
  <groupId>io.github.chance722</groupId>
  <artifactId>modelgen-starter</artifactId>
  <version>1.0.1</version>
</dependency>
```

## 使用步骤

1. **加依赖**：如上 pom 依赖。
2. **（可选）配置**：默认零配置即可运行——`enabled` 默认 true、`output-dir` 固定默认 `fe/src/models`（目录不存在会自动创建）、`include-packages` 默认扫全部。只有非常规场景（前端目录非标准、要排除接口、前后端分域）才需要加 `modelgen:` 块，见下方配置项全表。配置可放 `application.yml`，或独立 `modelgen.yml` + `spring.config.import: optional:classpath:modelgen.yml`。
3. **启动即生成**：`mvn spring-boot:run`（或正常启动），观察日志 `[modelgen] generated ... endpoints, ... files`。

## 配置项全表

```yaml
modelgen:
  enabled: true                    # 是否启用（默认 true，未配置也生效；生产环境务必显式关闭，见下方「注意事项」）
  output-dir: fe/src/models        # 输出目录（相对项目根目录）；留空 = 固定默认 fe/src/models（无则自动创建）
  source-root: src/main/java       # 源码根目录，用于解析 Controller 方法 Javadoc 作为中文接口注释
                                   #   留空自动探测 src/main/java；配为空字符串可关闭 Javadoc 解析
  biz: axios                       # 业务模板：axios（默认，前端需安装 axios）/ yy（@yy/fetcher 兼容）
  pro-domain:                      # 生产域名（空 = 相对路径 /api，前后端同域时用）
  test-domain:                     # 测试域名（配了 pro-domain 后，dev 环境自动切到它）
  required-by-default: false       # true 时无 @Nullable 的字段即必填；false 时有校验注解(@NotNull/@NotBlank/@NotEmpty)才必填
  enum-as-union: true              # 枚举映射为字符串联合类型 'A' | 'B'；false 时简并为 string | number
  include-packages:                # 扫描包范围（空 = 扫全部 @RestController）
    - com.example.agent
  exclude-uris:                    # 排除端点 URI（前缀匹配），默认排除 /error
    - /error
    - /ping
  output:
    fetchers-file: true            # 是否生成 fetchers.ts 聚合入口（axios 实例 / @yy/fetcher）
    req-additional-properties: true # req 类型是否追加 [k: string]: any
    res-additional-properties: true # res 类型是否追加 [k: string]: any
```

> `enabled: false` 时完全跳过生成；其余配置留空走默认。加依赖 + 空配置 = 也能跑（输出目录固定 `fe/src/models`，无则自动创建）。

## 类型映射规则

| Java 类型 | TS 类型 |
|---|---|
| `byte/short/int/long/float/double/char/String/date` | `number \| string` |
| `boolean` | `boolean` |
| `BigDecimal` | `string \| number` |
| `List<T>` / `Set<T>` / `Collection<T>` | `T[]`（递归） |
| `Map<K,V>` | `Record<string, V>` |
| 枚举 | `'A' \| 'B' \| ...`（可配切回 `string \| number`） |
| 自定义 POJO / record | 独立 `export interface`（嵌套类型同文件内联，循环引用防爆） |
| `Optional<T>` / `@Nullable` 字段 | `T \| null` 且字段 optional |
| SSE（`SseEmitter`）/ `void` | 不生成 res 文件，WARN 提示 |

## 生成产物示例

```
fe/src/models/
├── req/<Title>.ts        # 请求类型（Title = toSafeString(METHOD + uri)，如 POSTApiChatSessions）
├── res/<Title>.ts        # 响应类型（类型名 = Title + "Res"）
├── requests.ts           # 请求封装入口（biz=axios，AxiosInstance 工厂）
└── fetchers.ts           # axios 实例聚合入口（modelgen.output.fetchers-file 控制）
```

## 构建与发布

### 本地使用（install）

```bash
mvn install      # 装入本地仓库 ~/.m2/repository/io/github/chance722/modelgen-starter/
```

### 发布到 Maven Central（推荐）

本仓库已配置 `central` profile（sources/javadoc、GPG 签名、`central-publishing-maven-plugin`）。push 一个与 `pom.xml` 版本一致的新 `v*` 标签会触发 `.github/workflows/publish-central.yml`，自动跑测试并发布到 Maven Central（Sonatype Central Portal）。

**一键发布（推荐）**：在干净的 `main` 分支执行，脚本会自动升版本、更新依赖示例、跑 `mvn -Pcentral package` 预检、提交推送并打标签触发自动发布：

```bash
npm run release                # 默认 patch +1（按 pom 当前版本自动加 1）
npm run release -- 1.1.0       # 指定目标版本
npm run release -- --minor     # 升 minor
npm run release -- --major     # 升 major
npm run release -- --dry-run   # 只预演，不改文件/不提交/不推送
```

也可以不用脚本，手动升 `pom.xml` 版本后提交并推送对应的 `v<version>` 标签；具体步骤见 `docs/publish-guide.md`。

首次发布前需要一次性准备 Central Portal namespace、GPG 密钥、User Token 和 GitHub Secrets，步骤见 `docs/publish-guide.md`。

> Maven Central 版本**不可覆盖**且不能是 `-SNAPSHOT`：每个新版本都要升 `pom.xml` 版本号并用新的 `v<version>` 标签；标签和 `pom.xml` 版本必须一致。

**你的其他项目引用**：Maven Central 是 Maven 默认仓库，无需配置 `<repositories>`、无需 PAT，直接加依赖即可：

```xml
<dependency>
  <groupId>io.github.chance722</groupId>
  <artifactId>modelgen-starter</artifactId>
  <version>1.0.1</version>
</dependency>
```

### 发布到 GitHub Packages（可选）

仓库同时保留原有 GitHub Packages 发布能力（`github-packages` profile + `.github/workflows/publish.yml`，push `v*` 标签同样会自动发布）。手动发布用 `mvn -Pgithub-packages deploy`，消费方仍需配置 GitHub Packages 仓库和 PAT（`read:packages`），详见 `docs/publish-guide.md`。

### 前提

- 宿主是 Spring Boot MVC 项目（有 `@RestController`）。
- 前端需安装 `axios`（默认 biz=axios 模板依赖它；biz=yy 时改用 `@yy/fetcher`）；前后端同域可留空 `pro-domain` 用相对路径。

## 验证方式

```bash
# starter 自身单测（core 纯 JUnit，不依赖 Spring；spring 包为完整 Boot 上下文冒烟）
mvn test
```

## 注意事项

- **生产环境务必显式关闭**：本 Starter 会在应用**每次启动时**向 `fe/src/models` 写盘，属于运行期副作用。生产 profile 请配置 `modelgen.enabled: false`（例如 `application-prod.yml` 中加 `modelgen.enabled: false`），避免线上实例启动时重复写文件；并注意 Apollo、环境变量等更高优先级配置源可能覆盖 yml 中的 `false`。
- **幂等**：内容相同不覆盖（保持 mtime），内容变化才更新。
- **SSE 端点**（`ResponseEntity<SseEmitter>`）不生成 res 文件、不进 `ApiModels`/`getFetchers`，日志 WARN 提示。
- **响应语义**：生成的 `res` 类型 = 接口**完整响应体**（如外层 `{ code, message, data }` + `data` 展开为实际字段结构，与后端字段一一对应），不做运行时解包；`@RequestHeader` 参数进 req 类型并产出到调用 `headers`，`@CookieValue` 只进 req 类型（浏览器自动携带 cookie），`Map`/`HttpHeaders` 整包形式不采集。
- **控制台日志为英文**（兼容 Windows GBK 与 Mac UTF-8）；生成的 TS 文件内容为 UTF-8。
- **类型名冲突**：两个端点 sanitize 后同名时，后者加数字后缀（`GETApiXY`、`GETApiXY2`）并 WARN。
- 生成文件带 `/* eslint-disable */`、`/* tslint:disable */`、`// @ts-nocheck`，前端构建会跳过。

## License

[MIT](LICENSE) © Chance722
