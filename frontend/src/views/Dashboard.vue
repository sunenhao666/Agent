<template>
  <div class="page">
    <div class="page-header">
      <div>
        <div class="page-title">运行总览</div>
        <div class="page-desc">最近 {{ hours }} 小时的网关调用、拦截与性能情况</div>
      </div>
      <el-radio-group v-model="hours" size="small" @change="load">
        <el-radio-button :value="6">6 小时</el-radio-button>
        <el-radio-button :value="24">24 小时</el-radio-button>
        <el-radio-button :value="72">72 小时</el-radio-button>
      </el-radio-group>
    </div>

    <div class="stat-grid">
      <div class="stat-card">
        <div class="label">总调用</div>
        <div class="value">{{ data.totalCalls }}</div>
      </div>
      <div class="stat-card">
        <div class="label">放行</div>
        <div class="value" style="color: #67c23a">{{ data.allowedCalls }}</div>
      </div>
      <div class="stat-card">
        <div class="label">拒绝</div>
        <div class="value" style="color: #f56c6c">{{ data.deniedCalls }}</div>
      </div>
      <div class="stat-card">
        <div class="label">拒绝率</div>
        <div class="value">{{ data.denyRate }}%</div>
      </div>
      <div class="stat-card">
        <div class="label">平均耗时</div>
        <div class="value">{{ data.avgLatencyMs ? data.avgLatencyMs.toFixed(1) : '-' }} ms</div>
      </div>
      <div class="stat-card">
        <div class="label">P95 耗时</div>
        <div class="value">{{ data.p95LatencyMs ?? '-' }} ms</div>
      </div>
      <div class="stat-card">
        <div class="label">Agent / 生效凭据</div>
        <div class="value">{{ data.agentCount }} / {{ data.activeCredentialCount }}</div>
      </div>
      <div class="stat-card">
        <div class="label">资源 / 启用策略</div>
        <div class="value">{{ data.resourceCount }} / {{ data.enabledPolicyCount }}</div>
      </div>
      <div class="stat-card">
        <div class="label">待处理风险事件</div>
        <div class="value" style="color: #e6a23c">{{ data.openRiskEvents }}</div>
      </div>
    </div>

    <div class="card">
      <div class="card-title">调用趋势（总量 vs 拒绝）</div>
      <div ref="chartRef" style="height: 300px"></div>
    </div>

    <el-row :gutter="16">
      <el-col :span="8">
        <div class="card">
          <div class="card-title">调用最多的 Agent</div>
          <el-table :data="data.topAgents" size="small">
            <el-table-column prop="name" label="Agent" />
            <el-table-column prop="count" label="次数" width="90" />
          </el-table>
        </div>
      </el-col>
      <el-col :span="8">
        <div class="card">
          <div class="card-title">最常访问的资源</div>
          <el-table :data="data.topResources" size="small">
            <el-table-column prop="name" label="资源" />
            <el-table-column prop="count" label="次数" width="90" />
          </el-table>
        </div>
      </el-col>
      <el-col :span="8">
        <div class="card">
          <div class="card-title">拦截原因分布</div>
          <el-table :data="data.blockedReasons" size="small">
            <el-table-column prop="name" label="拦截方" />
            <el-table-column prop="count" label="次数" width="90" />
          </el-table>
        </div>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref, nextTick } from 'vue'
import * as echarts from 'echarts'
import { dashboardApi } from '@/api'

const hours = ref(24)
const chartRef = ref<HTMLDivElement>()
let chart: echarts.ECharts | null = null

const data = ref<any>({
  totalCalls: 0,
  allowedCalls: 0,
  deniedCalls: 0,
  denyRate: 0,
  avgLatencyMs: null,
  p95LatencyMs: null,
  agentCount: 0,
  activeCredentialCount: 0,
  resourceCount: 0,
  enabledPolicyCount: 0,
  openRiskEvents: 0,
  trend: [],
  topAgents: [],
  topResources: [],
  blockedReasons: []
})

async function load() {
  const res: any = await dashboardApi.overview(hours.value)
  data.value = res
  await nextTick()
  renderChart()
}

function renderChart() {
  if (!chartRef.value) return
  if (!chart) chart = echarts.init(chartRef.value)
  const times = data.value.trend.map((t: any) => t.time)
  chart.setOption({
    tooltip: { trigger: 'axis' },
    legend: { data: ['总调用', '拒绝'] },
    grid: { left: 40, right: 20, top: 40, bottom: 40 },
    xAxis: { type: 'category', data: times },
    yAxis: { type: 'value' },
    series: [
      {
        name: '总调用',
        type: 'line',
        smooth: true,
        areaStyle: { opacity: 0.15 },
        data: data.value.trend.map((t: any) => t.total)
      },
      {
        name: '拒绝',
        type: 'line',
        smooth: true,
        itemStyle: { color: '#f56c6c' },
        data: data.value.trend.map((t: any) => t.denied)
      }
    ]
  })
}

function handleResize() {
  chart?.resize()
}

onMounted(() => {
  load()
  window.addEventListener('resize', handleResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  chart?.dispose()
})
</script>
