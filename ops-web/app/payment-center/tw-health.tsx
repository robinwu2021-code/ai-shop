"use client";

// 台湾主流渠道的公共定义（渠道码、显示名）。
// 原审核待办页头的健康卡片取渠道调用、告警、商户密钥三组数据，这些接口 near-pay v2 都已删除，卡片随之下架（运营端支付菜单重构 2026-12-05 §4）。
import type { TwCopy } from "./tw-copy";

/** 台湾主流渠道（运营管理范围） */
export const TW_CHANNELS = ["NEWEBPAY", "LINEPAY", "JKOPAY"] as const;
export type TwChannel = (typeof TW_CHANNELS)[number];
export const twChannelLabel = (m: TwCopy, ch: string) => (m as unknown as Record<string, string>)[`ch_${ch}`] ?? ch;
