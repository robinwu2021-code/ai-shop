"use client";

// 商家治理（矩阵 P-11.1）。本文件只做三件事：页签、权限判断、挂载。
// 每个菜单项的列表、查询、筛选与弹窗都在各自的 *-tab.tsx 里，互不共用状态。
import { Suspense, useEffect } from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCopy } from "@/lib/use-copy";
import { useCan } from "@/lib/use-can";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { useLegacyPayTabRedirect } from "@/app/payment-center/module";
import { MERCHANTS_COPY } from "./copy";
// 准入与保证金单独成块：它是「让不让他卖」那组决定，与档案/处置不同
import { AdmissionTab } from "./admission-tab";
import { CategoryTab } from "./authorize-tab";
import { BanTab } from "./ban-tab";
import { CreditTab } from "./credit-tab";
import { MerchantListTab } from "./merchant-list-tab";
import { ModeRiskTab } from "./mode-risk-tab";
import { OnBehalfTab } from "./on-behalf-tab";
import { OnboardingTab } from "./onboarding-tab";
import { PlanDefsTab } from "./plan-defs-tab";
import { PlansTab } from "./plans-tab";
import { QualificationTab } from "./qualification-tab";
// 门店档案（P-11.2.1）：主体的下一层实体，与「准入与保证金」里那份窄投影不是一回事
import { StoresTab } from "./stores-tab";
import { VerifyTab } from "./verify-tab";

const TAB_KEYS = ["audit", "list", "stores", "categories", "qualifications", "verify", "credit", "admission", "onboarding", "mode-risk", "ban", "plans", "plan-defs"] as const;

export default function MerchantsPage() {
  return <Suspense fallback={null}><MerchantsInner /></Suspense>;
}

function MerchantsInner() {
  const c = useCopy(MERCHANTS_COPY);
  const router = useRouter();
  const search = useSearchParams();
  useLegacyPayTabRedirect("/merchants"); // 支付商户、渠道进件、支付渠道已移到支付中心（V686）
  useEffect(() => {
    if (!["on-behalf", "self-operated"].includes(search.get("tab") ?? "")) return;
    const next = new URLSearchParams(search.toString());
    if (next.get("tab") === "self-operated") next.set("type", "SELF_OPERATED");
    next.delete("tab");
    router.replace("/merchants" + (next.size ? "?" + next.toString() : ""));
  }, [router, search]);
  const tabs = useNavTabs("/merchants", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);

  const canAudit = allow("merchant:apply:audit");
  const canVerify = allow("merchant:verify:grant");
  const canGrantCat = allow("merchant:category:grant");
  const canBan = allow("merchant:merchant:ban");
  /*
   * 这个码**不在任何角色的码表里**，只有持 "*" 的超管能过。
   * 所以这里对绝大多数运营是 false —— 那正是要的：入口看得见（知道有这件事），
   * 但点不动，且 ReadOnlyNotice 会说清卡在哪个码上。
   */
  const canSelfOp = allow("merchant:selfop:create");
  // 与 canSelfOp 分开：那个只给超管，这个要给 BD。合成一个就是放宽
  const canOnBehalf = allow("merchant:apply:onbehalf");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "audit" && <OnBehalfTab c={c} canSubmit={canOnBehalf} canAudit={canAudit} canSelfOp={canSelfOp} initialType={search.get("type")==="SELF_OPERATED" || search.get("tab")==="self-operated"?"SELF_OPERATED":""} canReadSubscription={allow("commerce:subscription:read")} />}

      {tab === "categories" && (
        <>
          {!canGrantCat && <ReadOnlyNotice what={c.authorizeReadOnlyWhat} perm="merchant:category:grant" className="mb-3" />}
          <CategoryTab c={c} canGrant={canGrantCat} />
        </>
      )}

      {tab === "verify" && (
        <>
          {!canVerify && <ReadOnlyNotice what={c.authorizeReadOnlyWhat} perm="merchant:verify:grant" className="mb-3" />}
          <VerifyTab c={c} canGrant={canVerify} />
        </>
      )}

      {tab === "list" && <MerchantListTab c={c} />}

      {tab === "stores" && <StoresTab c={c} />}

      {tab === "plans" && <PlansTab c={c} />}

      {tab === "plan-defs" && <PlanDefsTab c={c} />}

      {tab === "credit" && <CreditTab c={c} />}

      {tab === "admission" && <AdmissionTab c={c} />}
      {tab === "qualifications" && <QualificationTab c={c} />}
      {tab === "mode-risk" && <ModeRiskTab c={c} />}
      {tab === "onboarding" && <OnboardingTab c={c} />}

      {tab === "ban" && (
        <>
          {!canBan && <ReadOnlyNotice what={c.banReadOnlyWhat} perm="merchant:merchant:ban" className="mb-3" />}
          <BanTab c={c} canBan={canBan} />
        </>
      )}
    </div>
  );
}
