"use client";

// 运营账号：一张账号表。新建、改角色与数据域、启停、免二次验证各走各的入口。
import { useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { toBackendRole } from "@/lib/api/https/dashboard";
import { useAuth, type Role } from "@/lib/auth";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { ROLE_LABEL } from "@/lib/permissions";
import { isSeededAccount } from "@/lib/seeded-accounts";
import type { RoleDef, Staff } from "@/lib/types";
import { fill } from "@/lib/use-copy";
import { usePaging } from "@/lib/use-paging";
import { fmtTime } from "@/lib/utils";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import type { Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { FilterSelect } from "@/components/ui/filter-select";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { InitialPassword } from "./initial-password-drawer";
import { CreateStaffDrawer, EditStaffDrawer, isScopedRole } from "./staff-drawers";
import { useIamRefresh } from "./use-iam-refresh";
import type { IamCopy } from "./copy";

const ROLES = Object.keys(ROLE_LABEL) as Role[];

export function StaffsTab({ c, canStaff, canGrant, onInitialPassword }: {
  c: IamCopy;
  canStaff: boolean;
  canGrant: boolean;
  /** 建号后一次性展示的初始密码交给页面保管：切页签不该把它冲掉 */
  onInitialPassword: (v: InitialPassword) => void;
}) {
  // 角色名走框架层 i18n（`role.*` 中英各一份），不再用 lib/permissions 里那份中文常量 ——
  // 那份是给非 React 处用的，页面上直接渲染它会在英文界面漏出中文。
  const { t } = useI18n();
  const roleLabel = (r: Role) => t(`role.${r}`);
  const refresh = useIamRefresh();
  const { confirm, dialog } = useConfirm();
  /*
   * 自己那行不能编辑、停用、免验证：后端会拒（10420），但**让人点开、改完、点保存才报错，
   * 是最差的一种**。禁用 + 说明理由。
   */
  const myUsername = useAuth((st) => st.username);

  const { page, setPage, size, setSize } = usePaging();
  const [keyword, setKeyword] = useState("");
  const [role, setRole] = useState("");
  const [enabled, setEnabled] = useState("");
  const [drawer, setDrawer] = useState<{ mode: "create" } | { mode: "edit"; staff: Staff } | null>(null);
  const close = () => setDrawer(null);

  const q = { keyword, role, enabled, page, size };
  const staffs = useQuery({ queryKey: ["staffs", q], queryFn: () => api.listStaffs(q) });
  // 员工抽屉的多选按钮、角色列与角色筛选都要它
  const roles = useQuery({ queryKey: ["roles"], queryFn: () => api.listRoles(), enabled: canGrant });

  // 角色的显示名：与别的角色重名时带上编码 —— 库里有两个都叫「Nearpay integration」的自定义角色，
  // 只显示名字的话，编辑账号时分不出给的是哪一个
  const nameCount = new Map<string, number>();
  (roles.data ?? []).forEach((r) => nameCount.set(r.name, (nameCount.get(r.name) ?? 0) + 1));
  const roleDefLabel = (r: RoleDef) => {
    const builtin = ROLES.find((x) => toBackendRole(x) === toBackendRole(r.roleCode));
    const name = builtin ? roleLabel(builtin) : r.name;
    return (nameCount.get(r.name) ?? 0) > 1 ? `${name}（${r.roleCode}）` : name;
  };
  const displayRole = (code: string) => {
    const def = roles.data?.find((r) => toBackendRole(r.roleCode) === toBackendRole(code));
    if (def) return roleDefLabel(def);
    const builtin = ROLES.find((x) => toBackendRole(x) === toBackendRole(code));
    return builtin ? roleLabel(builtin) : code;
  };
  const roleChoices = (roles.data ?? []).map((r) => ({ value: r.roleCode, label: roleDefLabel(r) }));
  // 角色筛选用库里的全部角色（含自定义的）；角色列表还没回来时先用预置角色顶上
  const roleOptions = roles.data ? roleChoices : ROLES.map((r) => ({ value: r, label: roleLabel(r) }));

  const setEnabledMut = useMutation({
    mutationFn: (v: { staffNo: string; enabled: boolean }) => api.setStaffEnabled(v.staffNo, v.enabled),
    onSuccess: (s) => { refresh(); notify.success(s.enabled ? c.toastEnabled : c.toastDisabled); },
  });
  const exemptMut = useMutation({
    mutationFn: (v: { staffNo: string; on: boolean; reason: string }) =>
      api.setStaffSecondFactorExempt(v.staffNo, v.on, v.reason),
    onSuccess: (_, v) => { refresh(); notify.success(v.on ? c.toastExemptOn : c.toastExemptOff); },
  });

  /** 停用超管要照抄登录名：停掉最后一个，系统就没有管理入口了 */
  const disable = (s: Staff) => {
    const isSuper = s.roles.includes("SUPER_ADMIN");
    void confirm({
      title: fill(isSuper ? c.confirmDisableTitle : c.confirmDisableStaffTitle, { name: s.name }),
      desc: isSuper ? c.confirmDisableDesc : c.confirmDisableStaffDesc,
      danger: true, confirmText: c.confirmDisableOk, requireText: isSuper ? s.username : undefined,
      action: () => setEnabledMut.mutateAsync({ staffNo: s.staffNo, enabled: false }),
    });
  };
  /** 免二次验证：打开要写理由（进审计），关掉也要写 —— 两个方向都是安全配置的变更。 */
  const toggleExempt = (s: Staff, on: boolean) => void confirm({
    title: fill(on ? c.exemptOnTitle : c.exemptOffTitle, { name: s.name }),
    desc: on ? c.exemptOnDesc : c.exemptOffDesc,
    danger: on,
    requireReason: true,
    action: (reason) => exemptMut.mutateAsync({ staffNo: s.staffNo, on, reason }),
  });

  const columns: Column<Staff>[] = [
    { header: c.colName, cell: (s) => s.name },
    {
      header: c.colUsername,
      /*
       * **演示种子账号要认得出来。** DevSeeder 在 shop.seed.enabled=true 时灌 11 个
       * 平台账号，口令是「登录名 + 123」—— 而生产的 shop-app.env 里这个开关是 true，
       * 其中 admin 是 SUPER_ADMIN（perms: ["*"]）。
       *
       * 这里只标不改：处置要人来做（改口令 / 停用 / 删除），就在这一页上。
       * 名单与 DevSeeder.java 的对账在 lib/seeded-accounts.test.ts。
       */
      cell: (s) => (
        <span className="inline-flex items-center gap-1.5">
          {s.username}
          {isSeededAccount(s.username) && <Badge tone="danger" title={c.seededHint}>{c.seededBadge}</Badge>}
        </span>
      ),
    },
    {
      header: c.colRole,
      // **只显示，不在行内改**：改的是「这个人能干什么」，必须有一步能反悔的确认
      cell: (s) => (
        <span className="flex flex-wrap gap-1">
          {s.roles.length
            ? s.roles.map((r) => <Badge key={r} tone={r === "SUPER_ADMIN" ? "danger" : "muted"}>{displayRole(r)}</Badge>)
            : <span className="text-warning-ink">{c.roleNone}</span>}
        </span>
      ),
    },
    {
      header: c.colScope,
      // 全量角色不显示"—"而是显示"全量"：留白会被读成"还没配"
      cell: (s) => {
        // **持有任一受限角色就受限** —— 只要有一个身份受限，数据域就该生效。
        // 反过来（全部受限才算）会让「社区运营 + 某个全量角色」的人
        // 悄悄拿到全量数据，而界面上那一栏还写着社区号
        if (!s.roles.some(isScopedRole)) {
          return <span className="text-muted-foreground">{c.scopeAll}</span>;
        }
        const parts = [
          s.merchantNo && fill(c.scopeMerchant, { no: s.merchantNo }),
          s.communityNo && fill(c.scopeCommunity, { no: s.communityNo }),
          s.pickupNo && fill(c.scopePickup, { no: s.pickupNo }),
        ].filter(Boolean);
        // 用 -ink 档而不是实心 --warning：实心色压在浅底上实测 2.26:1，五套浅色皮肤全过不了 AA
        return parts.length ? parts.join(" · ") : <span className="text-warning-ink">{c.scopeUnbounded}</span>;
      },
    },
    { header: c.colLastLogin, cell: (s) => fmtTime(s.lastLoginAt) },
    { header: c.colExempt, cell: (s) => (s.secondFactorExempt ? <Badge tone="warning">{c.exemptBadge}</Badge> : "—") },
    {
      header: c.colEnabled,
      cell: (s) => <Badge tone={s.enabled ? "success" : "muted"}>{s.enabled ? c.enabledOn : c.enabledOff}</Badge>,
    },
    ...(canStaff ? [{
      header: c.colActions,
      cell: (s: Staff) => {
        const self = s.username === myUsername;
        return (
          <div className="flex items-center gap-2">
            <Button size="sm" variant="ghost" disabled={self} title={self ? c.cannotEditSelf : undefined}
              onClick={() => setDrawer({ mode: "edit", staff: s })}>
              {c.actionEdit}
            </Button>
            <RowActions actions={[
              {
                label: s.secondFactorExempt ? c.actionExemptOff : c.actionExemptOn,
                disabled: self, hint: self ? c.cannotExemptSelf : c.exemptHint,
                onSelect: () => toggleExempt(s, !s.secondFactorExempt),
              },
              s.enabled
                ? { label: c.actionDisable, danger: true, disabled: self, hint: self ? c.cannotDisableSelf : undefined, onSelect: () => disable(s) }
                : { label: c.actionEnable, disabled: self, onSelect: () => setEnabledMut.mutate({ staffNo: s.staffNo, enabled: true }) },
            ]} />
          </div>
        );
      },
    }] : []),
  ];

  return (
    <>
      <Toolbar
        search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchStaff}
        onAdd={() => setDrawer({ mode: "create" })} addLabel={c.newStaffTitle} canAdd={canStaff}
      >
        <FilterSelect aria-label={c.filterRole} value={role} onChange={(v) => { setRole(v); setPage(1); }}
          options={roleOptions} allLabel={c.filterRoleAll} />
        <FilterSelect aria-label={c.filterStatus} value={enabled} onChange={(v) => { setEnabled(v); setPage(1); }}
          options={[{ value: "1", label: c.enabledOn }, { value: "0", label: c.enabledOff }]} allLabel={c.filterStatusAll} />
      </Toolbar>
      <PagedTable
        query={staffs} page={page} size={size} onPage={setPage} onSize={setSize}
        columns={columns} rowKey={(s) => s.staffNo} empty={c.emptyStaff}
      />
      {drawer?.mode === "create" && (
        <CreateStaffDrawer c={c} roles={roleChoices} onClose={close} onInitialPassword={onInitialPassword} />
      )}
      {drawer?.mode === "edit" && (
        <EditStaffDrawer key={drawer.staff.staffNo} c={c} staff={drawer.staff} roles={roleChoices} onClose={close} />
      )}
      {dialog}
    </>
  );
}
