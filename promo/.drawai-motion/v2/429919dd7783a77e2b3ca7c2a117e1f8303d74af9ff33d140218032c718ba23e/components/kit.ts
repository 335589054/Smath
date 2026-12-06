// 全片共用的 Canvas 2D 画法：网点纸、白描边贴纸、章节头、字幕、括号。
// 引擎契约是 Canvas 2D：每一帧都用 ctx 逐帧重画，不做 DOM 拼贴。
import { INK, SURFACE, FIELD, DUST, STAMP, BORDER, SANS, MONO } from '../theme'

export const W = 1920
export const H = 1080
export const DOT = '#C5CFD8'

export const clamp = (v: number, a = 0, b = 1) => Math.min(b, Math.max(a, v))
/** lerp(from, to, t) */
export const lerp = (a: number, b: number, t: number) => a + (b - a) * t
export const eOutQ = (t: number) => 1 - (1 - t) * (1 - t)
export const eOutC = (t: number) => 1 - Math.pow(1 - t, 3)
export const eInC = (t: number) => t * t * t
export const eInOut = (t: number) => (t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2)
export const eIn = (t: number) => t * t

/** 帧段插值：f in [a,b] → 0..1（带缓动） */
export const seg = (f: number, a: number, b: number, ease = (t: number) => t) => ease(clamp((f - a) / (b - a || 1)))

/** 衰减抖动（贴纸落地后的回弹感） */
export const wob = (t: number, amp = 1, freq = 4.5) => (t <= 0 ? 0 : amp * Math.exp(-freq * t) * Math.sin(t * 34))

// 一张 256×256 的纸纹颗粒（一次性生成，之后每帧错位平铺）：
// 1) 让纸面有质感，不至于是一块死白；2) 消掉渐变处的 8bit 色带；3) 静止版面也有极轻的呼吸感。
let grainTile: HTMLCanvasElement | null = null
let grainSeed = 0x2f6e2b1

function buildGrain(): HTMLCanvasElement {
  const tile = document.createElement('canvas')
  tile.width = 256
  tile.height = 256
  const g = tile.getContext('2d')!
  const img = g.createImageData(256, 256)
  for (let i = 0; i < 256 * 256; i++) {
    // 确定性 LCG：同一帧渲染多少次都得到同一张图
    grainSeed = (grainSeed * 1664525 + 1013904223) >>> 0
    const v = (grainSeed >>> 24) & 0xff
    const o = i * 4
    img.data[o] = 90
    img.data[o + 1] = 104
    img.data[o + 2] = 118
    img.data[o + 3] = 10 + (v % 26)
  }
  g.putImageData(img, 0, 0)
  return tile
}

export function paper(ctx: CanvasRenderingContext2D, ox = 0, oy = 0, f = 0) {
  ctx.fillStyle = SURFACE
  ctx.fillRect(0, 0, W, H)
  ctx.fillStyle = DOT
  const sx = ((ox % 48) + 48) % 48
  const sy = ((oy % 48) + 48) % 48
  for (let x = 24 + sx - 48; x < W + 48; x += 48) {
    for (let y = 24 + sy - 48; y < H + 48; y += 48) {
      ctx.beginPath()
      ctx.arc(x, y, 2.3, 0, Math.PI * 2)
      ctx.fill()
    }
  }
  // 颗粒错位平铺：每帧换一个偏移，纸面就不发死
  if (!grainTile) grainTile = buildGrain()
  const dx = (f * 71) % 256
  const dy = (f * 149) % 256
  ctx.save()
  ctx.globalAlpha = 0.5
  for (let x = -256 + dx; x < W + 256; x += 256) {
    for (let y = -256 + dy; y < H + 256; y += 256) {
      ctx.drawImage(grainTile, x, y)
    }
  }
  ctx.restore()
}

/** 呼吸/闪烁：0..1 的软脉冲，用来给静止版面加一层活气 */
export const pulse = (f: number, period = 36, phase = 0) => 0.5 + 0.5 * Math.sin(((f + phase) / period) * Math.PI * 2)

/** 相机：位移 + 缩放 + 微旋，全部围绕画面中心 */
export function camera(ctx: CanvasRenderingContext2D, x = 0, y = 0, z = 1, r = 0) {
  ctx.translate(W / 2, H / 2)
  ctx.rotate((r * Math.PI) / 180)
  ctx.scale(z, z)
  ctx.translate(-W / 2 - x, -H / 2 - y)
}

export function roundRect(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, r: number) {
  const rr = Math.min(r, w / 2, h / 2)
  ctx.beginPath()
  ctx.moveTo(x + rr, y)
  ctx.arcTo(x + w, y, x + w, y + h, rr)
  ctx.arcTo(x + w, y + h, x, y + h, rr)
  ctx.arcTo(x, y + h, x, y, rr)
  ctx.arcTo(x, y, x + w, y, rr)
  ctx.closePath()
}

