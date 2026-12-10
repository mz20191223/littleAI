<template>
  <div class="mp">
    <!-- 列表：这次给谁看 -->
    <template v-if="view === 'list'">
      <div class="mp-hd">
        <div class="mp-title">这次给谁看？</div>
        <div class="mp-desc">辨证要看人的性别、年龄和体质，先确认一下再开始。</div>
      </div>

      <div class="mp-list">
        <div v-for="m in list" :key="m.id" class="mp-row">
          <button class="mp-item" @click="pick(m)">
            <span class="mp-avatar" :class="m.gender === 2 ? 'f' : 'm'">{{ m.name.slice(0, 1) }}</span>
            <span class="mp-main">
              <span class="mp-name">
                {{ m.name }}
                <span v-if="!m.complete" class="mp-warn">资料不全</span>
              </span>
              <span class="mp-sub">{{ m.relation }} · {{ m.genderText || '未填' }} · {{ m.age != null ? m.age + '岁' : '未填生日' }}</span>
            </span>
            <span class="mp-arrow">›</span>
          </button>
          <button class="mp-edit" @click="openForm(m)">编辑</button>
        </div>

        <div v-if="!list.length && !loading" class="mp-empty">
          还没有问诊人。先填一份您自己的，之后家人可以随时加。
        </div>
      </div>

      <button class="mp-add" @click="openForm(null)">
        <span class="mp-add-i">+</span>
        添加家人
      </button>

      <button v-if="closable" class="mp-back" @click="$emit('close')">返回</button>
    </template>

    <!-- 表单：建档 / 加家人 -->
    <template v-else>
      <div class="mp-hd">
        <button v-if="list.length" class="mp-back-a" @click="backToList">‹ 返回</button>
        <div class="mp-title">{{ editingId ? '修改资料' : '添加问诊人' }}</div>
        <div class="mp-desc">只需要姓名、性别、生日就能开始，病史愿意填就填。</div>
      </div>

      <div class="mp-form">
        <div class="mp-group">
          <div class="mp-label">成员关系</div>
          <div class="mp-chips">
            <button
              v-for="r in relations"
              :key="r"
              class="mp-chip"
              :class="{ on: form.relation === r }"
              @click="form.relation = r"
            >
              {{ r }}
            </button>
          </div>
        </div>

        <div class="mp-group">
          <div class="mp-label">姓名</div>
          <input v-model="form.name" class="mp-input" maxlength="20" placeholder="填本人或家人的姓名" />
        </div>

        <div class="mp-group">
          <div class="mp-label">性别</div>
          <div class="mp-chips">
            <button class="mp-chip" :class="{ on: form.gender === 1 }" @click="form.gender = 1">男</button>
            <button class="mp-chip" :class="{ on: form.gender === 2 }" @click="form.gender = 2">女</button>
          </div>
        </div>

        <div class="mp-group">
          <div class="mp-label">出生日期</div>
          <!-- 用原生日期选择器：手机上系统自带的日期滚轮比自制日历好用得多 -->
          <input v-model="form.birthday" class="mp-input" type="date" :max="today" />
          <div v-if="agePreview" class="mp-hint">按今天算 {{ agePreview }} 岁</div>
        </div>

        <div class="mp-group">
          <div class="mp-label">身高（厘米）</div>
          <input v-model.number="form.heightCm" class="mp-input" type="number" inputmode="numeric" placeholder="选填" />
        </div>

        <!--
          既往史一律「先给选项、再给补充」。
          患者对着空输入框想不起自己有什么病，给一排常见项点两下就完了；
          真没有他想要的，下面那一格还能自己写。存进库的仍是一段文本。
        -->
        <template v-for="f in FIELDS" :key="f.key">
          <div v-if="f.sec" class="mp-sec">{{ f.sec }}</div>
          <div class="mp-group">
            <div v-if="f.label" class="mp-label">{{ f.label }}</div>
            <div class="mp-chips">
              <button
                v-for="o in f.options"
                :key="o"
                type="button"
                class="mp-chip sm"
                :class="{ on: (picks[f.key] || []).includes(o) }"
                @click="toggle(f, o)"
              >
                {{ o }}
              </button>
            </div>
            <input
              v-model="others[f.key]"
              class="mp-input mp-other"
              maxlength="120"
              :placeholder="f.ph"
            />
          </div>
        </template>
      </div>

      <div class="mp-err" v-if="err">{{ err }}</div>

      <button class="mp-save" :disabled="saving" @click="save">
        {{ saving ? '保存中…' : '保存并开始' }}
      </button>
      <div class="mp-foot-note">这些资料只用于这次辨证，会跟着问诊记录一起存档。</div>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { patientApi } from '../api/request'

