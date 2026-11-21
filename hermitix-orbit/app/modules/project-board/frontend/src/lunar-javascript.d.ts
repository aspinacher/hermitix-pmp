/**
 * 极简类型声明：`lunar-javascript` 未带 .d.ts。只声明本站用到的一小撮 API。
 * `HolidayUtil.getHoliday` 内置**中国法定节假日数据**（含调休），据此判工作日。
 */
declare module 'lunar-javascript' {
  export interface Holiday {
    getName(): string
    isWork(): boolean
    getTarget(): string
  }
  export interface Lunar {
    getMonth(): number
    getDay(): number
    getYearInGanZhi(): string
    getMonthInChinese(): string
    getDayInChinese(): string
    getJieQi(): string
    getFestivals(): string[]
    getOtherFestivals(): string[]
    getSolar(): Solar
  }
  export const Lunar: {
    fromYmd(year: number, month: number, day: number): Lunar
  }
  export interface Solar {
    getYear(): number
    getMonth(): number
    getDay(): number
    getFestivals(): string[]
    getOtherFestivals(): string[]
    getLunar(): Lunar
  }
  export const Solar: {
    fromYmd(year: number, month: number, day: number): Solar
    fromDate(date: Date): Solar
  }
  export const HolidayUtil: {
    getHoliday(year: number, month: number, day: number): Holiday | null
  }
}
