<template>
  <div class="page">
    <div class="page-header">
      <div>
        <div class="page-title">资源注册</div>
        <div class="page-desc">把 Agent 能调用的工具/接口登记进来，网关按 code 识别并决定转发目标与脱敏策略</div>
      </div>
      <el-button type="primary" @click="openDialog()">注册资源</el-button>
    </div>

    <div class="toolbar">
      <el-input v-model="query.keyword" placeholder="搜索编码 / 名称" clearable style="width: 240px" />
      <el-select v-model="query.type" placeholder="类型" clearable style="width: 150px">
        <el-option label="HTTP 工具" value="HTTP_TOOL" />
        <el-option label="MCP 工具" value="MCP_TOOL" />
        <el-option label="模型调用" value="MODEL" />
        <el-option label="数据源" value="DATA" />
      </el-select>
      <el-select v-model="query.riskLevel" placeholder="风险等级" clearable style="width: 150px">
        <el-option label="LOW" value="LOW" />
        <el-option label="MEDIUM" value="MEDIUM" />
        <el-option label="HIGH" value="HIGH" />
        <el-option label="CRITICAL" value="CRITICAL" />
      </el-select>
      <el-button @click="load">查询</el-button>
    </div>

    <div class="card">
      <el-table :data="resources" v-loading="loading" border>
        <el-table-column prop="code" label="资源编码" min-width="180">
          <template #default="{ row }"><span class="mono">{{ row.code }}</span></template>
        </el-table-column>
        <el-table-column prop="name" label="名称" min-width="140" />
        <el-table-column prop="type" label="类型" width="110" />
        <el-table-column label="风险" width="110">
          <template #default="{ row }">
            <el-tag :type="riskType(row.riskLevel)">{{ row.riskLevel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="脱敏" width="80">
          <template #default="{ row }">
            <el-tag :type="row.piiMasking ? 'warning' : 'info'" size="small">
              {{ row.piiMasking ? '开启' : '关闭' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="maxQps" label="QPS" width="80" />
        <el-table-column label="上游地址" min-width="260">
          <template #default="{ row }"><span class="mono">{{ row.httpMethod }} {{ row.upstreamUrl }}</span></template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.enabled ? 'success' : 'info'" size="small">{{ row.enabled ? '启用' : '停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
            <el-button link type="danger" @click="remove(row)">删除</el-button>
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

    <el-dialog v-model="dialog.visible" :title="dialog.id ? '编辑资源' : '注册资源'" width="620px">
      <el-form :model="dialog.form" label-width="110px">
        <el-form-item label="资源编码" required>
          <el-input v-model="dialog.form.code" placeholder="如 crm.customer.read" />
        </el-form-item>
        <el-form-item label="名称" required>
          <el-input v-model="dialog.form.name" />
        </el-form-item>
        <el-form-item label="类型" required>
          <el-select v-model="dialog.form.type">
            <el-option label="HTTP 工具" value="HTTP_TOOL" />
            <el-option label="MCP 工具" value="MCP_TOOL" />
            <el-option label="模型调用" value="MODEL" />
            <el-option label="数据源" value="DATA" />
          </el-select>
        </el-form-item>
        <el-form-item label="HTTP 方法">
          <el-select v-model="dialog.form.httpMethod">
            <el-option label="GET" value="GET" />
            <el-option label="POST" value="POST" />
            <el-option label="PUT" value="PUT" />
            <el-option label="PATCH" value="PATCH" />
            <el-option label="DELETE" value="DELETE" />
          </el-select>
        </el-form-item>
        <el-form-item label="上游地址" required>
          <el-input v-model="dialog.form.upstreamUrl" placeholder="http://127.0.0.1:8080/demo/weather/query" />
        </el-form-item>
        <el-form-item label="风险等级">
          <el-select v-model="dialog.form.riskLevel">
            <el-option label="LOW" value="LOW" />
            <el-option label="MEDIUM" value="MEDIUM" />
            <el-option label="HIGH" value="HIGH" />
            <el-option label="CRITICAL" value="CRITICAL" />
          </el-select>
        </el-form-item>
        <el-form-item label="响应脱敏">
          <el-switch v-model="dialog.form.piiMasking" />
          <span style="margin-left: 8px; color: #909399; font-size: 12px">
            开启后手机号/身份证/邮箱/银行卡会在返回给 Agent 前打码
          </span>
        </el-form-item>
        <el-form-item label="QPS 上限">
          <el-input-number v-model="dialog.form.maxQps" :min="1" :max="100000" />
        </el-form-item>
        <el-form-item label="超时（ms）">
          <el-input-number v-model="dialog.form.timeoutMs" :min="100" :max="60000" />
        </el-form-item>
        <el-form-item label="标签">
          <el-input v-model="dialog.form.tags" placeholder="逗号分隔" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="dialog.form.description" type="textarea" :rows="2" />
        </el-form-item>
        <el-form-item label="入参 Schema">
          <el-input
            v-model="dialog.form.inputSchemaJson"
            type="textarea"
            :rows="4"
            placeholder='可选。MCP tools/list 与 LLM function calling 用它告诉模型该传什么参数，例如：{"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}'
          />
          <span style="color: #909399; font-size: 12px">
            留空则退化成通用的 {"payload": object} 兜底 schema，模型只能靠描述猜参数
          </span>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="dialog.form.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { resourceApi } from '@/api'

const resources = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ keyword: '', type: '', riskLevel: '', page: 1, size: 10 })

const dialog = reactive({
  visible: false,
  id: 0,
  form: {
    code: '',
    name: '',
    type: 'HTTP_TOOL',
    httpMethod: 'POST',
    upstreamUrl: '',
    riskLevel: 'LOW',
    piiMasking: false,
    maxQps: 100,
    timeoutMs: 8000,
    tags: '',
    description: '',
    inputSchemaJson: '',
    enabled: true
  }
})

function riskType(level: string) {
  if (level === 'CRITICAL') return 'danger'
  if (level === 'HIGH') return 'warning'
  if (level === 'MEDIUM') return 'primary'
  return 'success'
}

async function load() {
  loading.value = true
  try {
    const res: any = await resourceApi.list(query)
    resources.value = res.items
    total.value = res.total
  } finally {
    loading.value = false
  }
}

function openDialog(row?: any) {
  if (row) {
    dialog.id = row.id
    dialog.form = {
      code: row.code,
      name: row.name,
      type: row.type,
      httpMethod: row.httpMethod,
      upstreamUrl: row.upstreamUrl,
      riskLevel: row.riskLevel,
      piiMasking: row.piiMasking,
      maxQps: row.maxQps,
      timeoutMs: row.timeoutMs,
      tags: (row.tags || []).join(','),
      description: row.description || '',
      inputSchemaJson: row.inputSchemaJson || '',
      enabled: row.enabled
    }
  } else {
    dialog.id = 0
    dialog.form = {
      code: '',
      name: '',
      type: 'HTTP_TOOL',
      httpMethod: 'POST',
      upstreamUrl: '',
      riskLevel: 'LOW',
      piiMasking: false,
      maxQps: 100,
      timeoutMs: 8000,
      tags: '',
      description: '',
      inputSchemaJson: '',
      enabled: true
    }
  }
  dialog.visible = true
}

async function save() {
  const payload = {
    ...dialog.form,
    tags: dialog.form.tags
      .split(',')
      .map((t) => t.trim())
      .filter(Boolean)
      .join(',')
  }
  if (dialog.id) {
    await resourceApi.update(dialog.id, payload)
  } else {
    await resourceApi.create(payload)
  }
  dialog.visible = false
  ElMessage.success('保存成功')
  load()
}

async function remove(row: any) {
  await ElMessageBox.confirm(`确认删除资源 ${row.code}？`, '提示', { type: 'warning' })
  await resourceApi.remove(row.id)
  ElMessage.success('已删除')
  load()
}

onMounted(load)
</script>
