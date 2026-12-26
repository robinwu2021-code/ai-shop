import { isPhone } from "@ai-shop/core/validate";

/** 代客下单收的手机号：大陆 11 位、台湾 09 或 886 开头，其他市场带 +区号。与后端 PhoneRegions 认得的写法一致。 */
export function isCustomerPhone(v: string | undefined | null): boolean {
  return isPhone(v) || /^(09\d{8}|8860?9\d{8}|\+[1-9]\d{6,19})$/.test((v ?? "").trim());
}
