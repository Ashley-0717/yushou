<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'
import { useReauth } from '../composables/useReauth'

interface KbAcl {
  scope?: string
  deptIds?: string[]
  roleCodes?: string[]
  userIds?: string[]
}
interface KbRow {
  kbId: string
  name: string
  description: string
  aclScope: string
  sensitivityLevel: string
  enabled: boolean
  ownerId: string
  ownerName: string
  documentCount: number
  chunkCount: number
  embeddingModel: string
  indexStatus: string
  indexVersion: number
  version: number
  createdAt: string
  updatedAt: string
}

const PAGE_SIZES = [10, 20, 50]

const rows = ref<KbRow[]>([])
const loading = ref(false)
const loadError = ref('')
const live = ref(false)

const keyword = ref('')
const sensitivityFilter = ref('')
const enabledFilter = ref('')
const pageNum = ref(1)
const pageSize = ref(10)
const total = ref(0)
const pages = ref(0)

const me = ref<{ userId: string; roles: string[]; permissions: string[] }>({ userId: '', roles: [], permissions: [] })
const canManage = computed(() => me.value.permissions.includes('kb:manage'))
const isAdmin = computed(() => me.value.roles.includes('PLATFORM_ADMIN'))

function canDelete(row: KbRow): boolean {
  return canManage.value && (isAdmin.value || row.ownerId === me.value.userId)
}

const showCreate = ref(false)
const creating = ref(false)
const form = ref({
  name: '',
  description: '',
  sensitivityLevel: 'L2',
  scope: 'ALL',
  deptIds: '',
  roleCodes: '',
  userIds: '',
  enabled: true,
})

const deleteTarget = ref<KbRow | null>(null)
const deleting = ref(false)
const { verifying, verify, reset: resetReauth } = useReauth()

function aclLabel(scope: string): string {
  switch ((scope || '').toUpperCase()) {
    case 'ALL':
      return '全员可见'
    case 'DEPT':
      return '指定部门'
    case 'ROLE':
      return '指定角色'
    case 'USER':
      return '指定成员'
    default:
      return scope || '—'
  }
}

function sensLabel(level: string): string {
  switch ((level || '').toUpperCase()) {
    case 'L1':
      return 'L1 公开'
    case 'L2':
      return 'L2 内部'
    case 'L3':
      return 'L3 敏感'
    default:
      return level || '—'
  }
}

function sensClass(level: string): string {
  switch ((level || '').toUpperCase()) {
    case 'L1':
      return 'tag-green'
    case 'L3':
      return 'tag-red'
    default:
      return 'tag-blue'
  }
}

function indexLabel(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'READY':
      return '正常'
    case 'REBUILDING':
      return '重建中'
    case 'FAILED':
      return '失败'
    default:
      return status || '—'
  }
}

function indexClass(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'READY':
      return 'tag-green'
    case 'REBUILDING':
      return 'tag-orange'
    case 'FAILED':
      return 'tag-red'
    default:
      return 'tag-gray'
  }
}

function toRow(x: any): KbRow {
  const acl: KbAcl = x?.acl || {}
  return {
    kbId: String(x?.kbId || ''),
    name: x?.name || '未命名知识库',
    description: x?.description || '',
    aclScope: acl.scope || 'ALL',
    sensitivityLevel: x?.sensitivityLevel || 'L2',
    enabled: x?.enabled !== false,
    ownerId: String(x?.ownerId || ''),
    ownerName: x?.ownerName || '—',
    documentCount: Number(x?.documentCount || 0),
    chunkCount: Number(x?.chunkCount || 0),
    embeddingModel: x?.embeddingModel || '',
    indexStatus: x?.indexStatus || 'READY',
    indexVersion: Number(x?.indexVersion || 0),
    version: Number(x?.version || 0),
    createdAt: x?.createdAt || '',
    updatedAt: x?.updatedAt || '',
  }
}

