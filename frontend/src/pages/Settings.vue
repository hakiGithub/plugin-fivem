<template>
  <div class="settings-page">
    <el-alert v-if="!instanceId" type="warning" :closable="false"
      title="未选择实例（dev 模式可用 ?instanceId=1 指定）" show-icon style="margin-bottom: 12px" />

    <el-alert v-for="(w, i) in view.warnings" :key="i" type="warning" :closable="false" show-icon
      :title="w" style="margin-bottom: 8px" />

    <el-alert type="info" :closable="false" show-icon style="margin-bottom: 12px"
      title="敏感项已脱敏" description="sv_licenseKey / rcon_password / sv_tebexSecret 只显示前后各 6 字符；写入时若使用 setr 会被后端直接拒绝（setr 会把值复制到所有客户端，玩家按 F8 可读）。" />

    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <span>server.cfg</span>
          <div class="toolbar">
            <el-button size="small" @click="load">重新加载</el-button>
            <el-button size="small" type="primary" @click="openRaw">专家模式（原文）</el-button>
          </div>
        </div>
      </template>

      <el-alert v-if="!view.exists" type="warning" :closable="false" show-icon
        :title="view.message || 'server.cfg 不存在'" />

      <el-table v-else :data="view.convars" size="small" stripe v-loading="loading"
        empty-text="没有 set/setr/sets 赋值项">
        <el-table-column prop="name" label="变量名" min-width="180">
          <template #default="{ row }">
            <span class="mono">{{ row.name }}</span>
            <el-tag v-if="row.sensitive" size="small" type="danger" class="tag">敏感</el-tag>
            <el-tag v-if="row.restartRequired" size="small" type="warning" class="tag">需重启</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="prefix" label="前缀" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.leaksToClient ? 'danger' : row.prefix === 'sets' ? 'info' : 'success'">
              {{ row.prefix }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="value" label="当前值（敏感项脱敏）" min-width="240" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="mono">{{ row.value || '（空）' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="120" fixed="right">
          <template #default="{ row }">
            <el-button size="small" @click="openEdit(row)">修改</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card shadow="never" header="控制台指令行（只读）" style="margin-top: 12px">
      <div v-if="view.commands.length" class="commands">
        <div v-for="(c, i) in view.commands" :key="i" class="mono command-line">{{ c }}</div>
      </div>
      <el-empty v-else description="无指令行" :image-size="50" />
    </el-card>

    <!-- 编辑 convar -->
    <el-dialog v-model="editVisible" :title="`修改 ${form.name}`" width="480px">
      <el-form label-width="90px" size="small">
        <el-form-item label="前缀">
          <el-select v-model="form.prefix" style="width: 100%">
            <el-option v-for="p in prefixOptions" :key="p.value" :label="`${p.value} — ${p.label}`"
              :value="p.value" :disabled="form.sensitive && p.value === 'setr'" />
          </el-select>
        </el-form-item>
        <el-form-item label="值">
          <el-input v-model="form.value" :type="form.sensitive ? 'password' : 'text'"
            :show-password="form.sensitive"
            :placeholder="form.sensitive ? '输入完整新值（保存后只显示前后 6 字符）' : '新值'" />
        </el-form-item>
        <el-alert v-if="form.sensitive" type="warning" :closable="false" show-icon
          title="敏感项只能用 set（setr 会被拒绝）" style="margin-bottom: 8px" />
        <el-alert v-if="form.restartRequired" type="info" :closable="false" show-icon
          title="server.cfg 仅在启动期被 exec，修改需重启实例生效" />
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitEdit">保存</el-button>
      </template>
    </el-dialog>

    <!-- 专家模式 -->
    <el-dialog v-model="rawVisible" title="server.cfg 原文（敏感项已打码）" width="760px">
      <el-input v-model="rawContent" type="textarea" :rows="20" class="mono" />
      <el-alert type="warning" :closable="false" show-icon style="margin-top: 8px"
        title="原文保存会覆盖整个文件；敏感项使用 setr 会被后端拒绝。打码值不会写回，请自行补齐真实值后再保存。" />
      <template #footer>
        <el-button @click="rawVisible = false">取消</el-button>
        <el-button type="danger" :loading="savingRaw" @click="submitRaw">保存原文</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getSettings, getSettingsRaw, updateConvar, saveSettingsRaw, type SettingsView, type ConvarView
} from '@/api'
import { useInstanceId } from '@/composables/useInstance'

const instanceId = useInstanceId()
const loading = ref(false)
const saving = ref(false)
const savingRaw = ref(false)
const editVisible = ref(false)
const rawVisible = ref(false)
const rawContent = ref('')
const view = reactive<SettingsView>({
  exists: false,
  convars: [],
  commands: [],
  recommended: [],
  warnings: [],
  message: null
})

const prefixOptions = [
  { value: 'set', label: '服务端专属（敏感项必须用这个）' },
  { value: 'setr', label: '复制到所有客户端（F8 可读，敏感项禁用）' },
  { value: 'sets', label: '复制到服务端脚本运行时' }
]

const form = reactive({
  name: '',
  value: '',
  prefix: 'set',
  sensitive: false,
  restartRequired: false
})

async function load(): Promise<void> {
  if (!instanceId.value) return
  loading.value = true
  try {
    Object.assign(view, await getSettings(instanceId.value))
  } catch (e: any) {
    ElMessage.error(`加载 server.cfg 失败: ${e.message}`)
  } finally {
    loading.value = false
  }
}

function openEdit(row: ConvarView): void {
  form.name = row.name
  form.value = row.sensitive ? '' : row.value
  form.prefix = row.sensitive ? 'set' : row.prefix
  form.sensitive = row.sensitive
  form.restartRequired = row.restartRequired
  editVisible.value = true
}

async function submitEdit(): Promise<void> {
  if (!instanceId.value) return
  if (form.sensitive && !form.value) {
    ElMessage.warning('敏感项需要输入完整新值')
    return
  }
  saving.value = true
  try {
    const result = await updateConvar(instanceId.value, form.name, form.value, form.prefix)
    ElMessage.success(result.message ?? '已保存')
    editVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(`保存失败: ${e.message}`)
  } finally {
    saving.value = false
  }
}

async function openRaw(): Promise<void> {
  if (!instanceId.value) return
  try {
    const raw = await getSettingsRaw(instanceId.value)
    rawContent.value = raw.content ?? ''
    rawVisible.value = true
  } catch (e: any) {
    ElMessage.error(`读取原文失败: ${e.message}`)
  }
}

async function submitRaw(): Promise<void> {
  if (!instanceId.value) return
  savingRaw.value = true
  try {
    await saveSettingsRaw(instanceId.value, rawContent.value)
    ElMessage.success('server.cfg 已保存')
    rawVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(`保存失败: ${e.message}`)
  } finally {
    savingRaw.value = false
  }
}

watch(instanceId, () => void load(), { immediate: true })
</script>

<style scoped>
.settings-page { padding: 4px; }
.card-header { display: flex; justify-content: space-between; align-items: center; }
.toolbar { display: flex; gap: 8px; }
.mono { font-family: Consolas, Monaco, monospace; }
.tag { margin-left: 6px; }
.commands { display: flex; flex-direction: column; gap: 4px; }
.command-line { font-size: 12px; color: var(--el-text-color-regular); }
</style>
