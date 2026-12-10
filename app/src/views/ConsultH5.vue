<template>
  <div class="h5" :class="{ 'scene-on': themed, 'vn-on': vnMode, 'vn-collapsed': vnCollapsedView }">
    <div class="h5-phone">
      <!-- 场景背景：只做氛围，不吃点击，不盖内容 -->
      <div
        v-if="themed"
        class="scene-bg"
        :class="['scene-' + scene.id, vnMode && !vnHasChar ? 'act-' + vnAction : '']"
        :style="{ backgroundImage: 'url(' + scene.bg + IMG_V + ')', transform: 'scale(' + sceneShot + ')' }"
        aria-hidden="true"
      >
        <div class="scene-layer"></div>
      </div>

      <!-- 场景选择：进来先挑一个身份场景，跳过就是原版现代诊室 -->
      <div v-if="scenePicking" class="scene-pick">
        <div class="sp-card">
          <div class="sp-head">今天想在哪里问诊？</div>
          <div class="sp-sub">只是换个说法和画面，问的问题和结论都一样</div>
          <div class="sp-list">
            <button
              v-for="s in SCENES"
              :key="s.id"
              class="sp-item"
              :class="'sp-' + s.id"
              @click="chooseScene(s)"
            >
              <span class="sp-mark">{{ s.mark }}</span>
              <span class="sp-txt">
                <span class="sp-name">{{ s.name }}</span>
                <span class="sp-desc">{{ s.desc }}</span>
              </span>
              <span class="sp-go">›</span>
            </button>
          </div>
          <button class="sp-skip" @click="chooseScene(null)">跳过，用原来的界面</button>
        </div>
      </div>

      <!-- 左上角常驻折叠菜单：新对话 / 我的记录 / 账号 -->
      <button
        class="menu-btn"
        :class="{ open: menuOpen }"
        aria-label="菜单"
        :aria-expanded="menuOpen"
        @click="menuOpen = !menuOpen"
      >
        <i></i><i></i><i></i>
      </button>

      <div v-if="menuOpen" class="menu-mask" @click="menuOpen = false"></div>

      <aside v-if="menuOpen" class="drawer">
        <button class="dw-item" @click="askRestart">
          <span class="dw-ico" aria-hidden="true">
            <svg viewBox="0 0 16 16" width="15" height="15">
              <path d="M12.8 8a4.8 4.8 0 1 1-1.4-3.4" fill="none" stroke="currentColor"
                    stroke-width="1.4" stroke-linecap="round" />
              <path d="M12.9 2.3V5h-2.7" fill="none" stroke="currentColor" stroke-width="1.4"
                    stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </span>
          <span class="dw-t">新对话</span>
        </button>

        <button class="dw-item" @click="switchScene">
          <span class="dw-ico" aria-hidden="true">
            <svg viewBox="0 0 16 16" width="15" height="15">
              <path d="M2.5 5.5h11M3.8 3.4h8.4a1 1 0 0 1 1 1v7.2a1 1 0 0 1-1 1H3.8a1 1 0 0 1-1-1V4.4a1 1 0 0 1 1-1Z" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linejoin="round" />
              <path d="M6.5 8h3M8 6.5v3" fill="none" stroke="currentColor" stroke-width="1.2" stroke-linecap="round" />
            </svg>
          </span>
          <span class="dw-t">换个场景</span>
        </button>

        <button class="dw-item" @click="goRecords">
          <span class="dw-ico" aria-hidden="true">
            <svg viewBox="0 0 16 16" width="15" height="15">
              <path d="M3 4.5h10M3 8h10M3 11.5h6" fill="none" stroke="currentColor"
                    stroke-width="1.4" stroke-linecap="round" />
            </svg>
          </span>
          <span class="dw-t">我的记录</span>
        </button>

        <div v-if="me" class="dw-acct">
          <div class="dw-k">账号</div>
          <div v-if="me.username || me.usernameMasked" class="dw-acct-row">
            <span class="dw-acct-name">{{ me.usernameMasked || maskName(me.username) }}</span>
            <button class="dw-acct-out" @click="signOut">退出</button>
          </div>
          <template v-else>
            <!-- 入口由后台开关控制，关掉时只留游客模式 -->
            <button v-if="loginOpen" class="dw-acct-in" @click="goLogin">登录保存记录</button>
            <div class="dw-acct-tip">
              {{ loginOpen ? '现在是游客，记录只存在这台设备上' : '记录只存在这台设备上，换设备就看不到了' }}
            </div>
          </template>
        </div>

        <div class="dw-foot">浅浅健康笔记 · 健康咨询</div>
      </aside>

      <!-- 重来是唯一会丢东西的操作，先问一句 -->
      <div v-if="restartAsk" class="restart-card">
        <div class="restart-t">重新开始？</div>
        <div class="restart-d">刚才说的会全部清掉，从第一句重新问。</div>
        <div class="restart-ops">
          <button class="sm ghost" @click="restartAsk = false">继续答</button>
          <button class="sm primary" @click="doRestart">重新开始</button>
        </div>
      </div>

      <!-- 正在给谁看。允许中途切换：最常见的错是「给妈妈问诊选成了本人」 -->
      <div class="whobar" :class="{ on: !!member }">
        <div v-if="member" class="who">
          <span class="who-t">正在为 <b>{{ member.name }}</b>（{{ member.relation }}）咨询</span>
          <button class="who-switch" aria-label="切换咨询人" title="切换咨询人" @click="picking = true">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"
                 stroke-linecap="round" stroke-linejoin="round">
              <path d="M4 8h13" />
              <path d="M14 5l3 3-3 3" />
              <path d="M20 16H7" />
              <path d="M10 13l-3 3 3 3" />
            </svg>
          </button>
        </div>
      </div>

      <div ref="scroller" class="chat" :class="{ 'vn-chat': vnMode }" @scroll="onChatScroll">
        <!-- 视觉小说舞台：立绘 + 逐字台词。动作标签和「你是XX」都去掉，画面更干净 -->
        <template v-if="vnMode">
          <div class="vn-stage" :class="{ 'vn-stage-flat': !vnHasChar }">
            <div class="vn-stage-top">
              <span class="vn-scene">{{ scene.name }}</span>
              <button class="vn-trace-btn" @click="traceOpen = !traceOpen">{{ traceOpen ? '收起' : '判断过程' }}</button>
            </div>
            <img v-if="vnHasChar" class="vn-char" :src="vnActionMeta.img" :key="vnAction" alt="太医" />
            <div v-if="traceOpen && trace.length" class="vn-trace">
              <div v-for="(t, i) in trace" :key="i">{{ t }}</div>
            </div>
          </div>
          <!--
            历史对话：放在台词框之前，时间序才是「早的在上、刚说的在下」。
            往下滑时舞台收起，露出来的就是这一串。
          -->
          <template v-for="(b, i) in historyTurns" :key="'vn' + i">
            <div v-if="b.role === 'patient'" class="row right">
              <div class="bubble me">
                <span v-if="themed" class="role-tag">{{ myRole }}</span>
                {{ b.text }}
              </div>
            </div>
            <div v-else class="row left">
              <div class="bubble doc">
                <span v-if="themed" class="role-tag">{{ doctorRole }}</span>
                {{ b.text }}
              </div>
            </div>
          </template>
          <!-- 等模型时必须有反馈：一轮要串行调四次模型，十几秒没动静会被当成卡死 -->
          <div v-if="loading" class="vn-line">
            <span class="vn-who">{{ doctorRole }}</span>
            <span class="vn-text">正在斟酌<span class="vn-dots"><i></i><i></i><i></i></span></span>
          </div>
          <div v-else class="vn-line" @click="skipType">
            <span class="vn-who">{{ doctorRole }}</span>
            <span class="vn-text">{{ typed }}<span v-if="!typingDone" class="vn-caret"></span></span>
            <span v-if="!typingDone" class="vn-skip">▸</span>
          </div>
        </template>

        <div v-else-if="themed" class="scene-banner">
          <span class="sb-title">{{ scene.name }}</span>
          <span class="sb-dot">·</span>
          <span class="sb-role">你是{{ myRole }}，{{ doctorRole }}为你问诊</span>
        </div>
        <div v-if="!vnMode" class="row left">
          <div class="bubble doc">
            <span v-if="themed" class="role-tag">{{ doctorRole }}</span>
            {{ greetingText }}
          </div>
        </div>

        <!-- 链路留痕：游戏模式用舞台里的「判断过程」，这里不再重复渲染一套 -->
        <div v-if="!vnMode && trace.length" class="trace">
          <button class="trace-btn" :class="{ on: traceOpen }" @click="traceOpen = !traceOpen">
            <span class="trace-ico"></span>
            <span>{{ traceOpen ? '收起这一轮的判断过程' : '看看这次是怎么判断的' }}</span>
            <span class="trace-n">{{ trace.length }} 条</span>
          </button>
          <div v-if="traceOpen" class="trace-body">
            <div v-for="(t, i) in trace" :key="i" class="trace-row">
              <div class="t-detail">{{ t }}</div>
            </div>
          </div>
        </div>

        <!--
          普通模式的历史气泡流。游戏模式下这套由上面 vnMode 块里的那份负责（含时间序），
          这里必须排除，否则同一批消息会渲染两次。
        -->
        <template v-if="!vnMode">
          <template v-for="(b, i) in shownTurns" :key="i">
            <div v-if="b.role === 'patient'" class="row right">
              <div class="bubble me">
                <span v-if="themed" class="role-tag">{{ myRole }}</span>
                {{ b.text }}
              </div>
            </div>
            <div v-else class="row left">
              <div class="bubble doc">
                <span v-if="themed" class="role-tag">{{ doctorRole }}</span>
                {{ b.text }}
              </div>
            </div>
          </template>
        </template>

        <div v-if="loading && !vnMode" class="row left">
          <div class="bubble doc dots"><i></i><i></i><i></i></div>
        </div>

        <!--
          答题卡：一屏一个问题。
          层一（分病）单选 —— 两条互斥的说法挑一条；
          层二（辨证型）多选 —— 每条只写一个表现，勾自己有的，没勾的才当「没有」。
          多选这件事必须在界面上说清楚：患者不知道「没勾等于否认」，就会漏勾。
        -->
        <div v-if="ask && !result && ask.options.length" class="ask" :class="{ 'vn-ask': vnMode }">
          <div v-if="ask.multi" class="ask-hint">下面这些，符合您的都勾上；没有的就不用勾</div>
          <div class="opts">
            <button
              v-for="o in ask.options"
              :key="o.key"
              class="opt chip"
              :class="{ on: isPicked(o), dim: o.none || o.unknown, tick: ask.multi && !o.none && !o.unknown }"
              :disabled="loading"
              @click="tapOption(o)"
            >
              <span v-if="ask.multi && !o.none && !o.unknown" class="opt-box" aria-hidden="true"></span>
              <span class="opt-main">{{ o.text }}</span>
            </button>
          </div>
          <div class="ops-foot">
            <button class="primary" :disabled="loading || !canSubmit" @click="submitPick">
              {{ submitLabel }}
            </button>
          </div>
          <!-- 选项之外再留一个口子：患者的话常常不在那几条里 -->
          <div class="inputbar inline">
            <input
              v-model="pickText"
              class="input"
              placeholder="选项里没有？也可以自己说一句"
              :disabled="loading"
              @keyup.enter="submitText"
            />
            <button class="send" :disabled="loading || !pickText.trim()" @click="submitText">说这句</button>
          </div>
        </div>

        <!--
          结论卡片。服务端把话分好了块（凭什么 / 有没有另一种 / 怎么调 / 何时就医），
          这里只按块排版：小标题降级、条目逐行。
          整段 text 只在没有 blocks 时兜底（旧记录、旧后端）。
        -->
        <div v-if="result" class="card" :class="{ 'vn-card': themed }">
          <div class="card-head">
            <span class="card-title">{{ resultTitle }}</span>
          </div>
          <div v-if="resultSub" class="card-sub">属于{{ resultSub }}</div>

          <template v-if="result.blocks && result.blocks.length">
            <div v-for="(b, i) in result.blocks" :key="i" class="sec" :class="'blk-' + b.kind">
              <div v-if="b.label" class="sec-label">{{ b.label }}</div>
              <ul v-if="b.items && b.items.length" class="blist" :class="{ ordered: b.ordered }">
                <li v-for="(it, j) in b.items" :key="j">{{ it }}</li>
              </ul>
              <div v-else class="sec-text">{{ b.text }}</div>
            </div>
          </template>
          <div v-else class="sec">
            <div class="sec-text speech">{{ result.text }}</div>
          </div>

          <div v-if="result.disclaimer" class="disc">{{ result.disclaimer }}</div>
          <button class="again" @click="reset">重新问一次</button>
        </div>

        <div v-if="err" class="row left">
          <div class="bubble doc err">{{ err }}</div>
        </div>
      </div>

      <div class="foot">
        <!--
          没有选项可勾的屏（第一句「您哪方面不舒服」、以及没听清时的追问答）
          用底部这个输入框：那里就一句话，没必要再摆一张空卡片。
        -->
        <div v-if="needFreeInput" class="inputbar">
          <input
            v-model="text"
            class="input"
            placeholder="说说哪里不舒服..."
            :disabled="loading"
            @keyup.enter="send"
          />
          <button class="send" :disabled="loading || !text.trim()" @click="send">发送</button>
        </div>
        <div v-else class="done-tip">{{ result ? '本次咨询结束' : footTip }}</div>
      </div>
    </div>

    <!-- 选人 / 建档盖在最上层：没选人之前不该看见聊天框 -->
    <MemberPicker
      v-if="picking && userId"
      :user-id="userId"
      :closable="!!member"
      @picked="onPicked"
      @close="picking = false"
    />
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { authApi, configApi, flowApi, patientApi } from '../api/request'
import MemberPicker from '../components/MemberPicker.vue'

