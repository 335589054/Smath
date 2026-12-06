import React from 'react'
import { AbsoluteFill } from 'remotion'
import { CanvasStage } from './components/CanvasStage'
import { BORDER, FIELD, INK, STAMP } from './theme'
import { brackets, camera, caption, clamp, eInC, eOutC, eOutQ, head, lerp, pageno, paper, progress, roundRect, seg, sticker, streak, text, wob } from './components/kit'

// shot-2 138–261：向上惯性滑动越过「条目开头」的那一刻，整段内容被顶到上一轮——
// 这是原片里最该被看见的一次故障，所以给它一个定格和橙色 JUMP 标。
const ROWS = [96, 214, 132, 258, 108, 196, 240, 120, 176, 244, 132, 208]

export default function Scene() {
  const draw = (ctx: CanvasRenderingContext2D, f: number, dur: number) => {
    const p = clamp(f / dur)
    paper(ctx, -16 * p, -9 * p, f)

    ctx.save()
    camera(ctx, lerp(0, 10, p), 0, lerp(1.03, 1.0, eOutQ(p)))

    head(ctx, '02', '复现', 'THE FIRST REPRO', 196, 300, seg(f, 0, 7))
    const q1 = seg(f, 16, 40, eOutC)
    text(ctx, '往上一甩，', 196, 470, { size: 66, weight: 800, tracking: -2, alpha: q1 })
    text(ctx, '它就跳回去了。', 196, 552, { size: 66, weight: 800, tracking: -2, alpha: seg(f, 26, 50, eOutC) })

    // 故障读数：跳变那两帧才出现的位移差
    const hit = seg(f, 60, 74, eOutQ)
    text(ctx, 'SCROLL  idx 1 → 3', 196, 660, { size: 24, mono: true, weight: 500, color: hit > 0.5 ? STAMP : '#8C9AA8', alpha: seg(f, 44, 62) })
    text(ctx, 'offset  8244 → 2770', 196, 704, { size: 24, mono: true, weight: 500, color: hit > 0.5 ? STAMP : '#8C9AA8', alpha: seg(f, 50, 68) })

    // ── 手机贴纸 ──
    const pw = 404
    const ph = 860
    const px = 1180
    const py = 108
    const shake = wob(seg(f, 60, 88), 9, 4)
    ctx.save()
    ctx.translate(shake, 0)
    sticker(ctx, px, py, pw, ph, 52, 0.6)

    ctx.save()
    ctx.beginPath()
    ctx.rect(px + 14, py + 14, pw - 28, ph - 28)
    ctx.clip()
    ctx.fillStyle = '#FBFCFD'
    ctx.fillRect(px + 14, py + 14, pw - 28, ph - 28)

    // 列表：向上惯性滑，越过开头后整体瞬移
    const spin = eInC(seg(f, 16, 58))
    const offset = 1250 * spin - 700 * eOutQ(seg(f, 60, 92)) - 26 * seg(f, 96, dur)
    const speed = 1250 * eInC(clamp((f + 1 - 16) / 42)) - 1250 * spin
    let y = py + 96 - offset
    ROWS.forEach((h, i) => {
      const user = i % 3 === 0
      if (user) {
        ctx.fillStyle = INK
        roundRect(ctx, px + pw - 40 - 236, y + 18, 236, 76, 24)
        ctx.fill()
        text(ctx, '第 ' + (i + 1) + ' 次复现', px + pw - 40 - 118, y + 64, { size: 22, weight: 600, color: FIELD, align: 'center' })
      } else {
        ctx.fillStyle = '#FFFFFF'
        roundRect(ctx, px + 34, y + 12, pw - 96, h, 26)
        ctx.fill()
        ctx.strokeStyle = '#E6EAEF'
        ctx.lineWidth = 2
        ctx.stroke()
        const lines = 3 + (i % 3)
        for (let k = 0; k < lines; k++) {
          ctx.fillStyle = k === 0 ? INK : BORDER
          const wLine = k === 0 ? 168 : 210 + ((i * 37 + k * 53) % 96)
          roundRect(ctx, px + 58, y + 42 + k * 34, wLine, k === 0 ? 20 : 14, 8)
          ctx.fill()
        }
      }
      y += h + 26
    })
    streak(ctx, px + 14, py + 300, pw - 28, Math.min(1, Math.abs(speed) / 220), 150)
    ctx.restore()

    // 屏内描边
    ctx.strokeStyle = '#DDE3EA'
    ctx.lineWidth = 2
    roundRect(ctx, px + 14, py + 14, pw - 28, ph - 28, 40)
    ctx.stroke()
    ctx.restore()

    // JUMP 标：跳变瞬间咬合到那一轮的开头
    brackets(ctx, px + 30, py + 120, pw - 60, 286, seg(f, 64, 88), 6)
    const tag = seg(f, 66, 84, eOutQ)
    if (tag > 0) {
      ctx.save()
      ctx.translate(px + pw + 96, py + 186)
      ctx.scale(lerp(0.7, 1, tag), lerp(0.7, 1, tag))
      ctx.fillStyle = STAMP
      roundRect(ctx, -84, -24, 168, 48, 12)
      ctx.fill()
      text(ctx, '−620 px', 0, 9, { size: 24, mono: true, weight: 700, color: '#FFFFFF', align: 'center' })
      ctx.restore()
    }
    ctx.restore()

    caption(ctx, '第 1 次复现：往上一甩，列表瞬移回了上一轮的开头。', seg(f, 78, 100))
    progress(ctx, p)
    pageno(ctx, 2)
  }
  return (
    <AbsoluteFill style={{ background: '#E9EEF2' }}>
      <CanvasStage draw={draw} />
    </AbsoluteFill>
  )
}