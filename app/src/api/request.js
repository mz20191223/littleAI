import axios from 'axios'
import { ElMessage } from 'element-plus'

const http = axios.create({
  baseURL: '/api',
  timeout: 10000
})

/** 账号信息存这个键：问诊页、记录页、登录页三处都读它，改一处就得三处一起改 */
const ME_KEY = 'ai_inquiry_me'

/** 后台管理员：令牌 + 显示名 + 权限码，放一个键里省得三处不同步 */
export const ADMIN_KEY = 'ai_admin_me'

/*
 * 哪些请求要用管理员令牌。
 *
 * 不能「有哪个令牌就带哪个」—— 后台页面和患者页面在同一个前端工程里，
 * 患者令牌带上去，后台接口只会回一句「登录已失效」，排查时还以为是会话过期。
 * 按路径分清楚，谁的接口用谁的牌。
 */
const ADMIN_PATH = /^\/(admin|intents|agents|consult-records|kb|rag|configs|flow\/debug)(\/|$)/

function isAdminUrl(url) {
  const u = String(url || '').split('?')[0]
  // 协议正文给小程序登录页用，登录前就要取，与后台权限无关
  if (u === '/configs/docs') return false
  // 患者端开关同理：问诊页一打开就要知道自己该不该显示登录入口
  if (u === '/configs/switches') return false
  return ADMIN_PATH.test(u)
}

/**
 * 每个请求自动带上令牌。
 *
 * 之前只有本地 userId 在起作用，服务端不管实名 —— 现在服务端认令牌，
 * 少了这个头所有患者接口都是 401。放在拦截器里而不是每个 api 方法各写一遍，
 * 是因为以后新加接口很容易漏。
 */
http.interceptors.request.use((cfg) => {
  try {
    if (isAdminUrl(cfg.url)) {
      const admin = JSON.parse(localStorage.getItem(ADMIN_KEY) || 'null')
      if (admin && admin.token) {
        cfg.headers.Authorization = `Bearer ${admin.token}`
      }
      return cfg
    }
    const me = JSON.parse(localStorage.getItem(ME_KEY) || 'null')
    if (me && me.token) {
      cfg.headers.Authorization = `Bearer ${me.token}`
    }
  } catch (e) {
    // 本地这份坏了就当没登录：走到 401 会进下面的重新登录流程
  }
  return cfg
})

// 后端统一返回 {code, msg, data}：code=0 才算成功
http.interceptors.response.use(
  (resp) => {
    const body = resp.data
    if (body && typeof body.code === 'number') {
      if (body.code === 0) return body.data
      // 业务失败：把后端给的中文原因原样抛出去，页面自己决定怎么显示
      return Promise.reject(new Error(body.msg || '请求失败'))
    }
    return body
  },
  (err) => {
    const body = err.response?.data
    /*
     * 401 = 没登录或令牌失效（同一账号在别处登录会换令牌，这边旧的当场作废）。
     * 本地那份账号信息这时已经是废的，留着会让页面反复拿旧号去请求，
     * 所以清掉并把人送回登录页；记一下来路，登完回原地。
     */
    if (err.response?.status === 401) {
      /*
       * 后台的 401 不能走患者那套：那边会把人送到 #login（患者登录页），
       * 管理员看到「短信验证码登录」只会更懵。这里只把本地身份清掉并喊一声，
       * 让配置台自己切回登录卡片。
       */
      if (isAdminUrl(err.config?.url)) {
        localStorage.removeItem(ADMIN_KEY)
        window.dispatchEvent(new Event('ai-admin-expired'))
        return Promise.reject(new Error(body?.msg || '后台登录已失效，请重新登录'))
      }
      localStorage.removeItem(ME_KEY)
      const from = (window.location.hash || '').replace('#', '')
      if (from && from !== 'login') {
        try {
          sessionStorage.setItem('ai_inquiry_back', from)
        } catch (e) {
          // 无痕模式存不了：退回问诊页也能接受
        }
        window.location.hash = '#login'
      }
      return Promise.reject(new Error(body?.msg || '登录已失效，请重新登录'))
    }
    if (body && body.msg) {
      return Promise.reject(new Error(body.msg))
    }
    if (err.code === 'ECONNABORTED') {
      return Promise.reject(new Error('请求超时，后端没有响应'))
    }
    return Promise.reject(new Error('连不上后端服务，确认 8080 端口已启动'))
  }
)

