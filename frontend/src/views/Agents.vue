<template>
  <div class="page">
    <div class="page-header">
      <div>
        <div class="page-title">Agent 与凭据</div>
        <div class="page-desc">每个 Agent 是一套独立身份，可签发多把 API Key；secret 只在创建时可见</div>
      </div>
      <el-button type="primary" @click="openAgentDialog()">新建 Agent</el-button>
    </div>

    <div class="toolbar">
      <el-input v-model="query.keyword" placeholder="搜索编码 / 名称 / 负责人" clearable style="width: 260px" />
      <el-select v-model="query.status" placeholder="状态" clearable style="width: 140px">
        <el-option label="生效" value="ACTIVE" />
        <el-option label="已熔断" value="SUSPENDED" />
        <el-option label="已停用" value="DISABLED" />
      </el-select>
      <el-button @click="load">查询</el-button>
    </div>

    <div class="card">
      <el-table :data="agents" v-loading="loading" border>
        <el-table-column prop="code" label="编码" min-width="180">
          <template #default="{ row }"><span class="mono">{{ row.code }}</span></template>
        </el-table-column>
        <el-table-column prop="name" label="名称" min-width="150" />
        <el-table-column label="标签" min-width="160">
          <template #default="{ row }">
            <el-tag v-for="tag in row.tags" :key="tag" size="small" style="margin-right: 4px">{{ tag }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="maxQps" label="QPS 上限" width="100" />
        <el-table-column prop="credentialCount" label="生效凭据" width="100" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="300" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openCredentials(row)">凭据</el-button>
            <el-button link type="primary" @click="openAgentDialog(row)">编辑</el-button>
            <el-button
              v-if="row.status === 'ACTIVE'"
              link
              type="warning"
              @click="changeStatus(row, 'SUSPENDED')"
            >
              熔断
            </el-button>
            <el-button v-else link type="success" @click="changeStatus(row, 'ACTIVE')">恢复</el-button>
            <el-button link type="danger" @click="removeAgent(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        style="margin-top: 12px"
        layout="total, prev, pager, next"
        :total="total"
        :page-size="query.size"
        v-model:current-page="query.page"
        @current-change="load"
      />
    </div>

    <!-- Agent 新建/编辑 -->
    <el-dialog v-model="agentDialog.visible" :title="agentDialog.id ? '编辑 Agent' : '新建 Agent'" width="520px">
      <el-form :model="agentDialog.form" label-width="110px">
        <el-form-item label="编码" required>
          <el-input v-model="agentDialog.form.code" :disabled="!!agentDialog.id" placeholder="如 order-bot" />
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model="agentDialog.form.name" />
        </el-form-item>
        <el-form-item label="负责人">
          <el-input v-model="agentDialog.form.owner" />
        </el-form-item>
        <el-form-item label="标签">
          <el-input v-model="agentDialog.form.tags" placeholder="逗号分隔，策略可按标签匹配，如 internal,production" />
        </el-form-item>
        <el-form-item label="QPS 上限">
          <el-input-number v-model="agentDialog.form.maxQps" :min="1" :max="100000" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="agentDialog.form.description" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="agentDialog.visible = false">取消</el-button>
        <el-button type="primary" @click="saveAgent">保存</el-button>
      </template>
    </el-dialog>

    <!-- 凭据抽屉 -->
    <el-drawer v-model="credDrawer.visible" :title="`凭据管理 · ${credDrawer.agentName}`" size="720px">
      <div class="toolbar">
        <el-button type="primary" size="small" @click="openCreateCredential">签发新凭据</el-button>
        <el-button size="small" @click="loadCredentials">刷新</el-button>
      </div>

      <el-table :data="credentials" border size="small">
        <el-table-column prop="keyId" label="Key ID" min-width="180">
          <template #default="{ row }"><span class="mono">{{ row.keyId }}</span></template>
        </el-table-column>
        <el-table-column prop="secretMasked" label="Secret（脱敏）" min-width="170">
          <template #default="{ row }"><span class="mono">{{ row.secretMasked }}</span></template>
        </el-table-column>
        <el-table-column label="授权范围" min-width="180">
          <template #default="{ row }">
            <el-tag v-for="s in row.scopes" :key="s" size="small" style="margin: 2px">{{ s }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'info'">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="lastUsedAt" label="最近使用" width="170">
          <template #default="{ row }">{{ formatTime(row.lastUsedAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="rotate(row)">轮换</el-button>
            <el-button link type="warning" :disabled="row.status !== 'ACTIVE'" @click="revoke(row)">吊销</el-button>
            <el-button link type="danger" @click="removeCredential(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- 新签发/轮换结果：唯一一次看到明文 secret 的机会 -->
      <el-alert
        v-if="issued"
        type="success"
        show-icon
        style="margin-top: 16px"
        :title="`新凭据 ${issued.keyId}`"
        :description="issued.tip"
      />
      <div v-if="issued" class="code-block" style="margin-top: 8px">
X-Agent-Key: {{ issued.keyId }}:{{ issued.secret }}
      </div>

      <el-dialog v-model="credDialog.visible" title="签发新凭据" width="480px" append-to-body>
        <el-form :model="credDialog.form" label-width="110px">
          <el-form-item label="授权范围" required>
            <el-input
              v-model="credDialog.form.scopes"
              placeholder="逗号分隔的资源 code，或 * 表示全部（仍受策略约束）"
            />
          </el-form-item>
          <el-form-item label="有效期（天）">
            <el-input-number v-model="credDialog.form.expiresInDays" :min="0" :max="3650" />
            <span style="margin-left: 8px; color: #909399; font-size: 12px">0 表示长期有效</span>
          </el-form-item>
          <el-form-item label="备注">
            <el-input v-model="credDialog.form.description" />
          </el-form-item>
        </el-form>
        <template #footer>
          <el-button @click="credDialog.visible = false">取消</el-button>
          <el-button type="primary" @click="createCredential">签发</el-button>
        </template>
      </el-dialog>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { agentApi, credentialApi } from '@/api'

const agents = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ keyword: '', status: '', page: 1, size: 10 })

