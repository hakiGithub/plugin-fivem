/**
 * FiveM 插件 API：与后端 /api/plugin/fivem 控制器一一对应
 *
 * 路径契约（契约 §3）：
 *   /api/plugin/fivem/info、/capabilities、/instances/{id}/...
 *   /api/plugin/fivem/instances/{id}/resources/toggle    ← 契约点名的资源启停
 *   /api/plugin/fivem/instances/{id}/bridge/exec         ← 二期能力占位（一期返回 50101）
 */
import api, { ApiError, CODE_CAPABILITY_UNAVAILABLE } from './request'

export { ApiError, CODE_CAPABILITY_UNAVAILABLE }

// ============ 能力矩阵 ============

export interface Capability {
  available: boolean
  reason: string | null
  detail: string | null
}

export type CapabilityMap = Record<string, Capability>

/** 能力名（与后端 FvCapability 常量一一对应） */
export const Cap = {
  DASHBOARD: 'dashboard',
  CONSOLE: 'console',
  PLAYER_COUNT: 'playerCount',
  PLAYER_LIST: 'playerList',
  KICK: 'kick',
  BAN: 'ban',
  RESOURCE_LIST: 'resourceList',
  RESOURCE_CONTROL: 'resourceControl',
  SERVER_CFG: 'serverCfg',
  LOGS: 'logs'
} as const

export function getCapabilities(instanceId: number) {
  return api.get<CapabilityMap>(`/instances/${instanceId}/capabilities`)
}

export function getInstanceContext(instanceId: number) {
  return api.get<Record<string, any>>(`/instances/${instanceId}/context`)
}

export function getInfo() {
  return api.get<Record<string, any>>('/info')
}

// ============ 概览 ============

export function getDashboard(instanceId: number) {
  return api.get<Record<string, any>>(`/instances/${instanceId}/dashboard`)
}

// ============ 控制台 ============

export interface ConsoleEntry {
  timestamp: number
  command: string
  accepted: boolean
  message: string
  error: boolean
}

export function executeConsole(instanceId: number, command: string) {
  return api.post<ConsoleEntry>(`/instances/${instanceId}/console`, { command })
}

export function getConsoleHistory(instanceId: number, limit = 50) {
  return api.get<ConsoleEntry[]>(`/instances/${instanceId}/console/history`, { limit })
}

export function getConsoleMeta(instanceId: number) {
  return api.get<Record<string, any>>(`/instances/${instanceId}/console/meta`)
}

export function precheckCommand(instanceId: number, command: string) {
  return api.get<{
    command: string
    auditCommand: string
    dangerous: boolean
    available: boolean
  }>(`/instances/${instanceId}/console/precheck`, { command })
}

// ============ 玩家 ============

export interface BridgePlayer {
  src: string
  name: string
  ping: number
  identifiers: string[]
}

export interface PlayerListView {
  onlineCount: number | null
  maxCount: number | null
  hostname: string | null
  players: BridgePlayer[]
  degraded: boolean
  degradedReason: string | null
  degradedDetail: string | null
  error: string | null
  source: string
  bridgeReady: boolean
}

export function getPlayers(instanceId: number) {
  return api.get<PlayerListView>(`/instances/${instanceId}/players`)
}

export function getPlayerHint(instanceId: number) {
  return api.get<Record<string, any>>(`/instances/${instanceId}/players/hint`)
}

/**
 * 踢人：一期必然抛 ApiError(code=50101)，页面据此提示"需安装 GPM Bridge 资源"。
 */
export function kickPlayer(instanceId: number, player: string, reason?: string) {
  return api.post<void>(`/instances/${instanceId}/players/kick`, { player, reason })
}

/**
 * 封禁：一期必然抛 ApiError(code=50101)。
 */
export function banPlayer(
  instanceId: number,
  identifier: string,
  minutes: number,
  reason?: string
) {
  return api.post<void>(`/instances/${instanceId}/players/ban`, { identifier, minutes, reason })
}

// ============ 资源 ============

export interface ResourceItem {
  name: string
  running: boolean
  protectedRes: boolean
  description: string | null
  stateText: string
}

export interface ResourceOverview {
  items: ResourceItem[]
  running: string[]
  source: string
  warnings: string[]
  serverVersion: string | null
  consoleAvailable: boolean
}

export function getResources(instanceId: number) {
  return api.get<ResourceOverview>(`/instances/${instanceId}/resources`)
}

export function getResourceMeta(instanceId: number) {
  return api.get<Record<string, any>>(`/instances/${instanceId}/resources/meta`)
}

export function toggleResource(instanceId: number, action: string, name: string) {
  return api.post<Record<string, any>>(`/instances/${instanceId}/resources/toggle`, {
    action,
    name
  })
}

export function refreshResources(instanceId: number) {
  return api.post<Record<string, any>>(`/instances/${instanceId}/resources/refresh`, {})
}

// ============ 服务器配置（server.cfg） ============

export interface ConvarView {
  name: string
  prefix: string
  value: string
  sensitive: boolean
  restartRequired: boolean
  leaksToClient: boolean
}

export interface SettingsView {
  exists: boolean
  convars: ConvarView[]
  commands: string[]
  recommended: string[]
  warnings: string[]
  message: string | null
}

export function getSettings(instanceId: number) {
  return api.get<SettingsView>(`/instances/${instanceId}/settings`)
}

export function getSettingsMeta(instanceId: number) {
  return api.get<Record<string, any>>(`/instances/${instanceId}/settings/meta`)
}

export function getSettingsRaw(instanceId: number) {
  return api.get<{ exists: boolean; content: string; message: string }>(
    `/instances/${instanceId}/settings/raw`
  )
}

export function updateConvar(
  instanceId: number,
  name: string,
  value: string,
  prefix: string
) {
  return api.put<Record<string, any>>(`/instances/${instanceId}/settings`, {
    name,
    value,
    prefix
  })
}

export function saveSettingsRaw(instanceId: number, content: string) {
  return api.post<void>(`/instances/${instanceId}/settings/raw`, { content })
}

// ============ 日志 ============

export function getLogs(instanceId: number, lines = 200, keyword?: string) {
  return api.get<{
    lines: number
    content: string[]
    source: string
    keyword: string
    masked: boolean
    error?: string
  }>(`/instances/${instanceId}/logs`, { lines, keyword })
}

export function getLogSources(instanceId: number) {
  return api.get<Array<{ id: string; label: string; available: boolean; note: string }>>(
    `/instances/${instanceId}/logs/sources`
  )
}

export function getLogMaskStatus(instanceId: number) {
  return api.get<Record<string, any>>(`/instances/${instanceId}/logs/mask-status`)
}

// ============ GPM Bridge（二期能力占位） ============

export interface BridgeStatus {
  instanceId: number
  resourceName: string
  enabled: boolean
  hasToken: boolean
  baseUrl: string
  convarName: string
  reason: string | null
  detail: string | null
}

export function getBridgeStatus(instanceId: number) {
  return api.get<BridgeStatus>(`/instances/${instanceId}/bridge/status`)
}

export function saveBridgeConfig(
  instanceId: number,
  data: { sharedSecret?: string; baseUrl?: string; convarName?: string }
) {
  return api.post<BridgeStatus>(`/instances/${instanceId}/bridge/config`, data)
}

/**
 * bridge 命令通道（二期）：一期恒返回 code=50101。
 */
export function bridgeExec(instanceId: number, command: string) {
  return api.post<void>(`/instances/${instanceId}/bridge/exec`, { command })
}
