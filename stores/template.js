// stores/template.js
import {
  defineStore
} from 'pinia'
import { useDaySettingsStore } from './daySettings.js'

const STORAGE_KEY = 'fitness_templates'
const DAYDATA_PREFIX = 'fitness_daydata_'

export const useTemplateStore = defineStore('template', {
  state: () => ({
    templates: []
  }),

  actions: {
    /** 从本地读取所有模板 */
    load() {
      try {
        const arr = uni.getStorageSync(STORAGE_KEY)
        this.templates = Array.isArray(arr) ? arr : []
      } catch (e) {
        console.error('加载模板数据失败:', e)
        this.templates = []
      }

      // 兼容老数据 + 去重，合并成一次遍历（原来两次 .map 会产生两轮全量新数组，
      // 每次 load 都让所有依赖 templates 的组件整列表重渲染）：
      //   ① 没有 id / id 无效 → 补一个；② id 重复 → 后出现的重新生成
      let patched = false
      const seenIds = new Set()
      for (let i = 0; i < this.templates.length; i++) {
        const t = this.templates[i]
        if (!t || !t.id) {
          // 注意：id 必须放在 ...rest 之后，否则 t.id=null 会覆盖生成的 id
          const { id: _oldId, ...rest } = t || {}
          const newId = String(Date.now()) + Math.random().toString(36).slice(2)
          this.templates[i] = {
            ...rest,
            id: newId,
          }
          patched = true
          seenIds.add(newId)
          continue
        }
        if (seenIds.has(t.id)) {
          this.templates[i] = { ...t, id: String(Date.now()) + Math.random().toString(36).slice(2) }
          patched = true
        }
        seenIds.add(this.templates[i].id)
      }

      if (patched) {
        this.save()
      }
    },
    save() {
      uni.setStorageSync(STORAGE_KEY, this.templates)
    },


    /** 在模板动作列表尾部添加一个动作 */
    addAction(templateName, actionName) {
      // 兜底：如果 templates 为空，先尝试加载本地数据
      if (this.templates.length === 0) {
        this.load()
      }

      const tpl = this.templates.find(t => t.name === templateName)
      if (!tpl) {
        return
      }

      if (actionName && !tpl.actions.includes(actionName)) {
        tpl.actions.push(actionName)
        this.save()
      }
    },

    // 添加模板：生成唯一 id
    addTemplate(name) {
      if (!name) return
      if (this.templates.find(t => t.name === name)) return
      this.templates.push({
        id: String(Date.now()) + Math.random().toString(36).slice(2),
        name,
        actions: [],
        actionSets: {},
        color: '',
        customColors: []
      })
      this.save()
    },
    addAerobic(name) {
      if (!name) return
      const existing = this.templates.find(t => t.name === name && t.isAerobic)
      if (existing) return
      this.templates.push({
        id: String(Date.now()) + Math.random().toString(36).slice(2),
        name,
        actions: [],
        actionSets: {},
        color: '',
        customColors: [],
        isAerobic: true
      })
      this.save()
    },
    renameTemplate(id, newName) {
      const tpl = this.templates.find(t => t.id === id)
      if (!tpl) return false
      
      const oldName = tpl.name
      
      // 检查重名
      if (this.templates.some(t => t.name === newName && t.id !== id)) {
        return false // 重名，阻止重命名
      }
      
      // 更新分化计划中的引用
      const daySettingsStore = useDaySettingsStore()
      daySettingsStore.updateSplitPlanTemplateName(oldName, newName)
      
      // 更新模板名称
      tpl.name = newName
      this.save()
      
      return true
    },
    updateTemplate(id, payload) {
      const tpl = this.templates.find(t => t.id === id)
      if (!tpl) return
      Object.assign(tpl, payload)
      this.save()
    },
    removeTemplate(key) {
      let idx = this.templates.findIndex(t => t.id === key)
      if (idx === -1) {
        idx = this.templates.findIndex(t => t.name === key)
      }
      if (idx !== -1) {
        this.templates.splice(idx, 1)
        this.save()
      }
    },
    // small helper: find by name
    findByName(name) {
      return this.templates.find(t => t.name === name)
    },
    /**
     * 检查一个模板是否在任何“日数据”中被引用
     * @param {string} templateName
     * @returns {boolean}
     */
    isUsed(templateName) {
      const info = uni.getStorageInfoSync()
      return info.keys.some(key => {
        if (!key.startsWith(DAYDATA_PREFIX)) return false
        const dd = uni.getStorageSync(key) || {}
        return !!(dd.templates && dd.templates[templateName])
      })
    },
    /**
     * 读取某个模板的“详情”副本
     * @param {string} templateName 
     * @returns {{ actions: string[], color: string, customColors: {name,value}[] }}
     */
    loadTemplateDetail(templateName) {
      const tpl = this.templates.find(t => t.name === templateName)
      return {
        actions: tpl?.actions.slice() || [],
        actionSets: { ...(tpl?.actionSets || {}) },
        color: tpl?.color || '',
        customColors: tpl?.customColors?.slice() || []
      }
    },

    setActionSets(templateName, actionSets) {
      const tpl = this.templates.find(t => t.name === templateName)
      if (tpl) {
        tpl.actionSets = { ...actionSets }
        this.save()
      }
    },

    /** 从模板中删除指定下标的动作 */
    removeAction(templateName, idx) {
      const tpl = this.templates.find(t => t.name === templateName)
      if (tpl && tpl.actions[idx] != null) {
        tpl.actions.splice(idx, 1)
        this.save()
      }
    },

    /** 交换模板中两个动作的位置 */
    moveAction(templateName, fromIndex, toIndex) {
      const tpl = this.templates.find(t => t.name === templateName)
      if (!tpl) return
      const a = tpl.actions
      if (
        fromIndex < 0 || fromIndex >= a.length ||
        toIndex < 0 || toIndex >= a.length
      ) return
      const tmp = a[fromIndex]
      a[fromIndex] = a[toIndex]
      a[toIndex] = tmp
      this.save()
    },

    /** 设置模板主配色 */
    setColor(templateName, colorValue) {
      const tpl = this.templates.find(t => t.name === templateName)
      if (tpl) {
        tpl.color = colorValue
        this.save()
      }
    },

    /** 清空模板主配色 */
    clearColor(templateName) {
      const tpl = this.templates.find(t => t.name === templateName)
      if (tpl) {
        tpl.color = ''
        this.save()
      }
    },

    /** 添加一个自定义色（去重） */
    addCustomColor(templateName, name, value) {
      const tpl = this.templates.find(t => t.name === templateName)
      if (!tpl) return
      tpl.customColors = tpl.customColors || []
      const exists = tpl.customColors.some(c => c.value.toLowerCase() === value.toLowerCase())
      if (!exists) {
        tpl.customColors.unshift({
          name,
          value
        })
        this.save()
      }
    },

    /** 删除自定义色 */
    removeCustomColor(templateName, idx) {
      const tpl = this.templates.find(t => t.name === templateName)
      if (tpl?.customColors && tpl.customColors[idx]) {
        tpl.customColors.splice(idx, 1)
        this.save()
      }
    }
  }
})