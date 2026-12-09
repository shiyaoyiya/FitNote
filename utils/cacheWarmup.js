// utils/cacheWarmup.js
// 后台预热训练日数据缓存。
//
// 年度总览 / 训练统计 / 动作历史 三页都要读同一批 fitness_daydata_* 键，
// 而 uni.getStorageSync 是同步的 —— 冷缓存时进页面必然要等。
// 这里在首页空闲时把这批数据分片读进 dayDataCacheStore 的内存缓存，
// 之后进这三页基本全是内存命中，页面秒进。
//
// 预热是"低优先级"的：每片之间留出间隔，不抢首页自身的渲染与交互；
// 数据新鲜度由 utils/dataVersion.js 的脏标记保证（外部直写 storage 会作废对应日期）。

import {
  runChunked
} from './pageLoad.js'
import {
  getDayDataDates
} from './dayKeys.js'

const DAYDATA_PREFIX = 'fitness_daydata_'

/**
 * 分片预热训练日缓存。
 * @param {Object} store dayDataCacheStore 实例
 * @param {Object} [options]
 * @param {number} [options.chunkSize=40] 每片读多少天
 * @param {number} [options.gap=40] 片与片之间让出多少毫秒（越大越不抢性能）
 * @param {Function} [options.onDone] 预热完成回调
 * @returns {{ cancel: Function, isRunning: Function }} cancel() 可中止
 */
export function warmDayDataCache(store, options = {}) {
  const {
    chunkSize = 40,
    gap = 40,
    onDone
  } = options

  if (!store) {
    return {
      cancel() {},
      isRunning() {
        return false
      },
    }
  }

  // 训练日键（含休息日，年度总览要画休息日颜色）。
  // 走 utils/dayKeys.js 的共享枚举缓存：年度总览/动作历史复用同一份结果，
  // 避免每次进页面都同步遍历一遍全部 storage 键（400+ 键时几百毫秒）。
  let dates = []
  try {
    dates = getDayDataDates().slice()
  } catch (e) {
    dates = []
  }

  // 已经缓存过的不再重复读
  const pending = dates.filter(d => !store.cache.has(d))

  return runChunked(pending, {
    chunkSize,
    gap,
    onItem: (dateStr) => {
      try {
        store.getDayData(dateStr)
      } catch (e) {}
    },
    onDone,
  })
}