const props = defineProps({
  userId: { type: Number, required: true },
  /** 已经有选定的问诊人时才允许返回，第一次进来必须选一个 */
  closable: { type: Boolean, default: false }
})

const emit = defineEmits(['picked', 'close'])

const relations = ['本人', '父亲', '母亲', '配偶', '子女', '其他']

/*
 * 既往史的可选项。
 *
 * 每项的第一个值都是「无 / 不…」——它和别的项互斥，点了它就把其余清掉，
 * 不会出现「无、高血压」这种自相矛盾的组合。
 * 写的是患者自己的说法（「青霉素」而不是「β-内酰胺类」），点得动才有人点。
 */
const FIELDS = [
  {
    key: 'allergy',
    sec: '既往史',
    label: '过敏史',
    ph: '还有别的过敏？在这里补充',
    options: ['无', '青霉素', '头孢', '磺胺', '海鲜', '花粉', '酒精']
  },
  {
    key: 'diseaseHistory',
    label: '疾病史',
    ph: '还有别的病？在这里补充',
    options: ['无', '高血压', '糖尿病', '冠心病', '甲状腺病', '慢性胃炎', '慢性肾病', '哮喘']
  },
  {
    key: 'surgeryHistory',
    label: '手术史',
    ph: '做过什么手术、哪一年，在这里补充',
    options: ['无', '阑尾切除', '胆囊切除', '剖腹产', '骨折手术']
  },
  {
    key: 'medicationHistory',
    label: '用药史',
    ph: '具体药名、每天吃几次，在这里补充',
    options: ['无', '降压药', '降糖药', '甲状腺素', '抗凝药', '中药调理']
  },
  {
    key: 'drinking',
    sec: '个人史',
    label: '饮酒史',
    single: true,
    ph: '多久喝一次、一次喝多少',
    options: ['不喝', '偶尔', '每周几次', '每天少量', '每天较多']
  },
  {
    key: 'smoking',
    label: '吸烟史',
    single: true,
    ph: '每天几支、戒了几年',
    options: ['不吸', '已戒', '每天几支']
  },
  {
    key: 'familyHistory',
    sec: '家族疾病',
    label: '',
    ph: '父母兄弟姐妹有什么慢性病，在这里补充',
    options: ['无', '高血压', '糖尿病', '冠心病', '中风', '肿瘤']
  }
]

const list = ref([])
const loading = ref(false)
const view = ref('list')
const saving = ref(false)
const err = ref('')
const editingId = ref(null)

const today = new Date().toISOString().slice(0, 10)

function emptyForm() {
  return {
    relation: '本人',
    name: '',
    gender: null,
    birthday: '',
    heightCm: null,
    allergy: '',
    diseaseHistory: '',
    surgeryHistory: '',
    medicationHistory: '',
    drinking: '',
    smoking: '',
    familyHistory: ''
  }
}

const form = ref(emptyForm())

/** 每个字段点了哪几个预设项 */
const picks = ref({})

/** 每个字段补充格里的自由文本 */
const others = ref({})

/**
 * 把库里那段文本反解成「点了哪几个 + 补充了什么」。
 * 老数据是全手填的，一个都对不上预设，就整段落到补充格里 —— 不能丢。
 */
function resetPicks(src) {
  const p = {}
  const o = {}
  for (const f of FIELDS) {
    p[f.key] = []
    o[f.key] = ''
    const raw = (src && src[f.key]) || ''
    if (!raw) continue
    const rest = []
    for (const part of String(raw).split(/[、,，;；]/)) {
      const v = part.trim()
      if (!v) continue
      if (f.options.includes(v)) {
        if (!p[f.key].includes(v)) p[f.key].push(v)
      } else {
        rest.push(v)
      }
    }
    o[f.key] = rest.join('、')
  }
  picks.value = p
  others.value = o
}