/** 7.1 知识库列表：关键字、密级、启用状态、分页均走后端查询参数 */
async function load() {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const params: Record<string, any> = { pageNum: pageNum.value, pageSize: pageSize.value }
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    if (sensitivityFilter.value) params.sensitivityLevel = sensitivityFilter.value
    if (enabledFilter.value !== '') params.enabled = enabledFilter.value === 'true'
    const d = await api.get('/knowledge_bases', params)
    const list = d?.list || []
    rows.value = list.map(toRow)
    total.value = Number(d?.total || 0)
    pages.value = Number(d?.pages || 0)
    live.value = true
  } catch {
    live.value = false
    rows.value = []
    total.value = 0
    pages.value = 0
    loadError.value = '知识库列表加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

async function loadMe() {
  try {
    const d = await api.get('/auth/me')
    const u = d?.user || {}
    me.value = {
      userId: String(u.userId || ''),
      roles: Array.isArray(u.roles) ? u.roles : [],
      permissions: Array.isArray(u.permissions) ? u.permissions : [],
    }
  } catch {
    /* 错误提示由请求拦截器统一给出；无法确认权限时隐藏写操作按钮 */
  }
}

function search() {
  pageNum.value = 1
  void load()
}

function resetFilters() {
  keyword.value = ''
  sensitivityFilter.value = ''
  enabledFilter.value = ''
  pageNum.value = 1
  void load()
}

function goPage(p: number) {
  if (p < 1 || p > pages.value || p === pageNum.value) return
  pageNum.value = p
  void load()
}

function changePageSize() {
  pageNum.value = 1
  void load()
}

function splitIds(raw: string): string[] {
  return raw
    .split(/[,，\s]+/)
    .map((v) => v.trim())
    .filter(Boolean)
}

function openCreate() {
  form.value = {
    name: '',
    description: '',
    sensitivityLevel: 'L2',
    scope: 'ALL',
    deptIds: '',
    roleCodes: '',
    userIds: '',
    enabled: true,
  }
  showCreate.value = true
}

/** 7.2 创建知识库：POST /api/knowledge_bases（需 kb:manage + Idempotency-Key） */
async function submitCreate() {
  if (creating.value) return
  const name = form.value.name.trim()
  const description = form.value.description.trim()
  if (!name) {
    toast('请填写知识库名称')
    return
  }
  if (name.length > 64) {
    toast('名称不能超过 64 个字符')
    return
  }
  if (description.length > 500) {
    toast('描述不能超过 500 个字符')
    return
  }
  const acl: { scope: string; deptIds?: string[]; roleCodes?: string[]; userIds?: string[] } = {
    scope: form.value.scope,
  }
  if (form.value.scope === 'DEPT') {
    const ids = splitIds(form.value.deptIds)
    if (!ids.length) {
      toast('可见范围为「指定部门」时，请填写部门 ID')
      return
    }
    if (ids.some((v) => !/^\d+$/.test(v))) {
      toast('部门 ID 只能是数字，多个用逗号分隔')
      return
    }
    acl.deptIds = ids
  } else if (form.value.scope === 'ROLE') {
    const codes = splitIds(form.value.roleCodes)
    if (!codes.length) {
      toast('可见范围为「指定角色」时，请填写角色编码')
      return
    }
    if (codes.some((v) => v.length > 64)) {
      toast('角色编码不能超过 64 个字符')
      return
    }
    acl.roleCodes = codes
  } else if (form.value.scope === 'USER') {
    const ids = splitIds(form.value.userIds)
    if (!ids.length) {
      toast('可见范围为「指定成员」时，请填写用户 ID')
      return
    }
    if (ids.some((v) => !/^\d+$/.test(v))) {
      toast('用户 ID 只能是数字，多个用逗号分隔')
      return
    }
    acl.userIds = ids
  }
  creating.value = true
  try {
    await api.post(
      '/knowledge_bases',
      {
        name,
        description,
        sensitivityLevel: form.value.sensitivityLevel,
        acl,
        enabled: form.value.enabled,
      },
      true,
    )
    toast(`知识库已创建：${name}`)
    showCreate.value = false
    pageNum.value = 1
    await load()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    creating.value = false
  }
}

function askDelete(row: KbRow) {
  deleteTarget.value = row
}

/** 7.5 删除知识库：DELETE /api/knowledge_bases/{kbId}（需 kb:manage + owner/admin + X-Reauth-Token） */
async function confirmDelete() {
  const target = deleteTarget.value
  if (!target || deleting.value) return
  deleting.value = true
  let reauthToken = ''
  try {
    reauthToken = await verify()
  } catch (e: any) {
    toast(e?.message || '二次验证未完成')
    deleting.value = false
    return
  }
  try {
    await api.del(`/knowledge_bases/${encodeURIComponent(target.kbId)}`, true, {
      'X-Reauth-Token': reauthToken,
    })
    toast(`知识库已删除：${target.name}`)
    deleteTarget.value = null
    if (rows.value.length === 1 && pageNum.value > 1) pageNum.value -= 1
    await load()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    resetReauth()
    deleting.value = false
  }
}

onMounted(() => {
  void loadMe()
  void load()
})
</script>

<template>
  <section class="page active">
    <div class="card card-pad">
      <div class="card-title">
        知识库管理
        <span class="more" style="cursor: pointer" @click="load">↻ 刷新</span>
      </div>

      <!-- 筛选：关键字 / 密级 / 启用状态，全部走后端查询参数 -->
      <div class="kb-toolbar">
        <input
          v-model="keyword"
          class="kb-input"
          placeholder="搜索知识库名称或描述"
          @keydown.enter.exact.prevent="search"
        />
        <select v-model="sensitivityFilter" class="kb-select" aria-label="按密级筛选" @change="search">
          <option value="">全部密级</option>
          <option value="L1">L1 公开</option>
          <option value="L2">L2 内部</option>
          <option value="L3">L3 敏感</option>
        </select>
        <select v-model="enabledFilter" class="kb-select" aria-label="按启用状态筛选" @change="search">
          <option value="">全部状态</option>
          <option value="true">已启用</option>
          <option value="false">已停用</option>
        </select>
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="search">
          {{ loading ? '查询中…' : '搜索' }}
        </button>
        <button class="btn btn-ghost btn-sm" @click="resetFilters">重置</button>
        <div class="kb-spacer"></div>
        <button v-if="canManage" class="btn btn-primary btn-sm" @click="openCreate">＋ 新建知识库</button>
      </div>

      <table>
        <tr>
          <th>知识库</th>
          <th>密级</th>
          <th>可见范围</th>
          <th>文档 / 切片</th>
          <th>索引</th>
          <th>状态</th>
          <th>负责人</th>
          <th>更新时间</th>
          <th>操作</th>
        </tr>
        <tr v-if="!loading && !rows.length">
          <td colspan="9" style="text-align: center; color: var(--text-3); padding: 28px 0">
            {{ loadError || (live ? '暂无知识库，点击右上角「新建知识库」创建第一个' : '知识库加载失败，请稍后重试') }}
          </td>
        </tr>
        <tr v-for="r in rows" :key="r.kbId">
          <td>
            <b>{{ r.name }}</b>
            <br />
            <span class="kb-sub">{{ r.description || '（无描述）' }}</span>
            <br />
            <span class="kb-id">{{ r.kbId }}</span>
          </td>
          <td><span class="tag" :class="sensClass(r.sensitivityLevel)">{{ sensLabel(r.sensitivityLevel) }}</span></td>
          <td>{{ aclLabel(r.aclScope) }}</td>
          <td>{{ r.documentCount }} 篇 / {{ r.chunkCount }} 切片</td>
          <td>
            <span class="tag" :class="indexClass(r.indexStatus)">{{ indexLabel(r.indexStatus) }}</span>
            <span class="kb-sub" style="margin-left: 4px">v{{ r.indexVersion }}</span>
          </td>
          <td>
            <span class="tag" :class="r.enabled ? 'tag-green' : 'tag-gray'">{{ r.enabled ? '启用' : '停用' }}</span>
          </td>
          <td>{{ r.ownerName }}</td>
          <td>{{ r.updatedAt || '—' }}</td>
          <td>
            <button
              v-if="canDelete(r)"
              class="btn btn-ghost btn-sm kb-danger"
              :disabled="deleting"
              @click="askDelete(r)"
            >
              删除
            </button>
            <span v-else class="kb-sub">—</span>
          </td>
        </tr>
      </table>

      <div class="kb-pager">
        <span class="kb-sub">共 {{ total }} 个知识库 · 第 {{ pageNum }} / {{ pages || 1 }} 页</span>
        <div class="kb-spacer"></div>
        <select v-model.number="pageSize" class="kb-select" aria-label="每页条数" @change="changePageSize">
          <option v-for="s in PAGE_SIZES" :key="s" :value="s">{{ s }} 条/页</option>
        </select>
        <button class="btn btn-ghost btn-sm" :disabled="loading || pageNum <= 1" @click="goPage(pageNum - 1)">
          上一页
        </button>
        <button class="btn btn-ghost btn-sm" :disabled="loading || pageNum >= pages" @click="goPage(pageNum + 1)">
          下一页
        </button>
      </div>
    </div>

    <!-- 新建知识库弹窗：POST /api/knowledge_bases（需 kb:manage + Idempotency-Key） -->
    <div v-if="showCreate" class="modal-mask" @click.self="showCreate = false">
      <div class="card card-pad modal-card">
        <div class="card-title" style="margin-bottom: 6px">新建知识库</div>
        <div class="empty-hint" style="margin-bottom: 14px; line-height: 1.7">
          创建后可在知识库中关联已上传的文档；向量模型默认使用 <code>text-embedding-v4</code>。
        </div>
        <div class="form-item">
          <label for="kb-name">名称 <span class="kb-required">*</span></label>
          <input id="kb-name" v-model="form.name" maxlength="64" placeholder="例如：财务制度知识库" />
          <div class="kb-counter">{{ form.name.length }} / 64</div>
        </div>
        <div class="form-item">
          <label for="kb-desc">描述</label>
          <textarea id="kb-desc" v-model="form.description" maxlength="500" rows="3" placeholder="选填，最多 500 字"></textarea>
          <div class="kb-counter">{{ form.description.length }} / 500</div>
        </div>
        <div class="form-item">
          <label for="kb-sens">密级 <span class="kb-required">*</span></label>
          <select id="kb-sens" v-model="form.sensitivityLevel">
            <option value="L1">L1 公开</option>
            <option value="L2">L2 内部</option>
            <option value="L3">L3 敏感</option>
          </select>
        </div>
        <div class="form-item">
          <label for="kb-scope">可见范围 <span class="kb-required">*</span></label>
          <select id="kb-scope" v-model="form.scope">
            <option value="ALL">全员可见</option>
            <option value="DEPT">指定部门</option>
            <option value="ROLE">指定角色</option>
            <option value="USER">指定成员</option>
          </select>
        </div>
        <div v-if="form.scope === 'DEPT'" class="form-item">
          <label for="kb-dept">部门 ID <span class="kb-required">*</span></label>
          <input id="kb-dept" v-model="form.deptIds" placeholder="多个用逗号分隔，例如：1001,1002" />
          <div class="kb-counter">填写数字部门 ID，仅这些部门成员可见</div>
        </div>
        <div v-if="form.scope === 'ROLE'" class="form-item">
          <label for="kb-role">角色编码 <span class="kb-required">*</span></label>
          <input id="kb-role" v-model="form.roleCodes" placeholder="多个用逗号分隔，例如：EMPLOYEE,DEPT_MANAGER" />
          <div class="kb-counter">填写角色 code，仅这些角色可见</div>
        </div>
        <div v-if="form.scope === 'USER'" class="form-item">
          <label for="kb-user">用户 ID <span class="kb-required">*</span></label>
          <input id="kb-user" v-model="form.userIds" placeholder="多个用逗号分隔，例如：2136433688833871873" />
          <div class="kb-counter">填写数字用户 ID，仅这些成员可见</div>
        </div>
        <div class="form-item">
          <label class="kb-check-label">
            <input v-model="form.enabled" type="checkbox" />
            创建后立即启用
          </label>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 6px">
          <button class="btn btn-ghost" :disabled="creating" @click="showCreate = false">取消</button>
          <button class="btn btn-primary" :disabled="creating" @click="submitCreate">
            {{ creating ? '创建中…' : '创建' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 删除确认弹窗：DELETE /api/knowledge_bases/{kbId}（需二次验证 X-Reauth-Token + Idempotency-Key） -->
    <div v-if="deleteTarget" class="modal-mask" @click.self="deleting || (deleteTarget = null)">
      <div class="card card-pad modal-card" style="width: 460px">
        <div class="card-title" style="margin-bottom: 8px">删除知识库 · {{ deleteTarget.name }}</div>
        <div class="kb-warn">
          删除立即生效，且不可恢复：<br />
          · 知识库及其可见范围配置将被删除；<br />
          · 库内关联文档的切片与向量将被清理（仍被其他知识库引用的文档只解除本库关联）；<br />
          · 该操作需要完成飞书二次验证。
        </div>
        <div class="empty-hint" style="text-align: left; padding: 8px 0 0">
          kbId：<code>{{ deleteTarget.kbId }}</code>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 16px">
          <button class="btn btn-ghost" :disabled="deleting" @click="deleteTarget = null">取消</button>
          <button class="btn btn-danger" :disabled="deleting || verifying" @click="confirmDelete">
            {{ verifying ? '等待飞书授权…' : deleting ? '删除中…' : '确认删除' }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.kb-toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 16px;
  align-items: center;
  flex-wrap: wrap;
}
.kb-input {
  width: 220px;
  height: 32px;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 0 12px;
  font-size: 13px;
  outline: none;
  background: #fff;
}
.kb-input:focus {
  border-color: var(--primary);
}
.kb-select {
  height: 32px;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 0 8px;
  font-size: 12.5px;
  background: #fff;
  outline: none;
}
.kb-spacer {
  flex: 1;
}
.kb-sub {
  font-size: 11.5px;
  color: var(--text-3);
}
.kb-id {
  font-size: 11px;
  color: var(--text-3);
  font-family: monospace;
}
.kb-danger {
  color: var(--red);
}
.kb-danger:hover {
  border-color: var(--red);
  color: var(--red);
}
.kb-pager {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 14px;
  flex-wrap: wrap;
}
.kb-required {
  color: var(--red);
}
.kb-counter {
  margin-top: 4px;
  font-size: 11.5px;
  color: var(--text-3);
  text-align: left;
}
.form-item {
  margin-bottom: 12px;
  text-align: left;
}
.form-item label {
  display: block;
  margin-bottom: 5px;
  font-size: 12.5px;
  color: var(--text-2);
}
.form-item textarea {
  width: 100%;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 8px 12px;
  font-size: 13px;
  resize: vertical;
  outline: none;
  font-family: inherit;
  box-sizing: border-box;
}
.form-item textarea:focus {
  border-color: var(--primary);
}
.kb-check-label {
  display: inline-flex !important;
  align-items: center;
  gap: 6px;
  cursor: pointer;
  margin-top: 4px;
  font-size: 13px !important;
  color: var(--text) !important;
}
.kb-check-label input {
  width: auto;
  height: auto;
}
.kb-warn {
  font-size: 12.5px;
  color: var(--text-2);
  line-height: 1.8;
  background: var(--red-bg);
  border: 1px solid #fee2e2;
  border-radius: 8px;
  padding: 10px 12px;
  text-align: left;
}
.btn-danger {
  background: var(--red);
  color: #fff;
}
.btn-danger:hover {
  background: #b91c1c;
}
.modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.45);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 2000;
  padding: 20px;
}
.modal-card {
  width: 540px;
  max-width: 100%;
  max-height: 85vh;
  overflow: auto;
}
</style>
