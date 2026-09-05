# modelgen-starter jar 包说明与发布指引

## 一、这个 jar 是干什么的

`io.github.chance722:modelgen-starter` 是一个 Spring Boot Starter。接入后，应用**启动时**自动扫描本服务所有 `@RestController`，生成 TypeScript 接口声明文件到前端目录，前端不用手写 `types.ts` / `api.ts`。

产物结构：

```
fe/src/models/
├── req/<Title>.ts     # 请求类型（Title = 方法+路径 sanitize，如 POSTApiChatSessions）
├── res/<Title>.ts     # 响应类型（类型名 = Title + "Res"）
├── requests.ts        # 请求封装入口（biz=axios，AxiosInstance 工厂）
└── fetchers.ts        # axios 实例聚合入口
```

### 1.1 背景与动机

前后端一体项目的接口定义已存在于本仓库的 Java Controller 中，理论上可由前端或 AI 直接阅读后端代码推断字段类型。然而实际落地存在以下约束，故引入本 jar 在启动期自动生成声明文件：

- **结果确定性**：AI 检索并推断字段类型具有概率性——复杂泛型、嵌套/循环引用、`Optional` 组合场景下易产生推断偏差且不可复现。本 jar 基于反射与固定规则映射，输出可确定、可复现，可作为前后端契约。
- **降低 AI 检索成本**：避免每次由 AI 检索后端 Controller 与 model 类推断类型（多轮检索产生可观 token 开销）；本 jar 于启动时一次性生成。
- **字段映射规则统一**：Java → TS 并非一一对应，需固化一套映射规则（`long`→`number|string`、枚举→union、`Optional<T>`→`T|null`、`List<T>`→`T[]`、`@NotNull`→必填等）。规则内聚于 jar，前后端长期对齐、不漂移。
- **零人工维护**：后端接口变更后，重启即自动重新生成，前端无需手写或手工维护 `types.ts` / `api.ts`。
- **请求模板可选**：默认 `biz=axios`（前端标准 axios，请求封装入口为 `AxiosInstance` 工厂）；保留 `biz=yy`（`@yy/fetcher`）兼容模板，若前端还依赖 `@yy/fetcher` 生态生成的其他项目接口，两套产物格式一致，可合并进同一套 `models` / `fetchers` 统一管理。
- **幂等与低接入成本**：内容未变化不覆写，避免产生无意义 git 变更；前后端同域时留空 `pro-domain` 即走相对路径，仅需声明依赖即可使用。

### 1.2 为什么做成 Starter（依赖），而不是 Maven Plugin

直觉上"扫描接口、生成声明文件"像构建期任务，很多人会问为什么不做成 Maven 插件。答案是：**接口定义的数据来源决定了形态**。

| 维度 | Starter（本方案） | Maven Plugin |
|---|---|---|
| 执行时机 | **运行期**：应用启动时 | **构建期**：绑定某个 phase（如 `generate-resources`） |
| 跑在哪个进程 | 应用 JVM 内，有 Spring 容器 | Maven 构建 JVM 内，**没有 Spring 容器** |
| 怎么拿到 Controller | 注入 `RequestMappingHandlerMapping` 运行时反射 | 只能静态扫描 class 字节码 / 源码（ASM / javaparser） |
| 准确性 | 高——拿到的是运行时**真正生效**的端点映射 | 低——继承的映射、类级 `@RequestMapping` 前缀、条件装配都容易漏 |
| 能否用宿主 bean / 配置 | 能，可注入任意 bean、读 Apollo 等 | 不能，只能读 pom 属性与命令行参数 |
| 接入成本 | 一行 dependency，零配置 | 消费方要加 plugin + execution 配置 |

- **核心原因**：本方案靠运行时反射拿 `RequestMappingHandlerMapping`，这是 Spring 容器里最终注册好的"活"端点——plugin 的构建进程里根本没有 Spring 容器，拿不到这一层。换成静态扫描要么不准、要么要把 Spring 映射规则（类级/方法级路径拼接、继承、条件装配）重实现一遍，成本和风险都高。
- **换形态成本低**：`core` 包与"从哪拿端点"已解耦（`EndpointCollector` 是 SPI 接口）。若未来出现"不想启动应用 / 想对任意项目静态生成"的场景，只需实现一个新的 `EndpointCollector` 再套一层 Maven Mojo，生成 TS 的 core 逻辑一行不用改。
- **代价与对策**：Starter 的写盘副作用发生在**每次应用启动时**，因此生产环境必须显式关闭（见下方「4.1 生产环境注意」）。

## 二、生成流程

`modelgen-starter` 把"前端拿接口声明"做成后端自服务组件：应用启动时反射扫描 Controller，按固定规则映射生成 TS 声明文件，前端无需手工同步。

| 环节 | 说明 |
|---|---|
| 接口定义来源 | 反射扫描本服务 `@RestController`（运行时 `RequestMappingHandlerMapping`） |
| 触发时机 | 应用启动时自动执行 |
| 产物 | `req/res/*.ts` + `requests.ts` + `fetchers.ts` |
| 类型映射 | `long`→`number\|string`、`List<T>`→`T[]`、枚举→union、`Optional<T>`→`T\|null`、`@NotNull`→必填 等 |
| requests.ts 模板 | `biz=axios`（默认）/ `biz=yy`（`@yy/fetcher` 兼容） |

