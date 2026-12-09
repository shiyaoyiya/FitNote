// utils/dayKeys.js
// 训练日数据键（fitness_daydata_*）的枚举结果缓存。
//
// 背景：uni.getStorageInfoSync 是同步接口，而且要把全部键遍历一遍。
// 本地有 400+ 个训练日键时，一次调用就要几百毫秒；而年度总览、动作历史、
// 首页后台预热原本各扫一次，叠加起来就是"点进去要等一秒"。
//
// 这里把枚举结果缓存起来复用：
//   · 首次调用（或整体导入 / 备份恢复 / 清空之后）才真正扫一次 storage；
//   · 单日的外部写入不会让键变少，只把该日期并进结果里，不触发重新枚举；
//   · 整体写入（markAllDirty）会递增版本号，下次调用重新枚举，保证正确性。

import {
  getKeyListVersion,
  peekTouchedDates
} from './dataVersion.js'

const DAYDATA_PREFIX = 'fitness_daydata_'

let cache = null // { version: number, dates: string[] }

/**
 * 取所有存在训练日数据的日期（升序）。
 * @returns {string[]} 形如 ['2024-01-01', ...]
 */
export function getDayDataDates() {
  const version = getKeyListVersion()
  if (!cache || cache.version !== version) {
    let dates = []
    try {
      const info = uni.getStorageInfoSync()
      const keys = Array.isArray(info.keys) ? info.keys : []
      dates = keys
        .filter(k => k.startsWith(DAYDATA_PREFIX))
        .map(k => k.slice(DAYDATA_PREFIX.length))
        .filter(Boolean)
        .sort()
    } catch (e) {
      dates = []
    }
    cache = {
      version,
      dates
    }
  }

  // 单日外部写入可能新增了键：并入"被写过的日期"（只读不消费，整体变更时才清空），
  // 这样即使脏标记已被 store 消费掉，新建的日期也不会从枚举结果里漏掉
  const extra = peekTouchedDates()
  if (!extra || extra.length === 0) return cache.dates

  const set = new Set(cache.dates)
  let changed = false
  for (const d of extra) {
    if (!set.has(d)) {
      set.add(d)
      changed = true
    }
  }
  if (!changed) return cache.dates
  return Array.from(set).sort()
}
