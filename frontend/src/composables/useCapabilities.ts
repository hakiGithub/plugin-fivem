/**
 * 能力矩阵 composable —— 降级语义的唯一前端事实源。
 *
 * 每个页面首屏调一次，拿到后端判定好的 available/reason/detail：
 *  - 可用 → 渲染正常操作
 *  - 不可用 → 按钮 disabled + tooltip 展示 reason，绝不"点了才报错"
 */
import { ref, computed, onMounted, type Ref } from 'vue'
import { getCapabilities, Cap, type CapabilityMap } from '@/api'

export function useCapabilities(instanceId: Ref<number | null>) {
  const caps = ref<CapabilityMap>({})
  const loading = ref(false)
  const error = ref<string | null>(null)

  async function refresh(): Promise<void> {
    if (!instanceId.value) {
      caps.value = {}
      return
    }
    loading.value = true
    try {
      caps.value = await getCapabilities(instanceId.value)
      error.value = null
    } catch (e: any) {
      error.value = e?.message ?? '能力查询失败'
      caps.value = {}
    } finally {
      loading.value = false
    }
  }

  /** 某能力是否可用（未知时按不可用处理 —— 宁可禁用也不误操作） */
  function can(cap: string): boolean {
    return caps.value[cap]?.available === true
  }

  /** 不可用原因（用于 tooltip / 提示条） */
  function reasonOf(cap: string): string {
    return caps.value[cap]?.reason ?? '能力状态未知'
  }

  /** 不可用详情（更长的说明） */
  function detailOf(cap: string): string {
    return caps.value[cap]?.detail ?? ''
  }

  const bridgeRequiredCaps = computed(() => [
    Cap.PLAYER_LIST,
    Cap.KICK,
    Cap.BAN
  ])

  /** 是否存在因缺 bridge 而不可用的能力 */
  const needsBridge = computed(() =>
    bridgeRequiredCaps.value.some((cap) => caps.value[cap] && !caps.value[cap].available)
  )

  onMounted(refresh)

  return { caps, loading, error, refresh, can, reasonOf, detailOf, needsBridge }
}
