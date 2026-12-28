import { computed, onMounted, onUnmounted, ref } from 'vue'
import { api } from '../api/http'
import { clearReauth, currentReauthToken, reauthState, setReauthToken } from '../api/reauth'
import { t } from '../i18n'

interface AuthorizeResponse {
  authorizeUrl?: string | null
  reauthToken?: string | null
  expiresIn?: number
}

interface ReauthMessage {
  source?: string
  token?: string
  expiresIn?: number
  error?: string
}

const REAUTH_MESSAGE_SOURCE = 'yushou-reauth'

/**
 * 二次验证（接口文档 5.5）：
 * - 真实飞书模式：POST /api/auth/reauths/authorize 拿到飞书授权地址，在弹窗内完成一次静默授权，
 *   回调页通过 postMessage 把一次性令牌回传给本页；
 * - mock 模式：authorize 直接返回令牌，无需弹窗。
 *
 * 令牌 5 分钟内有效、一次性使用：每个高危操作前调用 verify() 拿令牌，操作结束后调用 reset()。
 */
export function useReauth() {
  const now = ref(Date.now())
  const verifying = ref(false)
  let ticker: number | undefined

  onMounted(() => {
    ticker = window.setInterval(() => {
      now.value = Date.now()
    }, 1000)
  })
  onUnmounted(() => {
    if (ticker) window.clearInterval(ticker)
  })

  const verified = computed(() => !!reauthState.token && now.value < reauthState.expiresAt)
  const remainingSeconds = computed(() =>
    verified.value ? Math.max(0, Math.ceil((reauthState.expiresAt - now.value) / 1000)) : 0,
  )
  const remainingText = computed(() => {
    const s = remainingSeconds.value
    return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
  })

  async function verify(): Promise<string> {
    const existing = currentReauthToken()
    if (existing) return existing
    verifying.value = true
    try {
      const res = await api.post<AuthorizeResponse>('/auth/reauths/authorize')
      if (res?.reauthToken) {
        setReauthToken(res.reauthToken, res.expiresIn || 300)
        return reauthState.token
      }
      if (!res?.authorizeUrl) {
        throw new Error(t('reauth.authorizeUrlMissing'))
      }
      return await openReauthPopup(res.authorizeUrl, res.expiresIn || 300)
    } finally {
      verifying.value = false
    }
  }

  function openReauthPopup(url: string, expiresIn: number): Promise<string> {
    return new Promise<string>((resolve, reject) => {
      const popup = window.open(url, 'yushou_reauth', 'width=560,height=680')
      if (!popup) {
        reject(new Error(t('reauth.popupBlocked')))
        return
      }
      let settled = false
      const finish = (fn: () => void) => {
        if (settled) return
        settled = true
        window.removeEventListener('message', onMessage)
        window.clearInterval(closedTicker)
        fn()
      }
      const onMessage = (ev: MessageEvent) => {
        if (ev.origin !== window.location.origin) return
        const data = ev.data as ReauthMessage | null
        if (!data || data.source !== REAUTH_MESSAGE_SOURCE) return
        if (typeof data.token === 'string' && data.token) {
          setReauthToken(data.token, Number(data.expiresIn) || expiresIn)
          try {
            popup.close()
          } catch {
            /* ignore */
          }
          finish(() => resolve(reauthState.token))
        } else {
          finish(() => reject(new Error(t('reauth.failedWith', { reason: data.error || t('reauth.notPassed') }))))
        }
      }
      const closedTicker = window.setInterval(() => {
        if (popup.closed) {
          finish(() => reject(new Error(t('reauth.cancelled'))))
        }
      }, 600)
      window.addEventListener('message', onMessage)
    })
  }

  function reset(): void {
    clearReauth()
  }

  return { verified, remainingSeconds, remainingText, verifying, verify, reset }
}
