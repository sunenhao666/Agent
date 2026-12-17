<template>
  <div class="page">
    <div class="page-header">
      <div>
        <div class="page-title">调用审计</div>
        <div class="page-desc">网关每一次处理都会留痕：谁、什么时候、调了什么、为什么被拒</div>
      </div>
    </div>

    <div class="toolbar">
      <el-input v-model="query.resourceCode" placeholder="资源编码" clearable style="width: 200px" />
      <el-select v-model="query.decision" placeholder="判定" clearable style="width: 130px">
        <el-option label="ALLOW" value="ALLOW" />
        <el-option label="DENY" value="DENY" />
      </el-select>
      <el-input v-model="query.keyword" placeholder="请求ID / Agent / 路径 / 拒绝原因" clearable style="width: 280px" />
      <el-button @click="load">查询</el-button>
      <el-button @click="reset">重置</el-button>
    </div>

    <div class="card">
      <el-table :data="logs" v-loading="loading" border size="small" @row-click="openDetail">
        <el-table-column prop="createdAt" label="时间" width="170">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column prop="agentName" label="Agent" min-width="150" />
        <el-table-column prop="resourceCode" label="资源" min-width="160">
          <template #default="{ row }"><span class="mono">{{ row.resourceCode }}</span></template>
        </el-table-column>
        <el-table-column label="判定" width="100">
          <template #default="{ row }">
            <el-tag :type="row.decision === 'ALLOW' ? 'success' : 'danger'" size="small">{{ row.decision }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="blockedBy" label="拦截方" width="110" />
        <el-table-column prop="statusCode" label="状态码" width="90" />
        <el-table-column prop="latencyMs" label="耗时(ms)" width="100" />
        <el-table-column prop="denyReason" label="原因" min-width="240" show-overflow-tooltip />
        <el-table-column label="详情" width="80" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click.stop="openDetail(row)">查看</el-button>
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

    <el-drawer v-model="detail.visible" title="审计详情" size="640px">
      <el-descriptions :column="1" border size="small" v-if="detail.row">
        <el-descriptions-item label="请求 ID">{{ detail.row.requestId }}</el-descriptions-item>
        <el-descriptions-item label="时间">{{ formatTime(detail.row.createdAt) }}</el-descriptions-item>
        <el-descriptions-item label="Agent">{{ detail.row.agentName }}（ID {{ detail.row.agentId }}）</el-descriptions-item>
        <el-descriptions-item label="凭据">{{ detail.row.keyId }}</el-descriptions-item>
        <el-descriptions-item label="资源">{{ detail.row.resourceCode }}</el-descriptions-item>
        <el-descriptions-item label="请求">{{ detail.row.httpMethod }} {{ detail.row.path }}</el-descriptions-item>
        <el-descriptions-item label="来源 IP">{{ detail.row.clientIp }}</el-descriptions-item>
        <el-descriptions-item label="判定">{{ detail.row.decision }}</el-descriptions-item>
        <el-descriptions-item label="拦截方">{{ detail.row.blockedBy || '无' }}</el-descriptions-item>
        <el-descriptions-item label="原因">{{ detail.row.denyReason || '无' }}</el-descriptions-item>
        <el-descriptions-item label="命中策略 ID">{{ detail.row.matchedPolicyIds || '无' }}</el-descriptions-item>
        <el-descriptions-item label="风险">
          {{ detail.row.riskLevel }} {{ detail.row.riskRules ? `（${detail.row.riskRules}）` : '' }}
        </el-descriptions-item>
        <el-descriptions-item label="状态码 / 耗时">
          {{ detail.row.statusCode }} / {{ detail.row.latencyMs }} ms
        </el-descriptions-item>
      </el-descriptions>

      <div v-if="detail.row" style="margin-top: 16px">
        <div class="card-title">请求摘要</div>
        <div class="code-block">{{ detail.row.reqSummary || '(空)' }}</div>
        <div class="card-title" style="margin-top: 12px">响应摘要</div>
        <div class="code-block">{{ detail.row.respSummary || '(空)' }}</div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { auditApi } from '@/api'

const logs = ref<any[]>([])
const total = ref(0)
const loading = ref(false)
const query = reactive({ resourceCode: '', decision: '', keyword: '', page: 1, size: 20 })
const detail = reactive({ visible: false, row: null as any })

function formatTime(value?: string) {
  return value ? new Date(value).toLocaleString('zh-CN') : '-'
}

async function load() {
  loading.value = true
  try {
    const res: any = await auditApi.list(query)
    logs.value = res.items
    total.value = res.total
  } finally {
    loading.value = false
  }
}

function reset() {
  query.resourceCode = ''
  query.decision = ''
  query.keyword = ''
  query.page = 1
  load()
}

function openDetail(row: any) {
  detail.row = row
  detail.visible = true
}

onMounted(load)
</script>
