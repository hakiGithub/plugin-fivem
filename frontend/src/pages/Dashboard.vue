<template>
  <div class="dashboard">
    <el-alert v-if="!instanceId" type="warning" :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）" show-icon style="margin-bottom: 12px" />

    <!-- 降级横幅：一期玩家明细/踢人/封禁恒不可用 -->
    <el-alert v-if="needsBridge" type="info" :closable="false" show-icon style="margin-bottom: 12px"
      title="部分能力需安装 GPM Bridge 资源（二期能力）"
      :description="bridgeReason" />

    <el-row :gutter="12">
      <el-col :span="6" v-for="card in cards" :key="card.label">
        <el-card shadow="never">
          <div class="stat-label">{{ card.label }}</div>
          <div class="stat-value" :class="card.danger ? 'danger' : ''">{{ card.value }}</div>
          <div class="stat-sub">{{ card.sub }}</div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="12" style="margin-top: 12px">
      <el-col :span="12">
        <el-card shadow="never" header="服务器信息">
          <el-descriptions :column="1" size="small" border>
            <el-descriptions-item label="服务器名">{{ data.hostname ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="游戏模式">{{ data.gametype ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="地图">{{ data.mapname ?? '-' }}</el-descriptions-item>
            <el-descriptions-item label="FXServer 版本">
              {{ data.version ?? '-' }}
              <el-tag v-if="data.enhancedHostSupport" size="small" type="warning" style="margin-left: 6px">
                Enhanced
              </el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="游戏 HTTP">
              <span class="mono">{{ data.gameHttpBaseUrl ?? '-' }}</span>
            </el-descriptions-item>
            <el-descriptions-item label="部署方式">
              {{ data.deployType ?? '-' }}
              <el-tag v-if="data.docker" size="small" type="success" style="margin-left: 6px">docker</el-tag>
            </el-descriptions-item>
          </el-descriptions>
        </el-card>
      </el-col>
      <el-col :span="12">
        <el-card shadow="never" header="能力与通道">
          <el-alert v-if="data.dynamicError" type="error" :closable="false" show-icon
            :title="data.dynamicError" style="margin-bottom: 8px" />
          <div class="cap-list">
            <div v-for="cap in capRows" :key="cap.key" class="cap-row">
              <span class="cap-name">{{ cap.label }}</span>
              <el-tooltip :content="cap.tip" placement="top" :disabled="!cap.tip">
                <el-tag :type="cap.available ? 'success' : 'info'" size="small">
                  {{ cap.available ? '可用' : '不可用' }}
                </el-tag>
              </el-tooltip>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-card shadow="never" header="已启动资源" style="margin-top: 12px">
      <div v-if="resources.length" class="resource-tags">
        <el-tag v-for="name in resources" :key="name" size="small" class="resource-tag">{{ name }}</el-tag>
      </div>
      <el-empty v-else :description="data.infoError || '暂无已启动资源'" :image-size="60" />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { reactive, computed, watch } from 'vue'
import { getDashboard, Cap } from '@/api'
import { useInstanceId, usePolling } from '@/composables/useInstance'
import { useCapabilities } from '@/composables/useCapabilities'

const instanceId = useInstanceId()
const data = reactive<Record<string, any>>({})
const { caps, can, reasonOf, detailOf, needsBridge, refresh: refreshCaps } =
  useCapabilities(instanceId)

const resources = computed<string[]>(() => data.resources ?? [])

const bridgeReason = computed(
  () => caps.value[Cap.PLAYER_LIST]?.detail || caps.value[Cap.PLAYER_LIST]?.reason || ''
)

const cards = computed(() => [
  {
    label: '服务器状态',
    value: data.serverOnline ? '在线' : data.dynamicError ? '不可达' : '-',
    sub: data.dynamicError ?? '',
    danger: data.dynamicError && !data.serverOnline
  },
  {
    label: '在线玩家',
    value: data.onlinePlayers ?? '-',
    sub: data.maxPlayers != null ? `上限 ${data.maxPlayers}（来源 dynamic.json）` : '来源 dynamic.json',
    danger: false
  },
  {
    label: '已启动资源',
    value: data.resourceCount ?? '-',
    sub: data.infoError ?? '来源 info.json（5s 缓存）',
    danger: false
  },
  {
    label: '运行状态',
    value: data.runStatus ?? '-',
    sub: data.instanceName ?? '',
    danger: false
  }
])

const capRows = computed(() => [
  {
    key: Cap.PLAYER_COUNT,
    label: '在线人数',
    available: can(Cap.PLAYER_COUNT),
    tip: can(Cap.PLAYER_COUNT) ? '' : reasonOf(Cap.PLAYER_COUNT)
  },
  {
    key: Cap.PLAYER_LIST,
    label: '玩家明细',
    available: can(Cap.PLAYER_LIST),
    tip: can(Cap.PLAYER_LIST) ? '' : reasonOf(Cap.PLAYER_LIST)
  },
  {
    key: Cap.KICK,
    label: '踢人',
    available: can(Cap.KICK),
    tip: can(Cap.KICK) ? '' : reasonOf(Cap.KICK)
  },
  {
    key: Cap.BAN,
    label: '封禁',
    available: can(Cap.BAN),
    tip: can(Cap.BAN) ? '' : reasonOf(Cap.BAN)
  },
  {
    key: Cap.CONSOLE,
    label: '控制台',
    available: can(Cap.CONSOLE),
    tip: can(Cap.CONSOLE) ? '' : detailOf(Cap.CONSOLE) || reasonOf(Cap.CONSOLE)
  },
  {
    key: Cap.RESOURCE_CONTROL,
    label: '资源启停',
    available: can(Cap.RESOURCE_CONTROL),
    tip: can(Cap.RESOURCE_CONTROL) ? '' : reasonOf(Cap.RESOURCE_CONTROL)
  },
  {
    key: Cap.SERVER_CFG,
    label: 'server.cfg',
    available: can(Cap.SERVER_CFG),
    tip: can(Cap.SERVER_CFG) ? '' : reasonOf(Cap.SERVER_CFG)
  },
  {
    key: Cap.LOGS,
    label: '日志',
    available: can(Cap.LOGS),
    tip: can(Cap.LOGS) ? '' : reasonOf(Cap.LOGS)
  }
])

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  try {
    Object.assign(data, await getDashboard(instanceId.value))
  } catch (e: any) {
    data.dynamicError = e.message
  }
}

watch(instanceId, () => {
  void refresh()
  void refreshCaps()
})
usePolling(refresh, 5000)
</script>

<style scoped>
.dashboard { padding: 4px; }
.stat-label { font-size: 13px; color: var(--el-text-color-secondary); }
.stat-value { font-size: 24px; font-weight: 600; margin: 6px 0 2px; }
.stat-value.danger { color: var(--el-color-danger); }
.stat-sub { font-size: 12px; color: var(--el-text-color-secondary); min-height: 16px; }
.mono { font-family: Consolas, Monaco, monospace; font-size: 12px; }
.cap-list { display: flex; flex-direction: column; gap: 6px; }
.cap-row { display: flex; align-items: center; justify-content: space-between; font-size: 13px; }
.cap-name { color: var(--el-text-color-regular); }
.resource-tags { display: flex; flex-wrap: wrap; gap: 6px; }
.resource-tag { font-family: Consolas, Monaco, monospace; }
</style>
