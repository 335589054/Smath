import React from 'react'
import { AbsoluteFill } from 'remotion'
import { CanvasStage } from './components/CanvasStage'
import { DUST, FIELD, INK, STAMP } from './theme'
import { caption, camera, clamp, eInC, eOutC, eOutQ, head, lerp, pageno, paper, progress, pulse, roundRect, seg, text, wob } from './components/kit'

// shot-1 0–137：√S 墨印砸下来，标题上浮——把「这个 bug 缠了我很久」先立住。
export default function Scene() {
  const draw = (ctx: CanvasRenderingContext2D, f: number, dur: number) => {
    const p = clamp(f / dur)
    paper(ctx, -20 * p, -11 * p, f)

    ctx.save()
    camera(ctx, lerp(0, -16, p), lerp(0, -12, p), lerp(1.06, 1.0, eOutQ(p)))

    // √S 墨印：从画外落下来，落定后轻浮
    const fall = seg(f, 0, 15, eInC)
    const bob = Math.sin(p * Math.PI * 2) * 7
    const iconY = lerp(-380, 286, fall) + wob(seg(f, 14, 44), 16, 3.4) + bob
    const iconS = lerp(1.22, 1, eOutQ(seg(f, 0, 20))) - 0.03 * Math.abs(wob(seg(f, 14, 44), 1, 3.4))
    const iconX = 1180
    const size = 300
    ctx.save()
    ctx.translate(iconX + size / 2, iconY + size / 2)
    ctx.rotate(lerp(-4, 0, eOutQ(seg(f, 0, 22))))
    ctx.scale(iconS, iconS)
    ctx.save()
    ctx.shadowColor = 'rgba(22,34,46,0.34)'
    ctx.shadowBlur = 16 + 34 * (1 - clamp(fall))
    ctx.shadowOffsetY = 10 + 26 * (1 - clamp(fall))
    ctx.strokeStyle = FIELD
    ctx.lineWidth = 20
    roundRect(ctx, -size / 2, -size / 2, size, size, 84)
    ctx.stroke()
    ctx.fillStyle = INK
    ctx.fill()
    ctx.restore()
    text(ctx, '√S', 0, 44, { size: 132, weight: 800, color: FIELD, align: 'center' })
    ctx.restore()

    // 章节头与标题：逐行遮罩上浮（从第 0 帧就开始，不留空场）
    head(ctx, '01', '起因', 'THE FIRST JUMP', 196, 300, seg(f, 0, 7))
    const rise = (str: string, y: number, at: number, alpha = 1) => {
      const q = seg(f, at, at + 22, eOutC)
      if (q <= 0) return
      ctx.save()
      ctx.beginPath()
      ctx.rect(160, y - 104, 760, 132)
      ctx.clip()
      text(ctx, str, 196, y + (1 - q) * 100, { size: 96, weight: 800, color: INK, tracking: -3, alpha })
      ctx.restore()
    }
    rise('把那个该死的', 470, 14)
    rise('滚动跳变修掉。', 596, 24)

    // 副题 + 强调线
    const line = seg(f, 44, 78, eOutC)
    text(ctx, 'AI 与 BUG 的 100 回合 · SMATH 3.0', 198, 690, {
      size: 26,
      weight: 500,
      color: DUST,
      tracking: 2.6,
      alpha: seg(f, 40, 64),
    })
    ctx.fillStyle = STAMP
    ctx.fillRect(196, 720, 12 * line, 6)
    ctx.fillStyle = '#CDD6DE'
    ctx.fillRect(196 + 12, 722, 520 * line, 2)
    if (line > 0.98 && pulse(f, 30) > 0.5) {
      ctx.fillStyle = STAMP
      ctx.fillRect(198 + 532, 712, 3, 26)
    }
    ctx.restore()

    caption(ctx, '3.0 开工。目标只有一个：把滚动跳变修掉。', seg(f, 58, 82))
    progress(ctx, p)
    pageno(ctx, 1)
  }
  return (
    <AbsoluteFill style={{ background: '#E9EEF2' }}>
      <CanvasStage draw={draw} />
    </AbsoluteFill>
  )
}