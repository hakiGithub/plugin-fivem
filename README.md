# plugin-fivem

GamePlatform 平台的 FiveM（GTA V 私服）插件：基于 FXServer **公开 HTTP 端点**的只读数据面 +
**docker 主进程 stdin** 的控制台通道 + `server.cfg` 结构化编辑 + 资源启停。

> 共享契约：[`game_platform_manger/.scratch/plugin-research-2026-12/08-shared-contract.md`](../../game_platform_manger/.scratch/plugin-research-2026-12/08-shared-contract.md)
> 调研依据：[`01-fivem.md`](../../game_platform_manger/.scratch/plugin-research-2026-12/01-fivem.md)（743 行，源码级）

## 一句话结论

**FiveM 不能复用宿主的 RconService，也不该把 txAdmin 当主通道。** 本插件一期只做
「零侵入只读 + stdin 控制台」，需要结构化能力的玩法功能（踢人/封禁/玩家标识符）**显式降级**，
等二期 GPM Bridge resource 交付。

---

## 通信路线（分层）

| 层 | 通道 | 用途 | 状态 |
|---|---|---|---|
| **L0 只读** | `GET /dynamic.json`（免鉴权、源码无限流） | 在线人数 `clients`、服务器名、地图、人数上限 | ✅ 一期 |
| **L0 只读** | `GET /info.json`（免鉴权、**有限流** 4.0/10.0） | FXServer 版本、**已启动**资源列表 `resources[]`、`vars` | ✅ 一期（后端 5s 缓存） |
| **L1 控制台** | `docker exec -i <cid> sh -lc 'base64 -d > /proc/1/fd/0'` 写**主进程** stdin | 任意控制台命令、资源启停 | ✅ 一期（仅 docker/compose） |
| **L2 文件层** | 宿主 `InstanceFileService` | `server.cfg`、`resources/`、日志 | ✅ 一期 |
| **L3 结构化** | 自建 bridge resource（`SetHttpHandler` REST） | 踢人、封禁、玩家 identifiers、日志尾部 | ⏳ **二期（本项目仅占位）** |

### 明确不用的通道（附原因）

| 通道 | 不用的原因 |
|---|---|
| **宿主 `RconService`** | FXServer RCON 是 **UDP + Quake3 风格**（`FF FF FF FF` + `rcon` + 空格 + `密码 命令`），宿主是 Source RCON（TCP + 4 字节包头 + 鉴权握手）。**传输层与报文格式都不兼容，一行都复用不了。** 且它无账号、无权限范围、无审计，密码明文走公网 UDP，命令在 `system.console` 主体下执行等同最高权限。→ **一期既不复用也不自造**（票 FV-1 硬约束）。 |
| **txAdmin 内部 API** | 没有稳定 REST API：只有 `POST /auth/password` 换 **session cookie + CSRF**（不是 JWT），内部路由与 socket.io 随版本升级即 breaking；唯一 token 化端点 `/host/status` **只读**。把它当主通道 = 随时被打挂。 |
| **`/players.json`** | `sv_playersToken` 引入后，**无 token 返回脱敏假数据**（`name:"Player"`、`identifiers:[]`、`ping:0`、每人一条）。本插件**绝不把它当玩家名单或标识符来源**。 |

---

## 功能（对应契约 §2.3 的 6 项菜单）

| 菜单 | 路径 | 说明 | 关键降级 |
|---|---|---|---|
| 概览 | `/dashboard` | 服务器状态、在线人数、已启动资源数、能力矩阵、服务器信息 | 端点不可达时逐项降级，不影响整页 |
| 控制台 | `/console` | 命令下发 + 历史（历史中敏感值打码）、危险命令二次确认 | 非 docker 部署 → 通道不可用，输入框禁用 |
| 玩家管理 | `/players` | **仅可信人数**（来自 dynamic.json）；玩家明细/踢人/封禁禁用 | ⚠️ **玩家标识符需要 bridge 资源**，页面顶部常驻说明 |
| 资源管理 | `/resources` | `/info.json` 已启动资源 ∪ 磁盘 `fxmanifest.lua` 扫描；start/stop/restart/ensure/refresh | 控制台不可用 → 启停按钮禁用；受保护资源二次确认 |
| 服务器配置 | `/settings` | `server.cfg` 结构化编辑（`set`/`setr`/`sets` 语义区分）+ 专家模式 | 敏感项只显示前后各 6 字符；`setr` 写敏感项被拒 |
| 日志 | `/logs` | 容器 stdout/stderr，关键词过滤，**server.cfg 敏感值自动打码** | 未接入的来源在页面明确标注"不可用" |

---

## 降级语义的具体实现（票 FV-1 核心要求）

降级不是"报错"，而是**显式的、可被 UI 渲染的确定性语义**。三层落地：

