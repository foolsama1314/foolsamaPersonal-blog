<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount } from 'vue'
import * as PIXI from 'pixi.js'

/* ------------------------------------------------------------------ *
 *  Live2D 看板组件
 *  - 画布随视口自适应，模型按比例底部对齐，无拉伸/变形/闪烁
 *  - 悬停：眼球跟随光标 + 平滑缩放；点击：按命中区域触发动作
 *  - 闲置循环 + 路由 / 滚动 / 显隐等窗口交互触发动作序列
 *  - WebGL 上下文丢失自动重载，资源完整释放，稳定 60fps
 * ------------------------------------------------------------------ */

// 与 pixi-live2d-display 的 MotionPriority 保持一致
const PRIORITY = { NONE: 0, IDLE: 1, NORMAL: 2, FORCE: 3 } as const
type Priority = 0 | 1 | 2 | 3

const canvas = ref<HTMLCanvasElement>()
const stageEl = ref<HTMLDivElement>()
const visible = ref(true)
const ready = ref(false)
const message = ref('欢迎来到 foolsama 的博客～')

let app: PIXI.Application | undefined
let model: any
let dead = false
let booting = false
let generation = 0

// 舞台尺寸（逻辑像素）
let stageW = 300
let stageH = 394
// 模型原生逻辑画布尺寸（加载后固定，不随缩放变化）
let nativeW = 1
let nativeH = 1
// 基准缩放占舞台宽度的比例，预留少量边距，确保悬停/点击放大时不溢出舞台
const FIT = 0.97
let baseScale = 1
let hoverScale = 1
let hoverTarget = 1

// 定时器 / 监听器
let ro: ResizeObserver | undefined
let rafPending = false
let idleTimer: ReturnType<typeof setTimeout> | undefined
let ambientTimer: ReturnType<typeof setTimeout> | undefined
let lastMotionTap = 0
let scrollAcc = 0
let lastScrollY = window.scrollY
let lastRoute = location.hash
const boundListeners: Array<[EventTarget, string, EventListener]> = []

// jinshi_2 模型中可用的动作分组
const IDLE_VARIATIONS = Array.from({ length: 20 }, (_, i) => `idle${i + 1}`)
const TAP_HEAD = ['touch_head']
const TAP_BODY = ['touch_body']
const TAP_SPECIAL = ['touch_special']
const TAP_DRAG = [
  'touch_drag1', 'touch_drag2', 'touch_drag3', 'touch_drag5',
  'touch_drag6', 'touch_drag7', 'touch_drag10', 'touch_drag11', 'touch_drag12'
]
const AMBIENT = ['main_1', 'main_2', 'main_3', 'main_4', 'effect', 'mission', 'mail', 'home', 'complete']

const LINES = [
  '欢迎回来～今天也要开心哦！',
  '要不要休息一下？我陪着你。',
  '很高兴见到你！',
  '写博客辛苦了，喝口水吧～',
  '在平凡的日子里，寻找属于自己的星光。',
  '你戳到我啦～',
  '嘿嘿，被发现了！',
  '有什么想聊的吗？'
]
const NAV_LINES = [
  '去看看新内容吧～',
  '这边走！',
  '发现了什么有趣的东西吗？'
]

function rand<T>(arr: T[]): T {
  return arr[Math.floor(Math.random() * arr.length)]!
}

function talk(extra?: string) {
  message.value = extra ?? rand(LINES)
}

/* ------------------------- 舞台尺寸与布局 ------------------------- */

// 由视口计算舞台尺寸：桌面端较大，移动端较小，且不超过视口高度
function computeStageSize() {
  const vw = window.innerWidth
  const vh = window.innerHeight
  const mobile = vw <= 700

  const minW = mobile ? 180 : 280
  const maxW = mobile ? Math.min(vw * 0.56, 280) : Math.min(vw * 0.36, 520)
  let w = mobile ? vw * 0.55 : vw * 0.36
  w = Math.max(minW, Math.min(maxW, w))

  // 卡片比例（宽:高 ≈ 320:420），上方预留气泡与悬停放大空间
  const aspect = 320 / 420
  let h = w / aspect
  const maxH = vh * 0.82
  if (h > maxH) {
    h = maxH
    w = h * aspect
  }
  return { w: Math.round(w), h: Math.round(h) }
}

