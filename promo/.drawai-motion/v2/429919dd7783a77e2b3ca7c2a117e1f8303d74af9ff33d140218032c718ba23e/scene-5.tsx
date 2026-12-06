import React from 'react'
import { AbsoluteFill } from 'remotion'
import { CanvasStage } from './components/CanvasStage'
import { useImage } from './components/useImage'
import { DUST, FIELD, STAMP } from './theme'
import { camera, caption, clamp, eOutC, eOutQ, head, lerp, pageno, paper, progress, pulse, roundRect, seg, sticker, text } from './components/kit'

// shot-6 668–790：真机截图落进来，三张指标卡跟着跳数字——「真的跑起来了」。
// 数字一直数到接近镜尾，截图落定后仍有轻微浮动，观感不至于变成一张静态海报。
const SHOT = 'smath-home-3-0.png'

export default function Scene() {
  const img = useImage(SHOT)

  const draw = (ctx: CanvasRenderingContext2D, f: number, dur: number) => {
    const p = clamp(f / dur)
    paper(ctx, -22 * p, -12 * p, f)
    ctx.save()
    camera(ctx, 0, 0, lerp(1.05, 1.0, eOutQ(p)))
    const float = Math.sin(p * Math.PI * 2) * 6

    head(ctx, '06', '结果', 'SHIPPED', 196, 152, seg(f, 0, 7))
    text(ctx, '滑到哪，', 196, 300, { size: 66, weight: 800, tracking: -2, alpha: seg(f, 0, 18, eOutC) })
    text(ctx, '停在哪。', 196, 382, { size: 66, weight: 800, tracking: -2, alpha: seg(f, 8, 26, eOutC) })

    // 三张指标卡：数字数到接近镜尾，持续给动
    const METRICS: Array<[string, number, string, string]> = [
      ['CACHE HIT', 97, '%', '缓存命中'],
      ['THROUGHPUT', 100, ' tok/s', '输出速度'],
      ['PER TURN', 1, ' 轮 1 步', '工具调用'],
    ]
    METRICS.forEach(([en, value, unit, zh], i) => {
      const q = seg(f, 16 + i * 8, 40 + i * 8, eOutQ)
      if (q <= 0) return
      const y = 468 + i * 148 + (1 - q) * 26 + float * (0.4 + i * 0.2) + lerp(16, -16, p)
      ctx.save()
      ctx.globalAlpha = q
      sticker(ctx, 196, y, 620, 124, 24, 0.3)
      text(ctx, en, 232, y + 38, { size: 17, mono: true, weight: 600, color: DUST, tracking: 2.6 })
      text(ctx, zh, 782, y + 42, { size: 20, weight: 500, color: DUST, align: 'right' })
      const n = Math.round(value * eOutC(seg(f, 22 + i * 8, 96 + i * 8)))
      text(ctx, String(n), 232, y + 96, { size: 54, weight: 800, tracking: -1.5 })
      text(ctx, unit, 232 + 36 + String(n).length * 30, y + 96, { size: 26, weight: 600, color: STAMP })
      ctx.restore()
    })

    // 真机截图贴纸：从右下方推入，落定后轻微浮动
    if (img) {
      const w = 352
      const h = (w * 2656) / 1220
      const q = seg(f, 10, 46, eOutQ)
      const cx = lerp(1520, 1440, q)
      const cy = 540 + (1 - q) * 90 + float + lerp(-14, 14, p)
      ctx.save()
      ctx.globalAlpha = q
      ctx.translate(cx, cy)
      ctx.rotate(((lerp(-6, -2.2, q) + Math.sin(p * Math.PI * 2) * 0.7) * Math.PI) / 180)
      ctx.translate(-w / 2, -h / 2)
      sticker(ctx, 0, 0, w, h, 26, 0.35 + 0.4 * (1 - q))
      ctx.save()
      roundRect(ctx, 8, 8, w - 16, h - 16, 20)
      ctx.clip()
      ctx.drawImage(img, 2, 2, w - 4, h - 4)
      ctx.restore()
      ctx.restore()

      // 版本角标（呼吸一下，像在录屏）
      const bq = seg(f, 44, 66, eOutQ)
      if (bq > 0) {
        ctx.save()
        ctx.globalAlpha = bq * (0.72 + 0.28 * pulse(f, 40))
        ctx.translate(cx - w / 2 + 6, cy + h / 2 - 18)
        ctx.fillStyle = STAMP
        roundRect(ctx, 0, -26, 128, 52, 14)
        ctx.fill()
        text(ctx, '3.0.9', 64, 9, { size: 26, mono: true, weight: 700, color: FIELD, align: 'center' })
        ctx.restore()
      }
    }
    ctx.restore()

    caption(ctx, '3.0.9：一轮一步，100 tok/s，缓存命中 97%。', seg(f, 60, 84))
    progress(ctx, p)
    pageno(ctx, 6)
  }

  return (
    <AbsoluteFill style={{ background: '#E9EEF2' }}>
      <CanvasStage draw={draw} />
    </AbsoluteFill>
  )
}