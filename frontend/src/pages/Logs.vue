<template>
  <div class="logs-page">
    <el-alert v-if="!instanceId" type="warning" :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）" show-icon style="margin-bottom: 12px" />

    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <div>
            <span>实例日志</span>
            <span class="meta">
              来源：{{ source || '-' }}
              <template v-if="masked">· 已对 server.cfg 敏感值打码（{{ maskedCount }} 项）</template>
            </span>
          </div>
          <div class="toolbar">
            <el-input v-model="keyword" size="small" placeholder="关键词过滤" clearable
              style="width: 160px" @keyup.enter="refresh" />
            <el-select v-model="lines" size="small" style="width: 110px">
              <el-option v-for="n in [100, 200, 500, 1000, 2000]" :key="n" :label="`${n} 行`" :value="n" />
            </el-select>
            <el-switch v-model="autoRefresh" active-text="自动刷新" size="small" />
            <el-button size="small" @click="refresh">刷新</el-button>
          </div>
        </div>
      </template>

      <el-alert v-if="error" type="error" :closable="false" show-icon :title="error"
        style="margin-bottom: 8px" />

      <div ref="logRef" class="log-view">
        <div v-for="(line, i) in content" :key="i" class="log-line">{{ line }}</div>
        <el-empty v-if="content.length === 0" description="暂无日志" :image-size="60" />
      </div>

      <div class="sources">
        <div v-for="s in sources" :key="s.id" class="source-row">
          <el-tag size="small" :type="s.available ? 'success' : 'info'">
            {{ s.available ? '可用' : '不可用' }}
          </el-tag>
          <span class="source-label">{{ s.label }}</span>
          <span class="source-note">{{ s.note }}</span>
        </div>
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, watch, nextTick } from 'vue'
import { getLogs, getLogSources, getLogMaskStatus } from '@/api'
import { useInstanceId, usePolling } from '@/composables/useInstance'

const instanceId = useInstanceId()
const content = ref<string[]>([])
const lines = ref(200)
const keyword = ref('')
const autoRefresh = ref(true)
const logRef = ref<HTMLElement | null>(null)
const source = ref('')
const error = ref<string | null>(null)
const masked = ref(false)
const maskedCount = ref(0)
const sources = ref<Array<{ id: string; label: string; available: boolean; note: string }>>([])

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  try {
    const result = await getLogs(instanceId.value, lines.value, keyword.value || undefined)
    content.value = result.content ?? []
    source.value = result.source ?? ''
    error.value = result.error ?? null
    masked.value = Boolean(result.masked)
    await nextTick()
    logRef.value?.scrollTo({ top: logRef.value.scrollHeight })
  } catch (e: any) {
    error.value = e.message
  }
}

async function loadMeta(): Promise<void> {
  if (!instanceId.value) return
  try {
    sources.value = await getLogSources(instanceId.value)
  } catch {
    /* ignore */
  }
  try {
    const status = await getLogMaskStatus(instanceId.value)
    maskedCount.value = Number(status.maskedVariableCount ?? 0)
  } catch {
    /* ignore */
  }
}

watch([instanceId, lines], () => {
  void refresh()
  void loadMeta()
}, { immediate: true })
usePolling(refresh, 3000, autoRefresh)
</script>

<style scoped>
.logs-page { padding: 4px; }
.card-header { display: flex; justify-content: space-between; align-items: center; }
.meta { margin-left: 10px; font-size: 12px; color: var(--el-text-color-secondary); }
.toolbar { display: flex; gap: 10px; align-items: center; }
.log-view {
  height: 56vh;
  overflow-y: auto;
  background: var(--el-fill-color-darker);
  border-radius: 6px;
  padding: 10px;
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
}
.log-line { white-space: pre-wrap; word-break: break-all; line-height: 1.6; }
.sources { margin-top: 12px; display: flex; flex-direction: column; gap: 6px; }
.source-row { display: flex; gap: 8px; align-items: center; font-size: 12px; }
.source-label { color: var(--el-text-color-regular); }
.source-note { color: var(--el-text-color-secondary); }
</style>
