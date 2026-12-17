<template>
  <el-container style="height: 100vh">
    <el-aside width="220px" class="aside">
      <div class="logo">AgentGuard</div>
      <el-menu
        :default-active="route.path"
        router
        background-color="#1f2d3d"
        text-color="#c0c4cc"
        active-text-color="#fff"
      >
        <el-menu-item index="/dashboard">仪表盘</el-menu-item>
        <el-menu-item index="/agents">Agent 与凭据</el-menu-item>
        <el-menu-item index="/resources">资源注册</el-menu-item>
        <el-menu-item index="/policies">权限策略</el-menu-item>
        <el-menu-item index="/audit">调用审计</el-menu-item>
        <el-menu-item index="/risk">风险事件</el-menu-item>
        <el-menu-item index="/playground">网关调试台</el-menu-item>
      </el-menu>
    </el-aside>

    <el-container>
      <el-header class="header">
        <div class="title">Agent 鉴权管控平台</div>
        <div class="user">
          <span>{{ auth.user?.displayName || auth.user?.username }}</span>
          <el-button link type="danger" @click="doLogout">退出</el-button>
        </div>
      </el-header>
      <el-main style="padding: 0; overflow: auto">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

onMounted(() => {
  if (!auth.user) auth.fetchMe()
})

async function doLogout() {
  await auth.logout()
  router.push('/login')
}
</script>

<style scoped>
.aside {
  background: #1f2d3d;
}
.logo {
  height: 56px;
  line-height: 56px;
  text-align: center;
  color: #fff;
  font-weight: 700;
  font-size: 18px;
  letter-spacing: 1px;
}
.header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: #fff;
  border-bottom: 1px solid #ebeef5;
}
.header .title {
  font-weight: 600;
}
.header .user {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
  color: #606266;
}
</style>