接入后效果等同于：后端每次启动，自动帮你把当前接口的声明文件同步一遍，前端拿到的就是现成的类型与请求封装。

## 三、开发与发布流程

### 1. 环境要求

- JDK 17+、Maven 3.9+

### 2. 开发与本地验证

```bash
mvn test        # 跑全部单测（core 为纯 JUnit）
mvn install     # 装进本地仓库，接入方本机即可引用
```

### 3. 发布到 GitHub Packages

本仓库已配置 `distributionManagement` 指向 GitHub Packages（`maven.pkg.github.com/Chance722/modelgen-starter`），支持自动与手动两种发布：

**自动发布（推荐）**：push 一个 `v*` 标签（如 `v1.0.0`），`.github/workflows/publish.yml` 自动跑测试并 `mvn deploy`。工作流用仓库自带的 `GITHUB_TOKEN`，无需手动配凭据。

**手动发布**：本机 `~/.m2/settings.xml` 配 GitHub PAT（GitHub → Settings → Developer settings → Personal access tokens，勾选 `read:packages` + `write:packages`）：

```xml
<servers>
  <server>
    <id>github</id>
    <username>Chance722</username>
    <password>你的PAT</password>
  </server>
</servers>
```

然后 `mvn deploy`。

### 3.1 版本与覆盖规则

GitHub Packages 与 Maven Central 不同：**没有快照/正式两个仓之分，所有版本在同一 registry，且任何已发布版本（含 `-SNAPSHOT`）都不可覆盖**——发布已存在的版本号会报 409。

因此发布策略建议：本地开发用 `mvn install` 联调；需要发布给接入方时直接升正式版本号（如 `1.0.0` → `1.0.1`），一次成型。发布前务必先本地 `mvn test`。

### 3.2 接入方如何引用

接入方 pom 需加 GitHub Packages 仓库 + 依赖（见下方「4. 接入方使用」），并在 `~/.m2/settings.xml` 配 GitHub PAT（`read:packages` 即可）供认证。

快照依赖的坑：若用 `-SNAPSHOT` 版本，Maven 默认一天只检查一次远端快照更新，接入方可能用到缓存的旧 jar——构建时加 `-U` 强制检查，或直接升版本号（新版本号本地无缓存会自动拉取）。

**怎么确认接入方拉到新版**：重启后看启动日志 `[modelgen] generated N endpoints, M files ... output <项目根>\fe\src\models`，输出到 `fe/src/models` 即新版生效；若跑到根目录 `src/models` 说明还在用旧 jar。

### 4. 接入方使用

**接入方配置**（GitHub Packages 需仓库 + 认证）：

```xml
<repositories>
  <repository>
    <id>github</id>
    <url>https://maven.pkg.github.com/Chance722/modelgen-starter</url>
  </repository>
</repositories>

<dependencies>
  <dependency>
    <groupId>io.github.chance722</groupId>
    <artifactId>modelgen-starter</artifactId>
    <version>1.0.0</version>
  </dependency>
</dependencies>
```

并在 `~/.m2/settings.xml` 配 GitHub PAT（`read:packages` 即可）。配好后启动即生效，**不需要配任何 `modelgen:` 配置块**——所有项都有默认值：

| 配置项 | 默认值 |
|---|---|
| `enabled` | `true`（不配也生效） |
| `output-dir` | 固定默认 `fe/src/models`（不存在则自动创建；不依赖本地目录结构，Windows/Mac/CI 一致） |
| `source-root` | 自动探测 `src/main/java` |
| `include-packages` | 空 = 扫全部 `@RestController` |
| `exclude-uris` | 默认排除 `/error` |
| `biz` | `axios`（默认，前端需安装 axios）；`yy`（`@yy/fetcher` 兼容） |

**只有非常规场景才需要显式配置**，例如：前端目录不是 `fe/src/models`、要排除某接口、前后端分域。此时才在 `application.yml` 加配置块（下面是示例，按需删减，不需要的项别写）：

```yaml
modelgen:
  output-dir: fe/src/models       # 前端目录非标准位置时指定
  include-packages:               # 只想扫某包时指定
    - com.example.agent
  exclude-uris:                   # 追加排除（默认已排除 /error）
    - /ping
  pro-domain: api.example.com     # 前后端分域时才配；同域留空=相对路径
  test-domain: test.api.example.com
```

启动后日志出现 `[modelgen] generated N endpoints, M files` 即成功。

### 4.1 生产环境注意（务必阅读）

本 Starter 会在应用**每次启动时**向 `fe/src/models` 写盘，属于运行期副作用。生产环境请务必显式关闭，避免线上实例启动时重复写文件：

```yaml
# application-prod.yml
modelgen:
  enabled: false
```

两点提醒：

- **配置优先级**：`modelgen.enabled` 遵循 Spring 配置源优先级——`命令行参数 > 环境变量 > application-prod.yml > Apollo > application.yml`。如果 Apollo 等外部配置源里也配了 `modelgen.enabled=true`，会覆盖 yml 里的 `false`。最稳妥的做法是用环境变量 `MODELGEN_ENABLED=false`（优先级最高、不受 Apollo 覆盖）。
- **验证生效**：启动日志**不出现** `[modelgen] generated ...` 即说明已关闭；若出现说明开关未生效，检查是否有更高优先级配置源覆盖。
