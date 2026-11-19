import dayjs from 'dayjs'
import { Solar, Lunar, HolidayUtil } from 'lunar-javascript'

/**
 * 农历 / 节假日小工具（日历用）——基于 `lunar-javascript` 的薄封装，收口所有历法细节。
 *
 * <p>① **农历日短标签**：格子里显示的农历文字（节日 / 节气优先，否则「初一 / 廿三」）；
 * ② **农历「月-日」**：把某天换算成 `MM-DD`（农历），用于匹配「按农历重现」的日程（如农历生日）；
 * ③ **农历 → 阳历**：给定年份与农历 `MM-DD`，算出该年对应的阳历日期；
 * ④ **节假日**：`lunar-javascript` 内置中国法定节假日数据（含调休），据此判工作日。</p>
 */

/** 农历日短标签：优先 农历节日 → 节气 → 阳历节日 → 农历日名（初一显示月份）。 */
export function lunarCellLabel(date: dayjs.Dayjs): string {
  try {
    const solar = Solar.fromYmd(date.year(), date.month() + 1, date.date())
    const lunar = solar.getLunar()
    const lunarFestivals = lunar.getFestivals()
    if (lunarFestivals.length > 0) {
      return lunarFestivals[0]
    }
    const jieQi = lunar.getJieQi()
    if (jieQi) {
      return jieQi
    }
    const solarFestivals = solar.getFestivals()
    if (solarFestivals.length > 0) {
      return solarFestivals[0]
    }
    const dayCn = lunar.getDayInChinese()
    return dayCn === '初一' ? `${lunar.getMonthInChinese()}月` : dayCn
  } catch {
    return ''
  }
}

/** 该日的农历「月-日」（`MM-DD`，闰月取绝对值）——用于匹配农历日程。 */
export function lunarMd(date: dayjs.Dayjs): string {
  try {
    const lunar = Solar.fromYmd(date.year(), date.month() + 1, date.date()).getLunar()
    return `${String(Math.abs(lunar.getMonth())).padStart(2, '0')}-${String(lunar.getDay()).padStart(2, '0')}`
  } catch {
    return ''
  }
}

/** 农历「MM-DD」在**给定年份**对应的阳历日期（`YYYY-MM-DD`）；非法 / 无此日返回 null。 */
export function solarOfLunar(year: number, md: string): string | null {
  const match = /^(\d{1,2})-(\d{1,2})$/.exec(md ?? '')
  if (!match) {
    return null
  }
  try {
    const solar = Lunar.fromYmd(year, Number(match[1]), Number(match[2])).getSolar()
    return `${solar.getYear()}-${String(solar.getMonth()).padStart(2, '0')}-${String(solar.getDay()).padStart(2, '0')}`
  } catch {
    return null
  }
}

/** 内置节假日数据（法定节假日 / 调休）：有数据返回 `{ name, work }`（work=true 即**调休上班**），否则 null。 */
export function holidayOf(date: dayjs.Dayjs): { name: string; work: boolean } | null {
  try {
    const holiday = HolidayUtil.getHoliday(date.year(), date.month() + 1, date.date())
    return holiday ? { name: holiday.getName(), work: holiday.isWork() } : null
  } catch {
    return null
  }
}

/** 默认工作日规则：周一~周五为工作日，周六日为休息日（不含节假日数据）。 */
export function weekdayRule(date: dayjs.Dayjs): boolean {
  const dow = date.day()
  return dow !== 0 && dow !== 6
}
