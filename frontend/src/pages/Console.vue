<template>
  <div class="console-page">
    <el-alert v-if="!instanceId" type="warning" :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）" show-icon style="margin-bottom: 12px" />

    <el-alert v-if="metaLoaded && !channelAvailable" type="warning" :closable="false" show-icon
      style="margin-bottom: 12px"
      title="控制台通道不可用"
      description="命令需写入服务器主进程 stdin，当前实例不是 docker / docker-compose 部署（无容器）。请改用平台容器终端。" />

    <el-card shadow="never" class="console-card">
      <template #header>
        <div class="card-header">
          <div>
            <span>Web 控制台</span>
            <span class="channel-tag">通道：docker 主进程 stdin</span>
          </div>
          <div class="quick-commands">
            <el-button v-for="cmd in quickCommands" :key="cmd" size="small" @click="applyQuick(cmd)">
              {{ cmd }}
            </el-button>
          </div>
        </div>
      </template>

      <el-alert type="info" :closable="false" show-icon style="margin-bottom: 10px"
        title="FXServer 控制台不回写命令输出" description="本页只确认命令已写入服务器 stdin；执行结果（资源启动、报错）请到「日志」页查看。" />

      <div ref="outputRef" class="console-output">
        <div v-for="(entry, i) in history" :key="i" class="console-line">
          <span class="console-time">{{ formatTs(entry.timestamp) }}</span>
          <span class="console-cmd">&gt; {{ entry.command }}</span>
          <span class="console-result" :class="entry.error ? 'err' : 'ok'">
            {{ entry.error ? '失败' : '已写入' }}
          </span>
          <pre class="console-text">{{ entry.message }}</pre>
        </div>
        <el-empty v-if="history.length === 0" description="暂无命令记录" :image-size="60" />
      </div>

      <div class="console-input">
        <el-input v-model="command" placeholder="输入 FXServer 控制台命令，如 refresh / start chat / status"
          @keyup.enter="send" :disabled="!instanceId || !channelAvailable" clearable>
          <template #append>
            <el-button type="primary" @click="send"
              :loading="sending" :disabled="!instanceId || !channelAvailable">执行</el-button>
          </template>
        </el-input>
        <div class="hint">
          高危命令（quit 关服 / add_principal 授权 / rcon_password）需二次确认；
          含 set 敏感项的命令在下发前会先做预检并在历史中打码。
        </div>
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, nextTick, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { executeConsole, getConsoleHistory, getConsoleMeta, precheckCommand, type ConsoleEntry } from '@/api'
import { useInstanceId, usePolling, formatTime } from '@/composables/useInstance'

const instanceId = useInstanceId()
const history = ref<ConsoleEntry[]>([])
const command = ref('')
const sending = ref(false)
const outputRef = ref<HTMLElement | null>(null)
const channelAvailable = ref(true)
const metaLoaded = ref(false)
const quickCommands = ref<string[]>(['refresh', 'status', 'version', 'endpoints', 'start chat'])

function formatTs(ts: number): string {
  return formatTime(ts).split(' ').pop() ?? ''
}

function applyQuick(cmd: string): void {
  command.value = cmd
}

async function loadMeta(): Promise<void> {
  if (!instanceId.value) return
  try {
    const meta = await getConsoleMeta(instanceId.value)
    channelAvailable.value = Boolean(meta.available)
    if (Array.isArray(meta.quickCommands) && meta.quickCommands.length) {
      quickCommands.value = meta.quickCommands
    }
  } catch {
    /* 元信息失败不阻塞页面 */
  } finally {
    metaLoaded.value = true
  }
}

async function refresh(): Promise<void> {
  if (!instanceId.value) return
  try {
    history.value = await getConsoleHistory(instanceId.value, 50)
    await nextTick()
    outputRef.value?.scrollTo({ top: 0 })
  } catch {
    /* 轮询失败静默 */
  }
}

async function send(): Promise<void> {
  if (!instanceId.value || !command.value.trim()) return
  const raw = command.value.trim()
  sending.value = true
  try {
    // 预检：危险命令二次确认；同时拿托管版命令用于展示
    const pre = await precheckCommand(instanceId.value, raw)
    if (pre.dangerous) {
      await ElMessageBox.confirm(
        `「${pre.auditCommand}」是高危控制台命令（可能关服或授予权限），确认下发？`,
        '高危命令确认',
        { type: 'warning', confirmButtonText: '确认下发', cancelButtonText: '取消' }
      )
    }
    await executeConsole(instanceId.value, raw)
    command.value = ''
    ElMessage.success('命令已写入服务器 stdin，结果请到日志页查看')
    await refresh()
  } catch (e: any) {
    if (e === 'cancel' || e?.message === 'cancel') {
      return
    }
    ElMessage.error(`执行失败: ${e.message}`)
  } finally {
    sending.value = false
  }
}

watch(instanceId, () => {
  void loadMeta()
  void refresh()
})
usePolling(refresh, 3000)
</script>

<style scoped>
.console-page { padding: 4px; height: 100%; display: flex; flex-direction: column; }
.console-card { flex: 1; display: flex; flex-direction: column; }
.card-header { display: flex; justify-content: space-between; align-items: center; }
.channel-tag { margin-left: 10px; font-size: 12px; color: var(--el-text-color-secondary); }
.quick-commands { display: flex; gap: 6px; flex-wrap: wrap; }
.console-output {
  flex: 1;
  min-height: 300px;
  max-height: 50vh;
  overflow-y: auto;
  background: var(--el-fill-color-darker);
  border-radius: 6px;
  padding: 10px;
  font-family: Consolas, Monaco, monospace;
}
.console-line { margin-bottom: 8px; }
.console-time { color: var(--el-text-color-secondary); font-size: 12px; margin-right: 8px; }
.console-cmd { color: var(--el-color-primary); font-weight: 600; margin-right: 8px; }
.console-result { font-size: 12px; }
.console-result.ok { color: var(--el-color-success); }
.console-result.err { color: var(--el-color-danger); }
.console-text {
  margin: 4px 0 0 0;
  white-space: pre-wrap;
  word-break: break-all;
  color: var(--el-text-color-regular);
  font-size: 12px;
}
.console-input { margin-top: 10px; }
.hint { margin-top: 6px; font-size: 12px; color: var(--el-text-color-secondary); }
</style>
