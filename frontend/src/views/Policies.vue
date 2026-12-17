<template>
  <div class="page">
    <div class="page-header">
      <div>
        <div class="page-title">权限策略</div>
        <div class="page-desc">
          策略 = 主体 + 资源 + 条件 + 效果。判定规则：Deny 优先于 Allow；没有任何 Allow 命中时默认拒绝
        </div>
      </div>
      <div>
        <el-button @click="simulator.visible = true">策略模拟器</el-button>
        <el-button type="primary" @click="openDialog()">新增策略</el-button>
      </div>
    </div>

    <div class="card">
      <el-table :data="policies" v-loading="loading" border>
        <el-table-column prop="priority" label="优先级" width="90" />
        <el-table-column prop="name" label="策略名称" min-width="200" />
        <el-table-column label="效果" width="100">
          <template #default="{ row }">
            <el-tag :type="row.effect === 'ALLOW' ? 'success' : 'danger'">{{ row.effect }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="主体" min-width="180">
          <template #default="{ row }">
            <span v-if="row.subjectType === 'ANY'">所有 Agent</span>
            <span v-else class="mono">{{ row.subjectType }} = {{ row.subjectValue }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="resourcePattern" label="资源模式" min-width="220">
          <template #default="{ row }"><span class="mono">{{ row.resourcePattern }}</span></template>
        </el-table-column>
        <el-table-column label="条件" min-width="220">
          <template #default="{ row }">
            <span class="mono" style="color: #909399">{{ row.conditionsJson || '无' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="启用" width="90">
          <template #default="{ row }">
            <el-switch v-model="row.enabled" @change="toggle(row)" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDialog(row)">编辑</el-button>
            <el-button link type="danger" @click="remove(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 策略编辑 -->
    <el-dialog v-model="dialog.visible" :title="dialog.id ? '编辑策略' : '新增策略'" width="640px">
      <el-form :model="dialog.form" label-width="110px">
        <el-form-item label="策略名称" required>
          <el-input v-model="dialog.form.name" />
        </el-form-item>
        <el-form-item label="效果" required>
          <el-radio-group v-model="dialog.form.effect">
            <el-radio value="ALLOW">ALLOW（允许）</el-radio>
            <el-radio value="DENY">DENY（禁止）</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="主体类型" required>
          <el-select v-model="dialog.form.subjectType">
            <el-option label="所有 Agent" value="ANY" />
            <el-option label="指定 Agent" value="AGENT" />
            <el-option label="带标签的 Agent" value="AGENT_TAG" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="dialog.form.subjectType !== 'ANY'" label="主体值" required>
          <el-input v-model="dialog.form.subjectValue" placeholder="Agent 编码 或 标签名" />
        </el-form-item>
        <el-form-item label="资源模式" required>
          <el-input v-model="dialog.form.resourcePattern" placeholder="支持逗号分隔与 * 通配，如 crm.*,*.read" />
        </el-form-item>
        <el-form-item label="优先级">
          <el-input-number v-model="dialog.form.priority" :min="0" :max="10000" />
          <span style="margin-left: 8px; color: #909399; font-size: 12px">数值越大越先匹配</span>
        </el-form-item>
        <el-form-item label="条件 JSON">
          <el-input
            v-model="dialog.form.conditionsJson"
            type="textarea"
            :rows="4"
            placeholder='{"startTime":"09:00","endTime":"18:00","daysOfWeek":[1,2,3,4,5],"ipCidrs":["10.0.0.0/8"],"maxQps":20}'
          />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="dialog.form.description" type="textarea" :rows="2" />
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

    <!-- 策略模拟器 -->
    <el-dialog v-model="simulator.visible" title="策略模拟器（dry-run）" width="640px">
      <el-form :model="simulator.form" label-width="110px">
        <el-form-item label="Agent 编码" required>
          <el-input v-model="simulator.form.agentCode" placeholder="customer-service-bot" />
        </el-form-item>
        <el-form-item label="资源编码" required>
          <el-input v-model="simulator.form.resourceCode" placeholder="crm.customer.read" />
        </el-form-item>
        <el-form-item label="来源 IP">
          <el-input v-model="simulator.form.clientIp" placeholder="127.0.0.1" />
        </el-form-item>
        <el-form-item label="时间">
          <el-input v-model="simulator.form.at" placeholder="ISO-8601，留空取当前时间，如 2026-12-17T02:00:00Z" />
        </el-form-item>
      </el-form>
      <el-button type="primary" :loading="simulator.loading" @click="runSimulate">执行判定</el-button>

      <div v-if="simulator.result" style="margin-top: 16px">
        <el-alert
          :type="simulator.result.decision === 'ALLOW' ? 'success' : 'error'"
          :title="`判定结果：${simulator.result.decision}`"
          :description="simulator.result.reason"
          show-icon
        />
        <div style="margin-top: 8px; color: #909399; font-size: 12px">
          判定时间：{{ simulator.result.evaluatedAt }}
          <span v-if="simulator.result.qpsLimit"> ｜ 生效 QPS 上限：{{ simulator.result.qpsLimit }}</span>
        </div>
        <el-table :data="simulator.result.matchedPolicies" size="small" border style="margin-top: 8px">
          <el-table-column prop="name" label="命中策略" />
          <el-table-column prop="effect" label="效果" width="90" />
          <el-table-column prop="resourcePattern" label="资源模式" />
        </el-table>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { policyApi } from '@/api'

const policies = ref<any[]>([])
const loading = ref(false)

const dialog = reactive({
  visible: false,
  id: 0,
  form: {
    name: '',
    description: '',
    priority: 100,
    effect: 'ALLOW',
    subjectType: 'ANY',
    subjectValue: '',
    resourcePattern: '',
    actions: 'invoke',
    conditionsJson: '',
    enabled: true
  }
})

const simulator = reactive({
  visible: false,
  loading: false,
  result: null as any,
  form: { agentCode: 'customer-service-bot', resourceCode: 'crm.customer.read', clientIp: '127.0.0.1', at: '' }
})

async function load() {
  loading.value = true
  try {
    policies.value = (await policyApi.list()) as any
  } finally {
    loading.value = false
  }
}

function openDialog(row?: any) {
  if (row) {
    dialog.id = row.id
    dialog.form = {
      name: row.name,
      description: row.description || '',
      priority: row.priority,
      effect: row.effect,
      subjectType: row.subjectType,
      subjectValue: row.subjectValue || '',
      resourcePattern: row.resourcePattern,
      actions: row.actions || 'invoke',
      conditionsJson: row.conditionsJson || '',
      enabled: row.enabled
    }
  } else {
    dialog.id = 0
    dialog.form = {
      name: '',
      description: '',
      priority: 100,
      effect: 'ALLOW',
      subjectType: 'ANY',
      subjectValue: '',
      resourcePattern: '',
      actions: 'invoke',
      conditionsJson: '',
      enabled: true
    }
  }
  dialog.visible = true
}

async function save() {
  const payload = { ...dialog.form, conditionsJson: dialog.form.conditionsJson || null }
  if (dialog.id) {
    await policyApi.update(dialog.id, payload)
  } else {
    await policyApi.create(payload)
  }
  dialog.visible = false
  ElMessage.success('保存成功，策略缓存已刷新')
  load()
}

async function toggle(row: any) {
  await policyApi.toggle(row.id, row.enabled)
  ElMessage.success(row.enabled ? '已启用' : '已停用')
}

async function remove(row: any) {
  await ElMessageBox.confirm(`确认删除策略「${row.name}」？`, '提示', { type: 'warning' })
  await policyApi.remove(row.id)
  ElMessage.success('已删除')
  load()
}

async function runSimulate() {
  simulator.loading = true
  try {
    simulator.result = await policyApi.evaluate({
      agentCode: simulator.form.agentCode,
      resourceCode: simulator.form.resourceCode,
      clientIp: simulator.form.clientIp || '127.0.0.1',
      at: simulator.form.at || null
    })
  } finally {
    simulator.loading = false
  }
}

onMounted(load)
</script>
