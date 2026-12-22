"use client";

// 商品与类目（矩阵 P-3）。商家能入驻但没有商品池时，整条交易链路是空的 ——
// C 端逛不到东西、订单没有 SKU、团购没有商品可配。
//
// 本文件只管页签、权限判断与挂载；列表、筛选、弹窗都在各自的 *-tab.tsx 里。
import { Suspense } from "react";
import { useCopy } from "@/lib/use-copy";
import { PRODUCTS_COPY } from "./copy";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCan } from "@/lib/use-can";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { GoodsTab } from "./goods-tab";
import { PresaleTab } from "./presale-tab";
import { GoodsAuditTab } from "./goods-audit-tab";
import { SpecTemplateTab } from "./spec-template-tab";
import { SpecLibraryTab } from "./spec-library-tab";
import { CategorySpecTab } from "./category-spec-tab";
import { CategoryPayModeTab } from "./category-pay-mode-tab";
import { CategoriesTab } from "./categories-tab";
import { SpuStdTab } from "./spu-std-tab";
import { TopicsTab } from "./topics-tab";
import { StatsTab } from "./stats-tab";
import { BannedWordTab } from "./banned-word-tab";

const TAB_KEYS = ["categories", "skus", "audit", "stock", "templates",
  // 规格库（V195）：通用 / 专用 / 类目×规格 —— 三件事分成三页，见 lib/nav.ts 的说明
  "spec-common", "spec-special", "category-spec", "category-pay-mode",
  "spu-std", "topics", "stats", "banned-word"] as const;   // 顺序与 lib/nav.ts 的叶子一致

export default function ProductsPage() {
  return <Suspense fallback={null}><ProductsInner /></Suspense>;
}

function ProductsInner() {
  const c = useCopy(PRODUCTS_COPY);
  const tabs = useNavTabs("/products", TAB_KEYS);
  const allow = useCan();
  const [tab, setTab] = usePageTab(tabs);

  const canAudit = allow("product:sku:audit");
  const canEditCategory = allow("product:category:update");
  // 规格库是另一对码：类目权限还兼着资质门槛，而改规格影响所有商家的建品页
  const canEditSpec = allow("product:spec:update");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "categories" && <CategoriesTab c={c} canEdit={canEditCategory} canEditSpec={canEditSpec} />}

      {tab === "skus" && (
        <>
          {!canAudit && <ReadOnlyNotice what={c.readOnlyWhat} perm="product:sku:audit" note={c.readOnlyNote} className="mb-3" />}
          <GoodsTab c={c} canAudit={canAudit} />
        </>
      )}
      {tab === "audit" && <GoodsAuditTab c={c} canAudit={canAudit} />}
      {tab === "stock" && <PresaleTab c={c} canEdit={allow("product:stock:update")} />}

      {/* 标准品库：后端 V166 就通了，缺的一直是运营录入这一步 —— 没有它整个功能是锁着的 */}
      {tab === "spu-std" && <SpuStdTab c={c} canEdit={allow("product:std:update")} />}
      {tab === "topics" && <TopicsTab c={c} canEdit={allow("product:topic:update")} />}
      {tab === "stats" && <StatsTab c={c} />}
      {tab === "banned-word" && <BannedWordTab c={c} />}

      {/* 规格模板（P-3.4 / E27）：平台侧终于有了维护入口 —— B-4.4 商家选到的不再是一张空表 */}
      {tab === "templates" && <SpecTemplateTab c={c} canEdit={canEditCategory} />}
      {/* 通用与专用是同一个组件的两个分区：判据是「值的含义是否跨类目一致」，
          而不是两套数据 —— 拆成两个组件只会让两边的编辑逻辑各漂各的 */}
      {tab === "spec-common" && <SpecLibraryTab c={c} universal canEdit={canEditSpec} />}
      {tab === "spec-special" && <SpecLibraryTab c={c} universal={false} canEdit={canEditSpec} />}
      {tab === "category-spec" && <CategorySpecTab c={c} canEdit={canEditSpec} />}

      {/* 类目策略：能不能当面付。权限跟类目走，不跟规格走 */}
      {tab === "category-pay-mode" && <CategoryPayModeTab c={c} canEdit={canEditCategory} />}
    </div>
  );
}
