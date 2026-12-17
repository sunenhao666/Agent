import axios, { type AxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'

/**
 * 管理台统一 HTTP 客户端。
 * 后端返回 { code, message, data }，这里直接把 data 拆出来，页面拿到的就是业务数据。
 */
const http = axios.create({
  timeout: 15000
})

http.interceptors.request.use((config) => {
  const token = localStorage.getItem('ag_token')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  (response) => {
    const body = response.data
    if (body && typeof body.code === 'number' && body.code !== 0) {
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message))
    }
    return body && 'data' in body ? body.data : body
  },
  (error) => {
    const status = error.response?.status
    const message = error.response?.data?.message || error.message || '网络异常'
    if (status === 401) {
      localStorage.removeItem('ag_token')
      if (!location.hash.startsWith('#/login')) {
        location.hash = '#/login'
      }
    }
    ElMessage.error(message)
    return Promise.reject(error)
  }
)

/** 网关调试用：需要拿到完整的响应头和原始响应体，所以不走上面的拆包逻辑 */
export async function rawRequest(config: AxiosRequestConfig) {
  const start = performance.now()
  const response = await axios.request({
    validateStatus: () => true,
    timeout: 20000,
    ...config
  })
  return {
    status: response.status,
    statusText: response.statusText,
    headers: response.headers as Record<string, string>,
    data: response.data,
    latencyMs: Math.round(performance.now() - start)
  }
}

export default http
