/**
 * API 请求封装：fetch + Result 信封解包 + Wujie token 注入
 *
 * 后端统一返回宿主 Result<T>：{ code, message, data, timestamp }，code=200 为成功。
 * 注意 code=50101 是"能力未就绪（需 GPM Bridge 资源）"的<b>业务降级码</b>而非故障，
 * 前端据此禁用按钮并展示原因，不能当成偶发错误反复重试。
 */

const API_BASE = '/api/plugin/fivem'

/** 能力未就绪业务码（与后端 FvPlayerService.CapabilityUnavailableException.CODE 一致） */
export const CODE_CAPABILITY_UNAVAILABLE = 50101

interface ApiResponse<T> {
  code: number
  message: string
  data: T
}

/** 带业务码的错误，便于页面区分降级与真故障 */
export class ApiError extends Error {
  readonly code: number

  constructor(code: number, message: string) {
    super(message)
    this.name = 'ApiError'
    this.code = code
  }

  get isCapabilityUnavailable(): boolean {
    return this.code === CODE_CAPABILITY_UNAVAILABLE
  }
}

/** 获取鉴权 Token：优先 Wujie props，其次 localStorage（与主前端同源共享） */
function getAuthToken(): string | null {
  try {
    const props = (window as any)?.$wujie?.props
    const wujieToken = props?.auth?.token || props?.token
    if (typeof wujieToken === 'string' && wujieToken) {
      return wujieToken
    }
  } catch {
    /* ignore */
  }
  try {
    return localStorage.getItem('token')
  } catch {
    return null
  }
}

async function request<T>(url: string, options?: RequestInit): Promise<T> {
  const token = getAuthToken()
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...((options?.headers as Record<string, string>) || {})
  }
  if (token && !headers['Authorization']) {
    headers['Authorization'] = `Bearer ${token}`
  }

  const response = await fetch(`${API_BASE}${url}`, { headers, ...options })

  // 降级码走 HTTP 200；其余非 2xx 才当传输层故障
  if (!response.ok) {
    let message = `HTTP ${response.status}`
    try {
      const body: ApiResponse<unknown> = await response.json()
      if (body?.message) {
        message = body.message
      }
      throw new ApiError(Number(body?.code ?? response.status), message)
    } catch (e) {
      if (e instanceof ApiError) {
        throw e
      }
      throw new Error(message)
    }
  }

  const result: ApiResponse<T> = await response.json()
  if (result.code !== 200 && result.code !== 0) {
    throw new ApiError(Number(result.code), result.message || '请求失败')
  }
  return result.data
}

/** GET：undefined/null/空串参数会被跳过，避免序列化成 "undefined" */
export function get<T>(url: string, params?: Record<string, any>): Promise<T> {
  const queryString = params
    ? '?' +
      new URLSearchParams(
        Object.entries(params).reduce((acc, [key, value]) => {
          if (value !== undefined && value !== null && value !== '') {
            acc[key] = String(value)
          }
          return acc
        }, {} as Record<string, string>)
      ).toString()
    : ''
  return request<T>(`${url}${queryString}`)
}

export function post<T>(url: string, data?: any): Promise<T> {
  return request<T>(url, {
    method: 'POST',
    body: data !== undefined ? JSON.stringify(data) : undefined
  })
}

export function put<T>(url: string, data?: any): Promise<T> {
  return request<T>(url, {
    method: 'PUT',
    body: data !== undefined ? JSON.stringify(data) : undefined
  })
}

export function del<T>(url: string, params?: Record<string, any>): Promise<T> {
  const queryString = params
    ? '?' +
      new URLSearchParams(
        Object.entries(params)
          .filter(([, v]) => v !== undefined && v !== null && v !== '')
          .map(([k, v]) => [k, String(v)])
      ).toString()
    : ''
  return request<T>(`${url}${queryString}`, { method: 'DELETE' })
}

export const api = { get, post, put, delete: del }
export default api