/**
 * 医生在这页里叫什么。
 *
 * 名字故意保留「AI」两个字 —— 这页不做「假装是真人医生」的事。
 */
const DOCTOR_NAME = 'AI 浅浅'

/*
 * 场景皮肤：只换显示层（称呼 / 气泡标签 / 背景 / 开场白），
 * 问句、选项、结论这些医学内容一个字都不动 —— 全由后端快照原样渲染。
 * roles 六档：成年男女 / 老年男女 / 儿童男女，身份从问诊人档案自动推。
 */
const SCENES = [
  {
    id: 'palace', name: '帝王寝宫', sub: '太医隔帘诊病', mark: '宫', bg: '/scenes/palace.webp',
    desc: '纱帘低垂，太医隔着帘子问诊',
    doctor: '太医',
    roles: { man: '陛下', woman: '娘娘', elderMan: '太上皇', elderWoman: '太后', childMan: '小皇子', childWoman: '公主' },
    greeting: '微臣太医，隔着帘子为您请脉。您今日哪里不适，但说无妨。'
  },
  {
    id: 'teahouse', name: '江南茶馆', sub: '郎中坐堂问诊', mark: '茶', bg: '/scenes/teahouse.webp',
    desc: '茶香袅袅，郎中在桌旁听你说',
    doctor: '郎中',
    roles: { man: '客官', woman: '姑娘', elderMan: '老丈', elderWoman: '老妈妈', childMan: '小少爷', childWoman: '小姑娘' },
    greeting: '在下是个郎中，正好坐堂。看你气色有些不同，哪里不舒服，慢慢说。'
  },
  {
    id: 'hermit', name: '山野草庐', sub: '隐医静听问诊', mark: '庐', bg: '/scenes/hermit.webp',
    desc: '竹影清风，隐医在草庐里等你',
    doctor: '隐医',
    roles: { man: '施主', woman: '女施主', elderMan: '老施主', elderWoman: '老施主', childMan: '小施主', childWoman: '小施主' },
    greeting: '山野之人，略通医理。你面色有些异样，坐下慢慢讲，我听着。'
  },
  {
    id: 'modern', name: '现代诊室', sub: '原版界面', mark: '诊',
    desc: '熟悉的界面，直接开始',
    doctor: DOCTOR_NAME,
    roles: { man: '', woman: '', elderMan: '', elderWoman: '', childMan: '', childWoman: '' },
    greeting: `你好，我是 ${DOCTOR_NAME}。今天有哪里不舒服，跟我说说，我帮你看看是什么情况。`
  }
]

const scene = ref(null)
const scenePicking = ref(false)
const SCENE_KEY = 'ai_inquiry_scene'

function readScene() {
  try {
    const id = localStorage.getItem(SCENE_KEY)
    return SCENES.find((s) => s.id === id) || null
  } catch (e) {
    return null
  }
}

function rememberScene(s) {
  try {
    if (s) localStorage.setItem(SCENE_KEY, s.id)
    else localStorage.removeItem(SCENE_KEY)
  } catch (e) {
    // 无痕模式存不了：这次照常用，下次再选一次
  }
}

function chooseScene(s) {
  scene.value = s
  rememberScene(s)
  scenePicking.value = false
}

function switchScene() {
  menuOpen.value = false
  scenePicking.value = true
}

/** 从档案推身份：先看年龄分老/少，再看性别。没选人按成年男处理。 */
const roleKey = computed(() => {
  const m = member.value
  const age = m && m.age != null ? Number(m.age) : null
  /*
   * gender 后端是 Integer（2 = 女），但成员有时是从 localStorage 缓存读回来的，
   * 经过 JSON 往返可能变成字符串 "2"，严格比较会漏判，结果女性患者被叫成「陛下」。
   * 这里把数字、字符串、中文三种形态都认一遍。
   */
  const g = m ? m.gender : null
  const female = g === 2 || g === '2' || g === '女' || !!(m && m.genderText === '女')
  if (age != null && age < 14) return female ? 'childWoman' : 'childMan'
  if (age != null && age >= 60) return female ? 'elderWoman' : 'elderMan'
  return female ? 'woman' : 'man'
})

const myRole = computed(() => (scene.value ? scene.value.roles[roleKey.value] : ''))
const doctorRole = computed(() => (scene.value ? scene.value.doctor : DOCTOR_NAME))
const themed = computed(() => !!scene.value && scene.value.id !== 'modern')
const greetingText = computed(() => (scene.value ? scene.value.greeting : SCENES[3].greeting))

/*
 * 游戏化：寝宫、茶馆、草庐三个古风场景都用视觉小说。
 * 区别在人物怎么来 ——
 *   寝宫：背景是空镜，人物靠立绘（五张动作图）叠上去；
 *   茶馆 / 草庐：背景图本身就画着郎中 / 隐医，再叠立绘会出现两个郎中，
 *   所以这两处不叠立绘，改用背景缓慢推拉代替「动作」，观感一样是分镜在动。
 * 动作一律由本地阶段推导，不看模型输出 —— 医学判断不交给显示层。
 *   greet 拱手（开场）/ nod 点头（患者刚说完）/ think 沉思（出题屏）/ write 提笔（出结论）
 */
const VN_SCENES = ['palace', 'teahouse', 'hermit']
const vnMode = computed(() => !!scene.value && VN_SCENES.includes(scene.value.id))
/** 只有寝宫有独立立绘；茶馆草庐的人物画在背景里 */
const vnHasChar = computed(() => !!scene.value && scene.value.id === 'palace')
/*
 * 图片 URL 带版本号：nginx 对静态图设了长期缓存，
 * 换图后不加版本号，浏览器只会拿旧的白底图。
 */
const IMG_V = '?v=2'
const ACTIONS = {
  greet: { img: '/scenes/characters/palace/greet.webp' + IMG_V, label: '拱手见礼' },
  nod: { img: '/scenes/characters/palace/nod.webp' + IMG_V, label: '颔首记下' },
  think: { img: '/scenes/characters/palace/think.webp' + IMG_V, label: '沉吟思忖' },
  write: { img: '/scenes/characters/palace/write.webp' + IMG_V, label: '提笔书方' }
}
const vnAction = ref('greet')
const vnActionMeta = computed(() => ACTIONS[vnAction.value] || ACTIONS.greet)
/** 场景不推拉，固定一档景别（2026-12-10 起去掉动作切换） */
const sceneShot = computed(() => 1)

/** 台词逐字打出：当前这一屏医生说的最后一句，没有就用开场白 */
const vnLine = computed(() => {
  // 出结论时后端把整段结论也写进了话流；卡片已全文铺开，台词框只留一句收尾，别再念一遍
  if (result.value) return '脉案写好了，请过目。'
  const list = turns.value
  for (let i = list.length - 1; i >= 0; i--) {
    if (list[i].role === 'doctor') return String(list[i].text || '')
  }
  return greetingText.value
})
const typed = ref('')
const typingDone = ref(true)
let typeTimer = null

function runType(text) {
  clearInterval(typeTimer)
  typed.value = ''
  typingDone.value = false
  let i = 0
  // 长句快一点，短句慢一点；总时长控制在 1.2 秒内
  const step = Math.max(12, Math.min(38, 1200 / Math.max(1, text.length)))
  typeTimer = setInterval(() => {
    i += 1
    typed.value = text.slice(0, i)
    if (i >= text.length) {
      clearInterval(typeTimer)
      typingDone.value = true
    }
  }, step)
}

function skipType() {
  clearInterval(typeTimer)
  typed.value = vnLine.value
  typingDone.value = true
}

onBeforeUnmount(() => clearInterval(typeTimer))

const scroller = ref(null)
const text = ref('')
const sessionId = ref('')
const turns = ref([])
const ask = ref(null)
const result = ref(null)
const trace = ref([])
const stage = ref('')
const menuOpen = ref(false)
const traceOpen = ref(false)
/**
 * 往下滑就把舞台收起来 —— 舞台占 43vh，滑着看内容时全被画面挡着。
 * 收起后只留一条 34px 的顶栏（「判断过程」按钮还在），滚回顶部再展开。
 * 阈值给两档（32px 收、6px 展）是为了防抖：
 * 单档会在临界点反复横跳，收起来高度一变 scrollTop 又掉回去，画面一直闪。
 */
const vnScrolled = ref(false)
const vnCollapsedView = computed(() => vnMode.value && vnScrolled.value)

/*
 * 收起来后内容变短，浏览器会把 scrollTop 夹到 0，立刻又满足「回到顶部」的展开条件，
 * 于是反复收起展开、画面一直闪。加一段 450ms 静默期挡掉这个回弹。
 */
let collapseLock = 0

function onChatScroll() {
  if (!vnMode.value) return
  const now = Date.now()
  if (now < collapseLock) return
  const top = scroller.value ? scroller.value.scrollTop : 0
  if (top > 32 && !vnScrolled.value) {
    vnScrolled.value = true
    collapseLock = now + 450
  } else if (top < 6 && vnScrolled.value) {
    vnScrolled.value = false
    collapseLock = now + 100
  }
}
const loading = ref(false)
const err = ref('')
/** 单选卡选中的那一条 */
const pick = ref('')
/** 多选卡勾中的几条。层二（辨证型）用这个 */
const picks = ref([])
/** 选项之外自己打的那句话 */
const pickText = ref('')

/** 这一条现在是不是「选中」状态：多选看集合，单选看单值 */
function isPicked(o) {
  return ask.value && ask.value.multi ? picks.value.includes(o.key) : pick.value === o.key
}

/**
 * 点一条选项。
 * 「这些都不像 / 说不好」是结论性的表态，点完直接提交 —— 不存在「再勾一条」的情况；
 * 其余的多选是勾 / 取消勾，等患者按确认，因为漏勾会被当成「没有」。
 */
