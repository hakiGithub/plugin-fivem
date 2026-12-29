# plugin-fivem

> FiveM（GTA V 私服）服务器管理插件 —— 只读 HTTP + 容器 stdin 控制台 + `server.cfg` 结构化编辑。

[![Test](https://github.com/hakiGithub/plugin-fivem/actions/workflows/build.yml/badge.svg)](https://github.com/hakiGithub/plugin-fivem/actions/workflows/build.yml)
[![Java](https://img.shields.io/badge/Java-17-blue)](https://openjdk.org/projects/jdk/17/)
[![Node.js](https://img.shields.io/badge/Node.js-18%2B-339933)](https://nodejs.org/)
[![GamePlatform SDK](https://img.shields.io/badge/GamePlatform%20SDK-1.0.0-6f42c1)](https://central.sonatype.com/artifact/io.github.hakigithub/gpm-plugin/1.0.0)

FiveM（GTA V 私服）服务器管理插件，为 [Game Platform Manager](https://github.com/hakiGithub/game_platform_manager) 提供基于 FXServer 公开只读端点、容器主进程 stdin 控制台、`server.cfg` 结构化编辑与资源管理的服务器运维面板。

## 目录

- [基本信息](#基本信息)
- [功能特性](#功能特性)
- [环境要求](#环境要求)
- [快速开始](#快速开始)
- [部署](#部署)
- [配置说明](#配置说明)
- [设计与实现](#设计与实现)
- [开发指南](#开发指南)
- [项目结构](#项目结构)
- [已知限制](#已知限制)
- [相关链接](#相关链接)
- [贡献](#贡献)
- [许可证](#许可证)

## 基本信息

| 项 | 值 |
|---|---|
| `plugin.id` | `plugin-fivem` |
| `gameCode` | `fivem` |
| 插件版本 | `1.0.0` |
| 平台登记状态 | 开发中（一期"只读 + 控制台"能力已实现；玩家明细/踢人/封禁待二期 Bridge 资源交付） |
| 通信路线 | HTTP `/dynamic.json` 与 `/info.json`（只读）+ 容器主进程 stdin（控制台）+ `InstanceFileService`（文件） |
| REST 前缀 | `/api/plugin/fivem/` |
| 前端开发端口 | `3104` |

## 功能特性

### 管理菜单（6 项）

菜单由 `FivemExtension.getMenus()` 声明：

| 菜单 | 路由 | 说明 | 降级行为 |
|---|---|---|---|
| 概览 | `/dashboard` | 服务器状态、在线人数、已启动资源数、能力矩阵、服务器版本与 Enhanced 标签 | 单个端点不可达时逐项降级，不影响整页 |
| 控制台 | `/console` | 命令下发、历史记录（敏感值自动打码）、危险命令二次确认 | 非 Docker 部署时通道标记不可用，输入框禁用 |
| 玩家管理 | `/players` | 展示可信在线人数（来自 `dynamic.json`）与降级说明 | 玩家明细、踢人、封禁按钮禁用并展示原因 |
| 资源管理 | `/resources` | `/info.json` 已启动资源 ∪ 磁盘 `fxmanifest.lua` 扫描；start/stop/restart/ensure/refresh | 控制台不可用则启停按钮禁用；受保护资源二次确认 |
| 服务器配置 | `/settings` | `server.cfg` 结构化编辑（区分 `set`/`setr`/`sets` 语义）与专家模式 | 敏感项脱敏显示；敏感项拒绝用 `setr` 写入 |
| 日志 | `/logs` | 容器 stdout/stderr 查看与关键词过滤，自动打码 `server.cfg` 中的敏感值 | 未接入的来源（如 txAdmin 日志）明确标注"不可用" |

## 环境要求

### 构建环境

- JDK 17+、Maven 3.8+、Node.js 18+
- 本仓库为独立聚合 POM（不继承 `gpm-parent`）。构建依赖全部从 Maven Central 解析：
  `io.github.hakigithub:gpm-plugin:1.0.0`（`provided`，传递包含 `gpm-api`）以及 Spring Boot 3.2.5 BOM，
  无需预先在本地安装平台父 POM 或 SDK。

### 运行环境

- 已部署的 [Game Platform Manager](https://github.com/hakiGithub/game_platform_manager)。
- 目标主机已安装 Docker / Docker Compose，可拉取 `spritsail/fivem` 镜像；容器必须 `tty: true` + `stdin_open: true`。
- 实例需要有效的 FiveM `LICENSE_KEY`；游戏端口（默认 `30120`）需同时映射 TCP 与 UDP，txAdmin 端口默认 `40120/tcp`。
- 平台后端需能访问实例的 HTTP 端点（`/dynamic.json`、`/info.json`，默认 `30120/tcp`）。

## 快速开始

### 构建与测试

前端产物输出到 `frontend/dist`，Maven 在 `prepare-package` 阶段自动复制进 JAR 的 `ui/` 目录（未构建前端时跳过复制，不影响纯后端单测）：

```powershell
# 1. 构建前端
Push-Location frontend
npm install
npm run build        # 可选类型检查：npm run typecheck
Pop-Location

# 2. 运行后端测试（含路由/菜单/API 契约交叉校验）
mvn test

# 3. 打包插件 JAR
mvn clean package -DskipTests
```

**构建产物**：`plugin-fivem-core/target/plugin-fivem-core-1.0.0.jar`。

单元测试覆盖 JSON 解析容错、`server.cfg` 敏感项与脱敏、控制台命令守卫、部署模板（含 `tty: true` 断言），以及菜单×前端路由×后端 API 的交叉一致性校验。

### 持续集成

仓库内置两条互不干扰的工作流：

- **单元测试 CI（[`.github/workflows/build.yml`](.github/workflows/build.yml)，工作流名 `test`）**：push 到 `main`/`master`、提交 Pull Request 时自动触发，只从 Maven Central 解析 GamePlatform SDK 并执行 `mvn -B clean test`；**不构建前端、不打包 JAR、不上传任何产物**，推送 `v*` tag 也不会触发。
- **手动打包 JAR（[`.github/workflows/release.yml`](.github/workflows/release.yml)，工作流名 `release`）**：只在 Actions 页面手动 `Run workflow` 触发，用于功能积累一批后打包看效果。流程包含前端构建、`mvn -B clean package` 与 `plugin.properties`/`ui/index.html`/`Plugin-Id` 校验；产物只上传到该次 Actions 运行页的 **Artifacts**（名称 `plugin-fivem-jar`，保留 30 天）供下载测试，**不会创建或上传到 GitHub Release**。

下载 Artifact 后放入主平台 `game_platform_manger/backend/plugins/`（或用 `scripts/deploy-plugin.sh` 热部署），即可在「插件扩展台」加载。

## 部署

### 部署模板（Docker Compose）

插件 `FivemDeployConfig` 只声明 `docker-compose` 模板（默认镜像 `spritsail/fivem`）：

```yaml
services:
  fivem:
    image: ${IMAGE_REPO:-spritsail/fivem}:${IMAGE_TAG:-latest}
    tty: true            # 必须：镜像要求伪 TTY，也是 stdin 控制台的前提
    stdin_open: true
    ports:
      - "${GAME_PORT:-30120}:30120/tcp"   # HTTP 端点与资源下载
      - "${GAME_PORT:-30120}:30120/udp"   # 游戏协议本身（必须同时映射）
      - "${TXADMIN_PORT:-40120}:40120/tcp"
    environment:
      LICENSE_KEY: ${LICENSE_KEY}         # 必填
      RCON_PASSWORD: ${RCON_PASSWORD}     # 可选且不建议配置
      ENABLE_TXADMIN: ${ENABLE_TXADMIN:-true}
    volumes:
      - ${CONFIG_VOLUME:-fivem-data}:/config
      - ${TXDATA_VOLUME:-fivem-txdata}:/txData
```

模板 `workingDir` 为 `/config`（写入 `configInfo.containerWorkDir` 作为 `InstanceFileService` 根目录），因此插件访问配置文件的相对路径就是 `server.cfg`。

### 手动部署

将 `plugin-fivem-core-1.0.0.jar` 复制到主平台 `backend/plugins/` 后启动平台。

### 热部署（免重启后端）

在主平台仓库（`game_platform_manger`）的 Git Bash 中执行：

```bash
PLUGIN_ID=plugin-fivem JAR_NAME=plugin-fivem-core-1.0.0.jar \
  bash scripts/deploy-plugin.sh --skip-build \
    --jar "D:/program/ai/gpm-workspace/plugin-fivem/plugin-fivem-core/target/plugin-fivem-core-1.0.0.jar"
```

## 配置说明

### `server.cfg` 编辑与敏感信息保护

| 前缀 | 作用域 | 能否写敏感项 |
|---|---|---|
| `set` | 仅服务端 | 可以（必须用它） |
| `setr` | 复制到所有客户端 | **禁止**（后端直接拒绝） |
| `sets` | 复制到服务端脚本运行时 | 不适用 |

- **敏感项清单**：`sv_licenseKey`、`rcon_password`、`sv_tebexSecret`、`txAdmin-luaComToken`、`steam_webApiKey`、`gpm_bridge_token`。
- **脱敏规则**：仅显示前 6 位与后 6 位，中间打码；长度 ≤ 12 的值整体打码（防止前后缀拼出完整值）。
- **日志联动**：日志页展示前会将 `server.cfg` 中出现的敏感明文替换为掩码；同时拒绝在配置值中注入换行符。

### Bridge 配置

- Bridge 密钥存于 `FvBridgeConfig`（`ExtensionClient`），API 不回传明文，只返回 `hasToken`；未交付前保存密钥时 `enabled` 强制为 `false`。
- 密钥写入 `server.cfg` 必须使用 `set gpm_bridge_token "..."`，**严禁使用 `setr`**（会把密钥同步给所有客户端，玩家按 F8 即可读取）。

## 设计与实现

### 设计原则

一期坚持**「零侵入只读 + 容器 stdin 控制台」**，不复用宿主 Source RCON，也不把 txAdmin 内部接口当作主通道。暂不可用的能力通过**能力矩阵显式降级**，不伪造数据、不返回假成功。

### 通信路线（分层）

| 层 | 通道 | 用途 | 状态 |
|---|---|---|---|
| **L0 只读** | `GET /dynamic.json`（免鉴权） | 在线人数 `clients`、服务器名、地图、人数上限 | 已实现 |
| **L0 只读** | `GET /info.json`（有速率限制） | FXServer 版本、已启动资源列表 `resources[]`、`vars` | 已实现（后端 5s 缓存防限流） |
| **L1 控制台** | 向容器 PID 1 stdin 写入（base64 经 shell 解码后写入 `/proc/1/fd/0`） | 任意控制台命令、`start`/`stop`/`restart`/`ensure`/`refresh` 资源控制 | 已实现（仅限 Docker / Compose） |
| **L2 文件层** | 宿主 `InstanceFileService` | `server.cfg` 读写、`resources/` 磁盘扫描、日志查看 | 已实现 |
| **L3 结构化** | 自建 Bridge 资源（`SetHttpHandler` REST） | 玩家明细与标识符、踢人、封禁、结构化日志尾部 | 二期规划（当前仅占位契约并显式降级） |

#### 明确不采用的通道

| 通道 | 原因 |
|---|---|
| 宿主 `RconService` | FXServer 的 RCON 是 **UDP + Quake3 风格报文**，宿主实现的是 **Source RCON（TCP + 4 字节包头握手）**，传输层与报文格式均不兼容；且 RCON 明文口令走公网 UDP、权限无分级。一期不复用也不自建。 |
| txAdmin 内部 API | 无稳定公开 REST API：登录靠 session cookie + CSRF，内部路由与 socket.io 接口随版本升级随时可能变更；唯一 token 化端点 `/host/status` 也是只读。 |
| `/players.json` | 引入 `sv_playersToken` 后，无 token 请求返回**脱敏假数据**（如 `name:"Player"`、`identifiers:[]`、`ping:0`），绝不可用作玩家名单或标识符来源。 |

### 显式降级机制（核心设计）

降级在本插件中不是"抛出 500 异常"，而是**可被前端稳定渲染的确定性状态**：

1. **服务端能力矩阵（唯一事实源）**
   `GET /api/plugin/fivem/instances/{id}/capabilities` 基于运行时事实（是否存在 `containerId`、HTTP 端点是否可达、Bridge 是否配置启用）返回每项能力的可用性与原因：

   ```json
   {
     "playerList": {
       "available": false,
       "reason": "需安装 GPM Bridge 资源（二期能力）",
       "detail": "FiveM 的 /players.json 在引入 sv_playersToken 后返回脱敏假数据..."
     },
     "playerCount": { "available": true, "reason": null, "detail": null }
   }
   ```

2. **业务码拒绝，绝不伪造成功**
   对尚未实现的接口（如 `POST /players/kick`、`POST /players/ban`），后端抛出 `CapabilityUnavailableException`，由 `FvExceptionHandler` 统一映射为 **HTTP 200 + 业务码 `50101`**（避免 5xx 触发前端重试风暴）：

   ```json
   { "code": 50101, "message": "需安装 GPM Bridge 资源（二期能力）" }
   ```

   玩家列表接口恒返回 200，但在降级时返回 `players: []` + `degraded: true` + 原因说明，绝不填充 `/players.json` 的假数据。

3. **前端按钮禁用 + 原因提示**
   前端 `composables/useCapabilities.ts` 统一提供 `can(cap)` / `reasonOf(cap)`，未知能力一律按不可用处理（宁可禁用也不误操作），不可点击的按钮通过 tooltip 展示禁用原因。

### 二期 Bridge 接口契约（已预留）

方法签名已在 `FvPlayerService` 中固定，二期只需替换实现：

| 方法 | 二期 Bridge HTTP 契约 | 一期行为 |
|---|---|---|
| `fetchBridgePlayers(instanceId)` | `GET {base}/gpm_bridge/players`，请求头 `X-GPM-Token` | 抛 `CapabilityUnavailableException` |
| `kick(instanceId, playerRef, reason)` | `POST {base}/gpm_bridge/kick` `{src, reason}` | 同上 |
| `ban(instanceId, identifier, minutes, reason)` | `POST {base}/gpm_bridge/ban` `{identifier, minutes, reason}` | 同上 |
| `bridgeExec(instanceId, command)` | `POST {base}/gpm_bridge/exec` `{cmd}` | 同上 |

## 开发指南

### 前端开发调试

```powershell
Set-Location frontend
npm run dev    # http://localhost:3104，/api 代理到主平台 http://localhost:8080
```

dev 模式下通过 `?instanceId=<实例ID>` 指定目标实例；Wujie 模式下由主应用注入上下文（hash 路由）。改动路由或 API 路径时请保持与后端声明一致（有 UT 强制校验）。

### 能力与契约校验

- `mvn test` 会校验菜单路径、前端路由与后端 API 路径的交叉一致性，以及部署模板的 `tty: true` 断言。
- 新增能力时必须同步更新服务端能力矩阵（`/capabilities`）与前端 `useCapabilities`，并给出明确的降级原因。

## 项目结构

```text
plugin-fivem/
├── pom.xml                                # 独立聚合 POM（无 parent，依赖由 Maven Central 解析）
├── plugin-fivem-core/                     # PF4J 插件后端
│   └── src/
│       ├── main/java/com/gameplatform/plugin/fivem/
│       │   ├── FivemPlugin.java           # PF4J 入口
│       │   ├── FivemExtension.java        # 6 项菜单与 compose 部署声明
│       │   ├── controller/                # 仪表盘、控制台、玩家、资源、配置、日志控制器
│       │   ├── deploy/                    # FivemDeployConfig
│       │   ├── service/                   # HTTP 客户端、控制台、server.cfg、能力矩阵与 Bridge 占位服务
│       │   └── extension/                 # FvBridgeConfig 密钥持久化模型
│       └── resources/plugin.properties
└── frontend/                              # Vue 3 + Vite + Element Plus 子应用（含 useCapabilities）
```

## 已知限制

1. **一期无玩家明细/踢人/封禁**：需要安装二期 GPM Bridge 资源。这是刻意的设计取舍，不是遗漏。
2. **控制台拿不到命令执行回显**：向 FXServer stdin 写入命令后无法直接读取返回值，只能确认"已写入"，执行结果请到日志页查看（二期 Bridge 可提供结构化返回）。
3. **控制台仅限 Docker / Docker Compose 部署**：依赖容器 PID 1 的 stdin；非容器的 native / linuxgsm 部署形态下控制台通道标记为不可用。
4. **txAdmin 托管下的 stdin 归属未实机验证**：开启 `ENABLE_TXADMIN` 时 PID 1 为 txAdmin 监控进程，插件写入整条 stdin 链路，语义预期与 txAdmin 的 `proc.stdin.write()` 一致，但需在真实 txAdmin 容器中联调确认。
5. **`sv_requestParanoia >= 2` 限制**：高防护等级会拦截带 `Upgrade-Insecure-Requests` 的浏览器请求。本插件的 HTTP 请求均由后端（经 SSH 隧道）发出，可天然规避；`/dynamic.json` 返回 `"Nope."` 时会被识别并安全降级。
6. **FiveM Enhanced 差异未全量适配**：`/info.json` 的 `enhancedHostSupport` 已解析并在概览页展示标签，其余差异（单 endpoint、KVP 迁移等）未做专门分支。
7. **txAdmin 日志未接入**：txAdmin 日志路径随 profile 变化（`txData/<profile>/logs/`），当前日志页将其标注为"不可用"。

## 相关链接

- [Game Platform Manager](https://github.com/hakiGithub/game_platform_manager) —— 宿主平台
- [GamePlatform Plugin SDK 1.0.0](https://central.sonatype.com/artifact/io.github.hakigithub/gpm-plugin/1.0.0) —— Maven Central 上的插件 SDK
- [插件登记表](https://github.com/hakiGithub/game_platform_manager/blob/main/docs/plugins.md) —— 各插件仓库与通信路线索引
- [FiveM 官方文档](https://docs.fivem.net/docs/) —— FXServer 端点与部署说明
- [spritsail/fivem](https://github.com/spritsail/fivem) —— 部署模板使用的服务端镜像
- [txAdmin](https://github.com/tabarra/txAdmin) —— FXServer 内置管理面板
- [FiveM 调研笔记](https://github.com/hakiGithub/game_platform_manager/blob/main/.scratch/plugin-research-2026-12/01-fivem.md)

## 贡献

欢迎提交 Issue 或 Pull Request。提交前请确保：

- `mvn -B clean test` 全部通过；
- 修改菜单、路由或 API 路径时，三处声明保持严格一致；
- 新增/调整能力时同步更新能力矩阵与降级提示，不返回伪造数据。

## 许可证

本仓库暂未附带 `LICENSE` 文件，默认保留所有权利。
