import React from 'react'
import { AbsoluteFill } from 'remotion'
import { CanvasStage } from './components/CanvasStage'
import { DUST, FIELD, INK, STAMP } from './theme'
import { camera, clamp, eInOut, eOutC, eOutQ, hairline, lerp, pageno, paper, progress, pulse, roundRect, seg, text, wob } from './components/kit'

// shot-7 791–899：√S 收成一枚印，字标逐字落下，标语压住全片。
// 收束镜也不能站成一张静止海报：网点漂、印面呼吸、标语后光标闪。
export default function Scene() {
  const draw = (ctx: CanvasRenderingContext2D, f: number, dur: number) => {
    const p = clamp(f / dur)
    paper(ctx, -30 * p, -18 * p, f)
    ctx.save()
    camera(ctx, 0, 0, lerp(1.0, 1.07, eInOut(p)))

    const LEFT = 636
    const MID = 512
    const WM = 'SMATH 3.0'
    const float = Math.sin(p * Math.PI * 2) * 4

    // 墨印：从大收小，落定后轻微呼吸
    const q1 = seg(f, 0, 26, eOutQ)
    if (q1 > 0) {
      const s = lerp(2.5, 1, q1) - 0.02 * pulse(f, 54)
      ctx.save()
      ctx.translate(LEFT + 76, MID + float)
      ctx.scale(s, s)
      ctx.rotate(lerp(6, 0, q1) * (Math.PI / 180))
      ctx.shadowColor = 'rgba(22,34,46,' + (0.3 * q1).toFixed(2) + ')'
      ctx.shadowBlur = 26
      ctx.shadowOffsetY = 14
      ctx.strokeStyle = FIELD
      ctx.lineWidth = 20
      roundRect(ctx, -76, -76, 152, 152, 44)
      ctx.stroke()
      ctx.fillStyle = INK
      ctx.fill()
      ctx.shadowColor = 'transparent'
      text(ctx, '√S', 0, 24, { size: 68, weight: 800, color: FIELD, align: 'center' })
      ctx.restore()
    }

    // 字标：逐字落下；字距一路收紧，收束镜也有持续位移
    const chars = WM.split('')
    ctx.font = '900 108px "Inter","Noto Sans SC",sans-serif'
    let cx = LEFT + 208
    const track = lerp(24, 0, eOutQ(p))
    chars.forEach((ch, i) => {
      const q = seg(f, 10 + i * 3, 30 + i * 3, eOutC)
      if (ch !== ' ') {
        const adv = ctx.measureText(ch).width + 4 + track
        ctx.save()
        ctx.beginPath()
        ctx.rect(cx - 10, MID - 110 + float, 134, 132)
        ctx.clip()
        text(ctx, ch, cx, MID + 30 + float + (1 - q) * 96, { size: 108, weight: 900, tracking: -2, alpha: q })
        ctx.restore()
        cx += adv
      } else {
        cx += 30
      }
    })

    // 标语 + 版本行
    const TAG = '现在，滑动是顺的。'
    const q3 = seg(f, 44, 72, eOutC)
    text(ctx, TAG, LEFT + 208, MID + 120 + float, { size: 40, weight: 700, color: STAMP, tracking: 1, alpha: q3 })
    if (q3 > 0.98 && pulse(f, 26) > 0.45) {
      ctx.font = '700 40px "Inter","Noto Sans SC",sans-serif'
      const tw = ctx.measureText(TAG).width
      ctx.fillStyle = STAMP
      ctx.fillRect(LEFT + 214 + tw, MID + 90 + float, 3, 38)
    }
    hairline(ctx, LEFT + 208, MID + 152 + float, 470 * seg(f, 50, 82, eOutC), 3, '#CDD6DE')
    text(ctx, '3.0.9 · ANDROID · 2026', LEFT + 208, MID + 196 + float, {
      size: 20,
      mono: true,
      weight: 500,
      color: DUST,
      tracking: 2.4,
      alpha: seg(f, 58, 84),
    })
    ctx.restore()
    progress(ctx, p)
    pageno(ctx, 7)
  }

  return (
    <AbsoluteFill style={{ background: '#E9EEF2' }}>
      <CanvasStage draw={draw} />
    </AbsoluteFill>
  )
}