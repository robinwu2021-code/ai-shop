"use client";

// 套餐目录：经营类型 · 业务端 · 套餐档位与发布，一次只看一张表。
//
// 编辑权 (commerce:catalog:edit)与发布权 (commerce:catalog:publish)分开：
// 起草谁都能起草，冻结给门店买只能是有发布权的人。
import * as React from "react";
import { HelpNote } from "@/components/ui/help-note";
import { Tabs } from "@/components/ui/tabs";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { EndsSection } from "./catalog-ends";
import { PlansSection } from "./catalog-plans";
import { TypesSection } from "./catalog-types";
import type { MallCopy } from "./shared";

export function CatalogTab({ c, canEdit, canPublish }: { c: MallCopy; canEdit: boolean; canPublish: boolean }) {
  const [view, setView] = React.useState("types");
  return (
    <div className="space-y-4">
      {!canEdit && <ReadOnlyNotice what={c.catalogEditWhat} perm="commerce:catalog:edit" note={c.catalogEditNote} />}
      <HelpNote>{c.catalogHelp}</HelpNote>
      <Tabs value={view} onChange={setView}
        tabs={[{ key: "types", label: c.secTypes }, { key: "ends", label: c.secEnds }, { key: "plans", label: c.secPlans }]} />
      {view === "types" && <TypesSection c={c} canEdit={canEdit} canPublish={canPublish} />}
      {view === "ends" && <EndsSection c={c} canEdit={canEdit} />}
      {view === "plans" && <PlansSection c={c} canEdit={canEdit} canPublish={canPublish} />}
    </div>
  );
}
