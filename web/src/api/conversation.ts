import { api } from './http'

/** 9.2/9.1/9.3 Conversation 对象（字段与后端 ConversationView 一一对应） */
export interface ConversationSummary {
  conversationId: string
  title: string
  primaryScene: string
  messageCount: number
  lastMessagePreview: string
  createdAt: string
  updatedAt: string
  knowledgeBaseIds: string[]
}

/** 后端 PageResult 形状：pageNum / pageSize / total / pages / list */
export interface PageData<T> {
  pageNum: number
  pageSize: number
  total: number
  pages: number
  list: T[]
}

export interface MessageFeedbackView {
  feedbackId?: string
  feedbackType?: string
  reasonCode?: string
}

export interface CitationView {
  index?: number
  documentId?: string
  documentName?: string
  chunkId?: string
  pageNo?: number | null
  sectionPath?: string
  quote?: string
  effectiveDate?: string
}

/** 9.6 Message 对象（字段与后端 MessageView 一一对应） */
export interface ServerMessage {
  messageId: string
  conversationId: string
  role: 'USER' | 'ASSISTANT' | string
  status: 'GENERATING' | 'COMPLETED' | 'FAILED' | string
  content: string
  taskId: string
  citations: CitationView[]
  attachments: Array<Record<string, any>>
  feedback: MessageFeedbackView
  finishReason: string
  error: { errorCode?: string; errorMessage?: string; userTip?: string }
  elapsedMs: number
  createdAt: string
}

/** 9.5 响应（HTTP 202）：用户消息与助手消息共享 taskId；A1 总调度拿不准时返回澄清（三个 ID 为空、不落库） */
export interface SendMessageResult {
  userMessageId: string
  assistantMessageId: string
  taskId: string
  status: string
  /** A1 低置信度澄清：需展示 clarifyQuestion 与候选场景，选中后带 sceneHint 重发 */
  needClarify?: boolean
  clarifyQuestion?: string
  candidates?: string[]
}

export interface FeedbackResult {
  feedbackId: string
  messageId: string
  feedbackType: string
  createdAt: string
}

export type FeedbackType = 'LIKE' | 'DISLIKE' | 'CORRECTION'

export interface FeedbackPayload {
  feedbackType: FeedbackType
  reasonCode?: string
  content?: string
  expectedAnswer?: string
}

export interface CreateConversationPayload {
  title?: string
  primaryScene?: string
  knowledgeBaseIds?: string[]
}

/** 9.2 会话列表（按更新时间倒序） */
export function listConversations(
  params: { keyword?: string; pageNum?: number; pageSize?: number } = {},
  silent = false,
): Promise<PageData<ConversationSummary>> {
  return api.get<PageData<ConversationSummary>>(
    '/conversations',
    {
      keyword: params.keyword,
      pageNum: params.pageNum ?? 1,
      pageSize: params.pageSize ?? 20,
      sortBy: 'updatedAt',
      sortOrder: 'DESC',
    },
    silent ? { silent: true } : undefined,
  )
}

/** 9.1 创建会话（写接口需幂等键） */
export function createConversation(payload: CreateConversationPayload = {}): Promise<ConversationSummary> {
  return api.post<ConversationSummary>('/conversations', payload, true)
}

/** 9.3 会话详情；silent=true 时不存在/无权限不弹全局错误（用于恢复本地会话时探测） */
export function getConversation(conversationId: string, silent = false): Promise<ConversationSummary> {
  return api.get<ConversationSummary>(
    `/conversations/${encodeURIComponent(conversationId)}`,
    undefined,
    silent ? { silent: true } : undefined,
  )
}

/** 9.4 删除会话（写接口需幂等键） */
export function deleteConversation(conversationId: string): Promise<Record<string, never>> {
  return api.del<Record<string, never>>(`/conversations/${encodeURIComponent(conversationId)}`, true)
}

/** 9.6 会话消息列表（默认 DESC：新的在前，展示前需 reverse） */
export function listMessages(
  conversationId: string,
  params: { pageNum?: number; pageSize?: number; sortOrder?: 'ASC' | 'DESC' } = {},
): Promise<PageData<ServerMessage>> {
  return api.get<PageData<ServerMessage>>(`/conversations/${encodeURIComponent(conversationId)}/messages`, {
    pageNum: params.pageNum ?? 1,
    pageSize: params.pageSize ?? 30,
    sortOrder: params.sortOrder ?? 'DESC',
  })
}

/** 9.5 发送消息（HTTP 202，异步生成；写接口需幂等键）。sceneHint 省略/AUTO → 后端意图路由 */
export function sendMessage(conversationId: string, content: string, sceneHint?: string): Promise<SendMessageResult> {
  const body: Record<string, unknown> = { content }
  if (sceneHint) body.sceneHint = sceneHint
  return api.post<SendMessageResult>(
    `/conversations/${encodeURIComponent(conversationId)}/messages`,
    body,
    true,
  )
}

/** 9.7 提交回答反馈（写接口需幂等键）。DISLIKE/CORRECTION 必须带 reasonCode */
export function submitFeedback(messageId: string, payload: FeedbackPayload): Promise<FeedbackResult> {
  return api.post<FeedbackResult>(`/messages/${encodeURIComponent(messageId)}/feedbacks`, payload, true)
}

/** 9.8 重新生成最后一条助手回答（HTTP 202，异步生成；messageId 不变，复用原提问） */
export function regenerateMessage(messageId: string): Promise<SendMessageResult> {
  return api.post<SendMessageResult>(
    `/messages/${encodeURIComponent(messageId)}/regenerations`,
    {},
    true,
  )
}

/** 13.7 停止生成：任务状态流转到 CANCELLED（写接口需幂等键）；silent=true 时不弹全局错误提示 */
export function cancelTask(taskId: string, silent = false): Promise<Record<string, any>> {
  return api.post<Record<string, any>>(
    `/tasks/${encodeURIComponent(taskId)}/status_transitions`,
    { targetStatus: 'CANCELLED', reason: 'user_stop' },
    true,
    undefined,
    silent ? { silent: true } : undefined,
  )
}