### 1. 服务端：能力矩阵（唯一事实源）

`GET /api/plugin/fivem/instances/{id}/capabilities` 返回每项能力的判定：

```json
{
  "playerList": { "available": false,
                  "reason": "需安装 GPM Bridge 资源（二期能力）",
                  "detail": "FiveM 的 /players.json 在引入 sv_playersToken 后...（完整说明）" },
  "playerCount": { "available": true, "reason": null, "detail": null },
  "kick": { "available": false, "reason": "需安装 GPM Bridge 资源（二期能力）", ... }
}
```

- 判定依据是**运行时事实**：是否 docker 部署（`containerId` 是否存在）、`/dynamic.json` 是否可达、
  bridge 配置是否 `enabled && hasToken`。
- 文案常量集中在 `FvCapability`，前后端共用同一套措辞。

### 2. 服务端：调用即拒绝，返回业务码而不是假成功

`POST /players/kick`、`POST /players/ban`、`POST /bridge/exec` 一期一律：

```
HTTP 200  { "code": 50101, "message": "需安装 GPM Bridge 资源（二期能力）" }
```

- 走 **HTTP 200 + 业务码**（由 `FvExceptionHandler` 处理 `CapabilityUnavailableException`），
  而不是 5xx —— 5xx 会让前端当成偶发故障反复重试。
- `GET /players` 恒返回 200，但 `players: []` + `degraded: true` + 原因文案。
  **绝不用 `/players.json` 的脱敏假数据填充** —— 那正是"假装能用"。

### 3. 前端：按钮禁用 + tooltip 展示原因

`composables/useCapabilities.ts` 是前端唯一事实源：`can(cap)` / `reasonOf(cap)`。

```vue
<el-tooltip :content="kickReason" :disabled="canKick">
  <span><el-button :disabled="!canKick" @click="onKick(row)">踢出</el-button></span>
</el-tooltip>
```

未知能力按**不可用**处理（宁可禁用也不误操作）。玩家页顶部常驻横幅说明
「玩家标识符需要 GPM Bridge 资源」以及为什么 `/players.json` 不可信。

---

## 二期 GPM Bridge 接口占位

一期已把**签名与契约形状**钉死在 `FvPlayerService`，二期只换实现不换契约：

| 方法 | 二期 HTTP 契约 | 一期行为 |
|---|---|---|
| `fetchBridgePlayers(instanceId)` | `GET {base}/gpm_bridge/players`，头 `X-GPM-Token`，返回 `[{src,name,ping,identifiers[]}]` | 抛 `CapabilityUnavailableException` |
| `kick(instanceId, playerRef, reason)` | `POST {base}/gpm_bridge/kick` `{src, reason}` | 同上 |
| `ban(instanceId, identifier, minutes, reason)` | `POST {base}/gpm_bridge/ban` `{identifier, minutes, reason}` | 同上 |
| `bridgeExec(instanceId, command)` | `POST {base}/gpm_bridge/exec` `{cmd}`（Controller 路径已按契约 §3 注册） | 同上 |

配套已就绪：

- `FvBridgeConfig`（`@ExtensionModel`，`instance-{instanceId}`）持久化共享密钥，**API 不回传明文，只回 `hasToken`**。
- `POST /bridge/config` 可保存密钥（≥16 位），但 **`enabled` 被强制为 false** —— bridge 未交付前提前启用只会产生必然失败的按钮。
- 密钥写入 `server.cfg` 必须用 **`set gpm_bridge_token "..."`**，`setr` 会把密钥复制到所有客户端（玩家按 F8 可读）。
  插件侧 `FvServerConfigService` 已把该变量纳入敏感项并**拒绝 `setr`**。

---

## server.cfg 三种前缀语义（调研 §3 / §4.4）

| 前缀 | 语义 | 敏感项可否使用 |
|---|---|---|
| `set` | 服务端专属 | ✅ **必须用这个** |
| `setr` | **复制到所有客户端**（玩家按 F8 可读） | ❌ 后端直接拒绝 |
| `sets` | 复制到服务端脚本运行时 | 不适用 |

敏感项：`sv_licenseKey`、`rcon_password`、`sv_tebexSecret`、`txAdmin-luaComToken`、
`steam_webApiKey`、`gpm_bridge_token`。
**脱敏规则**：只显示前后各 6 字符，中间打码；长度 ≤ 12 的值整体打码（防止前后缀拼出完整值）。
日志展示前会把 server.cfg 中的敏感明文整段替换为掩码。

---

## 部署（契约 §8：只声明 docker-compose）

`deploy/FivemDeployConfig` 生成模板，关键点：

