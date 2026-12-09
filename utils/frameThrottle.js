/**
 * 帧节流写入器：把高频（每个 touchmove 都触发）的响应式写入合并成每帧最多一次。
 *
 * 场景：侧滑删除、拖拽跟随这类手势会在一次触摸中触发几十上百次 touchmove，
 * 如果每次都直接改响应式数据 → 每次都要走一遍 Vue 渲染 + setData，
 * 逻辑线程被占满，手势就会掉帧、粘滞。
 *
 * 用法：
 *   // created() 里建一个非响应式实例（不要放 data，避免被 setData 序列化）
 *   this._slideWriter = createFrameWriter(p => this.$set(this.slideX, p.idx, p.x))
 *   // 手势过程中：合并写入，每帧最多一次
 *   this._slideWriter.push({ idx, x })
 *   // 需要立刻生效（手势结束、状态复位）：丢弃排队中的旧值并同步写入
 *   this._slideWriter.flush({ idx, x })
 *   // 页面卸载时
 *   this._slideWriter.cancel()
 */

const raf = typeof requestAnimationFrame === 'function'
  ? requestAnimationFrame
  : (cb) => setTimeout(cb, 16)

const caf = typeof cancelAnimationFrame === 'function'
  ? cancelAnimationFrame
  : (id) => clearTimeout(id)

export function createFrameWriter(apply) {
  let id = 0
  let pending = null

  const run = () => {
    id = 0
    const payload = pending
    pending = null
    if (payload) apply(payload)
  }

  return {
    /** 排队写入：同一帧内多次 push 只保留最后一次 */
    push(payload) {
      pending = payload
      if (!id) id = raf(run)
    },
    /** 立即写入：取消排队中的旧值，避免旧值晚到覆盖新值 */
    flush(payload) {
      if (id) {
        caf(id)
        id = 0
      }
      pending = null
      if (payload !== undefined) apply(payload)
    },
    /** 丢弃排队中的写入 */
    cancel() {
      if (id) {
        caf(id)
        id = 0
      }
      pending = null
    }
  }
}
