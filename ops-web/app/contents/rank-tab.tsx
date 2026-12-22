"use client";

// 榜单与问答（矩阵 P-15.2.2 / 15.2.3）。
//
// 同一个 tab 里两块，因为它们是首页「内容位」的两种填充物：
// 榜单填货架，问答填信任。分成两页会让人以为可以只做一半。
// 两块各是一张表，状态与弹窗互不相干，各在自己的文件里。
import { RankingSection } from "./ranking-section";
import { QuestionSection } from "./question-section";
import type { ContentsCopy } from "./copy";

export function RankTab({ c, canEdit }: { c: ContentsCopy; canEdit: boolean }) {
  return (
    <>
      <RankingSection c={c} canEdit={canEdit} />
      <QuestionSection c={c} canEdit={canEdit} />
    </>
  );
}
