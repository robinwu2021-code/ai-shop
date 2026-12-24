"use client";

// 角色权限：一张角色表。新建、改名、配权限、强制重新登录、删除各自独立。
import { useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { RoleDef } from "@/lib/types";
import { fill } from "@/lib/use-copy";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable, type Column } from "@/components/ui/data-table";
import { RowActions } from "@/components/ui/dropdown-menu";
import { HelpNote } from "@/components/ui/help-note";
import { Toolbar } from "@/components/ui/toolbar";
import { CreateRoleDialog, RenameRoleDialog } from "./role-dialogs";
import { RoleMatrix } from "./role-matrix";
import { RolePermsDrawer } from "./role-perms-drawer";
import { useIamRefresh } from "./use-iam-refresh";
import type { IamCopy } from "./copy";

export function RolesTab({ c, canGrant, canViewPayScope }: { c: IamCopy; canGrant: boolean; canViewPayScope: boolean }) {
  const refresh = useIamRefresh();
  const { confirm, dialog } = useConfirm();
  // 自定义角色不在 Role 联合类型里 —— 用 string
  const [pickedRole, setPickedRole] = useState<string | null>(null);
  const [form, setForm] = useState<{ mode: "create" } | { mode: "rename"; role: RoleDef } | null>(null);

  const roles = useQuery({ queryKey: ["roles"], queryFn: () => api.listRoles(), enabled: canGrant });
  // 功能点全集。**不按人切片** —— 配角色时要看到全部，包括自己没有的
  const permFns = useQuery({ queryKey: ["perm-functions"], queryFn: () => api.listPermFunctions() });

  // 后端有「还有人在用不能删」的闸（10441），弹窗先把人数说出来
  const removeMut = useMutation({
    mutationFn: (roleCode: string) => api.removeRole(roleCode),
    onSuccess: () => { refresh(); notify.success(c.toastRoleRemoved); },
  });
  /**
   * 紧急撤回：强制这个角色的成员重新登录。
   *
   * **不是「让权限生效」** —— 改完功能点本来就立刻生效（判权现算）。
   * 它唯一的用途是「权限开错了要立刻收回」，而代价是打断这些人正在做的事。
   * 所以按钮名字说的是它<b>做什么</b>（强制重新登录），不是它<b>为了什么</b>。
   */
  const forceLogoutMut = useMutation({
    mutationFn: (roleCode: string) => api.forceLogoutRole(roleCode),
    onSuccess: (r) => notify.success(fill(c.toastForceLoggedOut, { n: r.kicked })),
  });

  /*
   * 二次确认，且**把代价说出来**：这个动作会打断这些人
   * 正在做的事（填了一半的表单、写了一半的裁决说明）。
   * 预置角色也给这个入口 —— 紧急撤回与「能不能改这个角色」无关。
   */
  const forceLogout = (r: RoleDef) => void confirm({
    title: fill(c.confirmForceLogoutTitle, { role: r.name }),
    desc: fill(c.confirmForceLogoutDesc, { n: r.staffCount }),
    danger: true, confirmText: c.confirmForceLogoutOk,
    action: () => forceLogoutMut.mutateAsync(r.roleCode),
  });
  const remove = (r: RoleDef) => void confirm({
    title: fill(c.confirmDeleteRoleTitle, { role: r.name }),
    // staffCount 在列表里就能看到，这里再报一遍是因为
    // 「删之前」和「删的时候」之间可能有别人刚把角色配给了新人
    desc: r.staffCount > 0 ? fill(c.confirmDeleteRoleInUseDesc, { n: r.staffCount }) : c.confirmDeleteRoleDesc,
    danger: true, confirmText: c.confirmDeleteRoleOk,
    action: () => removeMut.mutateAsync(r.roleCode),
  });

  const columns: Column<RoleDef>[] = [
    { header: c.colRoleLabel, cell: (r) => r.name },
    { header: c.colRoleCode, cell: (r) => <code className="txt-caption">{r.roleCode}</code> },
    // staffCount 摆在这里是有用途的：它是删角色前唯一能看出「会影响谁」的信息。
    // 后端也拦（10441），但那是拦在点下去之后
    { header: c.colStaffCount, cell: (r) => r.staffCount, numeric: true },
    { header: c.colPermCount, cell: (r) => r.pointCount, numeric: true },
    {
      header: c.colRoleKind,
      // **预置角色渲染但不可编辑**，不是藏起来 —— 超管、BD、客服是运营最常看的三个，
      // 藏起来等于「角色列表里没有客服」
      cell: (r) => (r.builtin
        ? <Badge tone="muted">{c.builtinRole}</Badge>
        : <span className="text-muted-foreground">{c.customRole}</span>),
    },
    {
      header: c.colActions,
      /*
       * **预置角色也要有按钮**，只是进去之后是只读的。
       * 第一版这里只渲染一行「内置不可改」—— 而 11 个角色全是预置的，
       * 于是权限树永远打不开：功能做完了但没有入口，浏览器点一下才发现。
       */
      cell: (r) => (
        <div className="flex items-center gap-2">
          <Button size="sm" variant="ghost" onClick={() => setPickedRole(r.roleCode)}>
            {r.builtin ? c.actionView : c.actionPerms}
          </Button>
          {canGrant && !r.builtin && (
            <Button size="sm" variant="ghost" onClick={() => setForm({ mode: "rename", role: r })}>{c.actionRename}</Button>
          )}
          <RowActions actions={[
            canGrant && r.staffCount > 0 && { label: c.actionForceLogout, danger: true, onSelect: () => forceLogout(r) },
            canGrant && !r.builtin && { label: c.actionDelete, danger: true, onSelect: () => remove(r) },
          ]} />
        </div>
      ),
    },
  ];

  const picked = roles.data?.find((r) => r.roleCode === pickedRole);

  return (
    <>
      <HelpNote className="mb-3">{c.notice}</HelpNote>
      <RoleMatrix roles={roles.data ?? []} functions={permFns.data ?? []}
        loading={roles.isPending || permFns.isPending} error={roles.error ?? permFns.error} />
      {canGrant && <Toolbar onAdd={() => setForm({ mode: "create" })} addLabel={c.actionNewRole} />}
      <DataTable
        columns={columns} rows={roles.data} loading={roles.isLoading}
        error={roles.error} onRetry={() => roles.refetch()}
        rowKey={(r) => r.roleCode} empty={c.emptyRoles}
      />

      {pickedRole && (
        <RolePermsDrawer
          key={pickedRole} c={c} roleCode={pickedRole} name={picked?.name ?? pickedRole} builtin={!!picked?.builtin}
          functions={permFns.data ?? []} showPayScope={canViewPayScope} onClose={() => setPickedRole(null)}
        />
      )}
      {form?.mode === "create" && (
        <CreateRoleDialog c={c} onClose={() => setForm(null)}
          // 建完直接打开它的权限 —— 否则用户要在 11 行里找自己刚建的那个
          onCreated={(r) => { setForm(null); setPickedRole(r.roleCode); }}
        />
      )}
      {form?.mode === "rename" && <RenameRoleDialog c={c} role={form.role} onClose={() => setForm(null)} />}
      {dialog}
    </>
  );
}
