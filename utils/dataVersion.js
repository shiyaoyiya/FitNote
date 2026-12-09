// utils/dataVersion.js
// 训练日数据的"外部写入"脏标记。
//
// 背景：dayDataCacheStore 有一层内存缓存，而项目里有些地方（首页改颜色/有氧、
// 训练日 store 保存、备份恢复、云端恢复）是直接 uni.setStorageSync 写 storage 的，
// 绕过了 store —— 缓存就会变旧。为了让"后台预热缓存"能安全复用，
// 这些写入点统一在这里打脏标记，store 读缓存前把脏日期作废重读。
//
// 用法：
//   写某一天 → markDateDirty(dateStr)
//   整体导入/恢复/清空 → markAllDirty()

const dirtyDates = new Set()
let dirtyAll = false
// 键枚举版本号：整体写入（导入/恢复/清空）会让"存在哪些日期"发生变化，
// 递增它让 utils/dayKeys.js 的枚举缓存失效
let keyListVersion = 0
// 曾经被外部写过的日期：脏标记会被 store 的 flushDirty 消费掉，
// 但"这一天可能是新建的键"这件事必须留痕，否则键枚举缓存会漏掉新日期
const touchedDates = new Set()

/** 标记某一天的数据被外部直接写过（store 读这一天时会重读 storage） */
export function markDateDirty(dateStr) {
  if (dateStr) {
    dirtyDates.add(dateStr)
    touchedDates.add(dateStr)
  }
}

/** 标记全部数据被外部写过（整体导入 / 备份恢复 / 云端恢复 / 清空） */
export function markAllDirty() {
  dirtyAll = true
  dirtyDates.clear()
  touchedDates.clear()
  keyListVersion++
}

/** 键枚举版本号（utils/dayKeys.js 用它判断缓存是否过期） */
export function getKeyListVersion() {
  return keyListVersion
}

/** 取所有被外部写过的日期（不消费；整体变更时清空） */
export function peekTouchedDates() {
  return Array.from(touchedDates)
}

/**
 * 记录"某一天通过 store 正常写入过"（可能新建了 storage 键）。
 * 只留痕、不打脏标记 —— store 自己写的缓存是新的，不需要作废。
 */
export function noteDateWritten(dateStr) {
  if (dateStr) touchedDates.add(dateStr)
}

/** 是否有待处理的脏标记（store 内部用） */
export function hasDirty() {
  return dirtyAll || dirtyDates.size > 0
}

/**
 * 取走全部脏标记（store 内部用）：
 * 返回 { all: boolean, dates: string[] }，调用方负责作废对应缓存后即视为已消费。
 */
export function takeDirty() {
  if (dirtyAll) {
    dirtyAll = false
    dirtyDates.clear()
    return {
      all: true,
      dates: []
    }
  }
  if (dirtyDates.size === 0) {
    return {
      all: false,
      dates: []
    }
  }
  const dates = Array.from(dirtyDates)
  dirtyDates.clear()
  return {
    all: false,
    dates
  }
}
