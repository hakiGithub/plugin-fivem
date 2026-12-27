<template>
  <div class="players-page">
    <el-alert v-if="!instanceId" type="warning" :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）" show-icon style="margin-bottom: 12px" />

    <!-- ★ 降级提示（票 FV-1 硬要求）：玩家标识符需要 bridge 资源 -->
    <el-alert type="warning" :closable="false" show-icon style="margin-bottom: 12px"
      title="玩家标识符需要 GPM Bridge 资源（二期能力）"
      :description="hint.detail" />

    <el-row :gutter="12" style="margin-bottom: 12px">
      <el-col :span="8">
        <el-card shadow="never">
          <div class="stat-label">在线人数</div>
          <div class="stat-value">{{ view.onlineCount ?? '-' }}</div>
          <div class="stat-sub">来源：{{ view.source }}（/dynamic.json 的 clients，可信）</div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="never">
          <div class="stat-label">人数上限</div>
          <div class="stat-value">{{ view.maxCount ?? '-' }}</div>
          <div class="stat-sub">来源：sv_maxclients</div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="never">
          <div class="stat-label">玩家明细</div>
          <div class="stat-value" :class="view.degraded ? 'degraded' : ''">
            {{ view.degraded ? '不可用' : `${view.players.length} 人` }}
          </div>
          <div class="stat-sub">{{ view.degraded ? view.degradedReason : 'bridge 通道' }}</div>
        </el-card>
      </el-col>
    </el-row>

    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>在线玩家</span>
          <el-button size="small" @click="refresh">刷新</el-button>
        </div>
      </template>

      <el-alert v-if="view.error" type="error" :closable="false" show-icon
        :title="view.error" style="margin-bottom: 10px" />

      <el-table :data="view.players" size="small" stripe v-loading="loading"
        empty-text="无玩家明细（一期只提供可信人数）">
        <el-table-column prop="src" label="服务器 ID" width="110" />
        <el-table-column prop="name" label="玩家名" min-width="140" />
        <el-table-column prop="ping" label="延迟" width="90" />
        <el-table-column label="标识符" min-width="220">
          <template #default="{ row }">
            <el-tag v-for="id in row.identifiers" :key="id" size="small" class="id-tag">{{ id }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-tooltip :content="kickReason" placement="top" :disabled="canKick">
              <span>
                <el-button size="small" type="warning" :disabled="!canKick" @click="onKick(row)">
                  踢出
                </el-button>
              </span>
            </el-tooltip>
            <el-tooltip :content="banReason" placement="top" :disabled="canBan">
              <span>
                <el-button size="small" type="danger" :disabled="!canBan" @click="onBan(row)">
                  封禁
                </el-button>
              </span>
            </el-tooltip>
          </template>
        </el-table-column>
      </el-table>

      <!-- 降级详情：为什么拿不到玩家标识符 -->
      <el-descriptions :column="1" size="small" border class="hint-block">
        <el-descriptions-item label="为什么只有人数">
          FiveM 的 <span class="mono">/players.json</span> 在引入
          <span class="mono">sv_playersToken</span> 后，对未鉴权请求返回<b>脱敏假数据</b>
          （<span class="mono">name:"Player"</span>、<span class="mono">identifiers:[]</span>），
          不能当作真实名单。本插件不会把它渲染成玩家列表。
        </el-descriptions-item>
        <el-descriptions-item label="标识符类型">
          <el-tag v-for="t in hint.identifierTypes" :key="t" size="small" class="id-tag">{{ t }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="bridge 资源">
          <span class="mono">{{ bridge.resourceName }}</span>（
          {{ bridge.enabled ? '已启用' : '未启用' }}，
          {{ bridge.hasToken ? '密钥已保存' : '密钥未保存' }}）
        </el-descriptions-item>
        <el-descriptions-item label="踢人/封禁">
          一期<b>禁用</b>：FXServer 原生没有 ban 命令，踢人也依赖 rconlog 资源或 bridge；
          不做「按不可信 id 转发命令」的假装可用实现。
        </el-descriptions-item>
      </el-descriptions>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getPlayers, getPlayerHint, getBridgeStatus, kickPlayer, banPlayer,
  type PlayerListView, type BridgePlayer, type BridgeStatus
} from '@/api'
import { useInstanceId, usePolling } from '@/composables/useInstance'
import { useCapabilities } from '@/composables/useCapabilities'
import { Cap } from '@/api'

const instanceId = useInstanceId()
const loading = ref(false)
const view = reactive<PlayerListView>({
  onlineCount: null,
  maxCount: null,
  hostname: null,
  players: [],
  degraded: true,
  degradedReason: '需安装 GPM Bridge 资源（二期能力）',
  degradedDetail: '',
  error: null,
  source: 'dynamic.json',
  bridgeReady: false
})
const hint = reactive<Record<string, any>>({
  detail: 'FiveM 的 /players.json 默认脱敏，玩家标识符需自建 bridge 资源提供。',
  identifierTypes: []
})
const bridge = reactive<BridgeStatus>({
  instanceId: 0,
  resourceName: 'gpm_bridge',
  enabled: false,
  hasToken: false,
  baseUrl: '',
  convarName: 'gpm_bridge_token',
  reason: null,
  detail: null
})

const { can, reasonOf } = useCapabilities(instanceId)
const canKick = computed(() => can(Cap.KICK))
const canBan = computed(() => can(Cap.BAN))
const kickReason = computed(() => reasonOf(Cap.KICK))
const banReason = computed(() => reasonOf(Cap.BAN))

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    Object.assign(view, await getPlayers(instanceId.value))
  } catch (e: any) {
    view.error = e.message
  } finally {
    loading.value = false
  }
}

