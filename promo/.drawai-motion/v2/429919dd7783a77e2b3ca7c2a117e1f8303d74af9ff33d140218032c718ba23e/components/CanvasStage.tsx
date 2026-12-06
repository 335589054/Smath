import React, { useEffect, useRef } from 'react'
import { useCurrentFrame, useVideoConfig } from 'remotion'
import { H, W } from './kit'

// 字体由入口文件统一注入（@font-face 指向 assets/fonts，并已用 delayRender 等就绪），
// 这里只负责逐帧重画画布，不再重复挂字体——重复的 delayRender 会让并发渲染标签页超时。
export type Draw = (ctx: CanvasRenderingContext2D, f: number, dur: number) => void

/** 唯一画布：1920×1080，每帧同步重画一遍 */
export const CanvasStage: React.FC<{ draw: Draw }> = ({ draw }) => {
  const frame = useCurrentFrame()
  const { durationInFrames } = useVideoConfig()
  const ref = useRef<HTMLCanvasElement>(null)

  useEffect(() => {
    const canvas = ref.current
    const ctx = canvas?.getContext('2d')
    if (!ctx) return
    ctx.setTransform(1, 0, 0, 1, 0, 0)
    ctx.clearRect(0, 0, W, H)
    ctx.save()
    draw(ctx, frame, durationInFrames)
    ctx.restore()
  }, [frame, durationInFrames, draw])

  return <canvas ref={ref} width={W} height={H} style={{ width: '100%', height: '100%', display: 'block' }} />
}