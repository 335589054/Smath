import React from 'react'
import { AbsoluteFill } from 'remotion'
import { CanvasStage } from './components/CanvasStage'
import { BORDER, FIELD, INK, STAMP } from './theme'
import { brackets, camera, caption, clamp, eOutC, eOutQ, head, lerp, pageno, paper, progress, roundRect, seg, sticker, streak, text, wob } from './components/kit'

// shot-5 544–667：同一部手机，这一次滑到底会停住——括号咬合、位移读回 0.00。
const ROWS = [112, 232, 148, 268, 124, 208, 252, 136, 188, 244, 152, 216]

export default function Scene() {
  const draw = (ctx: CanvasRenderingContext2D, f: number, dur: number) => {
    const p = clamp(f / dur)
    paper(ctx, -20 * p, -11 * p, f)
    ctx.save()
    camera(ctx, lerp(0, -18, eOutQ(p)), 0, lerp(1.03, 1.0, eOutQ(p)))

    head(ctx, '05', '修复', 'SAME FRAME', 196, 152, seg(f, 0, 7))
    text(ctx, '先 invoke，', 196, 306, { size: 70, weight: 800, tracking: -2, alpha: seg(f, 8, 30, eOutC) })
    text(ctx, '再 set。', 196, 394, { size: 70, weight: 800, tracking: -2, alpha: seg(f, 18, 40, eOutC) })
    text(ctx, '同一帧里，位移被抹平。', 198, 462, { size: 25, weight: 600, color: '#8C9AA8', tracking: 1.2, alpha: seg(f, 30, 52) })

    // 同一帧：两行代码 + 一个 SAME FRAME 标
    const panel = seg(f, 44, 70, eOutQ)
    ctx.save()
    ctx.globalAlpha = panel
    ctx.fillStyle = FIELD
    roundRect(ctx, 196, 520, 660, 150, 18)
    ctx.fill()
    ctx.strokeStyle = '#E6EAEF'
    ctx.lineWidth = 2
    ctx.stroke()
    text(ctx, 'onSegmentHeight(full, value)', 226, 576, { size: 24, mono: true, weight: 500, color: INK })
    text(ctx, 'heights[full] = value', 226, 620, { size: 24, mono: true, weight: 500, color: INK })
    ctx.fillStyle = STAMP
    ctx.fillRect(892, 516, 152, 44)
    text(ctx, 'F+0', 968, 546, { size: 22, mono: true, weight: 700, color: '#FFFFFF', align: 'center' })
    ctx.restore()

    // ── 手机：这次滑得顺，落位准 ──
    const pw = 404
    const ph = 860
    const px = 1150
    const py = 108
    sticker(ctx, px, py, pw, ph, 52, 0.6)
    ctx.save()
    ctx.beginPath()
    ctx.rect(px + 14, py + 14, pw - 28, ph - 28)
    ctx.clip()
    ctx.fillStyle = '#FBFCFD'
    ctx.fillRect(px + 14, py + 14, pw - 28, ph - 28)

    const glide = eOutC(seg(f, 12, 56))
    const offset = 820 * (1 - glide) + wob(seg(f, 56, 86), 20, 3.2) - 18 * seg(f, 96, dur)
    const speed = 820 * (eOutC(clamp((f + 1 - 12) / 44)) - glide)
    let y = py + 104 - offset
    ROWS.forEach((h, i) => {
      const user = i % 3 === 2
      if (user) {
        ctx.fillStyle = INK
        roundRect(ctx, px + pw - 40 - 244, y + 16, 244, 78, 25)
        ctx.fill()
        text(ctx, '第 ' + (i + 1) + ' 轮', px + pw - 40 - 122, y + 64, { size: 22, weight: 600, color: FIELD, align: 'center' })
      } else {
        ctx.fillStyle = '#FFFFFF'
        roundRect(ctx, px + 34, y + 10, pw - 96, h, 26)
        ctx.fill()
        ctx.strokeStyle = '#E6EAEF'
        ctx.lineWidth = 2
        ctx.stroke()
        const lines = 3 + (i % 3)
        for (let k = 0; k < lines; k++) {
          ctx.fillStyle = k === 0 ? INK : BORDER
          roundRect(ctx, px + 58, y + 40 + k * 34, k === 0 ? 172 : 206 + ((i * 41 + k * 29) % 92), k === 0 ? 20 : 14, 8)
          ctx.fill()
        }
      }
      y += h + 26
    })
    streak(ctx, px + 14, py + 320, pw - 28, Math.min(1, Math.abs(speed) / 240), 160)
    ctx.restore()

    ctx.strokeStyle = '#DDE3EA'
    ctx.lineWidth = 2
    roundRect(ctx, px + 14, py + 14, pw - 28, ph - 28, 40)
    ctx.stroke()

    // 咬合：括号落在停住的那一轮上
    brackets(ctx, px + 30, py + 128, pw - 60, 286, seg(f, 60, 86), 6)
    const d = (330.4 * (1 - eOutC(seg(f, 58, 92)))).toFixed(2)
    text(ctx, 'Δ 位移 ' + d + ' px', px + pw + 28, py + 152, { size: 23, weight: 700, color: STAMP, alpha: seg(f, 52, 70) })
    text(ctx, '3.0.9', px + pw + 28, py + 190, { size: 20, mono: true, weight: 600, color: '#8C9AA8', alpha: seg(f, 58, 76) })
    ctx.restore()

    caption(ctx, '桥跟 WebView 活一辈子；补偿落在同一帧，跳变就没了。', seg(f, 74, 98))
    progress(ctx, p)
    pageno(ctx, 5)
  }
  return (
    <AbsoluteFill style={{ background: '#E9EEF2' }}>
      <CanvasStage draw={draw} />
    </AbsoluteFill>
  )
}