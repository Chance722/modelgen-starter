#!/usr/bin/env node
/**
 * modelgen-starter 一键发布脚本
 *
 * 流程：校验干净 main 工作区 → 计算新版本 → 更新 pom/README/发布文档 →
 *      本地 mvn package 预检（单测 + sources/javadoc）→ commit → push main →
 *      打并推送 v<version> 标签，触发 GitHub Actions 自动发布到 Maven Central。
 *
 * 用法：
 *   npm run release                  # 默认 patch +1
 *   npm run release -- 1.1.0         # 指定版本
 *   npm run release -- --minor       # 升 minor
 *   npm run release -- --major       # 升 major
 *   npm run release -- --dry-run     # 预演，不修改文件、不提交、不推送
 */

import { spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const ARTIFACT_ID = "modelgen-starter";
const GROUP_PATH = "io/github/chance722/modelgen-starter";
const VERSION_FILES = ["pom.xml", "README.md", "docs/publish-guide.md"];
const HELP = `
用法：
  npm run release                 按 pom 当前版本自动升 patch（x.y.z -> x.y.(z+1)）
  npm run release -- 1.1.0        指定新版本
  npm run release -- --patch      升 patch
  npm run release -- --minor      升 minor
  npm run release -- --major      升 major
  npm run release -- --dry-run    只预演，不修改文件/不提交/不推送
  npm run release -- --help       显示帮助

要求：当前在 main 分支、工作区干净，且本机可执行 git / mvn / node。
说明：发布由 "git push origin v<version>" 触发的 GitHub Actions 完成；
     本地不需要配置 GPG，但仓库 Secrets 必须已配好。
`.trim();

class ReleaseError extends Error {}

function log(message) {
  console.log(`[release] ${message}`);
}

function fail(message) {
  throw new ReleaseError(message);
}

function parseArgs(argv) {
  const options = { dryRun: false, bump: null, version: null, help: false };
  for (const arg of argv) {
    if (arg === "--dry-run") options.dryRun = true;
    else if (arg === "--help" || arg === "-h") options.help = true;
    else if (arg === "--patch" || arg === "--minor" || arg === "--major") {
      if (options.bump) fail(`同时指定了多个版本升级参数：--${options.bump} 与 ${arg}`);
      options.bump = arg.slice(2);
    } else if (arg.startsWith("-")) {
      fail(`未知参数 ${arg}（使用 --help 查看用法）`);
    } else if (options.version) {
      fail(`只能指定一个目标版本：已有 ${options.version}，又给了 ${arg}`);
    } else {
      options.version = arg;
    }
  }
  if (options.version && options.bump) {
    fail(`不能同时指定目标版本 ${options.version} 和 --${options.bump}`);
  }
  return options;
}

function parseVersion(raw, label = "版本号") {
  const m = /^(\d+)\.(\d+)\.(\d+)$/.exec(raw);
  if (!m) {
    fail(`${label} "${raw}" 不合法：必须是 x.y.z 三段数字（正式版，不带 -SNAPSHOT / 前缀 v）`);
  }
  return m.slice(1).map((n) => Number(n));
}

function formatVersion([major, minor, patch]) {
  return `${major}.${minor}.${patch}`;
}

function compareVersions(a, b) {
  for (let i = 0; i < 3; i++) {
    if (a[i] !== b[i]) return a[i] - b[i];
  }
  return 0;
}

function nextVersion(currentRaw, options) {
  const current = parseVersion(currentRaw, "pom.xml 当前版本");
  if (options.version) {
    const explicit = parseVersion(options.version, "目标版本");
    if (compareVersions(explicit, current) <= 0) {
      fail(`目标版本 ${options.version} 必须大于当前版本 ${currentRaw}`);
    }
    return formatVersion(explicit);
  }
  const [major, minor, patch] = current;
  if (options.bump === "major") return formatVersion([major + 1, 0, 0]);
  if (options.bump === "minor") return formatVersion([major, minor + 1, 0]);
  return formatVersion([major, minor, patch + 1]);
}

function run(command, args, { capture = false, allowFailure = false } = {}) {
  const shell = process.platform === "win32" && command === "mvn";
  const result = spawnSync(command, args, {
    cwd: ROOT,
    stdio: capture ? ["ignore", "pipe", "pipe"] : "inherit",
    encoding: "utf8",
    shell,
  });
  if (result.error) {
    if (allowFailure) return result;
    fail(`无法执行 ${command}：${result.error.message}`);
  }
  if (result.status !== 0) {
    const detail = capture ? `${result.stdout ?? ""}${result.stderr ?? ""}`.trim() : "";
    const message = `${command} ${args.join(" ")} 执行失败（exit ${result.status}）${detail ? `\n${detail}` : ""}`;
    if (allowFailure) {
      result.failureMessage = message;
      return result;
    }
    fail(message);
  }
  return result;
}

function git(args, options) {
  return run("git", args, options);
}

function readVersion(content) {
  const re = new RegExp(`(<artifactId>${ARTIFACT_ID}</artifactId>\\s*<version>)([^<]+)(</version>)`);
  const m = re.exec(content);
  if (!m) fail(`pom.xml 中找不到 ${ARTIFACT_ID} 的版本号`);
  return m[2].trim();
}

function replaceVersionTags(content, oldVersion, newVersion) {
  const from = `<version>${oldVersion}</version>`;
  const to = `<version>${newVersion}</version>`;
  return content.split(from).length - 1;
}

function checkPreconditions(newVersion, currentVersion) {
  if (!fs.existsSync(path.join(ROOT, ".github/workflows/publish-central.yml"))) {
    fail("找不到 .github/workflows/publish-central.yml，无法确认自动发布工作流");
  }
  const branch = git(["branch", "--show-current"], { capture: true }).stdout.trim();
  if (branch !== "main") {
    fail(`请在 main 分支执行发布（当前分支：${branch || "detached HEAD"}）`);
  }
  const status = git(["status", "--porcelain"], { capture: true }).stdout.trim();
  if (status) {
    fail(
      "工作区不干净，请先提交或清理后再发布（脚本不会把未提交改动带进发布）：\n" +
        status
          .split(/\r?\n/)
          .map((line) => `  ${line}`)
          .join("\n"),
    );
  }
  git(["remote", "get-url", "origin"], { capture: true });
  const localTag = git(["tag", "--list", `v${newVersion}`], { capture: true }).stdout.trim();
  if (localTag) fail(`本地已存在标签 ${localTag}，不能重复使用已发布/已建标签`);
  const remoteTag = git(
    ["ls-remote", "--tags", "origin", `refs/tags/v${newVersion}`],
    { capture: true },
  ).stdout.trim();
  if (remoteTag) fail(`远端已存在标签 v${newVersion}，请换一个更高的新版本`);
  if (newVersion === currentVersion) fail(`新版本 ${newVersion} 与当前版本相同`);
}

async function checkCentralNotPublished(newVersion) {
  const url = `https://repo1.maven.org/maven2/${GROUP_PATH}/${newVersion}/${ARTIFACT_ID}-${newVersion}.pom`;
  let status;
  try {
    const res = await fetch(url, {
      method: "HEAD",
      signal: AbortSignal.timeout(15000),
    });
    status = res.status;
  } catch (err) {
    log(`警告：无法在线确认 Maven Central 是否已有 ${newVersion}（${err.message}），继续本地发布`);
    return;
  }
  if (status === 200) {
    fail(`Maven Central 已存在 ${newVersion}（${url}），Maven Central 版本不可覆盖，请换新版本号`);
  }
  if (status !== 404) {
    log(`警告：查询 Maven Central 返回 HTTP ${status}，跳过在线重复检查`);
  }
}

function updateVersionFiles(oldVersion, newVersion, dryRun) {
  const backups = new Map();
  const updated = [];
  for (const rel of VERSION_FILES) {
    const abs = path.join(ROOT, rel);
    if (!fs.existsSync(abs)) {
      if (rel === "pom.xml") fail("找不到 pom.xml");
      continue;
    }
    const original = fs.readFileSync(abs, "utf8");
    const count = replaceVersionTags(original, oldVersion, newVersion);
    if (rel === "pom.xml" && count !== 1) {
      fail(`pom.xml 中应有且仅有 1 处 <version>${oldVersion}</version>，实际找到 ${count} 处`);
    }
    if (count === 0) {
      log(`跳过 ${rel}（未找到依赖示例版本 <version>${oldVersion}</version>）`);
      continue;
    }
    const next = original.split(`<version>${oldVersion}</version>`).join(`<version>${newVersion}</version>`);
    updated.push({ rel, count });
    if (!dryRun) {
      backups.set(abs, original);
      fs.writeFileSync(abs, next, "utf8");
    }
  }
  return { backups, updated };
}

function restoreBackups(backups) {
  for (const [abs, content] of backups) {
    fs.writeFileSync(abs, content, "utf8");
  }
  backups.clear();
}

async function main() {
  const options = parseArgs(process.argv.slice(2));
  if (options.help) {
    console.log(HELP);
    return;
  }

  const pomPath = path.join(ROOT, "pom.xml");
  if (!fs.existsSync(pomPath)) fail(`当前目录不是 modelgen-starter 项目根：${ROOT}`);
  const pom = fs.readFileSync(pomPath, "utf8");
  const currentVersion = readVersion(pom);
  parseVersion(currentVersion, "pom.xml 当前版本");
  const newVersion = nextVersion(currentVersion, options);
  const tag = `v${newVersion}`;

  checkPreconditions(newVersion, currentVersion);
  await checkCentralNotPublished(newVersion);

  const { backups, updated } = updateVersionFiles(currentVersion, newVersion, options.dryRun);
  log(`版本：${currentVersion} -> ${newVersion}（标签 ${tag}）`);
  for (const { rel, count } of updated) {
    log(`${options.dryRun ? "将更新" : "已更新"} ${rel}（${count} 处依赖示例版本）`);
  }

  if (options.dryRun) {
    log("dry-run：未修改文件、未运行测试、未提交、未推送");
    log(`正式发布将执行：mvn -B -Pcentral package → git commit → git push origin main → git tag ${tag} → git push origin refs/tags/${tag}`);
    return;
  }

  let committed = false;
  try {
    log("本地预检：mvn -B -Pcentral package（单测 + sources/javadoc）...");
    run("mvn", ["-B", "-Pcentral", "package"]);

    const changedRels = updated.map((u) => u.rel);
    git(["add", "--", ...changedRels]);
    try {
      git(["commit", "-m", `chore: release ${tag}`]);
      committed = true;
    } catch (err) {
      try {
        git(["reset", "-q", "HEAD", "--", ...changedRels]);
      } catch {
        // ignore unstage failure
      }
      throw err;
    }
  } catch (err) {
    if (!committed) {
      try {
        git(["reset", "-q", "HEAD", "--", ...updated.map((u) => u.rel)]);
      } catch {
        // nothing staged or already reset
      }
      restoreBackups(backups);
      log("本地预检/提交失败，已恢复版本文件改动");
    }
    throw err;
  }

  try {
    git(["push", "origin", "main"]);
  } catch (err) {
    fail(
      `本地发布提交已创建，但 push main 失败（${err.message}）。\n` +
        `修复网络/权限后手动继续：git push origin main && git tag ${tag} && git push origin refs/tags/${tag}`,
    );
  }

  try {
    git(["tag", tag]);
  } catch (err) {
    fail(`main 已推送，但创建本地标签 ${tag} 失败（${err.message}）。修复后执行：git tag ${tag} && git push origin refs/tags/${tag}`);
  }
  try {
    git(["push", "origin", `refs/tags/${tag}`]);
  } catch (err) {
    fail(`main 已推送且本地已创建标签 ${tag}，但推送标签失败（${err.message}）。修复后执行：git push origin refs/tags/${tag}`);
  }

  log(`发布完成：已推送 ${tag}，GitHub Actions 正在自动发布`);
  log(`查看 Actions：https://github.com/Chance722/${ARTIFACT_ID}/actions`);
  log(`查看 Central 发布状态：https://central.sonatype.com/publishing/deployments`);
  log(`Maven Central 地址：https://repo1.maven.org/maven2/${GROUP_PATH}/${newVersion}/`);
  log("提示：等 Actions 的 Publish to Maven Central 成功后再引用新版本；同步索引可能有几分钟延迟。");
}

main().catch((err) => {
  if (err instanceof ReleaseError) {
    console.error(`\n[release] 失败：${err.message}`);
  } else {
    console.error(`\n[release] 意外错误：${err?.stack ?? err}`);
  }
  process.exitCode = 1;
});
