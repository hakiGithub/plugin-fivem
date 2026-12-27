<template>
  <div class="resources-page">
    <el-alert v-if="!instanceId" type="warning" :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）" show-icon style="margin-bottom: 12px" />

    <el-alert v-if="!consoleAvailable" type="warning" :closable="false" show-icon
      style="margin-bottom: 12px"
      title="启停不可用：控制台通道不可用"
      description="资源启停靠控制台命令 start/stop/restart/ensure，需要实例为 docker / docker-compose 部署。" />

    <el-alert v-for="(w, i) in warnings" :key="i" type="info" :closable="false" show-icon
      :title="w" style="margin-bottom: 8px" />

    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <div>
            <span>资源管理</span>
            <span class="meta">
              已启动 {{ overview.running.length }} / 共 {{ overview.items.length }}
              <template v-if="overview.serverVersion">· FXServer {{ overview.serverVersion }}</template>
            </span>
          </div>
          <div class="toolbar">
            <el-input v-model="keyword" size="small" placeholder="筛选资源名" clearable style="width: 180px" />
            <el-tooltip content="重扫 resources/ 目录，新放入的资源才会出现在列表" placement="top">
              <span>
                <el-button size="small" :disabled="!consoleAvailable" :loading="refreshing"
                  @click="onRefresh">refresh</el-button>
              </span>
            </el-tooltip>
            <el-button size="small" @click="load">刷新列表</el-button>
          </div>
        </div>
      </template>

      <el-table :data="filtered" size="small" stripe v-loading="loading"
        empty-text="无资源（服务器未运行或 resources/ 为空）">
        <el-table-column prop="name" label="资源名" min-width="180">
          <template #default="{ row }">
            <span class="mono">{{ row.name }}</span>
            <el-tag v-if="row.protectedRes" size="small" type="warning" class="tag">受保护</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.running ? 'success' : 'info'" size="small">{{ row.stateText }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="description" label="描述" min-width="220" show-overflow-tooltip />
        <el-table-column label="操作" width="280" fixed="right">
          <template #default="{ row }">
            <el-button size="small" type="success" :disabled="!canToggle(row) || row.running"
              @click="onToggle(row, 'start')">启动</el-button>
            <el-button size="small" type="warning" :disabled="!canToggle(row) || !row.running"
              @click="onToggle(row, 'stop')">停止</el-button>
            <el-button size="small" :disabled="!canToggle(row)"
              @click="onToggle(row, 'restart')">重启</el-button>
            <el-button size="small" :disabled="!canToggle(row)"
              @click="onToggle(row, 'ensure')">ensure</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="hint">
        状态来源：<span class="mono">/info.json</span> 的 <span class="mono">resources[]</span> 只列出<b>已启动</b>资源；
        磁盘清单来自扫描 <span class="mono">resources/*&#47;fxmanifest.lua</span>。
        <span class="mono">/info.json</span> 有速率限制，本插件后端做了 5s 缓存。
        启停命令下发后无同步返回值，请稍后刷新或到日志页确认。
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getResources, toggleResource, refreshResources, type ResourceOverview, type ResourceItem
} from '@/api'
import { useInstanceId } from '@/composables/useInstance'

const instanceId = useInstanceId()
const loading = ref(false)
const refreshing = ref(false)
const keyword = ref('')
const overview = reactive<ResourceOverview>({
  items: [],
  running: [],
  source: '',
  warnings: [],
  serverVersion: null,
  consoleAvailable: false
})

const warnings = computed(() => overview.warnings ?? [])
const consoleAvailable = computed(() => overview.consoleAvailable)
const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return overview.items
  return overview.items.filter((r) => r.name.toLowerCase().includes(kw))
})

function canToggle(row: ResourceItem): boolean {
  return consoleAvailable.value && !!row
}

async function load(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    Object.assign(overview, await getResources(instanceId.value))
  } catch (e: any) {
    ElMessage.error(`加载资源失败: ${e.message}`)
  } finally {
    loading.value = false
  }
}

async function onToggle(row: ResourceItem, action: string): Promise<void> {
  if (!instanceId.value || !canToggle(row)) return
  try {
    if (row.protectedRes) {
      await ElMessageBox.confirm(
        `${row.name} 是受保护资源，${action} 可能导致服务器不可管理或玩家掉线，确认执行？`,
        '受保护资源',
        { type: 'warning' }
      )
    }
    const result = await toggleResource(instanceId.value, action, row.name)
    ElMessage.success(result.message ?? '命令已下发')
    // /info.json 有 5s 缓存，稍等再刷新
    setTimeout(() => void load(), 1200)
  } catch (e: any) {
    if (e === 'cancel') return
    ElMessage.error(`操作失败: ${e.message}`)
  }
}

async function onRefresh(): Promise<void> {
  if (!instanceId.value || !consoleAvailable.value) return
  refreshing.value = true
  try {
    const result = await refreshResources(instanceId.value)
    ElMessage.success(result.message ?? 'refresh 已下发')
    setTimeout(() => void load(), 1500)
  } catch (e: any) {
    ElMessage.error(`refresh 失败: ${e.message}`)
  } finally {
    refreshing.value = false
  }
}

watch(instanceId, () => void load(), { immediate: true })
</script>

<style scoped>
.resources-page { padding: 4px; }
.card-header { display: flex; justify-content: space-between; align-items: center; }
.meta { margin-left: 10px; font-size: 12px; color: var(--el-text-color-secondary); }
.toolbar { display: flex; gap: 8px; align-items: center; }
.mono { font-family: Consolas, Monaco, monospace; }
.tag { margin-left: 6px; }
.hint { margin-top: 10px; font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.7; }
</style>
