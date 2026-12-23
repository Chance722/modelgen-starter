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

### 3. 发布到 Maven Central（推荐）

仓库已配置 `central` profile：`maven-source-plugin` 产出 `-sources.jar`、`maven-javadoc-plugin` 产出 `-javadoc.jar`、`maven-gpg-plugin` 为所有产物生成 `.asc` 签名、`central-publishing-maven-plugin` 打包上传到 Central Portal 并自动发布。

push 一个与 `pom.xml` 版本一致的新 `v*` 标签会触发 `.github/workflows/publish-central.yml` 自动执行 `mvn -B -Pcentral deploy`；也可在 GitHub 仓库 Actions 页面手动触发 `workflow_dispatch`。

#### 3.1 首次发布前的一次性准备

1. **登录 Central Portal 并确认 namespace**
   - 打开 https://central.sonatype.com/ ，用 GitHub 账号 `Chance722` 登录（Sign In）。
   - 确认名下已有 namespace `io.github.chance722`（右上角账号 → View Namespaces）；若没有，点 Add Namespace 添加 `io.github.chance722` 并按页面提示通过 GitHub 验证。
   - namespace 验证通过后，`io.github.chance722` 坐标才允许发布。

2. **生成 GPG 密钥、上传公钥、导出私钥**

   本机需有 `gpg`（Windows 可用 Git Bash 自带的 gpg，或安装 Gpg4win）：

   ```bash
   gpg --full-generate-key
   # 选 RSA and RSA (default) 或 RSA (sign only)，4096 bit，设置 passphrase
   gpg --list-secret-keys --keyid-format=long
   # 记下 sec 行里的 KEY_ID（如 rsa4096/ABCD1234EF567890 中 / 后面的 16 位）
   gpg --keyserver keyserver.ubuntu.com --send-keys <KEY_ID>
   gpg --armor --export-secret-keys <KEY_ID> > gpg-private-key.asc
   ```

   - Central 验证签名时会从公钥服务器拉取公钥，支持的服务器：`keyserver.ubuntu.com`、`keys.openpgp.org`、`pgp.mit.edu`，至少上传一个（推荐 `keyserver.ubuntu.com`）。
   - `gpg-private-key.asc` 是私钥，**不要提交到仓库或发给他人**，只填入 GitHub Secrets。

3. **生成 Central Portal User Token**
   - 打开 https://central.sonatype.com/usertoken ，点 **Generate User Token**，设置名称和有效期。
   - 弹窗会显示 Username 和 Password（只显示一次），这就是发布凭据；**不是** Central Portal 的登录密码，也不是 GitHub 密码。

4. **在 GitHub 仓库配置 Secrets**（Settings → Secrets and variables → Actions → New repository secret）

   | Secret | 值 |
   |---|---|
   | `GPG_PRIVATE_KEY` | `gpg-private-key.asc` 的完整文本（含 BEGIN/END 行） |
   | `GPG_PASSPHRASE` | 生成 GPG 密钥时设置的 passphrase |
   | `CENTRAL_USERNAME` | User Token 的 Username |
   | `CENTRAL_PASSWORD` | User Token 的 Password |

#### 3.2 发布

##### 一键脚本（推荐）

前提：4 个 Secrets 已配置；本地在 `main` 分支且工作区干净；能正常 `git push` 到 GitHub；本机有 Node 18+、Maven、JDK 17+。**本地不需要配置 GPG / Central Token**，签名与上传由 GitHub Actions 完成。

```bash
npm run release                # 默认 patch +1（按 pom 当前版本自动加 1）
npm run release -- 1.1.0       # 指定目标版本
npm run release -- --minor     # 升 minor（x.y.z -> x.(y+1).0）
npm run release -- --major     # 升 major（x.y.z -> (x+1).0.0）
npm run release -- --dry-run   # 只检查并打印计划，不改文件/不提交/不推送
```

脚本按顺序做：

1. 校验在 `main`、工作区干净、目标版本为合法 `x.y.z` 且大于当前版本、本地/远端没有同名标签、Maven Central 尚无该版本；
2. 更新 `pom.xml`、`README.md`、`docs/publish-guide.md` 中当前版本的依赖示例；
3. 本地执行 `mvn -B -Pcentral package`：跑全部单测并预检 sources/javadoc 产物（不签名、不上传）；
4. `git commit -m "chore: release v<version>"` → push `main` → 创建并推送标签 `v<version>`；
5. 标签触发 `.github/workflows/publish-central.yml`，Actions 在云端跑 `mvn -B -Pcentral deploy`，插件校验后自动发布（`autoPublish=true`、`waitUntil=published`），日志出现 `BUILD SUCCESS` 即成功。