function layoutModel() {
  if (!model || !app) return
  const cw = app.renderer.width / app.renderer.resolution
  const ch = app.renderer.height / app.renderer.resolution

  // 模型原生画布可能横向也可能纵向（本模型 10000:8000 为 5:4 横向），
  // 舞台是纵向卡片。用两方向缩放比的较大值让模型尽可能填满舞台，
  // 允许少量裁切（由舞台 overflow:hidden 处理），保证视觉上最饱满。
  // 使用原生尺寸计算，避免 model.width 随缩放变化导致的反馈误差。
  const scaleW = cw / nativeW
  const scaleH = ch / nativeH
  baseScale = Math.max(scaleW, scaleH) * FIT
  model.anchor.set(0.5, 1)
  model.position.set(cw / 2, ch)
  model.scale.set(baseScale * hoverScale)
}

function resizeView(force = false) {
  if (!app || !stageEl.value) return
  const { w, h } = computeStageSize()
  if (!force && w === stageW && h === stageH) return
  stageW = w
  stageH = h
  stageEl.value.style.width = w + 'px'
  stageEl.value.style.height = h + 'px'
  app.renderer.resize(w, h)
  layoutModel()
}

function scheduleResize() {
  if (rafPending) return
  rafPending = true
  requestAnimationFrame(() => {
    rafPending = false
    resizeView()
  })
}

/* ---------------------------- 交互动作 ---------------------------- */

function currentPriority(): Priority {
  try {
    return (model?.internalModel?.motionManager?.state?.currentPriority ?? PRIORITY.NONE) as Priority
  } catch {
    return PRIORITY.NONE
  }
}

function play(group: string, priority: Priority = PRIORITY.NORMAL) {
  if (!model) return false
  try {
    model.motion(group, undefined, priority)
    return true
  } catch {
    return false
  }
}

// 点击：根据命中位置分区触发动作
function onModelTap(e: any) {
  if (!model) return
  lastMotionTap = Date.now()
  const p = e.data.global
  const b = model.getBounds()
  if (!b || !b.contains(p.x, p.y)) {
    talk()
    return
  }
  // 以模型包围盒归一化 Y，划分头部 / 身体区域
  const ny = (p.y - b.y) / Math.max(b.height, 1)
  const r = Math.random()
  let group: string
  if (ny < 0.36) group = rand(TAP_HEAD)
  else if (r < 0.1) group = rand(TAP_SPECIAL)
  else if (r < 0.24) group = rand(TAP_DRAG)
  else group = rand(TAP_BODY)
  play(group, PRIORITY.NORMAL)
  talk()
  // 点击回弹反馈
  hoverTarget = 1.03
  setTimeout(() => {
    hoverTarget = hoverInside ? 1.025 : 1
  }, 160)
}

// 兼容模型定义了 HitAreas 的情况
function onHit(hitAreas: string[]) {
  if (!model || !hitAreas.length) return
  if (hitAreas.includes('head') || hitAreas.some((n) => /head/i.test(n))) play('touch_head')
  else if (hitAreas.some((n) => /body|special|drag/i.test(n))) play('touch_special')
}

/* ---------------------- 闲置 / 环境动作调度 ---------------------- */

function scheduleIdle() {
  clearTimeout(idleTimer)
  const delay = 12000 + Math.random() * 9000
  idleTimer = setTimeout(() => {
    // 仅在没有更高优先级动作时切换闲置动作，避免打断用户交互
    if (!dead && model && currentPriority() <= PRIORITY.IDLE) {
      play(rand(IDLE_VARIATIONS), PRIORITY.NORMAL)
    }
    scheduleIdle()
  }, delay)
}

function scheduleAmbient() {
  clearTimeout(ambientTimer)
  const delay = 38000 + Math.random() * 22000
  ambientTimer = setTimeout(() => {
    if (!dead && model && currentPriority() <= PRIORITY.IDLE) {
      play(rand(AMBIENT), PRIORITY.NORMAL)
    }
    scheduleAmbient()
  }, delay)
}

/* ------------------------- 窗口交互序列 ------------------------- */

function onRouteChange() {
  if (!model || lastRoute === location.hash) return
  lastRoute = location.hash
  play(rand(['home', 'main_1', 'main_2', 'main_3', 'main_4']), PRIORITY.NORMAL)
  talk(rand(NAV_LINES))
}

