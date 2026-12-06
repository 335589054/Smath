import React from 'react'
import { AbsoluteFill } from 'remotion'
import { CanvasStage } from './components/CanvasStage'
import { BORDER, FIELD, INK, STAMP } from './theme'
import { camera, caption, clamp, eOutC, eOutQ, hairline, head, lerp, pageno, paper, progress, roundRect, seg, sticker, text } from './components/kit'

// shot-3 262–385：九个版本一字排开，回合数一路顶到 100——把「拉锯」量出来。
const VERSIONS = ['3.0.1', '3.0.2', '3.0.3', '3.0.4', '3.0.5', '3.0.6', '3.0.7', '3.0.8', '3.0.9']

export default function Scene() {
  const draw = (ctx: CanvasRenderingContext2D, f: number, dur: number) => {
    const p = clamp(f / dur)
    paper(ctx, -18 * p, -10 * p, f)
    ctx.save()
    camera(ctx, 0, 0, lerp(1.03, 1.0, eOutQ(p)))

    head(ctx, '03', '拉锯', 'HUNDRED ROUNDS', 196, 152, seg(f, 0, 7))
    text(ctx, '九个版本，', 196, 300, { size: 70, weight: 800, tracking: -2, alpha: seg(f, 10, 32, eOutC) })
    text(ctx, '一百个回合。', 196, 388, { size: 70, weight: 800, tracking: -2, alpha: seg(f, 20, 42, eOutC) })
    text(ctx, '3.0.1 → 3.0.9 · 24 DAYS', 198, 450, {
      size: 22,
      mono: true,
      weight: 500,
      color: '#8C9AA8',
      tracking: 1.4,
      alpha: seg(f, 34, 56),
    })

    // 回合计数器：0 → 100
    const n = Math.round(100 * eOutC(seg(f, 26, 116)))
    text(ctx, String(n).padStart(3, '0'), 1724, 330, { size: 236, weight: 900, align: 'right', tracking: -8 })
    text(ctx, 'ROUNDS', 1724, 386, { size: 20, mono: true, weight: 600, color: '#8C9AA8', align: 'right', tracking: 4 })
    ctx.fillStyle = STAMP
    ctx.fillRect(1724 - 96 * seg(f, 30, 110, eOutC), 402, 96 * seg(f, 30, 110, eOutC), 6)

    // 时间轴：版本刻度一路点亮，最后停在 3.0.9
    const axisY = 742
    hairline(ctx, 120, axisY, 1680 * seg(f, 8, 44, eOutC), 3, BORDER)
    for (let i = 0; i < 9; i++) {
      const x = 232 + i * 186
      const rv = seg(f, 26 + i * 8, 44 + i * 8, eOutQ)
      const last = i === 8
      if (rv <= 0) continue
      // 刻度
      ctx.fillStyle = last ? STAMP : INK
      ctx.fillRect(x - 1.5, axisY - 14, 3, 28)
      ctx.globalAlpha = rv
      sticker(ctx, x - 78, axisY - 176 + (1 - rv) * 22, 156, 104, 20, 0.2 + 0.3 * (1 - rv))
      if (last) {
        ctx.strokeStyle = STAMP
        ctx.lineWidth = 4
        roundRect(ctx, x - 78, axisY - 176 + (1 - rv) * 22, 156, 104, 20)
        ctx.stroke()
      }
      text(ctx, VERSIONS[i], x, axisY - 118 + (1 - rv) * 22, { size: 30, mono: true, weight: 700, align: 'center', color: last ? STAMP : INK, alpha: rv })
      text(ctx, last ? 'LOCKED' : 'SHIP', x, axisY - 92 + (1 - rv) * 22, { size: 15, mono: true, weight: 500, align: 'center', color: '#8C9AA8', alpha: rv })
      ctx.globalAlpha = 1
    }
    // 轴下方的失败刻度：修一次，跳一次
    for (let k = 0; k < 34; k++) {
      const x = 150 + k * 48
      const a = seg(f, 40 + k * 0.9, 52 + k * 0.9)
      if (a <= 0) continue
      ctx.fillStyle = 'rgba(140,154,168,' + (0.35 * a).toFixed(3) + ')'
      ctx.fillRect(x, axisY + 22, 2, 10 + (k % 3) * 6)
    }
    ctx.restore()

    caption(ctx, '3.0.1 到 3.0.9：修一次，跳一次，再来一次。', seg(f, 66, 90))
    progress(ctx, p)
    pageno(ctx, 3)
  }
  return (
    <AbsoluteFill style={{ background: '#E9EEF2' }}>
      <CanvasStage draw={draw} />
    </AbsoluteFill>
  )
}