function tapOption(o) {
  if (loading.value || !ask.value) return
  if (o.none || o.unknown) {
    pick.value = o.key
    picks.value = [o.key]
    submitPick()
    return
  }
  if (ask.value.multi) {
    const i = picks.value.indexOf(o.key)
    if (i >= 0) {
      picks.value.splice(i, 1)
    } else {
      picks.value.push(o.key)
    }
    return
  }
  pick.value = o.key
}

const canSubmit = computed(() => {
  if (!ask.value) return false
  return ask.value.multi ? picks.value.length > 0 : !!pick.value
})

const submitLabel = computed(() => {
  if (!ask.value || !ask.value.multi) return '确认选好了'
  const n = picks.value.length
  return n ? `确认选好了 · ${n} 条` : '确认选好了'
})

/** 底部那行小提示：告诉患者这一屏该怎么答，别让他猜 */
const footTip = computed(() => {
  if (!ask.value) return ''
  return ask.value.multi ? '勾上符合您的，没有就不用勾' : '选一个最像的，或者自己说一句'
})

/** 这一屏没有选项可勾（只问了一句话），用底部输入框直接作答 */
const needFreeInput = computed(() => !result.value && (!ask.value || !ask.value.options.length))

/*
 * 这次给谁看。
 * 账号只用来认「档案归谁」，进来必须先选人 —— 中医要看性别年龄。
 */
const userId = ref(null)
const member = ref(null)
const picking = ref(false)

const me = ref(null)
const deviceKey = ref('')

/**
 * 登录入口开不开，由后台「系统配置 → 患者端登录入口」控制。
 *
 * 默认 true：读不到配置时按「有入口」走，宁可多显示一个按钮，
 * 也别让一台网络差的手机变成永远登不进去。要关掉必须在后台显式填 0。
 */
const loginOpen = ref(true)

const ME_KEY = 'ai_inquiry_me'

async function loadSwitches() {
  try {
    const map = await configApi.switches()
    if (map && Object.prototype.hasOwnProperty.call(map, 'h5_login_enabled')) {
      loginOpen.value = String(map.h5_login_enabled) !== '0'
    }
  } catch (e) {
    // 取不到就保持默认，不打扰患者
  }
}

function goLogin() {
  window.location.hash = '#login'
}

function goRecords() {
  menuOpen.value = false
  window.location.hash = '#records'
}

function maskName(n) {
  if (!n) return ''
  const v = String(n).trim()
  const len = v.length
  if (len === 1) return '*'
  if (len === 2) return v[0] + '*'
  if (len <= 4) return v[0] + '***'
  if (len === 11 && /^\d+$/.test(v)) return v.slice(0, 3) + '****' + v.slice(7)
  if (len <= 6) return v[0] + '***' + v[len - 1]
  return v.slice(0, 2) + '****' + v.slice(-2)
}

function readAccount() {
  try {
    const raw = localStorage.getItem(ME_KEY)
    return raw ? JSON.parse(raw) : null
  } catch (e) {
    return null
  }
}

function writeAccount(v) {
  try {
    if (v) localStorage.setItem(ME_KEY, JSON.stringify(v))
    else localStorage.removeItem(ME_KEY)
  } catch (e) {
    // 无痕模式存不了：这次登录照常生效，只是下次要重新登
  }
}

function deviceId() {
  const key = 'ai_inquiry_device'
  let id = localStorage.getItem(key)
  if (!id) {
    id = 'd_' + Math.random().toString(36).slice(2) + Date.now().toString(36)
    localStorage.setItem(key, id)
  }
  return id
}

/*
 * 会话号存本地：切微信回消息、接个电话、手滑下拉刷新，回来都还能接上刚才那一屏。
 * 只存会话号，不存对话内容 —— 对话一律以后端为准。
 */
const SID_KEY = 'ai_inquiry_sid'

function sidKey() {
  return userId.value ? `${SID_KEY}_${userId.value}` : ''
}

function rememberSession(id) {
  const k = sidKey()
  if (!k) return
  try {
    if (id) localStorage.setItem(k, id)
    else localStorage.removeItem(k)
  } catch (e) {
    // 存不了就算了，不影响这次正常问诊
  }
}

function readSession() {
  const k = sidKey()
  if (!k) return ''
  try {
    return localStorage.getItem(k) || ''
  } catch (e) {
    return ''
  }
}

function forgetSession() {
  rememberSession('')
}

/*
 * 选过的问诊人也存：去一趟「我的记录」再回来，页面重新挂载，member 不能丢。
 */
const MEMBER_KEY = 'ai_inquiry_member'

function memberKey() {
  return userId.value ? `${MEMBER_KEY}_${userId.value}` : ''
}

function rememberMember(m) {
  const k = memberKey()
  if (!k) return
  try {
    if (m) {
      localStorage.setItem(k, JSON.stringify({ id: m.id, name: m.name, relation: m.relation }))
    } else {
      localStorage.removeItem(k)
    }
  } catch (e) {
    // 存不了就下次再选，不影响这次问诊
  }
}

function readMember() {
  const k = memberKey()
  if (!k) return null
  try {
    const raw = localStorage.getItem(k)
    return raw ? JSON.parse(raw) : null
  } catch (e) {
    return null
  }
}

/** 结论标题：患者向名称优先，翻不出来（肝阳上亢这类）就退回教材名 */
const resultTitle = computed(() => {
  if (!result.value) return ''
  return result.value.patientName || result.value.syndrome || '暂时判断不出'
})

/**
 * 结论副标题：证型名里没写病名时补一句「属于 XX」。
 * 「气虚感冒」已经含「感冒」，再补一遍等于把标题念两次，所以包含就跳过。
 */
const resultSub = computed(() => {
  const r = result.value
  if (!r || !r.disease) return ''
  const t = r.patientName || r.syndrome || ''
  return t.includes(r.disease) ? '' : `「${r.disease}」`
})

/**
 * 医生说的话一律走气泡，答卡只放选项 —— 所以问句不再需要去重。
 * 唯一的例外是结论：后端把整段结论同时写进了 turns 和 result，
 * 卡片里已经整段铺开，气泡那条就别再念一遍。
 */
const shownTurns = computed(() => {
  const list = turns.value
  if (!list.length) return list
  const last = list[list.length - 1]
  if (last.role !== 'doctor' || !result.value) return list
  const flat = (s) => String(s || '').replace(/\s+/g, '')
  return flat(last.text) === flat(result.value.text) ? list.slice(0, -1) : list
})

/**
 * 游戏模式下最新一句由台词框承载，历史流里去掉它，否则同一句话会上下出现两次。
 * 患者那句不跳过，它是这一轮的提问，台词框里没有。
 */
const historyTurns = computed(() => {
  const list = shownTurns.value
  if (!vnMode.value || !list.length) return list
  const last = list[list.length - 1]
  return last.role === 'doctor' ? list.slice(0, -1) : list
})

/** 用后端快照重建这一屏。前端不攒状态，拿什么画什么 */
function apply(vo) {
  sessionId.value = vo.sessionId || sessionId.value
  turns.value = vo.turns || []
  ask.value = vo.ask || null
  result.value = vo.result || null
  trace.value = vo.trace || []
  stage.value = vo.stage || ''
  pick.value = ''
  picks.value = []
  pickText.value = ''
}

