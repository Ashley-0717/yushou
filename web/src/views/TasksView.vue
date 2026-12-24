<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { toast } from '../composables/useToast'

const router = useRouter()
const activeFilter = ref('全部')
const keyword = ref('')

const filters = ['全部', '进行中', '待确认', '已完成']

const tasks = [
  {
    name: '客户回访会议纪要',
    code: 'MT-20261223-017',
    scene: '会议纪要',
    sceneClass: 'tag-blue',
    agent: '会议纪要 Agent',
    status: '待确认',
    statusClass: 'tag-orange',
    duration: '3分42秒',
    created: '今天 16:30',
    action: '处理',
    target: '/meeting',
  },
  {
    name: 'Q4 产品方案解析与摘要',
    code: 'DOC-20261223-009',
    scene: '文档处理',
    sceneClass: 'tag-purple',
    agent: '文档处理 Agent',
    status: '已完成',
    statusClass: 'tag-green',
    duration: '1分08秒',
    created: '今天 14:20',
    action: '查看',
    target: '/docs',
  },
  {
    name: '下周三评审会议安排',
    code: 'CAL-20261223-004',
    scene: '日程管理',
    sceneClass: 'tag-orange',
    agent: '日程管理 Agent',
    status: '进行中',
    statusClass: 'tag-blue',
    duration: '—',
    created: '今天 11:05',
    action: '查看',
    target: '/calendar',
  },
  {
    name: '报销流程咨询',
    code: 'KB-20261222-031',
    scene: '知识问答',
    sceneClass: 'tag-green',
    agent: '知识问答 Agent',
    status: '已完成',
    statusClass: 'tag-green',
    duration: '4秒',
    created: '昨天 10:12',
    action: '查看',
    target: '/kb',
  },
  {
    name: '供应商对账数据核对',
    code: 'TSK-20261222-015',
    scene: '任务协同',
    sceneClass: 'tag-red',
    agent: '任务规划 Agent',
    status: '失败',
    statusClass: 'tag-red',
    duration: '2分15秒',
    created: '昨天 09:40',
    action: '重试',
    target: '',
  },
  {
    name: '周报初稿生成',
    code: 'DOC-20261221-002',
    scene: '文档处理',
    sceneClass: 'tag-purple',
    agent: '文档处理 Agent',
    status: '已完成',
    statusClass: 'tag-green',
    duration: '58秒',
    created: '12-21',
    action: '查看',
    target: '/docs',
  },
]

function onAction(t: (typeof tasks)[number]) {
  if (t.action === '重试') {
    toast('已重新排队')
    return
  }
  router.push(t.target)
}

function search() {
  toast(keyword.value ? `筛选任务：${keyword.value}` : '请输入筛选关键字')
}
</script>

<template>
  <section class="page active">
    <div class="card card-pad">
      <div class="card-title">任务中心</div>
      <div style="display: flex; gap: 8px; margin-bottom: 16px">
        <button class="btn btn-primary btn-sm" @click="toast('新建任务')">＋ 新建任务</button>
        <button
          v-for="f in filters"
          :key="f"
          class="btn btn-sm"
          :class="activeFilter === f ? 'btn-primary' : 'btn-ghost'"
          @click="activeFilter = f"
        >
          {{ f }}
        </button>
        <div style="flex: 1"></div>
        <div class="search-box" style="width: 200px; height: 32px" @click="search">
          🔍 {{ keyword || '筛选任务' }}
        </div>
      </div>

      <table>
        <tr>
          <th>任务</th>
          <th>场景</th>
          <th>执行智能体</th>
          <th>状态</th>
          <th>耗时</th>
          <th>创建时间</th>
          <th>操作</th>
        </tr>
        <tr
          v-for="t in tasks"
          :key="t.code"
          v-show="activeFilter === '全部' || activeFilter === t.status"
        >
          <td>
            <b>{{ t.name }}</b><br />
            <span style="font-size: 11.5px; color: var(--text-3)">{{ t.code }}</span>
          </td>
          <td><span class="tag" :class="t.sceneClass">{{ t.scene }}</span></td>
          <td>{{ t.agent }}</td>
          <td><span class="tag" :class="t.statusClass">{{ t.status }}</span></td>
          <td>{{ t.duration }}</td>
          <td>{{ t.created }}</td>
          <td>
            <button class="btn btn-ghost btn-sm" @click="onAction(t)">{{ t.action }}</button>
          </td>
        </tr>
      </table>
    </div>
  </section>
</template>