注意：标签名必须与 `pom.xml` 的 `<version>` 一致；版本已发布不可覆盖，也不能移动/复用旧标签。预检失败时脚本会恢复版本文件改动，不会留下半成品提交。

##### 手动发布（与脚本等价）

1. 在 `pom.xml` 升 `<version>` 为新版本（`x.y.z`），同步更新 README / 文档中的依赖示例；
2. 执行 `mvn -B -Pcentral package`（单测 + sources/javadoc 预检）并通过；
3. 提交并推送 `main`；
4. 创建并推送对应标签：

   ```bash
   git tag vX.Y.Z
   git push origin vX.Y.Z
   ```

发布状态可在 https://central.sonatype.com/publishing/deployments 查看。

- **手动触发**：GitHub 仓库 Actions → Publish to Maven Central → Run workflow（需先配好上述 Secrets）。

- **本机手动发布**：本机 `~/.m2/settings.xml` 配置 central User Token，并确保本机 gpg 已导入私钥、已设置 `MAVEN_GPG_PASSPHRASE` 环境变量，然后执行 `mvn -Pcentral deploy`：

  ```xml
  <settings xmlns="http://maven.apache.org/SETTINGS/1.0.0">
    <servers>
      <server>
        <id>central</id>
        <username>User Token 的 Username</username>
        <password>User Token 的 Password</password>
      </server>
    </servers>
  </settings>
  ```

- **本地预检（不联网、不上传）**：`mvn -Pcentral -DskipUpload=true deploy` 只生成并签名发布包，输出在 `target/central-publishing/central-bundle.zip`。

> 刚发布成功后，Maven Central 同步和索引更新需要一些时间，消费方可能要稍等一段时间才能直接解析到新版本。

### 3.3 版本与覆盖规则

Maven Central 的正式版本**不可覆盖、不可删除**，版本号也不能以 `-SNAPSHOT` 结尾；发布已存在的版本会校验失败。

发布策略：本地开发用 `mvn install` 联调；要发布时用 `npm run release`（或手动升正式版本号并打新标签），每次都是新版本号。`v1.0.0` 标签指向旧提交（缺少后续修复），首次发布到 Central 使用的是 `1.0.1`。

### 3.4 接入方如何引用

Maven Central 是 Maven 的默认仓库，接入方**无需配置 `<repositories>`，也无需 PAT / `settings.xml` 认证**，直接声明依赖即可（见下方「4. 接入方使用」）。若使用公司私服/镜像，确保其已代理 Maven Central。

快照依赖的坑：本项目发布正式版本，不使用 `-SNAPSHOT`。

**怎么确认接入方拉到新版**：重启后看启动日志 `[modelgen] generated N endpoints, M files ... output <项目根>\fe\src\models`，输出到 `fe/src/models` 即新版生效；若跑到根目录 `src/models` 说明还在用旧 jar。

### 3.5 发布到 GitHub Packages（可选，保留原有方式）

仓库同时保留 `github-packages` profile 与 `.github/workflows/publish.yml`：push `v*` 标签会自动跑测试并 `mvn -B -Pgithub-packages deploy`，用仓库自带的 `GITHUB_TOKEN`，无需额外 Secrets。

手动发布：`~/.m2/settings.xml` 配 GitHub PAT（需 `read:packages` + `write:packages`），再执行 `mvn -Pgithub-packages deploy`：

```xml
<servers>
  <server>
    <id>github</id>
    <username>Chance722</username>
    <password>你的PAT</password>
  </server>
</servers>
```

GitHub Packages 的包版本同样不可覆盖。消费方若从 GitHub Packages 拉取，需要额外配置仓库和 PAT（`read:packages`）：

```xml
<repositories>
  <repository>
    <id>github</id>
    <url>https://maven.pkg.github.com/Chance722/modelgen-starter</url>
  </repository>
</repositories>
```

### 4. 接入方使用

**接入方配置**（Maven Central 直接依赖，无需额外仓库或认证）：

```xml
<dependencies>
  <dependency>
    <groupId>io.github.chance722</groupId>
    <artifactId>modelgen-starter</artifactId>
    <version>1.0.1</version>
  </dependency>
</dependencies>
```

配好后启动即生效，**不需要配任何 `modelgen:` 配置块**——所有项都有默认值：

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