/** 白描边贴纸：投影 + 10px 白边 + 卡面。lift 0..1 控制抬起的投影强度 */
export function sticker(
  ctx: CanvasRenderingContext2D,
  x: number,
  y: number,
  w: number,
  h: number,
  r: number,
  lift = 0,
  fill: string = FIELD,
) {
  ctx.save()
  ctx.shadowColor = `rgba(22,34,46,${(0.3 - 0.1 * lift).toFixed(3)})`
  ctx.shadowBlur = 12 + 30 * lift
  ctx.shadowOffsetY = 8 + 26 * lift
  ctx.strokeStyle = fill
  ctx.lineWidth = 20
  roundRect(ctx, x, y, w, h, r)
  ctx.stroke()
  ctx.fillStyle = fill
  ctx.fill()
  ctx.restore()
}

export function hairline(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, h = 2, color = BORDER) {
  ctx.fillStyle = color
  ctx.fillRect(x, y, w, h)
}

type TextOpt = {
  size?: number
  weight?: number
  color?: string
  align?: CanvasTextAlign
  baseline?: CanvasTextBaseline
  tracking?: number
  mono?: boolean
  alpha?: number
}

export function text(ctx: CanvasRenderingContext2D, str: string, x: number, y: number, o: TextOpt = {}) {
  const { size = 32, weight = 700, color = INK, align = 'left', baseline = 'alphabetic', tracking = 0, mono = false, alpha = 1 } = o
  ctx.save()
  ctx.globalAlpha *= alpha
  ctx.fillStyle = color
  ctx.textAlign = align
  ctx.textBaseline = baseline
  ctx.font = `${weight} ${size}px ${mono ? MONO : SANS}`
  // @ts-expect-error letterSpacing 已在 Chromium 99+ 支持
  ctx.letterSpacing = `${tracking}px`
  ctx.fillText(str, x, y)
  ctx.restore()
}

/** 章节头：20×20 橙方块 + 中文 + Inter 大写小标（全片同一个模子） */
export function head(ctx: CanvasRenderingContext2D, idx: string, zh: string, en: string, x = 196, y = 152, t = 1) {
  ctx.save()
  ctx.globalAlpha = clamp(t)
  ctx.fillStyle = STAMP
  ctx.fillRect(x, y - 22, 20, 20)
  text(ctx, zh, x + 34, y, { size: 30, weight: 700 })
  text(ctx, en, x + 34, y + 34, { size: 19, weight: 600, color: DUST, tracking: 3.4, mono: true })
  ctx.restore()
}

/** 字幕：底部一条，强调色小方块引句 */
export function caption(ctx: CanvasRenderingContext2D, str: string, t = 1) {
  if (t <= 0) return
  ctx.save()
  ctx.globalAlpha = clamp(t)
  ctx.fillStyle = STAMP
  ctx.fillRect(196, 986, 12, 12)
  text(ctx, str, 232, 1004, { size: 34, weight: 600, color: INK })
  ctx.restore()
}

/** 章节进度条：底边一条随镜头推进的橙线，让每一镜都有持续的走位（4:3 裁切范围内） */
export function progress(ctx: CanvasRenderingContext2D, p: number) {
  const x = 264
  const w = 996
  ctx.save()
  ctx.fillStyle = 'rgba(37,49,61,0.12)'
  ctx.fillRect(x, 1032, w, 2)
  ctx.fillStyle = STAMP
  ctx.fillRect(x, 1031, Math.max(2, w * clamp(p)), 4)
  ctx.restore()
}

/** 页码：右下角 01 — 07，给全片一个节奏刻度 */
export function pageno(ctx: CanvasRenderingContext2D, i: number, total = 7) {
  text(ctx, String(i).padStart(2, '0') + ' — ' + String(total).padStart(2, '0'), 1724, 1004, {
    size: 18,
    weight: 600,
    color: DUST,
    align: 'right',
    tracking: 3,
    mono: true,
  })
}

/** 四角括号：fly 0=画外 1=咬合 */
export function brackets(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, t: number, gap = 12) {
  if (t <= 0) return
  const out = 1 - t
  const arm = 54
  const dx = 700 * out
  const dy = 360 * out
  ctx.save()
  ctx.strokeStyle = STAMP
  ctx.lineWidth = 8
  ctx.lineCap = 'round'
  const corners: Array<[number, number, number, number]> = [
    [x - gap - dx, y - gap - dy, 1, 1],
    [x + w + gap + dx, y - gap - dy, -1, 1],
    [x - gap - dx, y + h + gap + dy, 1, -1],
    [x + w + gap + dx, y + h + gap + dy, -1, -1],
  ]
  for (const [cx, cy, sx, sy] of corners) {
    ctx.beginPath()
    ctx.moveTo(cx, cy + arm * sy)
    ctx.lineTo(cx, cy)
    ctx.lineTo(cx + arm * sx, cy)
    ctx.stroke()
  }
  ctx.restore()
}

/** 运动拉丝：沿纵向的速度模糊（贴纸上滑时用） */
export function streak(ctx: CanvasRenderingContext2D, x: number, y: number, w: number, amount: number, len = 60) {
  if (amount <= 0.01) return
  const g = ctx.createLinearGradient(0, y - len, 0, y + len)
  g.addColorStop(0, 'rgba(37,49,61,0)')
  g.addColorStop(0.5, `rgba(37,49,61,${(0.1 * amount).toFixed(3)})`)
  g.addColorStop(1, 'rgba(37,49,61,0)')
  ctx.fillStyle = g
  ctx.fillRect(x, y - len, w, len * 2)
}