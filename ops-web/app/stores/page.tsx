"use client";

// 门店主页治理（矩阵 P-10.1）—— 一期的**主获客路径**（ADR-004：增长靠商家自带客流）。
// 平台侧管三件事：店招/公告的合规审核、店铺码供给（BD 地推印刷）、获客效果度量。
// 主页模板配置（P-10.1.1）故意不做：C 端门店主页未定稿，先做模板等于两头返工。
// 本文件只做页签、权限判断、挂载；四个页签各自成文件，互不共用状态。
import { Suspense } from "react";
import { useCan } from "@/lib/use-can";
import { useCopy } from "@/lib/use-copy";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { AuditTab } from "./audit-tab";
import { STORES_COPY } from "./copy";
import { EffectTab } from "./effect-tab";
import { QrcodeTab } from "./qrcode-tab";
import { TemplateTab } from "./template-tab";

const TAB_KEYS = ["audit", "template", "qrcode", "effect"] as const;

export default function StoresPage() {
  return <Suspense fallback={null}><StoresInner /></Suspense>;
}

function StoresInner() {
  const c = useCopy(STORES_COPY);
  const tabs = useNavTabs("/stores", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);

  // 模板配置沿用店招审核的权限：都是「平台改商家门面」这一类动作
  const canAudit = allow("store:page:audit");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "audit" && (
        <>
          {!canAudit && <ReadOnlyNotice what={c.readOnlyWhat} perm="store:page:audit" note={c.readOnlyNote} className="mb-3" />}
          <AuditTab c={c} canAudit={canAudit} />
        </>
      )}
      {tab === "template" && (
        <>
          {!canAudit && <ReadOnlyNotice what={c.templateReadOnlyWhat} perm="store:page:audit" className="mb-3" />}
          <TemplateTab c={c} canEdit={canAudit} />
        </>
      )}
      {tab === "qrcode" && <QrcodeTab c={c} canExport={allow("store:qrcode:export")} />}
      {tab === "effect" && <EffectTab c={c} />}
    </div>
  );
}