export const intentApi = {
  list: (params) => http.get('/intents', { params }),
  tree: () => http.get('/intents/tree'),
  create: (data) => http.post('/intents', data),
  update: (id, data) => http.put(`/intents/${id}`, data),
  remove: (id) => http.delete(`/intents/${id}`)
}

export const agentApi = {
  options: () => http.get('/agents/options'),
  get: (intentId) => http.get(`/agents/${intentId}`),
  save: (intentId, data) => http.put(`/agents/${intentId}`, data),
  reset: (intentId) => http.post(`/agents/${intentId}/reset`),
  updateStep: (stepId, data) => http.put(`/agents/steps/${stepId}`, data),
  preview: (stepId, data) => http.post(`/agents/steps/${stepId}/preview`, data),
  addPrompt: (stepId, data) => http.post(`/agents/steps/${stepId}/prompts`, data),
  updatePrompt: (id, data) => http.put(`/agents/prompts/${id}`, data),
  removePrompt: (id) => http.delete(`/agents/prompts/${id}`)
}

// 患者端问诊：一次会话在内存里走完，每次请求都返回整份快照
export const patientApi = {
  // 认人：小程序传 openId，H5 过渡期传 deviceId
  login: (data) => http.post('/patient/login', data),
  // 账号号由服务端从令牌里取，前端不再传 —— 传了也不算数
  members: () => http.get('/patient/members'),
  member: (id) => http.get(`/patient/members/${id}`),
  createMember: (data) => http.post('/patient/members', data),
  updateMember: (id, data) => http.put(`/patient/members/${id}`, data),
  removeMember: (id) => http.delete(`/patient/members/${id}`)
}

// 患者端问诊：判意图 → 认症状 → 定病 → 定证型 → 结论，一次会话在内存里走完
export const flowApi = {
  start: (data) => http.post('/flow/start', data),
  answer: (sessionId, data) => http.post(`/flow/${sessionId}/answer`, data),
  get: (sessionId) => http.get(`/flow/${sessionId}`),
  bindMember: (sessionId, memberId) => http.post(`/flow/${sessionId}/member`, { memberId }),
  drop: (sessionId) => http.delete(`/flow/${sessionId}`),
  // 我的记录：账号号由服务端从令牌取，前端传了也不算数
  mine: (limit) => http.get('/flow/mine', { params: { limit } }),
  myRecord: (id) => http.get(`/flow/mine/${id}`)
}

// 后台调试页：同一套逻辑的另一份挂载点，走管理员令牌。
// 和患者那条 /flow 分开挂，是为了不靠「谁有令牌」去猜这次是谁在调。
export const flowDebugApi = {
  start: (data) => http.post('/flow/debug/start', data),
  answer: (sessionId, data) => http.post(`/flow/debug/${sessionId}/answer`, data),
  get: (sessionId) => http.get(`/flow/debug/${sessionId}`),
  drop: (sessionId) => http.delete(`/flow/debug/${sessionId}`),
  meta: () => http.get('/flow/debug/meta'),
  intents: () => http.get('/flow/debug/intents')
}

// 后台·问诊记录：一次会话一行，列表只给摘要，详情才有对话回放和链路
export const recordApi = {
  list: (params) => http.get('/consult-records', { params }),
  detail: (id) => http.get(`/consult-records/${id}`),
  remove: (id) => http.delete(`/consult-records/${id}`)
}

/*
 * 知识库。分成「分类」和「切片」两块，但它们共用一套设置，所以放在一个 api 对象里。
 *
 * 上传那一步单独给 60 秒超时：默认 10 秒是给普通增删改查定的，
 * 一份十几页的 PDF 光解析就要十几秒，用默认值会稳定超时、还看不出是慢还是错。
 */