function toggle(f, o) {
  const cur = picks.value[f.key] || (picks.value[f.key] = [])
  const at = cur.indexOf(o)
  if (at >= 0) {
    cur.splice(at, 1)
    return
  }
  // 「无」「不喝」是排他答案：选它等于否认其他所有项，反之亦然
  const none = f.options[0]
  if (f.single || o === none) {
    picks.value[f.key] = [o]
    return
  }
  const j = cur.indexOf(none)
  if (j >= 0) cur.splice(j, 1)
  cur.push(o)
}

/** 选项和补充合并成一段文本提交 —— 后端要的就是一句话，不额外加关联表 */
function compose() {
  const out = { ...form.value }
  for (const f of FIELDS) {
    const vals = [...(picks.value[f.key] || [])]
    const extra = (others.value[f.key] || '').trim()
    if (extra) vals.push(extra)
    out[f.key] = vals.join('、')
  }
  return out
}

// 生日只回显「几岁」，不让患者自己算 —— 存的是生日，岁数每年都变
const agePreview = computed(() => {
  if (!form.value.birthday) return null
  const b = new Date(form.value.birthday)
  if (Number.isNaN(b.getTime())) return null
  const now = new Date()
  let age = now.getFullYear() - b.getFullYear()
  const m = now.getMonth() - b.getMonth()
  if (m < 0 || (m === 0 && now.getDate() < b.getDate())) age--
  return age >= 0 ? age : null
})

async function load() {
  loading.value = true
  err.value = ''
  try {
    list.value = await patientApi.members()
    // 一个都没有：直接进建档表单，别让患者先看一屏空白再点「添加」
    if (!list.value.length) {
      openForm(null)
    } else {
      view.value = 'list'
    }
  } catch (e) {
    err.value = e.message
  } finally {
    loading.value = false
  }
}

function openForm(m) {
  editingId.value = m ? m.id : null
  if (m) {
    form.value = {
      relation: m.relation,
      name: m.name,
      gender: m.gender,
      birthday: m.birthday || '',
      heightCm: m.heightCm,
      allergy: m.allergy || '',
      diseaseHistory: m.diseaseHistory || '',
      surgeryHistory: m.surgeryHistory || '',
      medicationHistory: m.medicationHistory || '',
      drinking: m.drinking || '',
      smoking: m.smoking || '',
      familyHistory: m.familyHistory || ''
    }
  } else {
    form.value = emptyForm()
  }
  err.value = ''
  // 从刚填好的 form 反解：新建时全空，编辑时按已有文本回显已选项
  resetPicks(form.value)
  view.value = 'form'
}

function backToList() {
  if (!list.value.length) {
    // 还没有任何档案，返回无处可去
    err.value = ''
    return
  }
  view.value = 'list'
}

function pick(m) {
  emit('picked', m)
}