function scrollBottom() {
  nextTick(() => {
    const el = scroller.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

watch([turns, ask, loading, result], scrollBottom)
watch(shownTurns, () => nextTick(scrollBottom))

async function send() {
  const t = text.value.trim()
  if (!t || loading.value) return
  err.value = ''
  loading.value = true
  text.value = ''
  try {
    // 会话已经开着、只是当前这屏没有选项（问「哪方面不舒服」、或者没听清时的追问）：
    // 这句是在答这一屏，不能走 start —— 那等于把前面问过的东西全丢了重开。
    if (sessionId.value && ask.value) {
      apply(await flowApi.answer(sessionId.value, { text: t }))
      return
    }
    const vo = await flowApi.start({ text: t, memberId: member.value?.id })
    apply(vo)
    // 记下这次会话号，患者切走再回来能接上
    rememberSession(vo.sessionId)
    // 第一句已经说出口，这时候再问「这次给谁看」，比一进门就拦着填表自然
    if (!member.value) {
      picking.value = true
    }
  } catch (e) {
    err.value = e.message
    text.value = t
  } finally {
    loading.value = false
  }
}

/** 点了选项再确认：不点一下就直接提交，误触会把结论带偏 */
async function submitPick() {
  if (!canSubmit.value || loading.value) return
  err.value = ''
  loading.value = true
  try {
    // 多选传集合、单选传单值：后端两种都认，但语义不能混
    const body = ask.value && ask.value.multi ? { picks: [...picks.value] } : { pick: pick.value }
    apply(await flowApi.answer(sessionId.value, body))
  } catch (e) {
    err.value = e.message
  } finally {
    loading.value = false
  }
}

/** 不点选项，自己说一句：服务端会把这句归到某一条选项上 */
async function submitText() {
  const t = pickText.value.trim()
  if (!t || loading.value) return
  err.value = ''
  loading.value = true
  try {
    apply(await flowApi.answer(sessionId.value, { text: t }))
  } catch (e) {
    err.value = e.message
  } finally {
    loading.value = false
  }
}

const restartAsk = ref(false)

function askRestart() {
  menuOpen.value = false
  restartAsk.value = true
}

function doRestart() {
  restartAsk.value = false
  menuOpen.value = false
  reset()
}

async function reset() {
  if (sessionId.value) {
    flowApi.drop(sessionId.value).catch(() => {})
  }
  sessionId.value = ''
  forgetSession()
  turns.value = []
  ask.value = null
  result.value = null
  trace.value = []
  stage.value = ''
  err.value = ''
  text.value = ''
  pick.value = ''
  picks.value = []
  pickText.value = ''
  restartAsk.value = false
  menuOpen.value = false
  traceOpen.value = false
}

/**
 * 进来只认人，不拦着建档。
 * 建档放到患者说完第一句之后（见 send），他已经在说话了，这时候再问「给谁看」才顺。
 */
async function boot() {
  try {
    deviceKey.value = deviceId()
    const saved = readAccount()
    if (saved && saved.token && saved.userId) {
      me.value = saved
      userId.value = saved.userId
      return
    }
    // 没登录就直接给一个游客身份：点开就能用，不拿注册拦人
    const u = await patientApi.login({ deviceId: deviceKey.value })
    me.value = {
      userId: u.userId,
      usernameMasked: u.usernameMasked || '',
      token: u.token
    }
    userId.value = u.userId
    writeAccount(me.value)
  } catch (e) {
    err.value = e.message
  }
}

/** 登录页那边登录成功后写一句提示留在这儿，进来时补说一句 */
function flushLoginTip() {
  let tip = ''
  try {
    tip = localStorage.getItem('ai_inquiry_login_tip') || ''
    localStorage.removeItem('ai_inquiry_login_tip')
  } catch (e) {
    return
  }
  if (tip) ElMessage.success(tip)
}

/** 退出登录：清服务端令牌，然后换一个设备号 */
async function signOut() {
  const token = me.value && me.value.token
  try {
    if (token) await authApi.logout(token)
  } catch (e) {
    // 服务端清不掉也照样本地退出，不能把人卡在这儿
  }
  writeAccount(null)
  try {
    localStorage.setItem('ai_inquiry_device', 'd_' + Math.random().toString(36).slice(2) + Date.now().toString(36))
  } catch (e) {
    // 存不了就沿用旧设备号，属可接受的降级
  }
  window.location.reload()
}

/**
 * 接着上次那一屏看。
 * 后端重启过、闲置被清扫、患者点过「重来」，都会拿不到 —— 静默当新的一次，不弹报错。
 */
async function resume() {
  const sid = readSession()
  if (!sid || sessionId.value) return
  try {
    apply(await flowApi.get(sid))
  } catch (e) {
    forgetSession()
  }
}

/** 选完问诊人：还没开口就直接用；已经开了会话就把档案补进去 */
async function onPicked(m) {
  const switching = !!member.value && !!sessionId.value
  member.value = m
  rememberMember(m)
  picking.value = false
  if (sessionId.value) {
    try {
      apply(await flowApi.bindMember(sessionId.value, m.id))
      if (switching) {
        ElMessage.success(`已改为给「${m.name}」问诊，刚才答过的不重来，都记在这一份里`)
      }
    } catch (e) {
      err.value = e.message
    }
  }
  nextTick(scrollBottom)
}

/*
 * 这几个 watch 必须放在所有 ref 定义之后 —— Vue 的 watch 会立刻读一次值，
 * 放在 ask / turns 声明前面会踩暂时性死区，整页白屏（踩过一次）。
 */
/*
 * 动作不再随阶段切换 —— 立绘固定拱手。用户 2026-12-10 明确要求
 * 「这几个场景不要动图了」，所以这里不根据 ask / loading / result 改 vnAction。
 */

watch(vnLine, (t) => {
  if (vnMode.value) runType(String(t || ''))
})

watch(vnMode, (on) => {
  if (on) {
    vnAction.value = turns.value.length ? 'nod' : 'greet'
    runType(vnLine.value)
  }
})

onMounted(async () => {
  scrollBottom()
  // 场景是纯显示层，先读出来；没选过就弹一次 chooser（跳过即原版）
  const savedScene = readScene()
  if (savedScene) {
    scene.value = savedScene
  } else {
    scenePicking.value = true
  }
  // 先认人再认会话：会话号是按账号存的，userId 没拿到就读不到
  await boot()
  flushLoginTip()
  loadSwitches()
  member.value = member.value || readMember()
  await resume()
})
</script>

<style scoped>
/*
 * 克制极简 · 患者端
 *
 * 四条原则共同指向一句话：安静地把病情说清楚，不吓人，也不敷衍。
 *
 * 全页只允许一个主色（墨绿 #4a6b50）+ 一个点睛色（琥珀，只给红旗，小面积）。
 * 层级靠三件事做，不靠加色相、不靠渐变、不靠阴影堆叠：
 *   ① 明度 —— 文字只有 3 档灰（主文 / 次文 / 弱文）
 *   ② 字号 —— 5 档且跳跃，结论标题 ÷ 正文 = 26 / 14 ≈ 1.86
 *   ③ 留白 —— 区块 26 > 卡内 16 > 元素 8，三层递减
 * 圆角只有 3 档（8 控件 / 14 卡片气泡 / 20 抽屉弹层），阴影只有 2 套（卡 / 浮层）。
 * 渐变只给主按钮一处，明度差 3%。
 */
.h5 {
  --c-ink: #1c221e;
  --c-sub: #6b736d;
  --c-mute: #9aa19b;
  --c-line: rgba(28, 34, 30, 0.08);
  --c-line-2: rgba(28, 34, 30, 0.12);

  --c-brand: #4a6b50;
  --c-brand-soft: #edf1e8;
  --c-warn: #a9762c;
  --c-alert: #b4453f;
  --c-ok: #547a4e;

  --bg-page: #e7e9e4;
  /*
   * 对话区不能用纯白：结论卡是白的，两边都是白，卡就"没有边"了 ——
   * 这一页的纵深全靠"白卡浮在纸色上"，底色必须比卡低一档。
   * #f7f6f1 在手机上仍然读作白，但足以让白卡立住，不用再加边框。
   */
  --bg-app: #f7f6f1;
  --bg-card: #ffffff;

  --fs-xs: 11px;
  --fs-sm: 12.5px;
  --fs-base: 14px;
  --fs-lg: 17px;
  --fs-hero: 26px;

  --r-sm: 8px;
  --r-md: 14px;
  --r-lg: 20px;

  --sp-el: 8px;
  --sp-card: 16px;
  --sp-block: 26px;

  /* 近层 4% / 远层 6%，双层，扩散靠半径不靠不透明度 */
  --sh-card: 0 1px 2px rgba(28, 34, 30, 0.04), 0 12px 24px -12px rgba(28, 34, 30, 0.06);
  --sh-float: 0 2px 6px rgba(28, 34, 30, 0.06), 0 24px 48px -20px rgba(28, 34, 30, 0.18);

  min-height: 100vh;
  background: var(--bg-page);
  display: flex;
  justify-content: center;
  color: var(--c-ink);
  font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'Microsoft YaHei', sans-serif;
  -webkit-font-smoothing: antialiased;
}

/*
 * 手机容器不再描左右边框：外层背景已经是暖灰，边界靠明度差自己出来，
 * 再加两条线就是多余的装饰。
 */
.h5-phone {
  width: 100%;
  max-width: 480px;
  height: 100vh;
  background: var(--bg-app);
  display: flex;
  flex-direction: column;
  position: relative;
}

/*
 * 只有正文两块要抬到背景层之上。
 * 别写成「所有直接子元素 relative」—— 那会把左上角按钮和浮层的 absolute 一起覆盖掉。
 */
.h5-phone > .chat,
.h5-phone > .foot {
  position: relative;
  z-index: 1;
}

/* ---------- 顶栏：正在为谁问诊 ---------- */
.whobar {
  position: relative;
  flex: none;
  z-index: 2;
  display: flex;
  align-items: center;
  min-height: 56px;
  /*
   * 左边 56px 是横着躲开左上角那枚菜单按钮 —— 这一行必须和按钮同高，
   * 别再往上加内边距：试过一次，多出来的一整行空白比「挤」更难解释。
   */
  padding: 10px 16px 10px 56px;
  background: var(--bg-card);
}

/* 没选人时它只是一段留白，不画线：第一屏应该是一整片干净的白 */
.whobar.on {
  border-bottom: 1px solid var(--c-line);
}

.who {
  display: flex;
  align-items: center;
  /* 2px 只是贴着名字，不留空档：图标是这句话的附属动作，不是旁边另一个按钮 */
  gap: 2px;
  flex: 1;
  min-width: 0;
  font-size: var(--fs-sm);
  color: var(--c-sub);
  animation: whoIn 0.18s ease-out both;
}

@keyframes whoIn {
  from {
    opacity: 0;
    transform: translateY(-3px);
  }
}

/* 姓名长了就自己省略，不能把「切换」挤出屏幕 */
.who-t {
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.who b {
  color: var(--c-ink);
  font-weight: 600;
}

/* 切换：名字后面一枚线稿图标，紧跟着名字走，不占右侧空间 */
.who-switch {
  flex: none;
  width: 24px;
  height: 24px;
  padding: 0;
  border: none;
  border-radius: 50%;
  background: none;
  color: var(--c-sub);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.who-switch svg {
  width: 14px;
  height: 14px;
}

/* 点按反馈用底色，不用缩放：这一行本来就小，动一下字号会抖 */
.who-switch:active {
  background: var(--c-brand-soft);
  color: var(--c-brand);
}

/* ---------- 对话区 ---------- */
.chat {
  flex: 1;
  overflow-y: auto;
  padding: 20px 16px 8px;
  background: var(--bg-app);
}

.row {
  display: flex;
  align-items: flex-start;
  margin-bottom: 14px;
}

.row.right {
  justify-content: flex-end;
}

/*
 * 两边同一套气泡：同样的圆角、内边距、字号，只反转发色。
 * 不再做「进话尖角」—— 尖角是模仿聊天软件，靠颜色和左右已经能分出谁说的，
 * 多一个尖角只是多一处细节噪音。
 */
.bubble {
  max-width: 84%;
  padding: 12px 15px;
  border-radius: var(--r-md);
  font-size: var(--fs-base);
  line-height: 1.7;
  word-break: break-word;
  position: relative;
}

.bubble.doc {
  background: var(--c-brand-soft);
  color: var(--c-ink);
}

/* 患者说出口的是定论，用实心主色；它是这一页除了结论标题之外唯一的大块深色 */
.bubble.me {
  background: var(--c-brand);
  color: #fff;
}

/*
 * 医生每句话左边挂一枚头像当引子。
 * 用图而不是线稿图标：这一页全是字，一张脸能让患者一眼分清「谁在说话」，
 * 比一个需要辨认的药材轮廓省事。图是圆形裁好的 PNG（透明底），
 * 浅描边是给白底页兜的 —— 那一圈蓝光在白底上容易糊成一片。
 */
.row.left::before {
  content: '';
  flex: none;
  width: 26px;
  height: 26px;
  margin: 9px 10px 0 0;
  border-radius: 50%;
  background-color: var(--bg-app);
  background-image: url('../assets/doctor-avatar.png');
  background-size: cover;
  background-position: center;
  background-repeat: no-repeat;
  box-shadow: 0 0 0 1px rgba(28, 34, 30, 0.07);
}

/* ---------- 温馨提示（红旗汇总，不是告警弹窗） ---------- */
.bubble.notice {
  max-width: 90%;
  background: #fffdf6;
  border: 1px solid rgba(169, 118, 44, 0.18);
  padding: 14px 16px;
}

.notice-lead {
  font-size: var(--fs-base);
  font-weight: 600;
  line-height: 1.65;
  color: #7a5a1c;
  margin-bottom: 10px;
}

.notice-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--sp-el);
}

.notice-list li {
  position: relative;
  padding-left: 15px;
  font-size: var(--fs-base);
  line-height: 1.75;
  color: var(--c-ink);
}

.notice-list li::before {
  content: '';
  position: absolute;
  left: 2px;
  top: 10px;
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: var(--c-warn);
}

.notice-tail {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid rgba(169, 118, 44, 0.15);
  font-size: var(--fs-sm);
  line-height: 1.65;
  color: var(--c-sub);
}

.bubble.err {
  background: #fdf3f2;
  color: var(--c-alert);
}

/* 中途等接口的三个点：小而安静 */
.bubble.dots {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 15px 17px;
}

.bubble.dots i {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--c-brand);
  opacity: 0.5;
  animation: dotJump 1.1s ease-in-out infinite;
}

.bubble.dots i:nth-child(2) {
  animation-delay: 0.15s;
}

.bubble.dots i:nth-child(3) {
  animation-delay: 0.3s;
}

@keyframes dotJump {
  0%,
  100% {
    transform: translateY(0);
    opacity: 0.3;
  }

  50% {
    transform: translateY(-3px);
    opacity: 0.8;
  }
}

/* ---------- 左上角折叠菜单 ---------- */
.menu-btn {
  position: absolute;
  top: 10px;
  left: 12px;
  z-index: 10;
  width: 36px;
  height: 36px;
  padding: 0;
  border-radius: var(--r-sm);
  border: 1px solid var(--c-line);
  background: var(--bg-card);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  cursor: pointer;
  box-shadow: 0 1px 2px rgba(28, 34, 30, 0.04);
  -webkit-tap-highlight-color: transparent;
}

/* 三条短横：展开时上下两条转成叉，中间那条淡出，不用换图标 */
.menu-btn i {
  display: block;
  width: 14px;
  height: 1.5px;
  border-radius: 1px;
  background: var(--c-brand);
  transition: transform 0.16s ease, opacity 0.16s ease;
}

/* 展开时按钮落在白抽屉上，白底白底会糊，换一块极浅的主色底自己浮出来 */
.menu-btn.open {
  background: var(--c-brand-soft);
  border-color: transparent;
  box-shadow: none;
}

.menu-btn.open i:nth-child(1) {
  transform: translateY(5.5px) rotate(45deg);
}

.menu-btn.open i:nth-child(2) {
  opacity: 0;
}

.menu-btn.open i:nth-child(3) {
  transform: translateY(-5.5px) rotate(-45deg);
}

/* 点抽屉外面关掉它。压深一点，让底下的对话退到背后去 */
.menu-mask {
  position: absolute;
  inset: 0;
  z-index: 7;
  background: rgba(24, 30, 26, 0.3);
  animation: maskIn 0.18s ease-out both;
}

@keyframes maskIn {
  from {
    opacity: 0;
  }
}

/* 抽屉：整条从左边推出来，圆角只做右边两只 */
.drawer {
  position: absolute;
  top: 0;
  left: 0;
  bottom: 0;
  z-index: 9;
  display: flex;
  flex-direction: column;
  width: 78%;
  max-width: 300px;
  /* 底部留 22px：账号区是沉底的，这一圈就是它到屏幕边的距离 */
  padding: 64px 20px 22px;
  background: var(--bg-card);
  border-radius: 0 var(--r-lg) var(--r-lg) 0;
  box-shadow: var(--sh-float);
  overflow-y: auto;
  animation: drawerIn 0.24s cubic-bezier(0.22, 0.85, 0.32, 1) both;
}

@keyframes drawerIn {
  from {
    transform: translateX(-102%);
  }
}

/* eyebrow 式小标题：靠字距和退后的颜色分组，不靠加粗放大 */
.dw-k {
  font-size: var(--fs-xs);
  font-weight: 600;
  color: var(--c-mute);
  letter-spacing: 0.12em;
}

/* 只有一行名字的菜单项：行高靠内边距撑，去掉说明文字后整行约 44px */
.dw-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 8px;
  border: none;
  border-radius: var(--r-sm);
  background: none;
  text-align: left;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.dw-item:active {
  background: #f5f5f0;
}

.dw-ico {
  flex: none;
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: var(--r-sm);
  background: var(--c-brand-soft);
  color: var(--c-brand);
}

.dw-t {
  display: block;
  font-size: var(--fs-base);
  font-weight: 600;
  color: var(--c-ink);
}

/* 抽屉底部落款：一屏空白看着像没加载完，落一行小字就踏实了 */
.dw-foot {
  margin-top: 10px;
  padding-left: 2px;
  font-size: var(--fs-xs);
  color: var(--c-mute);
  letter-spacing: 0.04em;
}

/* ---------- 重来确认卡 ---------- */
.restart-card {
  position: absolute;
  top: 54px;
  left: 12px;
  z-index: 7;
  width: 236px;
  padding: 16px;
  border-radius: var(--r-md);
  background: var(--bg-card);
  box-shadow: var(--sh-float);
  animation: panelIn 0.16s ease-out both;
}

.restart-t {
  font-size: var(--fs-base);
  font-weight: 600;
  color: var(--c-ink);
}

.restart-d {
  margin-top: 6px;
  font-size: var(--fs-sm);
  line-height: 1.7;
  color: var(--c-sub);
}

.restart-ops {
  display: flex;
  gap: var(--sp-el);
  margin-top: 14px;
}

/* 浮层里两个按钮要窄一点，按默认尺寸会把卡片撑破。
   写成 .ghost.sm 而不是 .sm —— 底下的 .ghost/.primary 在后面定义，
   同权重会被它们盖回 44px。 */
.ghost.sm,
.primary.sm {
  height: 34px;
  padding: 0 12px;
  font-size: var(--fs-sm);
}

.primary.sm {
  flex: 1;
}

@keyframes panelIn {
  from {
    opacity: 0;
    transform: translateY(-6px) scale(0.98);
  }

  to {
    opacity: 1;
    transform: none;
  }
}

/* ---------- 每轮对话下面的溯源 ---------- */
.trace {
  margin: -6px 0 18px 26px;
}

/* 挂在自己那句话下面时靠右：左边那 26px 是留给医生气泡头像的，患者气泡在右边 */
.trace.me {
  margin: -6px 26px 18px 0;
  text-align: right;
}

.trace-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 8px 4px 5px;
  border: none;
  border-radius: var(--r-sm);
  background: none;
  color: var(--c-mute);
  font-family: inherit;
  font-size: var(--fs-xs);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.trace-btn:active {
  background: #f5f5f0;
}

/* 一枚空心小圈：展开时填实，代替箭头，不额外多一个字 */
.trace-ico {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  border: 1px solid currentColor;
  transition: background 0.16s ease;
}

.trace-btn.on .trace-ico {
  background: currentColor;
}

.trace-n {
  color: var(--c-mute);
  opacity: 0.7;
}

.trace-body {
  margin-top: 6px;
  padding: 6px 12px;
  border-radius: var(--r-sm);
  background: #f6f6f1;
  animation: panelIn 0.16s ease-out both;
}

.trace-row {
  padding: 8px 0;
  border-bottom: 1px solid rgba(28, 34, 30, 0.05);
}

.trace-row:last-child {
  border-bottom: none;
}

.trace-line {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-xs);
}

.t-stage {
  padding: 1px 5px;
  border-radius: 4px;
  background: rgba(28, 34, 30, 0.05);
  color: var(--c-sub);
  font-size: var(--fs-xs);
}

.t-name {
  font-weight: 600;
  color: var(--c-sub);
}

.t-status {
  margin-left: auto;
  font-size: var(--fs-xs);
}

.t-ms {
  width: 44px;
  text-align: right;
  color: var(--c-mute);
  font-size: var(--fs-xs);
}

.t-detail {
  margin-top: 3px;
  font-size: var(--fs-sm);
  line-height: 1.6;
  color: var(--c-sub);
  /* 细节行靠全角空格缩进，pre-wrap 才留得住那个空格 */
  white-space: pre-wrap;
  word-break: break-all;
}

.trace-row.ok .t-status {
  color: var(--c-ok);
}

.trace-row.mid .t-status {
  color: var(--c-warn);
}

.trace-row.bad .t-status {
  color: var(--c-alert);
}

.trace-row.mute .t-status {
  color: var(--c-mute);
}

/* ---------- 答题卡：跟在追问下面，是那句话的延伸 ---------- */
.ask {
  margin: 4px 0 var(--sp-block) 26px;
}

/* eyebrow：小、灰、字距拉开。它是路的标，不是内容 */
.pick-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-el);
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: 0.1em;
  color: var(--c-mute);
  margin-bottom: 12px;
}