export const kbApi = {
  // 知识库（一个疾病一个库）：上传切分时按「第X节 病名」自动建
  bases: (params) => http.get('/kb/bases', { params }),
  setBaseStatus: (id, status) =>
    http.put(`/kb/bases/${id}/status`, null, { params: { status } }),
  removeBase: (id) => http.delete(`/kb/bases/${id}`),

  categories: (params) => http.get('/kb/categories', { params }),
  categoryOptions: () => http.get('/kb/categories/options'),
  createCategory: (data) => http.post('/kb/categories', data),
  updateCategory: (id, data) => http.put(`/kb/categories/${id}`, data),
  removeCategory: (id) => http.delete(`/kb/categories/${id}`),

  // 第一步：只上传解析，返回「会切成什么样」，不入库
  // 超时给到 3 分钟：解析后要调模型判断目录（一本书可能分几批问），慢但必须等出结果
  parse: (formData) =>
    http.post('/kb/docs/parse', formData, {
      timeout: 180000,
      headers: { 'Content-Type': 'multipart/form-data' }
    }),
  // 第二步：确认分类后真正切
  commit: (docId, data) => http.post(`/kb/docs/${docId}/chunk`, data, { timeout: 180000 }),
  docs: (params) => http.get('/kb/docs', { params }),
  reparse: (id) => http.post(`/kb/docs/${id}/reparse`, null, { timeout: 180000 }),
  removeDoc: (id) => http.delete(`/kb/docs/${id}`),

  chunks: (params) => http.get('/kb/chunks', { params }),
  chunkPeople: () => http.get('/kb/chunks/people'),
  chunk: (id) => http.get(`/kb/chunks/${id}`),
  updateChunk: (id, data) => http.put(`/kb/chunks/${id}`, data),
  setChunkStatus: (id, status) => http.put(`/kb/chunks/${id}/status`, null, { params: { status } }),
  removeChunk: (id) => http.delete(`/kb/chunks/${id}`),

  // 审核：切完不等于能用，只有「通过 + 启用」的切片才进向量库
  auditChunk: (id, auditStatus, remark) =>
    http.put(`/kb/chunks/${id}/audit`, null, { params: { auditStatus, remark } }),
  auditChunks: (data) => http.post('/kb/chunks/audit', data),
  auditPendingChunks: (data) => http.post('/kb/chunks/audit-pending', data || {}),
  chunkAuditSummary: (params) => http.get('/kb/chunks/audit-summary', { params }),

  setting: () => http.get('/kb/setting'),
  saveSetting: (data) => http.put('/kb/setting', data),

  // 向量入库：只有「审核通过 + 启用」的切片能进；已入库的不会被一键入库再动
  ragStatus: () => http.get('/rag/status'),
  ragIndexOne: (chunkId) => http.post(`/rag/index/${chunkId}`, null, { timeout: 120000 }),
  ragIndexPending: () => http.post('/rag/index/pending', null, { timeout: 300000 }),
  ragIndexAll: () => http.post('/rag/index', null, { timeout: 300000 }),
  ragClear: () => http.post('/rag/clear', null, { timeout: 60000 }),
  ragSearch: (params) => http.get('/rag/search', { params, timeout: 60000 }),
  // 拆分管理：一本书先算「会拆成几份」，确认后才生成子文档
  // 解析要读整本 Word，60 万字的教材本地也要几秒，超时放宽到 3 分钟
  splitJobs: (params) => http.get('/kb/split/jobs', { params }),
  splitOperators: () => http.get('/kb/split/operators'),
  splitDetail: (id) => http.get(`/kb/split/jobs/${id}`),
  splitUpload: (formData) =>
    http.post('/kb/split/jobs', formData, {
      timeout: 180000,
      headers: { 'Content-Type': 'multipart/form-data' }
    }),
  splitLevel: (id, level) =>
    http.put(`/kb/split/jobs/${id}/level`, null, { params: { level }, timeout: 120000 }),
  // 换一种切法：书签 / 字号 / 编号。候选用缓存，通常一两百毫秒就回来
  splitStrategy: (id, code, level) =>
    http.put(`/kb/split/jobs/${id}/strategy`, null, { params: { code, level }, timeout: 120000 }),
  // 把某一份并进上一份：自动切得不合意时就地改
  splitMergeUp: (id, docId) =>
    http.put(`/kb/split/jobs/${id}/docs/${docId}/merge-up`, null, { timeout: 60000 }),
  splitConfirm: (id, data) =>
    http.post(`/kb/split/jobs/${id}/confirm`, data, { timeout: 60000 }),
  splitRetry: (id) => http.post(`/kb/split/jobs/${id}/retry`, null, { timeout: 60000 }),
  splitCancel: (id) => http.post(`/kb/split/jobs/${id}/cancel`),
  splitRemove: (id) => http.delete(`/kb/split/jobs/${id}`),

  // 切片：点子文档上的「切片」按钮
  // 预览要现读整份 docx 再试跑几种切法，一份几千字通常一两秒；首次读大文件放宽到 2 分钟
  slicePlan: (docId, params) =>
    http.get(`/kb/split/docs/${docId}/slice-plan`, { params, timeout: 120000 }),
  sliceExec: (docId, data) =>
    http.post(`/kb/split/docs/${docId}/slice`, data, { timeout: 180000 })
}

