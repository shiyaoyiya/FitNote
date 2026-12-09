// utils/pageLoad.js
// 页面"秒进"工具：把重计算挪到首帧之后，并分片执行，避免阻塞页面跳转与首屏渲染。
//
// 背景：小程序里 uni.getStorageSync / 大量聚合计算都是同步的，如果放在 onLoad / mounted
// 里跑，页面要等算完才能出第一帧，表现就是"点了入口要等一会才进得去"。
// 这里提供两个原语：
//   afterFirstPaint —— 等首帧提交后再跑重活，页面壳立刻可见；
//   runChunked      —— 把长任务切成小片，片与片之间让出事件循环，界面不卡、还能边算边显示。

/**
 * 等首帧提交后再执行回调。
 * @param {Function} fn 要执行的回调
 * @param {number} delay 延迟毫秒数，默认 50（够页面完成一次渲染与过渡动画起步）
 * @returns {number} 定时器句柄，可 clearTimeout
 */
export function afterFirstPaint(fn, delay = 50) {
  return setTimeout(fn, delay)
}

/**
 * 分片执行长任务：items 每次处理 chunkSize 个，片与片之间让出事件循环。
 * 第一片同步执行（立刻有进展），其余片通过 setTimeout 排队。
 *
 * @param {Array} items 待处理条目
 * @param {Object} options
 * @param {number} [options.chunkSize=30] 每片条目数
 * @param {number} [options.gap=0] 片与片之间的间隔毫秒（0 = 立即排下一片）
 * @param {Function} [options.onItem] 每处理一个条目的回调 (item, index)
 * @param {Function} [options.onSlice] 每片结束后的回调 (processedCount, total)
 * @param {Function} [options.onDone] 全部处理完的回调
 * @returns {{ cancel: Function, isRunning: Function }} cancel() 可中止后续分片
 */
export function runChunked(items, options = {}) {
  const {
    chunkSize = 30,
    gap = 0,
    onItem,
    onSlice,
    onDone,
  } = options

  const total = items ? items.length : 0
  let index = 0
  let cancelled = false
  let timer = null

  const step = () => {
    timer = null
    if (cancelled) return
    const end = Math.min(index + chunkSize, total)
    for (; index < end; index++) {
      if (onItem) onItem(items[index], index)
      if (cancelled) return
    }
    if (onSlice) onSlice(index, total)
    if (index < total) {
      timer = setTimeout(step, gap)
    } else if (onDone) {
      onDone()
    }
  }

  if (total === 0) {
    if (onSlice) onSlice(0, 0)
    if (onDone) onDone()
    return {
      cancel() {
        cancelled = true
      },
      isRunning() {
        return false
      },
    }
  }

  step()

  return {
    cancel() {
      cancelled = true
      if (timer) {
        clearTimeout(timer)
        timer = null
      }
    },
    isRunning() {
      return !cancelled && index < total
    },
  }
}
