"use client";

// 一个角色的功能点：自定义角色可勾选保存，预置角色只看。
import { useEffect, useMemo, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { RolePayScope } from "@/app/payment-center/module";
import { api } from "@/lib/api";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { CRITICAL_PERMS } from "@/lib/permissions";
import type { MenuFunction } from "@/lib/types";
import { fill } from "@/lib/use-copy";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { Drawer } from "@/components/ui/drawer";
import { ErrorState, Skeleton } from "@/components/ui/misc";
import { Notice } from "@/components/ui/notice";
import { Tree, type TreeNode } from "@/components/ui/tree";
import { useIamRefresh } from "./use-iam-refresh";
import type { IamCopy } from "./copy";

const CRITICAL = CRITICAL_PERMS as readonly string[];

export function RolePermsDrawer({ c, roleCode, name, builtin, functions, showPayScope, onClose }: {
  c: IamCopy;
  roleCode: string;
  name: string;
  builtin: boolean;
  functions: MenuFunction[];
  showPayScope: boolean;
  onClose: () => void;
}) {
  const { t } = useI18n();
  const qc = useQueryClient();
  const refresh = useIamRefresh();
  const { confirm, dialog } = useConfirm();
  const [checked, setChecked] = useState<string[]>([]);
  /*
   * 保存是**整份覆盖**：没读到库里已勾的就保存，等于把这个角色的权限清空。
   * 所以每次打开都重新读，读成功之前不给树、也不给保存；
   * 编辑途中不因切回窗口而重读，免得把勾到一半的冲掉。
   */
  const points = useQuery({
    queryKey: ["role-points", roleCode], queryFn: () => api.getRolePoints(roleCode),
    refetchOnMount: "always", refetchOnWindowFocus: false, refetchOnReconnect: false,
  });
  const ready = points.isSuccess && points.isFetchedAfterMount;
  // 库里已勾的回来之后再填进勾选框
  useEffect(() => { setChecked(points.data ?? []); }, [points.data]);

  /*
   * 权限树：**功能 → 功能点**两层，数据源是服务端的功能点全集。
   *
   * **2026-08-12 换粒度**：此前勾的是「权限码」（去重后只有 16 个），
   * 而库里存的是功能点。勾权限码的话保存时要把码反向翻译成功能点集合，
   * 一个码对应多个点，反向只能「全给」—— 那就是翻译层，
   * 而这个仓库里绝大多数跨端缺陷都出自翻译层两边各写一套。
   *
   * 现在：勾什么 = 库里存什么 = 那个人登录后菜单长什么样。
   */
  const tree: TreeNode[] = useMemo(
    () => functions
      .filter((f) => f.points.some((p) => p.pointType === "MENU" || p.pointType === "ACTION"))
      .map((f) => ({
        key: `f:${f.functionCode}`,
        label: f.name,
        children: f.points.map((p) => {
          const unbuilt = p.backendStatus === "NOT_IMPLEMENTED";
          return {
            key: p.pointCode,
            // **未实现的点渲染但标出来**，不是藏起来：勾了它不报错，但也不生效 ——
            // 不标的后果很具体：运营给风控角色勾满了功能点，那个人登录进去还是空看板，
            // 而没有任何东西告诉他们原因
            disabled: unbuilt,
            label: (
              <span className={`flex items-center gap-2 ${unbuilt ? "text-muted-foreground" : ""}`}>
                {p.name}
                {p.uiPermCode && <code className="txt-caption text-muted-foreground">{p.uiPermCode}</code>}
                {unbuilt && <Badge tone="muted">{c.notImplemented}</Badge>}
                {p.uiPermCode && CRITICAL.includes(p.uiPermCode) && <Badge tone="danger">{c.critical}</Badge>}
              </span>
            ),
          };
        }),
      })),
    [functions, c],
  );
  /** 功能点码 → UI 权限码。危险项判定要用它 —— 树的 key 是功能点码 */
  const pointUiCode = useMemo(() => {
    const m: Record<string, string> = {};
    for (const f of functions) for (const p of f.points) if (p.uiPermCode) m[p.pointCode] = p.uiPermCode;
    return m;
  }, [functions]);

  const save = useMutation({
    mutationFn: (next: string[]) => api.setRolePoints(roleCode, next),
    onSuccess: () => {
      refresh();
      qc.invalidateQueries({ queryKey: ["role-points"] });
      notify.success(c.toastPermsSaved);
      onClose();
    },
  });
  const submit = () => {
    // 危险项按功能点的 UI 码判 —— 树的 key 是功能点码，不是权限码
    const critical = checked.map((pc) => pointUiCode[pc]).filter((ui): ui is string => !!ui && CRITICAL.includes(ui));
    if (!critical.length) { save.mutate(checked); return; }
    void confirm({
      title: fill(c.confirmGrantTitle, { role: name }),
      desc: fill(c.confirmGrantDesc, { n: critical.length, list: critical.join("、") }),
      danger: true, confirmText: c.confirmGrantOk, requireText: roleCode,
      action: () => save.mutateAsync(checked),
    });
  };

  return (
    <>
      <Drawer
        open onOpenChange={(o) => !o && onClose()} title={fill(c.permCardTitle, { role: name })} desc={roleCode}
        footer={builtin ? null : (
          <>
            <span className="me-auto self-center txt-caption text-muted-foreground">{ready && fill(c.selectedN, { n: checked.length })}</span>
            <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
            <Button disabled={!ready} loading={save.isPending} onClick={submit}>{c.save}</Button>
          </>
        )}
      >
        <div className="space-y-3">
          {/*
            预置角色「渲染但只读」：它们是 Perms.java 的镜像，改了会与回落表分叉，
            而什么时候走回落不由前端决定。后端也拒（10440）——
            但让人勾完点保存才报错，是最差的一种。
          */}
          {builtin && <Notice tone="muted">{c.builtinReadOnly}</Notice>}
          {showPayScope && <RolePayScope roleCode={roleCode} />}
          {/* 权限树用的就是 Tree 的 checkable 语义：值只认叶子（功能点码），父节点三态 */}
          {points.isError ? <ErrorState error={points.error} onRetry={() => void points.refetch()} /> : !ready ? <Skeleton className="h-40 w-full" /> : <Tree
            nodes={tree}
            empty={c.emptyPerms}
            checkable
            checkedKeys={checked}
            onCheckedChange={builtin ? () => {} : setChecked}
            collapseFrom={1}
          />}
        </div>
      </Drawer>
      {dialog}
    </>
  );
}