export { ElMessage }

export const configApi = {
  list: () => http.get('/configs'),
  docs: () => http.get('/configs/docs'),
  // 患者端开关：登录入口开不开这类「功能级」配置，登录前就能取
  switches: () => http.get('/configs/switches'),
  one: (key) => http.get(`/configs/${key}`),
  save: (key, data) => http.put(`/configs/${key}`, data)
}

/*
 * 后台账号体系。这一组走管理员令牌（见上面 isAdminUrl），和患者那套完全分开：
 * 患者令牌调后台接口一律 401，管理员令牌也调不了患者问诊 —— 两套身份不互通。
 */
export const adminApi = {
  login: (data) => http.post('/admin/auth/login', data),
  me: () => http.get('/admin/auth/me'),
  logout: () => http.post('/admin/auth/logout'),

  users: (keyword) => http.get('/admin/users', { params: { keyword } }),
  createUser: (data) => http.post('/admin/users', data),
  updateUser: (id, data) => http.put(`/admin/users/${id}`, data),
  resetPassword: (id, password) => http.put(`/admin/users/${id}/password`, { password }),
  toggleUser: (id, status) => http.put(`/admin/users/${id}/status`, { status }),

  roles: () => http.get('/admin/roles'),
  createRole: (data) => http.post('/admin/roles', data),
  updateRole: (id, data) => http.put(`/admin/roles/${id}`, data),
  removeRole: (id) => http.delete(`/admin/roles/${id}`),
  permissions: () => http.get('/admin/permissions')
}

// 后台·患者用户：只读，看谁在用、问过几次、建了几份档案
export const patientUserApi = {
  list: (params) => http.get('/admin/patient-users', { params }),
  detail: (id) => http.get(`/admin/patient-users/${id}`)
}

/*
 * 账号密码。游客不需要注册 —— 打开就用，只有「想留下记录」的人才会走到这里。
 * 注册会把本机的游客账号原地升级，所以历史记录不用搬。
 */
export const authApi = {
  guest: (deviceId) => http.post('/patient/login', { deviceId }),
  // 一个入口顶注册和登录：名字没被占就当场建号，占了就是老用户
  signIn: (username, password, deviceId, captchaId) =>
    http.post('/patient/signin', { username, password, deviceId, captchaId }),
  register: (username, password, deviceId) =>
    http.post('/patient/register', { username, password, deviceId }),
  login: (username, password) => http.post('/patient/password-login', { username, password }),
  logout: (token) => http.post('/patient/logout', { token }),
  // 忘记密码：先拿 4 位短码（发到公众号换验证码），再用验证码 + 新密码改
  forgotSend: (username) => http.post('/patient/forgot/send', { username }),
  forgotReset: (username, code, newPassword) =>
    http.post('/patient/forgot/reset', { username, code, newPassword })
}

export const captchaApi = {
  // 题面：带干扰的字符图；答案只在服务端
  get: () => http.get('/patient/captcha'),
  // 比对用户输进来的字符，对上才能登录
  check: (id, code) => http.post('/patient/captcha/check', { id, code })
}
