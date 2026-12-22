"use client";

// 员工与权限（矩阵 P-1.1 + §2.3）。它是整个平台端权限的基准面。
//
// 敏感操作二次校验（P-1.1.5）**不单独成页**：它是动作上的一层 —— 停用管理员、
// 授予高危权限时要求手输确认，与资金域的分账下发同一套做法。
//
// 每个页签各自一个文件，列表、筛选与弹窗都在里面；这里只有页签、权限判断和挂载。
import { Suspense, useState } from "react";
import { useCopy } from "@/lib/use-copy";
import { usePageTab, useNavTabs } from "@/lib/use-page-tab";
import { useCan } from "@/lib/use-can";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { TabHeader } from "@/components/ui/tab-header";
import { AuditTab } from "./audit-tab";
import { BizRolesSection } from "./biz-roles";
import { IAM_COPY } from "./copy";
import { InitialPasswordDrawer, type InitialPassword } from "./initial-password-drawer";
import { MenuTab } from "./menu-tab";
import { RolesTab } from "./roles-tab";
import { StaffsTab } from "./staffs-tab";

const TAB_KEYS = ["staffs", "roles", "templates", "menu", "audit"] as const;

export default function IamPage() {
  return <Suspense fallback={null}><IamInner /></Suspense>;
}

function IamInner() {
  const c = useCopy(IAM_COPY);
  const tabs = useNavTabs("/iam", TAB_KEYS);
  const allow = useCan();
  /*
   * 切页签会卸载上一个页签，开着的编辑抽屉与没保存的表单随之消失 —— 这是要的。
   * 唯独初始密码**不能**跟着没：它是「只能看这一次」的展示，所以状态放在页面这一层。
   */
  const [tab, setTab] = usePageTab(tabs);
  const [initialPassword, setInitialPassword] = useState<InitialPassword | null>(null);

  const canGrant = allow("iam:role:grant");
  // 账号的新建、启停、改角色/数据域、免二次验证：后端（OpsPlatformController）一律判 iam:staff:update，
  // 不借用 role:grant —— 借了会让「只管账号」的人点得进、保存被 403，「只管角色」的人反而能改账号
  const canStaff = allow("iam:staff:update");

  return (
    <div>
      <TabHeader tabs={tabs} value={tab} onChange={setTab} />

      {tab === "staffs" && !canStaff && (
        <ReadOnlyNotice what={c.readOnlyWhat} perm="iam:staff:update" note={c.readOnlyNote} className="mb-3" />
      )}
      {(tab === "roles" || tab === "menu") && !canGrant && (
        <ReadOnlyNotice what={c.readOnlyWhat} perm="iam:role:grant" note={c.readOnlyNote} className="mb-3" />
      )}

      {tab === "staffs" && (
        <StaffsTab c={c} canStaff={canStaff} canGrant={canGrant} onInitialPassword={setInitialPassword} />
      )}
      {tab === "roles" && <RolesTab c={c} canGrant={canGrant} canViewPayScope={allow("pay:data-scope:view")} />}
      {tab === "templates" && allow("iam:template:read") && (
        <BizRolesSection canEdit={allow("iam:template:edit")} canPublish={allow("iam:template:publish")} />
      )}
      {tab === "menu" && <MenuTab c={c} canGrant={canGrant} />}
      {tab === "audit" && (allow("iam:audit:read")
        ? <AuditTab c={c} />
        : <ReadOnlyNotice what={c.auditReadOnlyWhat} perm="iam:audit:read" />)}

      <InitialPasswordDrawer c={c} value={initialPassword} onClose={() => setInitialPassword(null)} />
    </div>
  );
}
