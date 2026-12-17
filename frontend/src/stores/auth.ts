import { defineStore } from 'pinia'
import { authApi } from '@/api'

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: localStorage.getItem('ag_token') || '',
    user: null as null | { username: string; displayName?: string; roles: string[] }
  }),
  getters: {
    isLoggedIn: (state) => !!state.token
  },
  actions: {
    async login(username: string, password: string) {
      const res: any = await authApi.login(username, password)
      this.token = res.accessToken
      this.user = res.user
      localStorage.setItem('ag_token', res.accessToken)
      return res
    },
    async fetchMe() {
      if (!this.token) return null
      try {
        this.user = (await authApi.me()) as any
        return this.user
      } catch {
        this.logout()
        return null
      }
    },
    async logout() {
      try {
        if (this.token) await authApi.logout()
      } catch {
        // 忽略：令牌可能已失效
      }
      this.token = ''
      this.user = null
      localStorage.removeItem('ag_token')
    }
  }
})
