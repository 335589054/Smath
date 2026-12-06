import React from 'react'
import { AbsoluteFill } from 'remotion'
import { CanvasStage } from './components/CanvasStage'
import { BORDER, FIELD, INK, STAMP } from './theme'
import { camera, caption, clamp, eOutC, eOutQ, hairline, head, lerp, pageno, paper, progress, pulse, roundRect, seg, sticker, text } from './components/kit'

// shot-4 386–543：两张证据卡——高度上报 0 条、补偿跑了 0 次。
// 「真相有两层」是本片的转折点，所以这一镜给足停留；停留期间靠网点漂移、
// 卡片呼吸、光标闪烁和空柱依次点亮维持活气，避免读起来像幻灯片。
export default function Scene() {
  const draw = (ctx: CanvasRenderingContext2D, f: number, dur: number) => {
    const p = clamp(f / dur)
    paper(ctx, -26 * p, -14 * p, f)
    ctx.save()
    camera(ctx, 0, 0, lerp(1.09, 1.0, eOutQ(p)))
    const breath = Math.sin(p * Math.PI * 2) * 3.2
    const caret = pulse(f, 30) > 0.5 ? 1 : 0

    head(ctx, '04', '真相', 'TWO ROOT CAUSES', 196, 152, seg(f, 0, 7))
    text(ctx, '真相有两层。', 196, 282, { size: 68, weight: 800, tracking: -2, alpha: seg(f, 0, 18, eOutC) })

    const qL = seg(f, 8, 32, eOutQ)
    const qR = seg(f, 26, 50, eOutQ)
    const oL = (1 - qL) * 30 + breath
    const oR = (1 - qR) * 30 + breath

    // 左卡：高度上报 0 条（整组缓慢向左分开，读的时候画面一直在走）
    ctx.save()
    ctx.translate(lerp(0, -30, p), 0)
    ctx.globalAlpha = qL
    sticker(ctx, 196, 336, 700, 528, 30, 0.4)
    text(ctx, '① 高度上报丢了', 236, 396 + oL, { size: 30, weight: 700 })
    text(ctx, 'WARM POOL · HEIGHT 事件', 236, 428 + oL, { size: 18, weight: 600, color: '#8C9AA8', tracking: 1.8 })
    text(ctx, '0', 236, 610 + oL, { size: 178, weight: 900, tracking: -6 })
    text(ctx, '条', 350, 610 + oL, { size: 60, weight: 800 })
    text(ctx, '桥对象被暖池拆掉了，notify 静默跳过', 236, 654 + oL, { size: 22, weight: 500, color: '#8C9AA8' })
    hairline(ctx, 236, 766 + oL, 620, 2, BORDER)
    // 12 根空柱：入场后按序持续点亮，读起来像一直在等 height 事件
    for (let i = 0; i < 12; i++) {
      const a = 0.16 + 0.18 * pulse(f, 48, -i * 5)
      ctx.fillStyle = 'rgba(37,49,61,' + a.toFixed(2) + ')'
      ctx.fillRect(246 + i * 52, 788 + oL, 8, 3)
    }
    text(ctx, '0 / 12', 856, 812 + oL, { size: 18, mono: true, weight: 700, color: STAMP, align: 'right' })
    text(ctx, '3.0.7 / 3.0.8 / 3.0.9 · height 事件全部静默', 236, 748 + oL, { size: 19, weight: 500, color: '#8C9AA8', tracking: 0.8 })
    ctx.restore()

    // 加号
    ctx.globalAlpha = seg(f, 34, 52)
    text(ctx, '＋', 960, 616, { size: 56, weight: 300, color: '#C5CFD8', align: 'center' })
    ctx.globalAlpha = 1

    // 右卡：补偿在 set 之后
    ctx.save()
    ctx.translate(lerp(0, 30, p), 0)
    ctx.globalAlpha = qR
    sticker(ctx, 1024, 336, 700, 528, 30, 0.4)
    text(ctx, '② 补偿在 set 之后才跑', 1064, 396 + oR, { size: 30, weight: 700 })
    text(ctx, 'SPECIAL_AGENT_CONTENT.RECORD()', 1064, 428 + oR, { size: 18, mono: true, weight: 500, color: '#8C9AA8', tracking: 1.4 })

    ctx.fillStyle = FIELD
    roundRect(ctx, 1064, 452 + oR, 620, 196, 18)
    ctx.fill()
    ctx.strokeStyle = '#E6EAEF'
    ctx.lineWidth = 2
    ctx.stroke()
    // 代码逐字打出，停留段也有动
    const l1 = 'heights[full] = value'
    const l2 = 'onSegmentHeight(full, value)'
    const t1 = seg(f, 30, 62)
    const t2 = seg(f, 46, 78)
    text(ctx, l1.slice(0, Math.round(l1.length * t1)), 1092, 508 + oR, { size: 25, mono: true, weight: 500, color: INK })
    text(ctx, l2.slice(0, Math.round(l2.length * t2)), 1092, 556 + oR, { size: 25, mono: true, weight: 500, color: STAMP })
    if (caret && t2 >= 1) {
      ctx.fillStyle = STAMP
      ctx.fillRect(1092 + 508, 536 + oR, 3, 30)
    }
    // 划掉：模块读到的 old 已经等于 value
    const strike = seg(f, 84, 104, eOutC)
    if (strike > 0) {
      ctx.fillStyle = STAMP
      ctx.fillRect(1088, 546 + oR, 508 * strike, 4)
    }
    text(ctx, '// old === value → return', 1092, 604 + oR, { size: 21, mono: true, weight: 500, color: '#8C9AA8', alpha: seg(f, 90, 108) })

    text(ctx, '0', 1064, 760 + oR, { size: 96, weight: 900, tracking: -3 })
    text(ctx, '次', 1136, 760 + oR, { size: 36, weight: 800 })
    text(ctx, '补偿一次都没在同一帧里发生', 1188, 754 + oR, { size: 22, weight: 500, color: '#8C9AA8' })
    ctx.restore()
    ctx.restore()

    caption(ctx, '真相两层：高度上报被暖池吃掉了；补偿又总在新值落地之后才跑。', seg(f, 100, 124))
    progress(ctx, p)
    pageno(ctx, 4)
  }
  return (
    <AbsoluteFill style={{ background: '#E9EEF2' }}>
      <CanvasStage draw={draw} />
    </AbsoluteFill>
  )
}