function onScroll() {
  if (!model) return
  const y = window.scrollY
  scrollAcc += Math.abs(y - lastScrollY)
  lastScrollY = y
  if (scrollAcc > 520) {
    scrollAcc = 0
    if (Math.random() < 0.22 && currentPriority() <= PRIORITY.IDLE) {
      play(rand(['mail', 'mission', 'effect']), PRIORITY.NORMAL)
    }
  }
}

function onVisibility() {
  if (document.hidden) {
    app?.stop()
  } else {
    if (visible.value) app?.start()
    // 回到页面时给一个轻微反应
    if (model && currentPriority() <= PRIORITY.IDLE && Math.random() < 0.5) {
      play('home', PRIORITY.NORMAL)
    }
  }
}

/* ---------------------------- 生命周期 ---------------------------- */

async function loadCore(base: string) {
  if ((window as any).Live2DCubismCore) return
  await new Promise<void>((resolve, reject) => {
    const script = document.createElement('script')
    script.src = base + 'live2dcubismcore.min.js'
    script.onload = () => resolve()
    script.onerror = () => reject(new Error('加载 live2dcubismcore 失败'))
    document.head.appendChild(script)
  })
}

function attachListener(target: EventTarget, type: string, handler: EventListener, opts?: AddEventListenerOptions) {
  target.addEventListener(type, handler, opts)
  boundListeners.push([target, type, handler])
}

let hoverInside = false

function setupHover() {
  if (!stageEl.value) return
  const enter = () => {
    hoverInside = true
    hoverTarget = 1.025
  }
  const leave = () => {
    hoverInside = false
    hoverTarget = 1
  }
  attachListener(stageEl.value, 'pointerenter', enter as EventListener)
  attachListener(stageEl.value, 'pointerleave', leave as EventListener)
}

async function setup() {
  if (booting || dead) return
  booting = true
  const gen = ++generation
  try {
    const base = import.meta.env.BASE_URL + 'live2d/'
    Object.assign(window, { PIXI })

    await loadCore(base)
    if (dead || gen !== generation || !canvas.value) {
      booting = false
      return
    }

    const { w, h } = computeStageSize()
    stageW = w
    stageH = h
    if (stageEl.value) {
      stageEl.value.style.width = w + 'px'
      stageEl.value.style.height = h + 'px'
    }

    const { Live2DModel } = await import('pixi-live2d-display/cubism4')
    if (dead || gen !== generation) {
      booting = false
      return
    }
    Live2DModel.registerTicker(PIXI.Ticker)

    app = new PIXI.Application({
      view: canvas.value,
      width: w,
      height: h,
      backgroundAlpha: 0,
      antialias: true,
      autoDensity: true,
      resolution: Math.min(window.devicePixelRatio || 1, 2),
      powerPreference: 'high-performance',
      clearBeforeRender: true
    })

    model = await Live2DModel.from(base + 'jinshi_2/jinshi_2.model3.json', {
      autoInteract: true,
      autoUpdate: true,
      motionPreload: 'IDLE'
    })
    if (dead || gen !== generation || !app) {
      model?.destroy()
      booting = false
      return
    }

    // 捕获原生逻辑画布尺寸，用于后续稳定的缩放计算
    nativeW = model.internalModel.width
    nativeH = model.internalModel.height

    app.stage.addChild(model)
    layoutModel()
    ready.value = true
    if (!visible.value) app.stop()

    // 纹理线性过滤，放大更平滑
    try {
      model.textures?.forEach((t: any) => {
        if (t?.baseTexture) t.baseTexture.scaleMode = PIXI.SCALE_MODES.LINEAR
      })
    } catch { /* noop */ }

    // 悬停缩放的逐帧插值，保证过渡平滑、不掉帧
    app.ticker.add(() => {
      const next = hoverScale + (hoverTarget - hoverScale) * 0.18
      if (Math.abs(next - hoverScale) > 0.0005) {
        hoverScale = next
        if (model) model.scale.set(baseScale * hoverScale)
      }
    })

    // 交互
    model.on('pointertap', onModelTap)
    model.on('hit', onHit)
    setupHover()

    // 入场动作
    setTimeout(() => play('login', PRIORITY.FORCE), 350)
    scheduleIdle()
    scheduleAmbient()

    // 窗口 / 路由 / 滚动交互
    attachListener(window, 'resize', scheduleResize)
    attachListener(window, 'orientationchange', scheduleResize)
    attachListener(window, 'hashchange', onRouteChange)
    attachListener(window, 'scroll', onScroll, { passive: true } as AddEventListenerOptions)
    attachListener(document, 'visibilitychange', onVisibility)

    // 画布自适应：监听舞台尺寸变化（缩放、旋转、布局变化等）
    if (typeof ResizeObserver !== 'undefined' && stageEl.value) {
      ro = new ResizeObserver(() => scheduleResize())
      ro.observe(stageEl.value)
    }

    // WebGL 上下文丢失自动恢复
    attachListener(canvas.value, 'webglcontextlost', ((e: Event) => {
      e.preventDefault()
      app?.stop()
    }) as EventListener)
    attachListener(canvas.value, 'webglcontextrestored', (() => {
      if (!dead) reload()
    }) as EventListener)

    if (import.meta.env.DEV) {
      ;(window as any).__live2d = {
        model,
        app,
        getState: () => ({
          stageW, stageH, baseScale, hoverScale, nativeW, nativeH,
          priority: currentPriority(),
          fps: app?.ticker?.FPS ?? 0
        })
      }
    }

    console.log('[Live2D] 模型加载成功', { width: model.width, height: model.height, stage: [stageW, stageH] })
  } catch (error) {
    console.error('[Live2D] 模型加载失败：', error)
    message.value = '模型加载失败，请检查控制台'
  } finally {
    booting = false
  }
}

