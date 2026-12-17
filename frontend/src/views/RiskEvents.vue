<template>
  <div class="page">
    <div class="page-header">
      <div>
        <div class="page-title">风险事件</div>
        <div class="page-desc">越权尝试、提示词注入、敏感参数、高频调用、自动熔断都会在这里留痕</div>
      </div>
    </div>

    <div class="toolbar">
      <el-select v-model="query.ruleCode" placeholder="规则" clearable style="width: 220px">
        <el-option label="越权访问尝试" value="UNAUTHORIZED_ATTEMPT" />
        <el-option label="提示词/命令注入" value="PROMPT_INJECTION" />
        <el-option label="敏感参数" value="SENSITIVE_PARAM" />
        <el-option label="高频调用" value="HIGH_FREQUENCY" />
        <el-option label="自动熔断" value="AGENT_AUTO_SUSPENDED" />
      </el-select>
      <el-select v-model="query.status" placeholder="状态" clearable style="width: 150px">
        <el-option label="待处理" value="OPEN" />
        <el-option label="已确认" value="ACKED" />
        <el-option label="已忽略" value="IGNORED" />
      </el-select>
      <el-button @click="load">查询</el-button>
    </div>

    <div class="card">
      <el-table :data="events" v-loading="loading" border size="small">
        <el-table-column prop="createdAt" label="时间" width="170">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column prop="agentName" label="Agent" min-width="150" />
        <el-table-column prop="ruleCode" label="规则" width="180">
          <template #default="{ row }"><span class="mono">{{ row.ruleCode }}</span></template>
        </el-table-column>
        <el-table-column label="等级" width="110">
          <template #default="{ row }">
            <el-tag :type="levelType(row.riskLevel)" size="small">{{ row.riskLevel }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="title" label="标题" min-width="160" />
        <el-table-column prop="detail" label="详情" min-width="300" show-overflow-tooltip />
        <el-table-column prop="resourceCode" label="资源" min-width="150">
          <template #default="{ row }"><span class="mono">{{ row.resourceCode }}</span></template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 'OPEN' ? 'danger' : 'info'" size="small">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="150" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="row.status !== 'OPEN'" @click="updateStatus(row, 'ACKED')">
              确认
            </el-button>
            <el-button link type="info" :disabled="row.status !== 'OPEN'" @click="updateStatus(row, 'IGNORED')">
              忽略
            </el-button>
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
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { riskApi } from '@/api'

const events = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ ruleCode: '', status: '', page: 1, size: 20 })

function formatTime(value?: string) {
  return value ? new Date(value).toLocaleString('zh-CN') : '-'
}

function levelType(level: string) {
  if (level === 'CRITICAL') return 'danger'
  if (level === 'HIGH') return 'warning'
  if (level === 'MEDIUM') return 'primary'
  return 'success'
}

async function load() {
  loading.value = true
  try {
    const res: any = await riskApi.list(query)
    events.value = res.items
    total.value = res.total
  } finally {
    loading.value = false
  }
}

async function updateStatus(row: any, status: string) {
  await riskApi.updateStatus(row.id, status)
  ElMessage.success('已更新')
  load()
}

onMounted(load)
</script>
