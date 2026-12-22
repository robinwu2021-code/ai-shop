/** 扫码数的默认统计区间。门店码与获客效果共用：同一个「扫码数」不能有两个默认口径。 */
export const SCAN_WINDOW_DAYS = 30;

export const scanWindow = (to: number, days: number) => ({ from: to - days * 86_400_000, to });