function teardown() {
  generation++
  clearTimeout(idleTimer)
  clearTimeout(ambientTimer)
  boundListeners.splice(0).forEach(([t, type, h]) => t.removeEventListener(type, h))
  ro?.disconnect()
  ro = undefined
  try {
    model?.off?.('pointertap', onModelTap)
    model?.off?.('hit', onHit)
  } catch { /* noop */ }
  app?.destroy(false, { children: true })
  app = undefined
  model = undefined
  hoverScale = 1
  hoverTarget = 1
  ready.value = false
}

function reload() {
  teardown()
  if (!dead) void setup()
}

function toggle() {
  visible.value = !visible.value
  if (visible.value) {
    app?.start()
    // 重新召唤时给个反应
    setTimeout(() => play('home', PRIORITY.NORMAL), 120)
  } else {
    app?.stop()
    hoverTarget = 1
  }
}

onMounted(() => {
  void setup()
})

onBeforeUnmount(() => {
  dead = true
  teardown()
})
</script>

<template>
  <div class="live2d">
    <div v-show="visible" class="l2d-wrap">
      <transition name="fade">
        <div v-show="message" class="dialog">{{ message }}</div>
      </transition>
      <div ref="stageEl" class="stage">
        <canvas ref="canvas" v-show="ready" />
        <div v-if="!ready" class="loading">模型加载中…</div>
      </div>
    </div>

    <button class="toggle" @click="toggle">
      {{ visible ? '隐藏' : '召唤' }}
    </button>
  </div>
</template>

<style scoped>
.live2d {
  position: fixed;
  right: 14px;
  bottom: 14px;
  z-index: 9999;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 8px;
}

.l2d-wrap {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 8px;
}

.stage {
  position: relative;
  line-height: 0;
  border-radius: 16px;
  overflow: hidden;
  /* 柔化边缘，避免 WebGL 画布与背景之间出现硬边 / 闪线 */
  box-shadow: 0 8px 30px #34394d22;
}

.stage canvas {
  display: block;
  width: 100% !important;
  height: 100% !important;
  max-width: none !important;
  cursor: pointer;
  touch-action: none;
}

.dialog {
  max-width: 240px;
  padding: 9px 14px;
  border-radius: 14px;
  background: var(--glass, rgba(255, 250, 252, 0.91));
  color: var(--ink, #34394d);
  font-size: 13px;
  line-height: 1.5;
  text-align: center;
  box-shadow: 0 4px 18px #34394d20;
  word-break: break-word;
}

.loading {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  color: var(--muted, #646b80);
  font-size: 13px;
  background: rgba(255, 255, 255, 0.4);
}

.toggle {
  padding: 7px 18px;
  border-radius: 20px;
  background: var(--accent, #a84d72);
  color: white;
  font-size: 13px;
  cursor: pointer;
  box-shadow: 0 4px 14px #a84d7255;
}

.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.25s ease;
}
.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}

@media (max-width: 700px) {
  .live2d {
    right: 10px;
    bottom: 10px;
    gap: 6px;
  }
  .dialog {
    max-width: 180px;
    font-size: 12px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .stage canvas {
    transition: none;
  }
}
</style>
