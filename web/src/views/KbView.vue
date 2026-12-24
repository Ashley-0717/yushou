<script setup lang="ts">
import { ref } from 'vue'
import { toast } from '../composables/useToast'

const avatarChar = (localStorage.getItem('yushou_user') || '林').slice(0, 1)
const input = ref('')

function send() {
  const text = input.value.trim()
  if (!text) return
  input.value = ''
  toast('原型演示：已提交问题')
}
</script>

<template>
  <section class="page active">
    <div class="chat-box">
      <div class="chat-scroll">
        <div class="msg user">
          <div class="msg-avatar">{{ avatarChar }}</div>
          <div class="msg-body">
            <div class="msg-bubble">差旅报销的流程是什么？需要哪些材料？</div>
            <div class="msg-meta">今天 15:20</div>
          </div>
        </div>

        <div class="msg ai">
          <div class="msg-avatar">御</div>
          <div class="msg-body">
            <div class="msg-bubble">
              根据《费用报销管理办法》<span class="cite">1</span>，差旅报销流程如下：
              <br /><br />
              <b>1. 提交报销单</b>：在 OA 系统「费用报销」模块填写，或直接告诉我帮你起草。<br />
              <b>2. 附件材料</b>：发票原件扫描件、行程单、审批单（超 2000 元需总监审批）。<br />
              <b>3. 审批与到账</b>：部门负责人 → 财务复核 → 3 个工作日内打款。<br /><br />
              <span class="kb-safe-note">💡 知识库检索范围已按你的权限过滤，仅展示你有权访问的内容。</span>

              <div class="source-card">
                <div class="src-name">📄 费用报销管理办法 V3.2</div>
                <div class="src-meta">知识库 · 行政制度 · 更新于 2026-09-15 · 命中片段 3 处</div>
              </div>
              <div class="source-card">
                <div class="src-name">📄 2026年差旅报销 FAQ</div>
                <div class="src-meta">知识库 · 财务共享中心 · 更新于 2026-06-01</div>
              </div>

              <div class="kb-actions">
                <button class="btn btn-ghost btn-sm" @click="toast('已记录反馈')">👍 有帮助</button>
                <button class="btn btn-ghost btn-sm" @click="toast('已记录反馈')">👎 不准确</button>
                <button class="btn btn-ghost btn-sm" @click="toast('已转为任务：起草报销单')">📝 帮我起草报销单</button>
              </div>
            </div>
            <div class="msg-meta">御助手 · 知识问答 Agent · 4.2s</div>
          </div>
        </div>

        <div class="msg user">
          <div class="msg-avatar">{{ avatarChar }}</div>
          <div class="msg-body">
            <div class="msg-bubble">那薪酬保密协议的具体条款呢？</div>
            <div class="msg-meta">今天 15:22</div>
          </div>
        </div>

        <div class="msg ai">
          <div class="msg-avatar">御</div>
          <div class="msg-body">
            <div class="msg-bubble">
              <div class="kb-refuse">
                <div class="kb-refuse-head">
                  <span style="font-size: 16px">🔒</span>
                  <b>未找到你有权访问的可靠依据</b>
                </div>
                <div class="kb-refuse-body">
                  「薪酬保密协议」属于人事敏感文档，按当前账号权限不可检索。<br /><br />
                  建议：<br />
                  · 如需查阅，请联系<b>人力资源部</b>（内线 8012）<br />
                  · 或向管理员申请该知识库的访问授权
                </div>
                <div class="conf-bar" style="margin-top: 12px">
                  <div class="conf-fill" style="width: 22%; background: var(--red)"></div>
                </div>
                <div style="font-size: 11px; color: var(--text-3); margin-top: 4px">
                  置信度 22% · 已拒绝生成可能越权的答案
                </div>
              </div>
            </div>
            <div class="msg-meta">御助手 · 知识问答 Agent · 3.8s</div>
          </div>
        </div>
      </div>

      <div class="chat-input-bar">
        <div class="chat-input-inner">
          <textarea
            v-model="input"
            class="chat-input"
            placeholder="向企业知识库提问…"
            rows="1"
            @keydown.enter.exact.prevent="send"
          ></textarea>
          <button class="send-btn" @click="send">➤</button>
        </div>
      </div>
    </div>
  </section>
</template>
