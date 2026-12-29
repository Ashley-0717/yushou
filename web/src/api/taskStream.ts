import { t } from '../i18n'

export interface TaskStreamHandlers {
  /** 每收到一条 SSE 事件触发一次；data 已尽量解析为 JSON，失败时为原始文本 */
  onEvent: (event: string, data: any) => void
}

/**
 * 订阅任务 SSE：GET /api/tasks/{taskId}/stream（接口文档 2.10 / 13.6）。
 * 使用 fetch + ReadableStream 以便携带 Authorization 头（禁止 token 进 URL）；
 * 服务端发送终态事件后关闭流，本函数随之 resolve。
 */
export async function streamTask(
  taskId: string,
  handlers: TaskStreamHandlers,
  signal?: AbortSignal,
): Promise<void> {
  const token = localStorage.getItem('yushou_token')
  const resp = await fetch(`/api/tasks/${encodeURIComponent(taskId)}/stream`, {
    method: 'GET',
    headers: {
      Accept: 'text/event-stream',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    signal,
  })
  if (!resp.ok || !resp.body) {
    let tip = t('kb.requestFailedWith', { reason: `HTTP ${resp.status}` })
    try {
      const errBody = await resp.json()
      tip = errBody?.userTip || errBody?.errorMessage || tip
    } catch {
      // 非 JSON 错误响应，保留 HTTP 状态提示
    }
    throw new Error(tip)
  }

  const reader = resp.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let currentEvent = ''
  let dataLines: string[] = []

  const dispatch = () => {
    if (!dataLines.length) {
      currentEvent = ''
      return
    }
    const raw = dataLines.join('\n')
    const event = currentEvent || 'message'
    let payload: any = raw
    try {
      payload = JSON.parse(raw)
    } catch {
      // 兼容纯文本负载
    }
    currentEvent = ''
    dataLines = []
    handlers.onEvent(event, payload)
  }

  const handleLine = (rawLine: string) => {
    const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine
    if (line === '') {
      dispatch()
      return
    }
    if (line.startsWith(':')) return
    if (line.startsWith('event:')) {
      currentEvent = line.slice(6).trim()
      return
    }
    if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).trimStart())
      return
    }
  }

  try {
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      const lines = buffer.split('\n')
      buffer = lines.pop() ?? ''
      for (const line of lines) handleLine(line)
    }
    buffer += decoder.decode()
    if (buffer.trim()) handleLine(buffer)
    dispatch()
  } catch (e) {
    try {
      await reader.cancel()
    } catch {
      // 忽略取消流失败
    }
    throw e
  }
}
