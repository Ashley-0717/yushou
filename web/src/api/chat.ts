import { t } from '../i18n'

export interface ChatHistoryItem {
  role: 'user' | 'assistant'
  content: string
}

export interface ChatDoneMeta {
  model?: string
  fallback?: boolean
}

export interface ChatStreamHandlers {
  onDelta: (text: string) => void
  onDone?: (meta: ChatDoneMeta) => void
}

/**
 * 调用 M1 临时对话端点 POST /api/chat/stream（SSE）。
 * 协议：JSON delta 事件 + done/error 结构化事件；已输出内容后服务端不重试、不切换模型。
 */
export async function streamChat(
  message: string,
  history: ChatHistoryItem[],
  handlers: ChatStreamHandlers,
): Promise<void> {
  const token = localStorage.getItem('yushou_token')
  const resp = await fetch('/api/chat/stream', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: JSON.stringify({ message, history }),
  })
  if (!resp.ok || !resp.body) {
    let tip = t('chat.requestFailed', { status: resp.status })
    try {
      const errBody = await resp.json()
      tip = errBody.userTip || errBody.errorMessage || tip
    } catch {
      // 非 JSON 错误响应，保留 HTTP 状态提示
    }
    throw new Error(tip)
  }

  const reader = resp.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let currentEvent = ''
  let sawTerminalEvent = false

  const handleLine = (rawLine: string) => {
    const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine
    if (line === '') {
      currentEvent = ''
      return
    }
    if (line.startsWith(':')) return
    if (line.startsWith('event:')) {
      currentEvent = line.slice(6).trim()
      return
    }
    if (!line.startsWith('data:')) return
    const data = line.slice(5).trim()
    if (!data) return
    if (data === '[DONE]') {
      sawTerminalEvent = true
      return
    }
    if (currentEvent === 'error') {
      let tip = data || t('chat.serviceError')
      try {
        const payload = JSON.parse(data)
        tip = payload.userTip || payload.errorMessage || tip
      } catch {
        // 兼容纯文本错误负载
      }
      throw new Error(tip)
    }
    if (currentEvent === 'done') {
      sawTerminalEvent = true
      try {
        const payload = JSON.parse(data)
        if (payload && typeof payload === 'object') {
          handlers.onDone?.({ model: payload.model, fallback: Boolean(payload.fallback) })
        }
      } catch {
        // 结束元数据解析失败不影响已生成内容
      }
      return
    }
    // 增量事件：优先读取 {"delta":"..."}，兼容旧格式 {"reply":"..."} 或纯文本
    try {
      const parsed = JSON.parse(data)
      if (parsed && typeof parsed === 'object' && 'delta' in parsed) {
        handlers.onDelta(String(parsed.delta))
      } else if (parsed && typeof parsed === 'object' && 'reply' in parsed) {
        handlers.onDelta(String(parsed.reply))
      } else {
        handlers.onDelta(data)
      }
    } catch {
      handlers.onDelta(data)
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
    if (!sawTerminalEvent) {
      // 流正常结束但未收到 done 事件，交由调用方按“未返回内容”兜底
    }
  } catch (e) {
    try {
      await reader.cancel()
    } catch {
      // 忽略取消流失败
    }
    throw e
  }
}
