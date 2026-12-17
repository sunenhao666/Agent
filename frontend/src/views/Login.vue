<template>
  <div class="login-wrap">
    <el-card class="login-card">
      <div class="brand">AgentGuard</div>
      <div class="sub">Agent 鉴权管控平台</div>

      <el-form :model="form" label-position="top" @submit.prevent="submit">
        <el-form-item label="用户名">
          <el-input v-model="form.username" placeholder="admin" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            v-model="form.password"
            type="password"
            show-password
            placeholder="Admin@123"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-button type="primary" :loading="loading" style="width: 100%" @click="submit">
          登录
        </el-button>
      </el-form>

      <div class="demo-tip">
        演示账号：<span class="mono">admin / Admin@123</span>（管理员）<br />
        只读账号：<span class="mono">auditor / Audit@123</span>
      </div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()

const form = reactive({ username: 'admin', password: 'Admin@123' })
const loading = ref(false)

async function submit() {
  loading.value = true
  try {
    await auth.login(form.username, form.password)
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.push(redirect)
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-wrap {
  height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(135deg, #1f2d3d 0%, #3a506b 100%);
}
.login-card {
  width: 380px;
  padding: 8px 12px;
}
.brand {
  font-size: 26px;
  font-weight: 700;
  text-align: center;
}
.sub {
  text-align: center;
  color: #909399;
  margin: 4px 0 20px;
}
.demo-tip {
  margin-top: 16px;
  font-size: 12px;
  color: #909399;
  line-height: 1.8;
}
</style>
