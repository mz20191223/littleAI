<template>
  <div class="page">
    <header class="head">
      <div>
        <h2>系统配置</h2>
        <p class="sub">分两类：协议类正文会显示在患者端（小程序登录页的可点协议、政策）；开关与数字类是系统内部参数，改完保存即生效，不用重启、不用发版。</p>
      </div>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </header>

    <div class="body">
      <aside class="list">
        <div
          v-for="c in items"
          :key="c.configKey"
          class="item"
          :class="{ on: current && c.configKey === current.configKey }"
          @click="pick(c)"
        >
          <div class="nm">{{ c.configName }}</div>
          <div class="ky">{{ c.configKey }}</div>
        </div>
        <div v-if="!items.length && !loading" class="empty">没有配置项</div>
      </aside>

      <section v-if="current" class="edit">
        <div class="row">
          <label>显示名称<span class="hint">患者端弹层标题也用它</span></label>
          <el-input v-model="form.configName" maxlength="32" show-word-limit class="w-mid" />
        </div>

        <div class="row">
          <label>键<span class="hint">程序按它取，改了小程序就读不到，只读</span></label>
          <el-input :model-value="current.configKey" disabled class="w-mid" />
        </div>

        <div class="row">
          <label>内部备注<span class="hint">只有后台看得到，不传给患者端</span></label>
          <el-input v-model="form.remark" maxlength="120" placeholder="这栏是做什么的、什么时候改过" />
        </div>

        <div class="row" :class="{ grow: isText }">
          <label v-if="isText">正文<span class="hint">空行分段，患者端一段一段显示</span></label>
          <label v-else>值<span class="hint">填数字或短词，程序直接读这一个值</span></label>
          <el-input v-if="isText" v-model="form.configValue" type="textarea" :rows="18" resize="none" />
          <el-input v-else v-model="form.configValue" class="w-mid" />
        </div>

        <div class="foot">
          <span class="meta">
            最后更新 {{ fmt(current.updatedAt) }} · 共 {{ (form.configValue || '').length }} 字
          </span>
          <div class="ops">
            <el-button v-if="isText" @click="preview = true">看患者端效果</el-button>
            <el-button type="primary" :loading="saving" @click="save">保存</el-button>
          </div>
        </div>
      </section>

      <section v-else class="edit hint-empty">左边选一项开始编辑</section>
    </div>

    <el-drawer v-model="preview" title="患者端弹层效果" size="420px">
      <div class="pv-phone">
        <div class="pv-title">{{ form.configName }}</div>
        <div class="pv-box">
          <p v-for="(p, i) in paras" :key="i" class="pv-p">{{ p }}</p>
        </div>
        <div class="pv-btn">我已知晓</div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { configApi } from '../api/request'

const loading = ref(false)
const saving = ref(false)
const preview = ref(false)
const items = ref([])
const current = ref(null)
const form = reactive({ configName: '', configValue: '', remark: '' })

const paras = computed(() =>
  (form.configValue || '')
    .split(/\n+/)
    .map((t) => t.trim())
    .filter(Boolean)
)

/**
 * 判断这一项是「多段正文」还是「一个值」。
 * 只看内容形状，不在代码里维护键名名单 —— 后台新增一条配置不用改前端。
 * 协议正文必然多段、成百上千字；限次这类就是一个数字或短语。
 */
const isText = computed(() => {
  const v = form.configValue || ''
  return v.includes('\n') || v.length > 60
})

function fmt(t) {
  if (!t) return '—'
  return String(t).replace('T', ' ').slice(0, 16)
}

async function load() {
  loading.value = true
  try {
    items.value = await configApi.list()
    // 刷新后保持选中同一项，别把正在改的那条跳走
    const keep = current.value
    const again = keep ? items.value.find((x) => x.configKey === keep.configKey) : items.value[0]
    if (again) pick(again)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function pick(c) {
  current.value = c
  form.configName = c.configName || ''
  form.configValue = c.configValue || ''
  form.remark = c.remark || ''
}

async function save() {
  if (!current.value) return
  if (!form.configValue.trim()) {
    ElMessage.warning('正文不能为空，否则患者端会显示成一片空白')
    return
  }
  saving.value = true
  try {
    const saved = await configApi.save(current.value.configKey, {
      configName: form.configName,
      configValue: form.configValue,
      remark: form.remark
    })
    const i = items.value.findIndex((x) => x.configKey === saved.configKey)
    if (i >= 0) items.value[i] = saved
    current.value = saved
    ElMessage.success('已保存，患者端下次打开即生效')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  height: 100%;
  padding: 20px 24px;
  box-sizing: border-box;
  background: var(--card);
  border: 1px solid var(--line);
  border-radius: var(--r-md);
}

.head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  padding-bottom: 16px;
  border-bottom: 1px solid #eef0f2;
}

h2 {
  margin: 0;
  font-size: 17px;
  font-weight: 600;
  color: #1f2329;
}

.sub {
  margin: 6px 0 0;
  font-size: 12.5px;
  line-height: 1.6;
  color: #8b9099;
}

.body {
  display: flex;
  gap: 20px;
  flex: 1;
  min-height: 0;
  padding-top: 16px;
}

.list {
  width: 196px;
  flex: none;
  overflow: auto;
}

.item {
  padding: 11px 12px;
  border-radius: 8px;
  cursor: pointer;
  margin-bottom: 4px;
}

.item:hover {
  background: #f6f8f7;
}

.item.on {
  background: #eef4ee;
}

.nm {
  font-size: 13px;
  color: #1f2329;
  font-weight: 500;
}

.item.on .nm {
  color: #3d5c43;
}

.ky {
  margin-top: 3px;
  font-size: 11.5px;
  color: #9aa0a8;
  font-family: ui-monospace, Menlo, Consolas, monospace;
}

.empty {
  font-size: 12.5px;
  color: #9aa0a8;
  padding: 12px;
}

.edit {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

/* 输入框限宽：表单字段拉满整屏反而不好读，也看不出哪里是边界 */
.w-mid {
  width: 380px;
}

.hint-empty {
  align-items: center;
  justify-content: center;
  color: #9aa0a8;
  font-size: 13px;
}

.row {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.row.grow {
  flex: 1;
  min-height: 0;
}

.row.grow :deep(.el-textarea),
.row.grow :deep(.el-textarea__inner) {
  height: 100%;
}

label {
  font-size: 12.5px;
  color: #5f6672;
}

.hint {
  margin-left: 8px;
  font-size: 11.5px;
  color: #a8adb5;
}

.foot {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-top: 4px;
}

.meta {
  font-size: 12px;
  color: #9aa0a8;
}

/* 「看患者端效果」按纸色底白卡还原，别在 drawer 里再抄一套患者端 UI */
.pv-phone {
  background: #f7f6f1;
  border-radius: 14px;
  padding: 24px 16px 18px;
}

.pv-title {
  font-size: 17px;
  font-weight: 600;
  color: #1c221e;
  text-align: center;
  margin-bottom: 14px;
}

.pv-box {
  background: #fff;
  border-radius: 14px;
  padding: 16px;
  max-height: 460px;
  overflow: auto;
}

.pv-p {
  margin: 0 0 12px;
  font-size: 13px;
  line-height: 1.85;
  color: #3f4640;
  white-space: pre-wrap;
}

.pv-p:last-child {
  margin-bottom: 0;
}

.pv-btn {
  margin-top: 14px;
  height: 44px;
  border-radius: 8px;
  background: #4f7155;
  color: #fff;
  font-size: 14px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
}
</style>
