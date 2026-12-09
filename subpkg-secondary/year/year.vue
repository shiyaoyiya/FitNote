<!--
 * ============================================================
 * 页面：年度总览（年度日历热力图，一屏一年，12 个月迷你日历）
 * 路由：/subpkg-secondary/year/year
 *       入口：首页"年度总览"卡片 navigateTo 进入
 * 职责：按年展示训练热力图 —— 每个年份占满一屏，4 行 3 列排布 12 个
 *       迷你月历；有训练的日期按当天模板颜色填色，今天蓝色高亮；
 *       顶部显示该年总训练天数；点某月跳转回训练日首页定位到该月。
 *       滚动带整屏吸附（类似分页效果），向下滑懒加载更早年份。
 * 数据流：纯本地，不依赖后端 —— 颜色从 dayDataCacheStore 读
 *        fitness_daydata_YYYY-MM-DD 训练日数据：优先当天自定义色，
 *        其次模板色（模板未存色则查全局 fitness_templates，
 *        有氧模板默认马尔斯绿 #01847f）；总训练天数 = 当年有颜色的格子数。
 * ============================================================
 -->
<template>
  <view class="container year-container" :class="{ dark: daySettingsStore.isDarkMode, light: !daySettingsStore.isDarkMode }">
    <!-- 外部垂直滚动容器：scrollTop 由 snapTo 程序化控制实现整屏吸附 -->
    <scroll-view class="year-scroll-container" scroll-y="true" :scroll-with-animation="true"
      :scroll-top="scrollTop" @scrolltolower="onScrollToLower" @scroll="onScroll">

      <!-- 年份列表：每年一个 100vh 区块，懒加载逐年向下追加 -->
      <view v-for="yearData in yearList" :key="yearData.year" class="year-section">
        <!-- 年份标题行：年份 + 该年累计训练天数 -->
        <view class="year-header">
          <text class="year-title">{{ yearData.year }} 年 · 共训练{{ yearData.totalDays }}天</text>
        </view>

        <!-- 四行三列的 12 个月布局（33% 宽换行） -->
        <view class="year-grid">
          <view v-for="monthObj in yearData.months" :key="monthObj.monthIndex" class="month-block"
            @click.stop="selectMonth(yearData.year, monthObj.monthIndex)">

            <!-- 月份标签：本月高亮为蓝色 -->
            <view class="month-label">
              <text class="month-text" :style="getMonthLabelStyle(yearData.year, monthObj.monthIndex)">
                {{ monthObj.monthIndex + 1 }}月
              </text>
            </view>

            <!-- 星期缩写行（小号字体） -->
            <view class="weekday-row-sm">
              <text class="weekday-sm">日</text>
              <text class="weekday-sm">一</text>
              <text class="weekday-sm">二</text>
              <text class="weekday-sm">三</text>
              <text class="weekday-sm">四</text>
              <text class="weekday-sm">五</text>
              <text class="weekday-sm">六</text>
            </view>

            <!-- 当月天数网格：格子样式与文字色都预先算进数据结构，
                 模板里不再调用任何方法（原来每格最多 3 次方法调用 × 420 格） -->
            <view class="month-days-grid">
              <view v-for="date in monthObj.days" :key="date.key" class="day-cell-sm" :style="date.cellStyle">
                <text v-if="!date.empty" class="day-text-sm" :style="{ color: date.textColor }">{{ date.day }}</text>
              </view>
            </view>
          </view>
        </view>
      </view>
      <!-- 底部占位：保证滚动内容始终高于容器，scrolltolower 才能触发懒加载 -->
      <view class="scroll-spacer"></view>
    </scroll-view>
  </view>
</template>