const agentDialog = reactive({
  visible: false,
  id: 0,
  form: { code: '', name: '', owner: '', tags: '', maxQps: 50, description: '' }
})

const credDrawer = reactive({ visible: false, agentId: 0, agentName: '' })
const credentials = ref<any[]>([])
const issued = ref<any>(null)
const credDialog = reactive({
  visible: false,
  form: { scopes: '', expiresInDays: 0, description: '' }
})

function statusType(status: string) {
  if (status === 'ACTIVE') return 'success'
  if (status === 'SUSPENDED') return 'danger'
  return 'info'
}

function formatTime(value?: string) {
  return value ? new Date(value).toLocaleString('zh-CN') : '-'
}

async function load() {
  loading.value = true
  try {
    const res: any = await agentApi.list(query)
    agents.value = res.items
    total.value = res.total
  } finally {
    loading.value = false
  }
}

function openAgentDialog(row?: any) {
  if (row) {
    agentDialog.id = row.id
    agentDialog.form = {
      code: row.code,
      name: row.name,
      owner: row.owner || '',
      tags: (row.tags || []).join(','),
      maxQps: row.maxQps,
      description: row.description || ''
    }
  } else {
    agentDialog.id = 0
    agentDialog.form = { code: '', name: '', owner: '', tags: '', maxQps: 50, description: '' }
  }
  agentDialog.visible = true
}

async function saveAgent() {
  const payload = {
    ...agentDialog.form,
    tags: agentDialog.form.tags
      .split(',')
      .map((t) => t.trim())
      .filter(Boolean)
      .join(',')
  }
  if (agentDialog.id) {
    await agentApi.update(agentDialog.id, payload)
  } else {
    await agentApi.create(payload)
  }
  agentDialog.visible = false
  ElMessage.success('保存成功')
  load()
}

async function changeStatus(row: any, status: string) {
  await agentApi.updateStatus(row.id, status)
  ElMessage.success('状态已更新')
  load()
}

async function removeAgent(row: any) {
  await ElMessageBox.confirm(`确认删除 Agent ${row.code}？需先删除其全部凭据。`, '提示', { type: 'warning' })
  await agentApi.remove(row.id)
  ElMessage.success('已删除')
  load()
}

function openCredentials(row: any) {
  credDrawer.agentId = row.id
  credDrawer.agentName = `${row.name}（${row.code}）`
  credDrawer.visible = true
  issued.value = null
  loadCredentials()
}

async function loadCredentials() {
  credentials.value = (await credentialApi.list(credDrawer.agentId)) as any
}

function openCreateCredential() {
  credDialog.form = { scopes: '', expiresInDays: 0, description: '' }
  credDialog.visible = true
}

async function createCredential() {
  const res: any = await credentialApi.create(credDrawer.agentId, {
    scopes: credDialog.form.scopes,
    expiresInDays: credDialog.form.expiresInDays || null,
    description: credDialog.form.description
  })
  issued.value = res
  credDialog.visible = false
  ElMessage.success('凭据已签发，请立即保存 secret')
  loadCredentials()
  load()
}

async function rotate(row: any) {
  const { value } = await ElMessageBox.prompt(
    '旧 secret 的宽限期（秒），0 表示立即失效',
    `轮换凭据 ${row.keyId}`,
    { inputValue: '0', inputPattern: /^\d+$/, inputErrorMessage: '请输入非负整数' }
  )
  const res: any = await credentialApi.rotate(row.id, Number(value))
  issued.value = res
  ElMessage.success('轮换成功')
  loadCredentials()
}

async function revoke(row: any) {
  await ElMessageBox.confirm(`吊销后该凭据立即失效，确认吊销 ${row.keyId}？`, '提示', { type: 'warning' })
  await credentialApi.revoke(row.id)
  ElMessage.success('已吊销')
  loadCredentials()
  load()
}

async function removeCredential(row: any) {
  await ElMessageBox.confirm(`确认删除凭据 ${row.keyId}？`, '提示', { type: 'warning' })
  await credentialApi.remove(row.id)
  ElMessage.success('已删除')
  loadCredentials()
  load()
}

onMounted(load)
</script>