async function save() {
  const f = form.value
  if (!f.name.trim()) {
    err.value = '请填姓名'
    return
  }
  if (!f.gender) {
    err.value = '请选择性别'
    return
  }
  if (!f.birthday) {
    err.value = '请填出生日期 —— 年龄是辨证要看的'
    return
  }
  saving.value = true
  err.value = ''
  try {
    const payload = { ...compose(), userId: props.userId, birthday: f.birthday || null }
    const vo = editingId.value
      ? await patientApi.updateMember(editingId.value, payload)
      : await patientApi.createMember(payload)
    await load()
    emit('picked', vo)
  } catch (e) {
    err.value = e.message
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<style scoped>
/*
 * 建档弹层 · 与 ConsultH5.vue 的 .h5 同一套变量（严格同源）
 *
 * 变量在这里重定义一份，而不是只依赖继承：本组件是 absolute 覆盖层，
 * 万一将来被挂到 .h5 之外，颜色不该整体失效。改 ConsultH5 那套时要同步这里。
 *
 * 三条与对话页一致的规矩：
 *   ① 底色用纸色 --bg-app，白只留给「卡」和「输入框」，卡片才立得起来
 *   ② 只有 3 档灰、5 档字号、3 档圆角、2 套阴影
 *   ③ 不用渐变（主按钮那 3% 明度差是唯一例外）
 */
.mp {
  --c-ink: #1c221e;
  --c-sub: #6b736d;
  --c-mute: #9aa19b;
  --c-line: rgba(28, 34, 30, 0.08);
  --c-line-2: rgba(28, 34, 30, 0.12);

  --c-brand: #4a6b50;
  --c-brand-soft: #edf1e8;
  --c-warn: #a9762c;
  --c-alert: #b4453f;

  --bg-app: #f7f6f1;
  --bg-card: #ffffff;

  --fs-xs: 11px;
  --fs-sm: 12.5px;
  --fs-base: 14px;
  --fs-lg: 17px;

  --r-sm: 8px;
  --r-md: 14px;

  --sp-el: 8px;
  --sp-card: 16px;
  --sp-block: 26px;

  --sh-card: 0 1px 2px rgba(28, 34, 30, 0.04), 0 12px 24px -12px rgba(28, 34, 30, 0.06);

  position: absolute;
  inset: 0;
  /* 要压过左上角那颗菜单按钮（z-index 10）和抽屉；建档是模态，不能底下还能点 */
  z-index: 30;
  display: flex;
  flex-direction: column;
  background: var(--bg-app);
  overflow-y: auto;
  /* 顶部 28 而不是 52：这一层已经压住左上角菜单按钮，不用再给它让位 */
  padding: 28px 16px 28px;
  color: var(--c-ink);
  font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'Microsoft YaHei', sans-serif;
  -webkit-font-smoothing: antialiased;
}

/* ---------- 标题区 ---------- */
.mp-hd {
  flex: none;
  margin-bottom: var(--sp-card);
}

/* 弹层标题不用 26 那档：那是给结论证型名留的。这里只比正文大一级 */
.mp-title {
  font-size: var(--fs-lg);
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: -0.01em;
  color: var(--c-ink);
}

.mp-desc {
  margin-top: 6px;
  font-size: var(--fs-sm);
  line-height: 1.7;
  color: var(--c-sub);
}

/* ---------- 问诊人列表：白卡浮在纸色上，不描边 ---------- */
.mp-list {
  flex: none;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.mp-row {
  display: flex;
  align-items: stretch;
  gap: 8px;
}

.mp-item {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px var(--sp-card);
  border-radius: var(--r-md);
  border: none;
  background: var(--bg-card);
  box-shadow: var(--sh-card);
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  transition: background 0.12s ease;
}

/* 每张档案右侧的「编辑」：点卡片是选人开始问诊，点这里才是改资料 */
.mp-edit {
  flex: none;
  width: 48px;
  border: 1px solid var(--c-line-2);
  border-radius: var(--r-md);
  background: var(--bg-card);
  box-shadow: var(--sh-card);
  color: var(--c-sub);
  font-family: inherit;
  font-size: var(--fs-sm);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.mp-edit:active {
  background: #f2f3ee;
}

.mp-item:active {
  background: #f2f3ee;
}

/*
 * 头像不做实心渐变圆：浅底 + 主色字，面积小、声音也小，
 * 一眼分得清男女（男绿女棕）但不会跟下面的主按钮抢注意力。
 */
.mp-avatar {
  flex: none;
  width: 38px;
  height: 38px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  font-size: var(--fs-base);
  font-weight: 600;
  background: var(--c-brand-soft);
  color: var(--c-brand);
}

.mp-avatar.f {
  background: #f2ece4;
  color: #8a6a4a;
}

.mp-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.mp-name {
  font-size: var(--fs-base);
  font-weight: 600;
  color: var(--c-ink);
}

/* 「资料不全」也走圆点 + 小字，跟结论页档位标签同一套记号 */
.mp-warn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-left: 8px;
  font-size: var(--fs-xs);
  font-weight: 400;
  color: var(--c-warn);
}

.mp-warn::before {
  content: '';
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: var(--c-warn);
}

.mp-sub {
  font-size: var(--fs-sm);
  color: var(--c-sub);
}

.mp-arrow {
  flex: none;
  font-size: var(--fs-lg);
  line-height: 1;
  color: var(--c-mute);
}

.mp-empty {
  padding: var(--sp-block) 6px;
  font-size: var(--fs-base);
  line-height: 1.8;
  color: var(--c-sub);
  text-align: center;
}

/* ---------- 次要操作：不喊，但要看得见能点 ---------- */
.mp-add {
  flex: none;
  margin-top: var(--sp-card);
  height: 44px;
  border-radius: var(--r-sm);
  border: 1px solid var(--c-line-2);
  background: transparent;
  font-family: inherit;
  font-size: var(--fs-base);
  color: var(--c-brand);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.mp-add-i {
  margin-right: 6px;
  font-size: var(--fs-lg);
  vertical-align: -1px;
}

.mp-back {
  flex: none;
  margin-top: 10px;
  height: 40px;
  border: none;
  background: none;
  font-family: inherit;
  font-size: var(--fs-sm);
  color: var(--c-mute);
  cursor: pointer;
}

.mp-back-a {
  padding: 0;
  margin-bottom: 12px;
  border: none;
  background: none;
  font-family: inherit;
  font-size: var(--fs-sm);
  color: var(--c-sub);
  cursor: pointer;
}

/* ---------- 表单 ---------- */
.mp-form {
  flex: none;
}

.mp-group {
  margin-bottom: var(--sp-card);
}

.mp-label {
  margin-bottom: var(--sp-el);
  font-size: var(--fs-sm);
  color: var(--c-sub);
}

/* 分组标题走 eyebrow：变小、变灰、字距拉开。加了字距，就不需要再加分隔线 */
.mp-sec {
  margin: var(--sp-block) 0 var(--sp-card);
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: 0.12em;
  color: var(--c-mute);
}

.mp-input {
  width: 100%;
  height: 44px;
  padding: 0 12px;
  border-radius: var(--r-sm);
  border: 1px solid var(--c-line-2);
  background: var(--bg-card);
  font-family: inherit;
  font-size: var(--fs-base);
  color: var(--c-ink);
  box-sizing: border-box;
  -webkit-appearance: none;
  appearance: none;
  transition: border-color 0.12s ease;
}

.mp-input::placeholder {
  color: var(--c-mute);
}

/* 日期框要用系统自带的滚轮，别被上面那句 appearance 抹掉 */
.mp-input[type='date'] {
  -webkit-appearance: auto;
  appearance: auto;
}

/* 聚焦只换描边色，不加底色、不加外发光 —— 页面上不该同时有两处「亮」 */
.mp-input:focus {
  outline: none;
  border-color: var(--c-brand);
}

/* 标签选择跟答题卡同一个观感：白底描边，选中＝浅绿底 + 主色描边 + 加粗 */
.mp-chips {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-el);
}

.mp-chip {
  height: 40px;
  padding: 0 16px;
  border-radius: var(--r-sm);
  border: 1px solid var(--c-line-2);
  background: var(--bg-card);
  font-family: inherit;
  font-size: var(--fs-base);
  color: var(--c-sub);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  transition: background 0.12s ease, border-color 0.12s ease, color 0.12s ease;
}

.mp-chip.on {
  border-color: var(--c-brand);
  background: #e3ebdf;
  color: var(--c-ink);
  font-weight: 600;
}

/*
 * 既往史用的窄版 chip：一屏里要放七八个选项，40px 高会翻三行，
 * 一屏放不下「疾病史」和「手术史」两项，患者会以为填完了。
 */
.mp-chip.sm {
  height: 32px;
  padding: 0 11px;
  font-size: var(--fs-sm);
}

/* 补充格紧跟在选项后面，留一点空隙但不单独占一个分组 */
.mp-other {
  margin-top: var(--sp-el);
  height: 40px;
  font-size: var(--fs-sm);
}

.mp-hint {
  margin-top: var(--sp-el);
  font-size: var(--fs-sm);
  color: var(--c-mute);
}

.mp-err {
  margin: 4px 0 10px;
  font-size: var(--fs-sm);
  line-height: 1.6;
  color: var(--c-alert);
}

/* ---------- 主按钮：全页唯一的渐变，明度差 3% ---------- */
.mp-save {
  flex: none;
  margin-top: 6px;
  height: 46px;
  border: none;
  border-radius: var(--r-sm);
  background: linear-gradient(180deg, #4f7155 0%, #4a6b50 100%);
  font-family: inherit;
  font-size: var(--fs-base);
  font-weight: 600;
  letter-spacing: 0.01em;
  color: #fff;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

/* 保存中禁用不给透明度：屏幕上最重的块不该指向一个无效操作 */
.mp-save:disabled {
  background: rgba(28, 34, 30, 0.06);
  color: var(--c-mute);
  cursor: default;
}

.mp-foot-note {
  margin-top: 12px;
  font-size: var(--fs-xs);
  line-height: 1.7;
  color: var(--c-mute);
  text-align: center;
}
</style>
