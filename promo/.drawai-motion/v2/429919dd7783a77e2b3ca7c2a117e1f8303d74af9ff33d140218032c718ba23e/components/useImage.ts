import { useEffect, useState } from 'react'
import { continueRender, delayRender, staticFile } from 'remotion'

const cache = new Map<string, HTMLImageElement>()

/** 取工程 assets/ 下的位图；解码完成前用 delayRender 挡住渲染 */
export function useImage(file: string) {
  const [img, setImg] = useState<HTMLImageElement | null>(() => cache.get(file) ?? null)

  useEffect(() => {
    const hit = cache.get(file)
    if (hit) {
      setImg(hit)
      return
    }
    const handle = delayRender('img:' + file)
    const im = new Image()
    im.onload = () => {
      cache.set(file, im)
      setImg(im)
      continueRender(handle)
    }
    im.onerror = () => continueRender(handle)
    im.src = staticFile(file)
  }, [file])

  return img
}