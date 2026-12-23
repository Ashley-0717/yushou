import axios from 'axios'
import { ElMessage } from 'element-plus'

const http = axios.create({
  baseURL: '/api',
  timeout: 30000,
})

http.interceptors.response.use(
  (res) => {
    const body = res.data
    if (body && typeof body.errorCode === 'string' && body.errorCode !== '00000') {
      ElMessage.error(body.userTip || body.errorMessage || '请求失败')
      return Promise.reject(new Error(body.errorMessage))
    }
    return body
  },
  (err) => {
    const body = err.response?.data
    ElMessage.error(body?.userTip || body?.errorMessage || err.message || '网络异常')
    return Promise.reject(err)
  },
)

export default http