<script>
  import {
    useDayDataCacheStore
  } from '@/stores/dayDataCache.js';
  import {
    useDaySettingsStore
  } from '@/stores/daySettings.js';
  import {
    afterFirstPaint,
    runChunked
  } from '@/utils/pageLoad.js';
  import {
    getDayDataDates
  } from '@/utils/dayKeys.js';

  // 页面转场动画约 300ms：重活等动画结束再跑，点击入口才能"立刻进去"
  const TRANSITION_MS = 350;

  export default {
    data() {
      return {
        daySettingsStore: useDaySettingsStore(),
        currentYear: new Date().getFullYear(), // 起始加载年份（今年）
        yearList: [], // 年份数据数组 [{ year, months, totalDays }]，按年降序
        todayYear: new Date().getFullYear(),   // 今天所属年/月（用于高亮"今天"和本月标签）
        todayMonth: new Date().getMonth(),
        DAYDATA_PREFIX: 'fitness_daydata_',
        dayDataCacheStore: null,
        earliestYear: null, // 本地训练数据中最早的年份（懒加载下限）
        lastKnownDates: '', // 用于检测训练数据变化的标记
        // ===== 整屏吸附效果相关 =====
        scrollTop: 0,   // 程序控制的滚动位置（用于 snapTo 吸附动画）
        isSnapping: false, // 吸附动画进行中锁定，期间不响应新的吸附判定
        snapTarget: null,  // 当前吸附目标 scrollTop
        sectionHeight: 0,  // 一屏高度（px），与 .year-section 的 100vh 一致
        snapTimer: null,   // 吸附锁定时长兜底
      };
    },
    created() {
      // 非响应式实例字段：避免被 setData 序列化、也避免大 Map/Set 走响应式代理
      this._existingDates = null;  // 真正存在 daydata 键的日期集合（一次 getStorageInfoSync 得出）
      this._statTasks = [];        // 分片统计任务，卸载时统一 cancel
      this._globalTplCache = null; // 全局模板表缓存（原来每个日期都读一次 storage）
      this._dayObjMap = new Map(); // 日期 → 格子对象，分片上色时直接定位
      this._entered = false;       // 是否已经进入过一次（首次 onShow 不重复计算）
      this.templateColorCache = new Map(); // 日期→模板色 缓存（不进 data，避免 400 次代理读写）
      this.loadedYears = new Set();        // 已加载进 yearList 的年份
      this._deferTimers = [];              // 推迟执行的重活定时器，卸载时统一取消
    },
    /**
     * 页面加载：只做"轻活"——索引、日历骨架，立刻出第一帧；
     * 颜色与训练天数等重活放到首帧之后分片执行（见 scheduleYearStats）。
     */
    onLoad(options) {
      // 只保留单键读取的轻活（避免主题闪烁）；其余全部推到转场动画之后
      this.daySettingsStore.load()

      this.dayDataCacheStore = useDayDataCacheStore();
      uni.setNavigationBarTitle({
        title: '年度总览'
      });

      // 首屏：只同步搭日历骨架（纯计算、零 storage 读取、零系统信息读取），立刻出第一帧
      this.appendYearSkeleton(this.currentYear);
      // 重活（索引 / 键集合 / 系统高度 / 颜色统计）统一推到转场动画结束之后：
      // onLoad 里任何一次 getStorageInfoSync / getSystemInfoSync 都是同步阻塞，
      // 会让"点击 → 页面出现"整段卡住，必须移出首屏路径。
      this.deferHeavy(() => {
        this.loadHeavyInit();
      });
    },
    /** 从训练日页返回时：重建索引、清颜色缓存、重算已加载年份（分片执行，不阻塞首帧） */
    onShow() {
      // 首次进入由 onLoad 负责，这里不重复计算
      if (!this._entered) {
        this._entered = true;
        return;
      }
      if (!this.dayDataCacheStore) return;

      // 返回时的重活同样推到转场动画之后，避免返回动画被同步 storage 读取卡住
      this.deferHeavy(() => {
        // 强制重建索引，而不是使用缓存的索引
        this.dayDataCacheStore.buildIndex();
        // 每次回来都清空颜色缓存与全局模板缓存，确保显示最新数据
        //（日数据本身不用清：外部写入已由脏标记作废对应日期）
        this.templateColorCache.clear();
        this._globalTplCache = null;
        this.buildExistingDateSet();

        // 更新最早年份（可能变化）
        const newEarliestYear = this.dayDataCacheStore.getEarliestYear();
        if (newEarliestYear !== this.earliestYear) {
          this.earliestYear = newEarliestYear;
        }

        // 重新加载已加载年份：骨架立刻重建，统计分片补齐
        if (this.yearList.length > 0) {
          this.rebuildYearList(true);
        }
      });
    },

    /** 页面布局完成后：用实际 scroll-view 高度校准一屏高度，吸附边界才准 */
    onReady() {
      // 用实际 scroll-view 高度精确校准一屏高度，确保吸附边界准确
      this.measureSectionHeight();
    },

    /** 离开页面：清理吸附定时器、释放数据，避免内存占用 */
    onUnload() {
      if (this.snapTimer) {
        clearTimeout(this.snapTimer);
        this.snapTimer = null;
      }
      // 取消还在排队的推迟重活
      if (this._deferTimers && this._deferTimers.length) {
        this._deferTimers.forEach(t => clearTimeout(t));
        this._deferTimers = [];
      }
      // 中止所有还在排队分片统计任务
      this.cancelStatTasks();
      this.isSnapping = false;
      this.yearList = [];
      this.loadedYears.clear();
      this.templateColorCache.clear();
      this._dayObjMap.clear();
      this._existingDates = null;
      this._globalTplCache = null;
    },

    methods: {
      /**
       * 把重活推迟到转场动画结束之后执行（并记录句柄，页面卸载时统一取消，
       * 避免回调打在已经销毁的实例上）。
       */
      deferHeavy(fn) {
        this._deferTimers.push(afterFirstPaint(fn, TRANSITION_MS));
      },

      /**
       * 首屏之后的重活（转场动画播完才跑）：
       * 索引、存在数据的日期集合、系统窗口高度、该年颜色与训练天数统计。
       * 全部不在 onLoad 里，避免同步 storage / 系统信息读取卡住页面进入。
       */
      loadHeavyInit() {
        try {
          this.dayDataCacheStore.loadIndex();
          this.earliestYear = this.dayDataCacheStore.getEarliestYear();
        } catch (e) {}
        // 存在数据的日期集合：后续只读这些日期，避免对 365 个空日期做无效同步读取
        this.buildExistingDateSet();
        // 兜底：一屏高度（getWindowInfo 比 getSystemInfoSync 快得多；再不行留给 onReady 实测）
        this.sectionHeight = this.getWindowHeight();
        this.scheduleYearStats(this.currentYear);
      },

      /** 取窗口高度：优先用轻量的 getWindowInfo，避免 getSystemInfoSync 的同步开销 */
      getWindowHeight() {
        try {
          if (typeof uni.getWindowInfo === 'function') {
            const info = uni.getWindowInfo();
            if (info && info.windowHeight) return info.windowHeight;
          }
        } catch (e) {}
        try {
          return uni.getSystemInfoSync().windowHeight || 0;
        } catch (e) {
          return 0;
        }
      },

      /**
       * 构建"真正存在 daydata 键"的日期集合。
       * 走 utils/dayKeys.js 的共享枚举缓存（首页后台预热已枚举过一次），
       * 命中时零 storage 读取；不再自己同步遍历全部键（400+ 键时几百毫秒）。
       */
      buildExistingDateSet() {
        try {
          this._existingDates = new Set(getDayDataDates());
        } catch (e) {
          // 拿不到键集合就不过滤，退回逐日读取
          this._existingDates = null;
        }
      },

      /** 中止所有排队中的分片统计任务（页面卸载 / 重建前调用） */
      cancelStatTasks() {
        if (this._statTasks && this._statTasks.length) {
          this._statTasks.forEach(t => t.cancel());
        }
        this._statTasks = [];
      },

      /** 取某年需要统计的日期列表：优先用"存在数据的日期集合"，兜底按日历逐日 */
      getYearDates(year) {
        const prefix = `${year}-`;
        if (this._existingDates) {
          const out = [];
          for (const d of this._existingDates) {
            if (d.startsWith(prefix)) out.push(d);
          }
          return out.sort();
        }
        const out = [];
        for (let m = 0; m < 12; m++) {
          const monthDays = new Date(year, m + 1, 0).getDate();
          for (let d = 1; d <= monthDays; d++) {
            out.push(this.formatDate(new Date(year, m, d)));
          }
        }
        return out;
      },

      /**
       * 追加一年的日历骨架（同步、零 storage 读取）：月份格子结构立刻可渲染，
       * 训练天数先给 0，由 scheduleYearStats 分片补齐。
       */
      appendYearSkeleton(year) {
        const months = this.buildBasicMonthStructure(year);
        this.loadedYears.add(year);
        this.yearList.push({
          year: year,
          months,
          totalDays: 0
        });
        // 按年份排序（新的在前面）
        this.yearList.sort((a, b) => b.year - a.year);
        // 登记日期 → 格子对象，供分片上色时直接定位。
        // 注意：必须从响应式数组里「读回来」再登记，这样拿到的是响应式代理，
        // 之后改 color/cellStyle 才会触发重渲染（直接存原始对象改值不会触发）。
        const entry = this.yearList.find(y => y.year === year);
        if (entry) {
          entry.months.forEach(m => {
            m.days.forEach(d => {
              if (!d.empty) this._dayObjMap.set(d.full, d);
            });
          });
        }
      },

      /**
       * 给某个日期格子上色（把颜色/文字色/背景写进格子对象，模板零方法调用）：
       * 今天固定白字 + 有色用色、无色默认蓝；其他日期有色才填色并按亮度选黑/白字。
       * 返回该天的模板色（空串表示无训练数据）。
       */
      applyDayColor(dayObj) {
        if (dayObj.empty) return '';
        const color = this.getTemplateColor(dayObj.full);
        dayObj.color = color;
        if (dayObj.isToday) {
          dayObj.cellStyle = {
            backgroundColor: color || '#0d82cf'
          };
          dayObj.textColor = '#FFFFFF';
        } else if (color) {
          dayObj.cellStyle = {
            backgroundColor: color
          };
          dayObj.textColor = this.getContrastColor(color);
        } else {
          dayObj.cellStyle = {};
          dayObj.textColor = '';
        }
        return color;
      },

      /**
       * 分片统计某年的训练天数并预热颜色缓存：
       * 只遍历真正有数据的日期，片与片之间让出事件循环，页面先出图、数字渐进更新。
       */
      scheduleYearStats(year) {
        const entry = this.yearList.find(y => y.year === year);
        if (!entry) return;
        const dates = this.getYearDates(year);
        let count = 0;
        const task = runChunked(dates, {
          chunkSize: 25,
          onItem: (dateStr) => {
            const dayObj = this._dayObjMap.get(dateStr);
            const color = dayObj ? this.applyDayColor(dayObj) : this.getTemplateColor(dateStr);
            if (color) {
              count++;
              entry.totalDays = count;
            }
          },
          onDone: () => {
            entry.totalDays = count;
          }
        });
        this._statTasks.push(task);
      },

      /** 数据变化后重建：保留已加载年份集合，骨架立刻重建，统计分片补齐 */
      rebuildYearList(immediate = false) {
        const yearsToRebuild = [...this.loadedYears];
        this.cancelStatTasks();
        this._dayObjMap.clear();
        this.yearList = [];
        yearsToRebuild.forEach(year => {
          this.appendYearSkeleton(year);
        });
        // 重活放到转场动画结束之后，避免返回时卡一下；
        // 已经在延迟回调里时（immediate）就直接开算
        const run = () => {
          yearsToRebuild.forEach(year => {
            this.scheduleYearStats(year);
          });
        };
        if (immediate) {
          run();
        } else {
          this.deferHeavy(run);
        }
      },

      /**
       * 懒加载下一个更早的年份：从 currentYear 往前找第一个未加载的年份，
       * 先追加骨架（立刻可见），再分片统计训练天数。
       */
      loadNextYear(callback = null) {
        if (this.earliestYear === null) {
          this.earliestYear = this.dayDataCacheStore.getEarliestYear();
        }

        // 找到下一个未加载的年份
        let yearToLoad = this.currentYear;
        while (this.loadedYears.has(yearToLoad) && yearToLoad >= this.earliestYear) {
          yearToLoad--;
        }

        // 如果没有更多年份需要加载，停止
        if (yearToLoad < this.earliestYear || this.loadedYears.has(yearToLoad)) {
          if (callback) callback();
          return;
        }

        this.appendYearSkeleton(yearToLoad);
        this.scheduleYearStats(yearToLoad);

        if (callback) callback();
      },

      /**
       * 构建某一年 12 个月的日历格子结构：
       * 前置空格让 1 号对齐星期列 → 当月日期 → 后置补空格凑成 7 的倍数，
       * 防止 flex 换行错位。
       */
      // 【核心修正】构建月份结构，确保星期对齐
      buildBasicMonthStructure(year) {
        // 强制转成数字，防止字符串年份导致Date计算异常
        year = Number(year);
        const arr = [];
        const todayStr = this.formatDate(new Date());

        for (let m = 0; m < 12; m++) {
          const firstDay = new Date(year, m, 1);
          const monthDays = new Date(year, m + 1, 0).getDate();
          // 0=周日, 1=周一, ..., 6=周六，和星期行顺序完全对应
          const startDay = firstDay.getDay();

          const days = [];
          // 1. 前置空格：让当月1号对齐到正确的星期列
          for (let i = 0; i < startDay; i++) {
            days.push({
              day: null,
              empty: true,
              key: `empty-pre-${year}-${m}-${i}`, // 单独key防止Vue复用错乱
              color: '',
              textColor: '',
              cellStyle: {},
            });
          }

          // 2. 添加当月日期（颜色/文字色/格子样式先留空，由 applyDayColor 填充）
          for (let d = 1; d <= monthDays; d++) {
            const dt = new Date(year, m, d);
            const fullDate = this.formatDate(dt);
            days.push({
              day: d,
              full: fullDate,
              empty: false,
              isToday: fullDate === todayStr,
              key: `day-${year}-${m}-${d}`,
              color: '',
              textColor: '',
              cellStyle: {},
            });
          }

          // 3. 后置补空格：确保每个月的格子数是7的倍数，防止flex换行错位
          const totalCells = Math.ceil((startDay + monthDays) / 7) * 7;
          for (let i = days.length; i < totalCells; i++) {
            days.push({
              day: null,
              empty: true,
              key: `empty-post-${year}-${m}-${i}`,
              color: '',
              textColor: '',
              cellStyle: {},
            });
          }

          arr.push({
            monthIndex: m,
            days: days
          });
        }
        return arr;
      },

      /**
       * 点击某月：把选中的年月存到本地 storage，再 navigateTo 首页训练日页，
       * 首页 onLoad 读这两个键定位到对应月份。
       */
      // 选择月份
      selectMonth(year, month) {
        console.log('点击月份:', year, month);
        // 保存选中的年月，让首页加载时使用
        uni.setStorageSync('selectedYear', year);
        uni.setStorageSync('selectedMonth', month);
        // 使用 navigateTo 跳转到首页，保持完整页面栈
        uni.navigateTo({
          url: '/pages/index/index'
        });
      },

      // 格式化日期
      formatDate(date) {
        const year = date.getFullYear();
        const month = String(date.getMonth() + 1).padStart(2, '0');
        const day = String(date.getDate()).padStart(2, '0');
        return `${year}-${month}-${day}`;
      },

      /** 取某天绑定的模板名（休息日取第一个模板名，训练日取最后一个） */
      // 获取模板名称
      getTemplateName(fullDate) {
        // 使用store缓存获取数据
        const dayData = this.dayDataCacheStore.getDayData(fullDate);

        if (dayData.isRestDay) {
          const tplNames = Object.keys(dayData.templates || {});
          return tplNames.length > 0 ? tplNames[0] : null;
        }

        if (dayData.templates && typeof dayData.templates === 'object') {
          const tplNames = Object.keys(dayData.templates);
          if (tplNames.length > 0) {
            return tplNames[tplNames.length - 1];
          }
        }
        return null;
      },

      /**
       * 取某天日历格子的背景色（带 Map 缓存）：
       * 优先级 ① 当天自定义色（休息日/普通） → ② 当天绑定模板上存的色
       *       → ③ 全局模板表 fitness_templates 里的色 → ④ 有氧默认马尔斯绿
       *       → ⑤ 有模板但没色给浅蓝兜底。
       * 返回空串表示当天无训练数据。
       */
      // 获取模板颜色（带缓存）
      getTemplateColor(fullDate) {
        if (this.templateColorCache.has(fullDate)) {
          return this.templateColorCache.get(fullDate);
        }

        // 该日期根本没有 daydata 键 → 必然没有颜色，直接缓存空串，
        // 省掉一次同步 storage 读取（原来 365 天每天都读一次）
        if (this._existingDates && !this._existingDates.has(fullDate)) {
          this.templateColorCache.set(fullDate, '');
          return '';
        }

        // 使用store缓存获取数据
        const dayData = this.dayDataCacheStore.getDayData(fullDate);
        let color = '';

        // 1. 休息日颜色
        if (dayData.isRestDay && dayData.color) {
          color = dayData.color;
        }
        // 2. 全局颜色
        else if (dayData.color) {
          color = dayData.color;
        }
        // 3. 模板颜色
        else if (dayData.templates) {
          const tplNames = Object.keys(dayData.templates);
          if (tplNames.length > 0) {
            const lastTplName = tplNames[tplNames.length - 1];
            const tplData = dayData.templates[lastTplName];

            // 优先使用日期数据中保存的模板颜色
            if (tplData && tplData.color) {
              color = tplData.color;
            } else {
              // 如果日期数据中没有颜色，尝试从全局模板中查找（全局模板表只读一次并缓存）
              const tplArr = this.getGlobalTemplates();
              const globalTpl = tplArr.find(t => t.name === lastTplName);
              if (globalTpl && globalTpl.color) {
                color = globalTpl.color;
              }
              // 有氧模板默认色（马尔斯绿），用户自定义颜色优先
              if (!color && tplData && tplData.isAerobic) {
                color = '#01847f';
              }
            }
          }
        }

        // 4. 如果没有找到颜色，但有 templates 数据，使用默认颜色
        if (!color && dayData.templates && Object.keys(dayData.templates).length > 0) {
          color = '#93d5dc';
        }

        this.templateColorCache.set(fullDate, color);
        return color;
      },

      /** 全局模板表（fitness_templates）：整页只读一次 storage，避免逐日期重复读 */
      getGlobalTemplates() {
        if (this._globalTplCache) {
          return this._globalTplCache;
        }
        try {
          const arr = uni.getStorageSync('fitness_templates');
          this._globalTplCache = Array.isArray(arr) ? arr : [];
        } catch (e) {
          this._globalTplCache = [];
        }
        return this._globalTplCache;
      },

      /**
       * 按背景色亮度自动选黑/白文字：用 YIQ 亮度公式
       * (R*299+G*587+B*114)/1000 > 128 用深字，否则白字，保证可读。
       */
      // 计算对比色
      getContrastColor(hex) {
        if (hex && typeof hex === 'object' && 'value' in hex) {
          hex = hex.value;
        }
        if (!hex || typeof hex !== 'string') {
          return '#333333';
        }
        hex = hex.replace(/^#/, '');
        if (hex.length === 3) {
          hex = hex[0] + hex[0] + hex[1] + hex[1] + hex[2] + hex[2];
        }
        const r = parseInt(hex.substr(0, 2), 16);
        const g = parseInt(hex.substr(2, 2), 16);
        const b = parseInt(hex.substr(4, 2), 16);
        const brightness = (r * 299 + g * 587 + b * 114) / 1000;
        return brightness > 128 ? '#333333' : '#FFFFFF';
      },
      /**
       * 统计某年训练总天数（同步版，兜底用）：遍历当年 365/366 天，
       * getTemplateColor 返回非空（即有训练数据）的天数累加。
       * 常规路径走 scheduleYearStats（只遍历有数据的日期 + 分片），这里仅保留给外部调用。
       */
      countYearTrainingDays(year) {
        let total = 0;
        for (const dateStr of this.getYearDates(year)) {
          if (this.getTemplateColor(dateStr)) total++;
        }
        return total;
      },
      /** 本月的月份标签高亮为蓝色 */
      getMonthLabelStyle(year, monthIndex) {
        if (monthIndex === this.todayMonth && year === this.todayYear) {
          return {
            color: '#117bca'
          };
        }
        return {};
      },
      // 测量一屏高度
      measureSectionHeight() {
        try {
          uni.createSelectorQuery().in(this).select('.year-scroll-container').boundingClientRect(rect => {
            if (rect && rect.height > 0) {
              this.sectionHeight = rect.height;
            }
          }).exec();
        } catch (e) {}
      },

      /** 按需预加载目标屏对应的年份（最多向前预取 60 屏防御死循环） */
      // 确保某一屏已加载（按需懒加载，最多加载到目标屏）
      ensureYearLoaded(targetIndex) {
        let guard = 0;
        while (this.yearList.length <= targetIndex && guard < 60) {
          const before = this.yearList.length;
          this.loadNextYear();
          guard++;
          if (this.yearList.length === before) break;
        }
      },

      /**
       * 吸附到目标 scrollTop：先确保目标屏已加载，限制在已加载范围内，
       * 然后通过改 scrollTop 触发吸附动画，700ms 兜底解锁。
       */
      // 吸附到指定位置（一次只移动一屏）
      snapTo(target) {
        const H = this.sectionHeight;
        if (!H || this.yearList.length <= 0) return;

        // 先确保目标屏已加载
        this.ensureYearLoaded(Math.floor(target / H));

        // 限制目标不超出已加载范围，避免跳到未加载的年份
        const maxTarget = (this.yearList.length - 1) * H;
        if (target > maxTarget) target = maxTarget;
        if (target < 0) target = 0;

        if (Math.abs(target - this.scrollTop) < 1) return;

        this.isSnapping = true;
        this.snapTarget = target;
        this.$nextTick(() => {
          this.scrollTop = target;
          if (this.snapTimer) clearTimeout(this.snapTimer);
          this.snapTimer = setTimeout(() => {
            this.isSnapping = false;
            this.snapTarget = null;
          }, 700);
        });
      },

      /** 滚动到底部：懒加载更早一个年份 */
      // 滚动到底部，加载下一年份
      onScrollToLower() {
        console.log('滚动到底部，加载更多年份');
        this.loadNextYear();
      },

      /**
       * 滚动吸附判定：离开当前屏超过 2/3 就吸附到下一屏；
       * 离开不足 1/3 就吸附回当前屏；中间区间不吸附，让用户自由停。
       */
      // 滚动事件（实现吸附）
      onScroll(e) {
        const H = this.sectionHeight;
        if (!H) return;
        const st = e.detail.scrollTop;

        // 吸附动画进行中：等待到达目标后解锁
        if (this.isSnapping) {
          if (this.snapTarget !== null && Math.abs(st - this.snapTarget) < 2) {
            this.isSnapping = false;
            this.snapTarget = null;
            this.scrollTop = st;
            if (this.snapTimer) {
              clearTimeout(this.snapTimer);
              this.snapTimer = null;
            }
          }
          return;
        }

        const index = Math.floor(st / H);
        const offset = st - index * H;

        // 上划：下一个年份占屏超过 2/3，吸附到下一屏
        if (offset > H * (2 / 3)) {
          this.snapTo((index + 1) * H);
        } else if (offset < H * (1 / 3)) {
          // 下划：当前年份重新占屏超过 2/3，吸附回当前屏
          this.snapTo(index * H);
        }
      }
    }
  };
</script>

<style lang="scss" scoped>
  .year-container {
    min-height: 100vh;
    background: var(--bg-primary);
    padding-bottom: env(safe-area-inset-bottom);
  }

  .year-scroll-container {
    height: 100vh;
  }

  .scroll-spacer {
    height: 2px;
  }

  .year-section {
    height: 100vh;
    border-bottom: 2rpx solid var(--border-color);
  }

  .year-header {
    padding: 30rpx 20rpx;
    text-align: center;
  }

  .year-title {
    font-size: 32rpx;
    font-weight: bold;
    color: var(--text-primary);
  }

  .year-grid {
    display: flex;
    flex-wrap: wrap;
    justify-content: space-between;
  }

  .month-block {
    width: calc(33.333% - 1rpx);
    padding: 10rpx;
    box-sizing: border-box;
    cursor: pointer;
    margin-bottom: 5rpx;
  }

  .month-label {
    margin-bottom: 10rpx;
    margin-left: 10rpx;
    pointer-events: none;
  }

  .month-text {
    font-size: 28rpx;
    font-weight: bold;
    color: var(--text-primary);
    pointer-events: none;
  }

  .weekday-row-sm {
    display: flex;
    justify-content: space-around;
    margin-bottom: 5rpx;
    pointer-events: none;
  }

  .weekday-sm {
    font-size: 16rpx;
    color: var(--text-muted);
    width: 36rpx;
    text-align: center;
    pointer-events: none;
  }

  .month-days-grid {
    display: flex;
    flex-wrap: wrap;
    pointer-events: none;
  }

  .day-cell-sm {
    width: 28rpx;
    height: 40rpx;
    display: flex;
    align-items: center;
    justify-content: center;
    border-radius: 5rpx;
    margin: 2rpx 2rpx;
    pointer-events: none;
  }

  .day-text-sm {
    font-size: 18rpx;
    color: var(--text-primary);
    pointer-events: none;
  }

  .dark {
    .year-title {
      color: var(--text-primary);
    }

    .month-text {
      color: var(--text-primary);
    }

    .weekday-sm {
      color: var(--text-muted);
    }

    .day-text-sm {
      color: var(--text-secondary);
    }
  }

  .light {
    background: linear-gradient(to bottom, var(--bg-primary) 0%, var(--bg-secondary) 100%);

    .year-title {
      color: var(--text-primary);
    }

    .month-block {
      background: var(--bg-tertiary);
    }

    .month-text {
      color: var(--text-primary);
    }

    .weekday-sm {
      color: var(--text-muted);
    }

    .day-text-sm {
      color: var(--text-secondary);
    }

    .year-section {
      border-bottom-color: var(--border-color);
    }
  }

  .year-container.light {
    background: var(--bg-primary);
  }

  .year-container.light .year-title {
    color: var(--text-primary);
  }

  .year-container.light .month-text {
    color: var(--text-primary);
  }

  .year-container.light .weekday-sm {
    color: var(--text-muted);
  }

  .year-container.light .day-text-sm {
    color: var(--text-secondary);
  }

  .year-container.light .year-section {
    border-bottom-color: var(--border-color);
  }

  .year-container.light .month-block {
    background: var(--bg-tertiary);
  }
</style>