```yaml
services:
  fivem:
    image: ${IMAGE_REPO:-spritsail/fivem}:${IMAGE_TAG:-latest}
    tty: true            # ★ 必须：镜像强制伪 TTY，缺了启动即崩；也是 stdin 控制台的前提
    stdin_open: true
    ports:
      - "${GAME_PORT:-30120}:30120/tcp"   # 游戏 HTTP 端点 + 资源下载
      - "${GAME_PORT:-30120}:30120/udp"   # 游戏协议本身
      - "${TXADMIN_PORT:-40120}:40120/tcp"
    environment:
      LICENSE_KEY: ${LICENSE_KEY}         # 必填
      RCON_PASSWORD: ${RCON_PASSWORD}     # 可选且不建议
      ENABLE_TXADMIN: ${ENABLE_TXADMIN:-true}
    volumes:
      - ${CONFIG_VOLUME:-fivem-data}:/config     # server-data：server.cfg、resources/
      - ${TXDATA_VOLUME:-fivem-txdata}:/txData
```

`workingDir=/config` 会写入 `configInfo.containerWorkDir`，即 `InstanceFileService` 的根目录 ——
因此插件读 `server.cfg` 的相对路径就是 `server.cfg`。

---

## 构建

前置：平台 SDK 已安装到本地仓库（`D:\dev\maven_repo`）。

```powershell
# 前端（产物 dist 会被打到 jar 的 ui/）
cd plugin-fivem/frontend ; npm install ; npm run build ; cd ../..

# 后端（测试 = DoD 门禁）
mvn -B -o -f plugin-fivem/pom.xml test
mvn -B -o -f plugin-fivem/pom.xml -DskipTests package
# 产物: plugin-fivem-core/target/plugin-fivem-core-1.0.0.jar
```

## 前端开发调试

```powershell
cd plugin-fivem/frontend ; npm run dev   # http://localhost:3104，/api 代理到主应用 8080
```

- dev 模式无实例上下文，用 `?instanceId=<id>` 指定；
- wujie 模式由主应用注入 instanceId/token（hash 路由）；
- 菜单声明 `FivemExtension.getMenus()` 与 `router/index.ts` 必须逐字对齐 ——
  **已有 UT 强制校验**（改动任一侧路径都会立刻失败）。

---

## 已知限制

1. **一期没有玩家明细/踢人/封禁**：需 bridge resource。这是刻意设计，不是遗漏。
2. **控制台拿不到命令输出**：FXServer 不回写 stdin 命令的结果，只确认"已写入"。结果请到日志页看。
   二期 bridge 可提供结构化返回。
3. **控制台仅支持 docker / docker-compose 部署**：需要容器主进程 stdin。
   native / linuxgsm（非容器）部署时通道不可用，能力矩阵会标出原因。
4. **txAdmin 托管时 stdin 归属**：txAdmin 是 FXServer 的父进程（monitor），容器 PID 1 为它；
   `> /proc/1/fd/0` 写入整条 stdin 链路，语义应与 txAdmin 自己的 `proc.stdin.write()` 一致 ——
   但**未在真实 txAdmin 容器环境验证过**，实机联调时需优先确认这一点。
5. **`sv_requestParanoia ≥ 2`**：会拦截带 `Upgrade-Insecure-Requests` 的请求（浏览器）。本插件所有
   HTTP 调用都**由后端经 SSH 隧道发出**，天然规避；`/dynamic.json` 若返回 `"Nope."` 会被解析为 null 并降级。
6. **Enhanced（FiveM for GTAV Enhanced）**：`/info.json` 的 `enhancedHostSupport` 已纳入解析并在概览页展示标签，
   其余差异（单 endpoint、KVP 迁移、无 svgui）未做分支处理。
7. **txAdmin 日志未接入**：路径随 profile 变化，需读 `txData/<profile>/logs/`。日志页标注为"不可用"。

## UT 覆盖（94 个）

| 测试类 | 数量 | 覆盖 |
|---|---|---|
| `FvInfoParserTest` | 21 | `dynamic.json` / `info.json` 解析、字段缺失/类型漂移容错、`"Nope."` 拦截识别 |
| `FvServerCfgTest` | 20 | 行分类（set/setr/sets）、敏感项识别、**脱敏（前后各 6 字符）** |
| `FvServerConfigServiceTest` | 13 | 结构化读写、**敏感项拒绝 setr**、换行注入拒绝、需重启标注 |
| `FvConsoleGuardTest` | 19 | 命令校验（换行/控制字符/超长拒绝）、审计脱敏、ANSI 清洗 |
| `FivemDeployConfigTest` | 10 | **部署模板含 `tty: true`**、双栈端口、LICENSE_KEY 必填、变量↔占位符一致性 |
| `FivemExtensionTest` | 11 | **6 项菜单逐字对齐契约**、**前端路由×菜单交叉校验**、**前端 API×后端 Controller 交叉校验**、plugin.properties 六项、二期能力显式不可用 |
