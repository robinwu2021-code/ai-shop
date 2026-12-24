"use client";

// 菜单顺序「单独成页」，不塞在角色抽屉里 —— 调序是全局的，与角色无关。
// 放在抽屉里等于暗示「这个顺序属于这个角色」，而且预置角色的抽屉写着「只读」，
// 旁边却有能点的上移下移，自相矛盾。
import { useMemo } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { HelpNote } from "@/components/ui/help-note";
import { MenuOrderTree, ORDER_ROOT, type OrderNode } from "./menu-order-tree";
import type { IamCopy } from "./copy";

export function MenuTab({ c, canGrant }: { c: IamCopy; canGrant: boolean }) {
  const qc = useQueryClient();
  const permFns = useQuery({ queryKey: ["perm-functions"], queryFn: () => api.listPermFunctions() });
  const refresh = () => { void qc.invalidateQueries({ queryKey: ["perm-functions"] }); };

  /*
   * 菜单调序。**改的是所有人看到的顺序**，不是个人偏好 —— 所以挂 iam:role:grant，
   * 与"能配权限的人才能动菜单结构"一致。
   *
   * 成功后 invalidate perm-functions：这一页要立刻看到新顺序。
   * 侧边菜单不用管 —— providers 里 60 秒一次的重拉会带上（改完想立刻看，切走再切回来即可）。
   */
  const move = useMutation({
    mutationFn: ({ kind, code, dir }: { kind: "fn" | "pt"; code: string; dir: "UP" | "DOWN" }) =>
      kind === "fn" ? api.movePermFunction(code, dir) : api.movePermPoint(code, dir),
    onSuccess: refresh,
  });
  /** 整段重排（拖动）。传完整顺序而不是连点 N 次 move —— 见 TDD-菜单顺序拖动 §3.2 */
  const reorder = useMutation({
    mutationFn: ({ parentKey, keys }: { parentKey: string; keys: string[] }) =>
      parentKey === ORDER_ROOT ? api.reorderPermFunctions(keys) : api.reorderPermPoints(parentKey, keys),
    onSuccess: refresh,
  });

  /** 调序列表：只有名字与顺序，**没有勾选** —— 它跟授权不是一件事。 */
  const nodes: OrderNode[] = useMemo(
    () => (permFns.data ?? []).map((f) => ({
      key: f.functionCode,
      name: f.name,
      // 只列菜单项：ACTION 是页面内的按钮级授权，它没有"顺序"可言
      children: f.points.filter((p) => p.pointType === "MENU")
        .map((p) => ({ key: p.pointCode, name: p.name, hint: p.groupName })),
    })),
    [permFns.data],
  );

  return (
    <div className="space-y-3">
      <HelpNote className="mb-3">{c.menuOrderNotice}</HelpNote>
      <MenuOrderTree
        nodes={nodes}
        canEdit={canGrant}
        busy={reorder.isPending || move.isPending}
        onReorder={(parentKey, keys) => reorder.mutate({ parentKey, keys })}
        // 用 parentKey 判断是分区还是菜单项，**不靠 key 的形状去猜** ——
        // 那种隐式编码在改一次命名规则之后就会静默走错分支
        onMove={(parentKey, key, dir) =>
          move.mutate({ kind: parentKey === ORDER_ROOT ? "fn" : "pt", code: key, dir })}
        labels={{ moveUp: c.moveUp, moveDown: c.moveDown, dragHint: c.reorderHint, empty: c.emptyPerms }}
      />
    </div>
  );
}