.pick-count {
  font-weight: 600;
  letter-spacing: 0;
  color: var(--c-brand);
}

/* 两列铺开：一行放得下两条就放两条，长的自己换行 */
.opts {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.opt {
  border-radius: var(--r-sm);
  border: 1px solid var(--c-line-2);
  background: var(--bg-card);
  font-family: inherit;
  font-size: var(--fs-base);
  color: var(--c-ink);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
  transition: background 0.12s ease, border-color 0.12s ease, color 0.12s ease;
}

.opt.chip {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  justify-content: center;
  min-height: 48px;
  padding: 12px 14px;
  text-align: left;
}

.opt-main {
  line-height: 1.35;
}

.opt-sub {
  font-size: var(--fs-xs);
  color: var(--c-mute);
  margin-top: 4px;
  line-height: 1.3;
}

/*
 * 选中不用实心主色：它正上方就是「确认」按钮，两块同色实心会互相抢，
 * 一眼看不出哪个是「我已经填的」哪个是「点了才生效的」。
 * 选中给浅底 + 主色描边 + 加粗，实心留给按钮。
 */
.opt.chip.on {
  border-color: var(--c-brand);
  background: #e3ebdf;
}

.opt.chip.on .opt-main {
  font-weight: 600;
}

.opt.chip.on .opt-sub {
  color: #5c7a63;
}

/* 多选卡：左边一个小方框，勾中变实心。
   形状必须和单选卡能一眼分开 —— 两种卡的行为不一样，长得一样患者会按单选来用 */
.opt.chip.tick {
  flex-direction: row;
  align-items: flex-start;
  gap: 8px;
}

.opt.chip.tick .opt-main {
  flex: 1;
  min-width: 0;
}

.opt-box {
  flex: none;
  width: 15px;
  height: 15px;
  margin-top: 2px;
  border: 1px solid var(--c-line-2);
  border-radius: 4px;
  background: #fff;
  transition: background 0.12s, border-color 0.12s;
}

.opt.chip.on .opt-box {
  border-color: var(--c-brand);
  background: var(--c-brand);
  /* inset 白边当成一个勾：不加图标，省一个 SVG */
  box-shadow: inset 0 0 0 3px #fff;
}

.opt:disabled {
  opacity: 0.5;
  cursor: default;
}

/* 红旗屏：左边一道琥珀，跟辨证题区分开。用 inset 阴影而不是 border-left，
   不改变内边距，圆角不会被挤变形 */
.opt.chip.red-opt {
  box-shadow: inset 2px 0 0 var(--c-warn);
}

.opt.chip.red-opt.on {
  background: #fbf3e6;
  border-color: rgba(169, 118, 44, 0.35);
  color: #7a5a1c;
}

.opt.chip.red-opt.on .opt-sub {
  color: #9c7c45;
}

.ops-foot {
  display: flex;
  gap: var(--sp-el);
  margin-top: 14px;
}

/* 次要操作：极浅描边，不加底色。它的任务是「在，但不喊」 */
.ghost {
  height: 44px;
  padding: 0 12px;
  border-radius: var(--r-sm);
  border: 1px solid var(--c-line-2);
  background: transparent;
  color: var(--c-sub);
  font-family: inherit;
  font-size: var(--fs-base);
  cursor: pointer;
  white-space: nowrap;
  -webkit-tap-highlight-color: transparent;
}

/* 主操作：全页唯一带渐变的地方，两端明度差 3%，只是让它不像一块贴纸 */
.primary {
  flex: 1;
  height: 44px;
  padding: 0 12px;
  border-radius: var(--r-sm);
  border: none;
  background: linear-gradient(180deg, #4f7155 0%, #4a6b50 100%);
  color: #fff;
  font-family: inherit;
  font-size: var(--fs-base);
  font-weight: 600;
  letter-spacing: 0.01em;
  white-space: nowrap;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

/*
 * 不能用「把主色整体降到 40% 透明」：那样它还是一块最大的深色，
 * 却又是点不动的 —— 屏幕上最重的元素指向一个无效操作。
 * 不能点时就把主色收掉，退成一块中性底，重量交还给「还差几步」本身。
 */
.primary:disabled {
  background: rgba(28, 34, 30, 0.06);
  color: var(--c-mute);
  cursor: default;
}

/* 补充入口：很轻的一块，不跟「确认选好了」抢注意力 */
.red-extra {
  display: block;
  margin: 14px auto 0;
  padding: 8px 14px;
  border: none;
  border-radius: var(--r-sm);
  background: rgba(28, 34, 30, 0.035);
  color: var(--c-mute);
  font-family: inherit;
  font-size: var(--fs-sm);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.red-extra:active {
  color: var(--c-brand);
}

/* ---------- 输入区 ---------- */
.inputbar {
  display: flex;
  gap: 10px;
}

.inputbar.inline {
  margin-top: 14px;
}

.input {
  flex: 1;
  min-width: 0;
  height: 46px;
  padding: 0 14px;
  border: 1px solid var(--c-line-2);
  border-radius: var(--r-sm);
  background: var(--bg-card);
  color: var(--c-ink);
  font-family: inherit;
  font-size: var(--fs-base);
  outline: none;
  transition: border-color 0.14s ease, box-shadow 0.14s ease;
}

.input::placeholder {
  color: var(--c-mute);
}

/* focus 加一圈极淡的主色环：不是发光，是把「现在在哪儿」说清楚 */
.input:focus {
  border-color: var(--c-brand);
  box-shadow: 0 0 0 3px rgba(74, 107, 80, 0.1);
}

.send {
  flex: none;
  width: 76px;
  height: 46px;
  border: none;
  border-radius: var(--r-sm);
  background: var(--c-brand);
  color: #fff;
  font-family: inherit;
  font-size: var(--fs-base);
  font-weight: 600;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.send:disabled {
  background: rgba(28, 34, 30, 0.06);
  color: var(--c-mute);
  cursor: default;
}

.foot {
  background: var(--bg-card);
  border-top: 1px solid var(--c-line);
  padding: 12px 16px 16px;
}

.done-tip {
  text-align: center;
  font-size: var(--fs-sm);
  color: var(--c-mute);
  padding: 6px 0 2px;
}

/* ---------- AI 推演（收尾那两秒） ---------- */
.ai {
  margin: 4px 0 var(--sp-block);
}

.ai-card {
  padding: 16px;
  border-radius: var(--r-md);
  background: var(--bg-card);
  box-shadow: var(--sh-card);
}

.ai-head {
  display: flex;
  align-items: center;
  gap: 10px;
}

/* 不做渐变徽章：一个字母，靠字距和主色说话 */
.ai-badge {
  font-size: var(--fs-xs);
  font-weight: 700;
  letter-spacing: 0.14em;
  color: var(--c-brand);
}

.ai-title {
  font-size: var(--fs-base);
  font-weight: 600;
  color: var(--c-ink);
}

.ai-pulse {
  display: inline-flex;
  gap: 3px;
  align-items: center;
  margin-left: auto;
}

.ai-pulse i {
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: var(--c-brand);
  opacity: 0.3;
  animation: aiBlink 1.2s ease-in-out infinite;
}

.ai-pulse i:nth-child(2) {
  animation-delay: 0.2s;
}

.ai-pulse i:nth-child(3) {
  animation-delay: 0.4s;
}

.ai-step {
  margin-top: 10px;
  font-size: var(--fs-sm);
  color: var(--c-sub);
  letter-spacing: 0.01em;
}

.ai-track {
  margin-top: 12px;
  height: 2px;
  border-radius: 1px;
  background: rgba(74, 107, 80, 0.12);
  overflow: hidden;
}

.ai-run {
  display: block;
  width: 38%;
  height: 100%;
  border-radius: 1px;
  background: var(--c-brand);
  animation: aiRun 1.5s ease-in-out infinite;
}

@keyframes aiBlink {
  0%,
  100% {
    opacity: 0.2;
  }

  50% {
    opacity: 0.85;
  }
}

@keyframes aiRun {
  0% {
    transform: translateX(-110%);
  }

  100% {
    transform: translateX(280%);
  }
}

/* 系统开了「减少动态效果」就全都静住 */
@media (prefers-reduced-motion: reduce) {
  .ai-run,
  .ai-pulse i,
  .bubble.dots i,
  .who {
    animation: none;
  }
}

/* ---------- 结论卡 ---------- */
/*
 * 这一页唯一的主角。它不用边框、不用底色变化，靠「大字 + 一块纯白 + 双层极浅阴影」
 * 从纸白底上浮起来 —— 结论的分量应该来自字号和留白，不是来自描边。
 */
.card {
  background: var(--bg-card);
  border-radius: var(--r-md);
  padding: 20px;
  margin: 4px 0 var(--sp-block);
  box-shadow: var(--sh-card);
  animation: cardIn 0.45s cubic-bezier(0.22, 0.61, 0.36, 1) both;
}

@keyframes cardIn {
  from {
    opacity: 0;
    transform: translateY(8px);
  }

  to {
    opacity: 1;
    transform: none;
  }
}

.card-head {
  display: flex;
  align-items: center;
  gap: 12px;
}

/* 全站唯一的大字：26 ÷ 14 ≈ 1.86，远看第一眼就落在这行 */
.card-title {
  flex: 1;
  min-width: 0;
  font-size: var(--fs-hero);
  font-weight: 600;
  line-height: 1.25;
  letter-spacing: -0.02em;
  color: var(--c-ink);
}

.card-sub {
  margin-top: 10px;
  font-size: var(--fs-sm);
  line-height: 1.65;
  color: var(--c-sub);
}

/*
 * 档位不再用色块胶囊：四个色底挤在一张卡里，四个都在喊「看我」。
 * 改成「小圆点 + 一行小字」，色只出现在 4px 的点上，面积小到只够做记号。
 */
.tag {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-xs);
  letter-spacing: 0.02em;
  color: var(--c-sub);
}

.tag::before {
  content: '';
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--c-mute);
}

.tag.ok::before {
  background: var(--c-ok);
}

.tag.mid::before {
  background: var(--c-warn);
}

.tag.low::before {
  background: var(--c-mute);
}

.tag.bad::before {
  background: var(--c-alert);
}

.tag.bad {
  color: var(--c-alert);
}

/* 区块之间 26，卡内 16，元素之间 8：三层必须递减 */
.sec {
  margin-top: var(--sp-block);
}

/* eyebrow 降级分组：变小、变灰、字距拉开。字号缩了，分组反而更清楚 */
.sec-label {
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: 0.12em;
  color: var(--c-mute);
  margin-bottom: 10px;
}

.sec-text {
  font-size: var(--fs-base);
  line-height: 1.75;
  color: var(--c-ink);
}

/* 结论第一段是给患者读的人话：只把行高放大，不加底块、不加竖线 */
.sec-text.speech {
  line-height: 1.9;
}

/*
 * 结论分块。
 * 依据 / 调护 / 就医提示都是「几条并列的事」，铺成一段话就分不清哪句是哪个；
 * 每条一行、条与条留一口气，患者扫一眼就能数出「我占了几条」。
 */
.blist {
  margin: 0;
  padding: 0;
  list-style: none;
}

.blist li {
  position: relative;
  padding-left: 16px;
  font-size: var(--fs-base);
  line-height: 1.8;
  color: var(--c-ink);
}

.blist li + li {
  margin-top: 8px;
}

/* 圆点压得很轻：它只负责分条，不该抢在字前面 */
.blist li::before {
  content: '';
  position: absolute;
  left: 2px;
  top: 0.8em;
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: var(--c-brand);
  opacity: 0.45;
}

/* 调护是要照做的动作，用编号 */
.blist.ordered {
  counter-reset: care;
}

.blist.ordered li {
  padding-left: 24px;
}

.blist.ordered li::before {
  counter-increment: care;
  content: counter(care);
  top: 0.28em;
  width: auto;
  height: auto;
  background: none;
  opacity: 1;
  font-size: var(--fs-xs);
  font-weight: 600;
  line-height: 1.6;
  color: var(--c-brand);
}

/* 需要留意的那一组：颜色换暖，语气就不会被当成又一串建议 */
.blk-caution .sec-label {
  color: #a9762c;
}

.blk-caution .blist li::before {
  background: #a9762c;
  opacity: 0.7;
}

/* 备注（只有一条依据 / 同时存在两种证型）：连着正文读，只是语气放轻 */
.blk-note .sec-text {
  font-size: var(--fs-sm);
  line-height: 1.8;
  color: var(--c-sub);
}

/* 免责：不参与阅读，挂在最底下 */
.disc {
  margin-top: var(--sp-block);
  padding-top: 12px;
  border-top: 1px dashed var(--c-line);
  font-size: var(--fs-xs);
  line-height: 1.7;
  color: var(--c-mute);
}

/* 分段结论：一行一处，序号 + 症状 + 证型 + 档位 */
.segs {
  margin-top: 2px;
}

.seg {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 0;
  border-bottom: 1px solid var(--c-line);
  font-size: var(--fs-base);
}

.seg:last-child {
  border-bottom: 0;
  padding-bottom: 0;
}

.seg-i {
  flex: none;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: var(--c-brand-soft);
  color: var(--c-brand);
  font-size: var(--fs-xs);
  line-height: 18px;
  text-align: center;
}

.seg-name {
  flex: none;
  color: var(--c-sub);
  font-size: var(--fs-sm);
  max-width: 6em;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.seg-syn {
  flex: 1;
  color: var(--c-ink);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.seg-tag {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: var(--fs-xs);
  color: var(--c-mute);
}

.seg-tag::before {
  content: '';
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: currentColor;
}

.seg-tag.ok {
  color: var(--c-ok);
}

.seg-tag.mid {
  color: var(--c-warn);
}

.seg-tag.low {
  color: var(--c-mute);
}

/* 调护：宜用主色点、忌用灰点，不用红色——红色在这一页留给红旗 */
.care {
  margin: 0;
  padding-left: 18px;
  font-size: var(--fs-base);
  line-height: 1.85;
  color: var(--c-ink);
}

.care li::marker {
  color: var(--c-brand);
}

.care.bad li::marker {
  color: var(--c-mute);
}

.care.warn li::marker {
  color: var(--c-warn);
}

/* 判据：一块极浅的主色底，字号比正文小一档，它是注脚不是结论 */
.evi {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-el);
}

.evi-item {
  font-size: var(--fs-sm);
  line-height: 1.5;
  padding: 5px 10px;
  border-radius: var(--r-sm);
  background: var(--c-brand-soft);
  color: var(--c-ink);
}

.evi-item.bad {
  background: #fbf0ef;
  color: var(--c-alert);
}

.sec.caution .sec-text {
  color: #7a5a1c;
}

.warn {
  margin-top: var(--sp-block);
  padding-top: 14px;
  border-top: 1px solid var(--c-line);
  font-size: var(--fs-xs);
  line-height: 1.7;
  color: var(--c-mute);
}

/* 重新问一次：次要动作，给描边不给底色 */
.again {
  margin-top: var(--sp-block);
  width: 100%;
  height: 44px;
  border: 1px solid rgba(74, 107, 80, 0.28);
  background: transparent;
  color: var(--c-brand);
  border-radius: var(--r-sm);
  font-family: inherit;
  font-size: var(--fs-base);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

/* 红旗中断的结论卡：只换标题色和一道极浅的暖红底边，不整张染红 */
.card.alert {
  box-shadow: var(--sh-card), inset 3px 0 0 rgba(180, 69, 63, 0.5);
}

.card.alert .card-title {
  color: var(--c-alert);
}

/* ---------- 事后补充弹层 ---------- */
.extra-mask {
  position: fixed;
  inset: 0;
  background: rgba(24, 30, 26, 0.32);
  display: flex;
  align-items: flex-end;
  justify-content: center;
  z-index: 50;
}

.extra-sheet {
  width: 100%;
  max-width: 480px;
  max-height: 86vh;
  overflow-y: auto;
  background: var(--bg-card);
  border-radius: var(--r-lg) var(--r-lg) 0 0;
  padding: 24px 20px 24px;
}

.extra-title {
  font-size: var(--fs-lg);
  font-weight: 600;
  color: var(--c-ink);
  letter-spacing: -0.01em;
}

.extra-desc {
  margin-top: 8px;
  font-size: var(--fs-sm);
  line-height: 1.7;
  color: var(--c-sub);
}

.extra-groups {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-top: 18px;
}

.extra-group {
  border-radius: var(--r-sm);
  background: #f6f6f1;
  padding: 14px;
}

.extra-group-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}

/* 一道琥珀色竖签，跟筛查屏同一套语义：这一组是排危险，不是辨证 */
.extra-group-bar {
  width: 2px;
  height: 12px;
  border-radius: 1px;
  background: var(--c-warn);
}

.extra-group-name {
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--c-ink);
}

.extra-group-count {
  margin-left: auto;
  font-size: var(--fs-xs);
  color: var(--c-mute);
}

.extra-opts {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-el);
}

.extra-opt {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 12px;
  border: 1px solid var(--c-line-2);
  border-radius: var(--r-sm);
  background: var(--bg-card);
  font-size: var(--fs-sm);
  line-height: 1.4;
  color: var(--c-ink);
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.extra-opt.on {
  border-color: var(--c-brand);
  background: #e3ebdf;
  color: var(--c-ink);
  font-weight: 600;
}

/* 已经确认过的：置灰不可再点，免得患者重复点同一件事 */
.extra-opt.done {
  border-color: transparent;
  background: rgba(28, 34, 30, 0.05);
  color: var(--c-mute);
  cursor: default;
}

.extra-opt-tag {
  font-size: 10px;
  padding: 1px 5px;
  border-radius: 4px;
  background: rgba(28, 34, 30, 0.07);
  color: var(--c-mute);
}

.extra-empty {
  padding: 2px 2px 4px;
  font-size: var(--fs-sm);
  color: var(--c-mute);
}

.extra-sub {
  margin-top: 18px;
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: 0.12em;
  color: var(--c-mute);
}

.extra-input {
  width: 100%;
  box-sizing: border-box;
  margin-top: 10px;
  padding: 12px 14px;
  border: 1px solid var(--c-line-2);
  border-radius: var(--r-sm);
  background: var(--bg-card);
  color: var(--c-ink);
  font-size: var(--fs-base);
  line-height: 1.7;
  resize: none;
  outline: none;
  font-family: inherit;
  transition: border-color 0.14s ease, box-shadow 0.14s ease;
}

.extra-input::placeholder {
  color: var(--c-mute);
}

.extra-input:focus {
  border-color: var(--c-brand);
  box-shadow: 0 0 0 3px rgba(74, 107, 80, 0.1);
}

.extra-ops {
  display: flex;
  gap: 10px;
  margin-top: 16px;
}

.extra-ops .ghost {
  flex: 0 0 auto;
}

.extra-ops .primary {
  flex: 1;
}

/* 账号区：抽屉里的一块，跟「当前问诊人」「新对话」排在同一列上 */
/*
 * 账号沉到抽屉底部。
 * margin-top: auto 把这块顶到底边 —— 抽屉里只有一两项时，账号不该吊在中间，
 * 「退出登录」这类操作放在最下角更符合习惯，也不容易误触。
 * 抽屉内容长起来（以后加「我的记录」等）时，auto 会退化成 0，它会自然接在后面。
 */
.dw-acct {
  margin-top: auto;
  padding-top: 16px;
  border-top: 1px solid var(--c-line);
}

.dw-acct-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
}

/* 手机号/用户名可能很长，宁可截断也不要顶开「退出」 */
.dw-acct-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: var(--fs-base);
  color: var(--c-ink);
}

.dw-acct-out {
  flex: none;
  padding: 5px 10px;
  border: 1px solid var(--c-line-2);
  border-radius: var(--r-sm);
  background: none;
  color: var(--c-sub);
  font-family: inherit;
  font-size: var(--fs-sm);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.dw-acct-in {
  display: block;
  width: 100%;
  margin-top: 10px;
  padding: 11px 0;
  border: none;
  border-radius: var(--r-sm);
  background: var(--c-brand-soft);
  color: var(--c-brand);
  font-family: inherit;
  font-size: var(--fs-base);
  font-weight: 600;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.dw-acct-tip {
  margin-top: 8px;
  font-size: var(--fs-xs);
  line-height: 1.6;
  color: var(--c-mute);
}

/* 多选屏的说明：患者不知道「没勾等于否认」，这句不能省 */
.ask-hint {
  margin: 0 0 10px;
  font-size: var(--fs-xs);
  line-height: 1.6;
  color: var(--c-mute);
}

.opt.chip.dim .opt-main {
  color: #8a9099;
}

/* ==================== 场景皮肤（显示层） ==================== */
/* 场景只在沉浸式生效：换背景、气泡标签、顶部条，医学内容原样 */
.scene-bg {
  position: absolute;
  inset: 0;
  z-index: 0;
  pointer-events: none;
  overflow: hidden;
  background-size: cover;
  background-position: center;
  transition: background-image 0.3s, transform 1.4s cubic-bezier(0.22, 0.61, 0.36, 1);
  transform-origin: center;
  will-change: transform;
}

/* 茶馆 / 草庐的人物画在背景里，推近时把焦点落在人身上，别推成空镜头 */
.scene-teahouse {
  transform-origin: 74% 62%;
}

.scene-hermit {
  transform-origin: 76% 66%;
}
.scene-layer {
  position: absolute;
  inset: 0;
  /* 压暗 + 提亮文字区：插画再好看，也别把话盖住 */
  background: linear-gradient(180deg, rgba(18, 16, 14, 0.42) 0%, rgba(20, 18, 16, 0.30) 40%, rgba(20, 18, 16, 0.46) 100%);
}
.scene-palace .scene-layer {
  background: linear-gradient(180deg, rgba(38, 20, 16, 0.52) 0%, rgba(46, 28, 22, 0.34) 45%, rgba(30, 18, 14, 0.56) 100%);
}
.scene-teahouse .scene-layer {
  background: linear-gradient(180deg, rgba(24, 30, 26, 0.50) 0%, rgba(30, 38, 30, 0.32) 45%, rgba(20, 26, 22, 0.54) 100%);
}
.scene-hermit .scene-layer {
  background: linear-gradient(180deg, rgba(20, 32, 30, 0.50) 0%, rgba(26, 40, 36, 0.30) 45%, rgba(16, 26, 24, 0.56) 100%);
}

/* 场景一开，对话区与底栏透明，让插画透出来 */
.h5.scene-on .h5-phone > .chat,
.h5.scene-on .h5-phone > .foot {
  background: transparent;
}
.h5.scene-on .whobar {
  background: rgba(250, 247, 240, 0.88);
  backdrop-filter: blur(6px);
}

/* 顶部场景条 */
.scene-banner {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 16px;
  padding: 8px 12px;
  border: 1px solid rgba(255, 255, 255, 0.22);
  border-radius: var(--r-sm);
  background: rgba(20, 18, 16, 0.30);
  color: #f3ead9;
  font-size: var(--fs-xs);
  line-height: 1.5;
  backdrop-filter: blur(4px);
}
.scene-banner .sb-title {
  font-weight: 600;
  letter-spacing: 0.5px;
}
.scene-banner .sb-dot {
  opacity: 0.5;
}
.scene-banner .sb-role {
  opacity: 0.85;
}

/* 气泡上的角色标签 */
.role-tag {
  display: inline-block;
  margin-right: 8px;
  padding: 1px 7px;
  border-radius: 4px;
  background: rgba(74, 107, 80, 0.16);
  color: var(--c-brand);
  font-size: var(--fs-xs);
  font-weight: 600;
  line-height: 1.6;
  vertical-align: baseline;
  white-space: nowrap;
}
.bubble.me .role-tag {
  background: rgba(255, 255, 255, 0.28);
  color: #fff;
}
.h5.scene-on .bubble.doc {
  background: rgba(247, 244, 235, 0.94);
  backdrop-filter: blur(4px);
}
.h5.scene-on .bubble.me {
  background: rgba(74, 107, 80, 0.90);
  color: #fff;
  backdrop-filter: blur(4px);
}

/*
 * 视觉小说模式下，历史气泡要和台词框用同一套墨底浅金，
 * 否则白卡片（scene-on 给的是 247,244,235 米白）和深色台词框混在一起，
 * 一屏里出现两种语言，看着像样式崩了。
 * 必须放在 .h5.scene-on 那两条之后 —— 同一特异度，靠先后取胜。
 */
.h5.vn-on .bubble.doc {
  background: rgba(24, 19, 15, 0.9);
  color: #f0e6d4;
  border: 0.5px solid rgba(232, 216, 184, 0.22);
  backdrop-filter: blur(6px);
}

.h5.vn-on .bubble.me {
  background: rgba(52, 72, 54, 0.9);
  color: #dcead9;
  border: 0.5px solid rgba(150, 190, 155, 0.22);
  backdrop-filter: blur(6px);
}

.h5.vn-on .bubble .role-tag {
  background: rgba(232, 216, 184, 0.15);
  color: #d9c9a3;
}
.h5.scene-on .card,
.h5.scene-on .ask {
  background: rgba(255, 255, 255, 0.95);
  backdrop-filter: blur(6px);
}

/* 场景选择卡 */
.scene-pick {
  position: absolute;
  inset: 0;
  z-index: 40;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(16, 18, 16, 0.55);
  backdrop-filter: blur(8px);
}
.sp-card {
  width: 100%;
  max-width: 360px;
  padding: 22px 18px 16px;
  border-radius: var(--r-lg);
  background: #faf8f3;
  box-shadow: var(--sh-float);
}
.sp-head {
  font-size: var(--fs-lg);
  font-weight: 600;
  color: var(--c-ink);
}
.sp-sub {
  margin-top: 5px;
  font-size: var(--fs-xs);
  line-height: 1.6;
  color: var(--c-mute);
}
.sp-list {
  margin-top: 16px;
  display: grid;
  gap: 9px;
}
.sp-item {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  padding: 11px 12px;
  border: 1px solid var(--c-line);
  border-radius: var(--r-md);
  background: #fff;
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.sp-item:active {
  border-color: var(--c-brand);
}
.sp-mark {
  flex: none;
  width: 36px;
  height: 36px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 8px;
  color: #fff;
  font-size: 17px;
  font-weight: 600;
}
.sp-palace .sp-mark { background: #7a3326; }
.sp-teahouse .sp-mark { background: #4a6643; }
.sp-hermit .sp-mark { background: #38544c; }
.sp-modern .sp-mark { background: #6b736d; }
.sp-txt {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.sp-name {
  font-size: var(--fs-base);
  font-weight: 600;
  color: var(--c-ink);
}
.sp-desc {
  font-size: var(--fs-xs);
  color: var(--c-mute);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.sp-go {
  flex: none;
  color: var(--c-mute);
  font-size: 20px;
}
.sp-skip {
  display: block;
  width: 100%;
  margin-top: 14px;
  padding: 10px 0;
  border: none;
  background: none;
  color: var(--c-mute);
  font-family: inherit;
  font-size: var(--fs-sm);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

/* ==================== 视觉小说舞台（帝王寝宫样板） ==================== */
.vn-chat {
  padding: 0 0 12px;
  display: flex;
  flex-direction: column;
}
.vn-stage {
  position: relative;
  flex: none;
  height: 43vh;
  min-height: 280px;
  max-height: 380px;
  overflow: hidden;
  transition: height 0.32s cubic-bezier(0.4, 0, 0.2, 1), min-height 0.32s cubic-bezier(0.4, 0, 0.2, 1),
    max-height 0.32s cubic-bezier(0.4, 0, 0.2, 1), opacity 0.32s ease;
}

/* 往下滑：舞台收到只剩顶栏（按钮要用），立绘淡出，画面不再挡内容 */
.h5.vn-collapsed .vn-stage {
  height: 34px;
  min-height: 34px;
  max-height: 34px;
}

.h5.vn-collapsed .vn-char {
  opacity: 0;
}

.h5.vn-collapsed .vn-line {
  margin-top: 8px;
}

.h5.vn-collapsed .vn-stage-top {
  padding-top: 2px;
}
/* 茶馆 / 草庐没有立绘：舞台让位给背景里的人，别顶着 43vh 当空镜头 */
.vn-stage-flat {
  height: 22vh;
  min-height: 150px;
  max-height: 220px;
}
.vn-stage-top {
  position: absolute;
  top: 12px;
  left: 14px;
  right: 14px;
  z-index: 3;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.vn-scene {
  padding: 5px 10px;
  border-radius: 6px;
  background: rgba(20, 16, 12, 0.42);
  color: #f0e2c4;
  font-size: var(--fs-xs);
  letter-spacing: 0.5px;
  backdrop-filter: blur(3px);
}
.vn-trace-btn {
  padding: 5px 9px;
  border: 0.5px solid rgba(240, 226, 196, 0.35);
  border-radius: 6px;
  background: rgba(20, 16, 12, 0.38);
  color: #f0e2c4;
  font-family: inherit;
  font-size: var(--fs-xs);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}
.vn-char {
  position: absolute;
  right: 6%;
  bottom: -6%;
  height: 96%;
  width: auto;
  object-fit: contain;
  object-position: bottom;
  filter: drop-shadow(0 8px 20px rgba(0, 0, 0, 0.35));
  /*
   * vnIn 不能带 fill-mode both —— 带上之后动画结束后仍继续接管 opacity，
   * 收起时设的 opacity:0 完全没用，淡出根本不发生（踩过）。
   */
  animation: vnFloat 3.6s ease-in-out infinite, vnIn 0.32s ease-out;
  transition: opacity 0.32s ease;
  /* 立绘图底边是一条硬切线，直接压在背景上很生硬，底部渐隐融进去 */
  -webkit-mask-image: linear-gradient(to bottom, #000 80%, transparent 99%);
  mask-image: linear-gradient(to bottom, #000 80%, transparent 99%);
}

/* 视觉小说模式不显示医生头像：场景里已经有郎中/太医，再来个卡通头像不协调 */
.h5.vn-on .row.left::before {
  display: none;
}

.h5.vn-on .row.left {
  margin-left: 4px;
}
@keyframes vnIn {
  from { opacity: 0; transform: translateY(8px) scale(0.985); }
}
@keyframes vnFloat {
  0%, 100% { transform: translateY(0); }
  50% { transform: translateY(-6px); }
}
.vn-action {
  position: absolute;
  left: 14px;
  /* 台词框上移 26px 压在舞台上，动作标签要跟着抬高，否则被盖住只露半截 */
  bottom: 40px;
  z-index: 2;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 5px 10px;
  border-radius: 6px;
  background: rgba(20, 16, 12, 0.5);
  color: #e8d8b8;
  font-size: var(--fs-xs);
  letter-spacing: 1px;
  backdrop-filter: blur(3px);
}
.vn-action-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: #c9a86a;
  animation: vnPulse 1.6s ease-in-out infinite;
}
@keyframes vnPulse {
  0%, 100% { opacity: 0.4; }
  50% { opacity: 1; }
}
.vn-trace {
  position: absolute;
  top: 44px;
  left: 14px;
  right: 14px;
  z-index: 4;
  padding: 10px 12px;
  border-radius: 8px;
  background: rgba(18, 14, 11, 0.9);
  color: #d9cbb0;
  font-size: var(--fs-xs);
  line-height: 1.7;
  max-height: 45%;
  overflow-y: auto;
}
.vn-trace div + div {
  margin-top: 4px;
  padding-top: 4px;
  border-top: 0.5px solid rgba(217, 203, 176, 0.18);
}

/* 台词框：压在舞台下沿，逐字打出，点一下跳过打字 */
.vn-line {
  position: relative;
  flex: none;
  margin: -26px 12px 12px;
  z-index: 5;
  min-height: 84px;
  padding: 14px 16px 16px;
  border: 0.5px solid rgba(232, 216, 184, 0.3);
  border-radius: var(--r-md);
  background: rgba(24, 19, 15, 0.92);
  color: #f3ead9;
  font-size: 15px;
  line-height: 1.75;
  cursor: pointer;
  backdrop-filter: blur(6px);
}

/* 舞台右上角的两个小按钮：对话记录 / 判断过程 */
.vn-tools {
  display: inline-flex;
  gap: 6px;
}

/* 回看面板：古风场景下气泡流不渲染，前面对过的话全在这里。
   不能用 flex:1 —— 列向 flex 里基数为 0，会被舞台和答题卡挤成一条线（截图踩过），
   所以固定高度，让 .chat 自己滚。 */
.vn-history {
  flex: none;
  height: 42vh;
  min-height: 240px;
  max-height: 460px;
  overflow-y: auto;
  margin: 0 12px 8px;
  padding: 8px 12px;
  border: 0.5px solid rgba(232, 216, 184, 0.22);
  border-radius: var(--r-md);
  background: rgba(24, 19, 15, 0.94);
  backdrop-filter: blur(6px);
  -webkit-overflow-scrolling: touch;
  overscroll-behavior: contain;
}

.vn-h-row {
  display: flex;
  gap: 8px;
  padding: 7px 0;
  font-size: 13px;
  line-height: 1.7;
  border-bottom: 0.5px solid rgba(232, 216, 184, 0.1);
}

.vn-h-row:last-child {
  border-bottom: 0;
}

.vn-h-who {
  flex: none;
  width: 3.4em;
  color: rgba(232, 216, 184, 0.5);
}

.vn-h-row.me .vn-h-who {
  color: #8fb79a;
}

.vn-h-text {
  flex: 1;
  min-width: 0;
  color: #f0e6d4;
  word-break: break-word;
}

.vn-h-row.me .vn-h-text {
  color: #cfe4d4;
}

.vn-h-empty {
  padding: 8px 0;
  font-size: 13px;
  text-align: center;
  color: rgba(232, 216, 184, 0.5);
}

/* 台词框本来靠 -26px 上移压住舞台底边，中间插了回看面板就不能再压 */
.vn-history + .vn-line {
  margin-top: 8px;
}

/* 等待时跳动的三个点，文案在「正在斟酌」后面 */
.vn-dots {
  display: inline-flex;
  gap: 3px;
  margin-left: 3px;
  vertical-align: middle;
}

.vn-dots i {
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: currentColor;
  opacity: 0.3;
  animation: vnDot 1.05s ease-in-out infinite;
}

.vn-dots i:nth-child(2) { animation-delay: 0.15s; }
.vn-dots i:nth-child(3) { animation-delay: 0.3s; }

@keyframes vnDot {
  0%, 60%, 100% { opacity: 0.2; transform: translateY(0); }
  30% { opacity: 1; transform: translateY(-2px); }
}
.vn-who {
  display: inline-block;
  margin-right: 10px;
  padding: 1px 8px;
  border-radius: 4px;
  background: #c9a86a;
  color: #241a12;
  font-size: var(--fs-xs);
  font-weight: 600;
  vertical-align: 2px;
}
.vn-text {
  white-space: pre-wrap;
}
.vn-caret {
  display: inline-block;
  width: 7px;
  height: 15px;
  margin-left: 2px;
  background: #c9a86a;
  vertical-align: -2px;
  animation: vnBlink 0.9s steps(2) infinite;
}
@keyframes vnBlink {
  50% { opacity: 0; }
}
.vn-skip {
  position: absolute;
  right: 12px;
  bottom: 8px;
  color: #c9a86a;
  font-size: 13px;
  animation: vnBlink 1.2s steps(2) infinite;
}

/* 患者刚说的那句：游戏里只做一行回显，不占一整个气泡 */
.vn-history {
  margin-bottom: 6px;
  opacity: 0.62;
  transform: scale(0.92);
  transform-origin: right center;
}
.vn-history .bubble {
  max-width: 70%;
  padding: 6px 12px;
  font-size: var(--fs-sm);
  line-height: 1.5;
}

/* 游戏选项：像剧本分支，选中即高亮。
   同结论卡：必须写成 .h5.scene-on .ask.vn-ask 才压得住 .h5.scene-on .ask 白底，
   否则「白底 + 浅金字」，选项几乎看不见。 */
.h5.scene-on .ask.vn-ask {
  margin: 0 12px;
  padding: 14px;
  border: 0.5px solid rgba(201, 168, 106, 0.35);
  border-radius: var(--r-md);
  background: rgba(24, 19, 15, 0.92);
  backdrop-filter: blur(6px);
}
.h5.scene-on .ask.vn-ask .ask-hint {
  color: #c9b896;
}
.h5.scene-on .ask.vn-ask .opt.chip {
  border-color: rgba(232, 216, 184, 0.28);
  background: rgba(255, 255, 255, 0.05);
  color: #f0e6d2;
}
.h5.scene-on .ask.vn-ask .opt.chip.on {
  border-color: #c9a86a;
  background: rgba(201, 168, 106, 0.2);
  color: #fff;
}
.h5.scene-on .ask.vn-ask .opt.chip.on .opt-main {
  color: #fff;
}
.h5.scene-on .ask.vn-ask .opt-box {
  border-color: rgba(232, 216, 184, 0.5);
}
.h5.scene-on .ask.vn-ask .opt.chip.on .opt-box {
  background: #c9a86a;
  border-color: #c9a86a;
}
.h5.scene-on .ask.vn-ask .inputbar.inline .input {
  background: rgba(255, 255, 255, 0.08);
  border-color: rgba(232, 216, 184, 0.25);
  color: #f3ead9;
}
.h5.scene-on .ask.vn-ask .inputbar.inline .input::placeholder {
  color: rgba(243, 234, 217, 0.5);
}
.h5.scene-on .ask.vn-ask .ops-foot .primary {
  background: #c9a86a;
  color: #241a12;
}
.h5.scene-on .ask.vn-ask .opt.chip.dim,
.h5.scene-on .ask.vn-ask .opt.chip.dim .opt-main {
  color: #c9b896;
}
.h5.scene-on.vn-on .foot {
  background: rgba(24, 19, 15, 0.92);
  border-top: 0.5px solid rgba(232, 216, 184, 0.22);
}
.h5.scene-on.vn-on .foot .input {
  background: rgba(255, 255, 255, 0.08);
  border-color: rgba(232, 216, 184, 0.3);
  color: #f3ead9;
}
.h5.scene-on.vn-on .foot .input::placeholder {
  color: rgba(243, 234, 217, 0.5);
}
.h5.scene-on.vn-on .foot .send {
  background: #c9a86a;
  color: #241a12;
}
.h5.scene-on.vn-on .foot .done-tip {
  color: rgba(243, 234, 217, 0.7);
}

/* 游戏模式的结论卡：换成同一套深色卷轴材质，别让白纸卡把场景割裂。
   注意：必须写成 .h5.scene-on .card.vn-card 才压得住上面的 .h5.scene-on .card 白底规则，
   只写 .vn-card 会出现「白底 + 浅金字」完全看不清的情况。 */
.h5.scene-on .card.vn-card {
  background: rgba(24, 19, 15, 0.94);
  border: 0.5px solid rgba(201, 168, 106, 0.38);
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.38);
  color: #f0e6d2;
}
.h5.scene-on .card.vn-card .card-title {
  color: #f2dfb8;
}
.h5.scene-on .card.vn-card .card-sub {
  color: #c9b896;
}
.h5.scene-on .card.vn-card .sec-label {
  color: #c9a86a;
}
.h5.scene-on .card.vn-card .sec-text,
.h5.scene-on .card.vn-card .blist li {
  color: #ece0c8;
}
.h5.scene-on .card.vn-card .blist li::before {
  background: #c9a86a;
  opacity: 0.8;
}
.h5.scene-on .card.vn-card .blist.ordered li::before {
  background: none;
  color: #c9a86a;
}
.h5.scene-on .card.vn-card .blk-note .sec-text {
  color: #c9b896;
}
.h5.scene-on .card.vn-card .blk-caution .sec-label {
  color: #e0a866;
}
.h5.scene-on .card.vn-card .blk-caution .blist li::before {
  background: #e0a866;
  opacity: 0.85;
}
.h5.scene-on .card.vn-card .disc {
  border-top-color: rgba(201, 168, 106, 0.25);
  color: #a89b80;
}
.h5.scene-on .card.vn-card .again {
  border-color: rgba(201, 168, 106, 0.45);
  color: #e8d8b8;
}
.h5.scene-on .card.vn-card.alert {
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.38), inset 3px 0 0 rgba(200, 100, 80, 0.6);
}
.h5.scene-on .card.vn-card.alert .card-title {
  color: #e8a08a;
}
</style>