async function loadMeta(): Promise<void> {
  if (!instanceId.value) return
  try {
    Object.assign(hint, await getPlayerHint(instanceId.value))
  } catch {
    /* ignore */
  }
  try {
    Object.assign(bridge, await getBridgeStatus(instanceId.value))
  } catch {
    /* ignore */
  }
}

async function onKick(row: BridgePlayer): Promise<void> {
  if (!canKick.value) {
    ElMessage.warning(kickReason.value)
    return
  }
  try {
    const { value } = await ElMessageBox.prompt('输入踢出原因（可空）', `踢出 ${row.name}`, {
      type: 'warning'
    })
    await kickPlayer(instanceId.value!, row.src, value || undefined)
    ElMessage.success('已踢出')
    await refresh()
  } catch (e: any) {
    if (e === 'cancel') return
    ElMessage.error(`踢出失败: ${e.message}`)
  }
}

async function onBan(row: BridgePlayer): Promise<void> {
  if (!canBan.value) {
    ElMessage.warning(banReason.value)
    return
  }
  try {
    const identifier = row.identifiers.find((id) => id.startsWith('license:')) ?? ''
    await banPlayer(instanceId.value!, identifier, 0, 'GPM 控制台封禁')
    ElMessage.success('已封禁')
    await refresh()
  } catch (e: any) {
    ElMessage.error(`封禁失败: ${e.message}`)
  }
}

watch(instanceId, () => {
  void refresh()
  void loadMeta()
}, { immediate: true })
usePolling(refresh, 8000)
</script>

<style scoped>
.players-page { padding: 4px; }
.stat-label { font-size: 13px; color: var(--el-text-color-secondary); }
.stat-value { font-size: 24px; font-weight: 600; margin: 6px 0 2px; }
.stat-value.degraded { color: var(--el-color-warning); font-size: 20px; }
.stat-sub { font-size: 12px; color: var(--el-text-color-secondary); min-height: 16px; }
.card-header { display: flex; justify-content: space-between; align-items: center; }
.id-tag { margin: 0 4px 4px 0; font-family: Consolas, Monaco, monospace; }
.mono { font-family: Consolas, Monaco, monospace; font-size: 12px; }
.hint-block { margin-top: 12px; }
</style>
