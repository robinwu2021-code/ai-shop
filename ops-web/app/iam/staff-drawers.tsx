"use client";

// 账号的两张表单：新建、编辑（角色 + 数据域）。启停与免二次验证不在这里 —— 它们在操作列「更多」里。
import { useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { toBackendRole } from "@/lib/api/https/dashboard";
import { useI18n } from "@/lib/i18n";
import { notify } from "@/lib/notify";
import { SCOPED_ROLES, type Staff } from "@/lib/types";
import { fill } from "@/lib/use-copy";
import { Button } from "@/components/ui/button";
import { Drawer, Field } from "@/components/ui/drawer";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import type { InitialPassword } from "./initial-password-drawer";
import { useIamRefresh } from "./use-iam-refresh";
import type { IamCopy } from "./copy";

export const isScopedRole = (code: string) => SCOPED_ROLES.some((role) => toBackendRole(role) === toBackendRole(code));

/**
 * 新建员工的登录名必须是邮箱——与后端 `OpsServiceImpl.EMAIL` 同一条正则
 * （只挡"忘了打 @"这类手滑，不追求 RFC 5322 全量合规）。
 * 前端这份是**体验层的提前拦截**，真正兜底的是后端那份（10424）。
 */
const EMAIL_RE = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;

interface RoleChoice { value: string; label: string }

/**
 * 多选而不是下拉：一个人可以同时是客服和风控，权限取并集。
 * 库早就支持（sys_role_member 唯一键含 role_code），是写接口压成了单值。
 */
function RolePicker({ roles, value, onChange }: { roles: RoleChoice[]; value: string[]; onChange: (v: string[]) => void }) {
  return (
    <div className="flex flex-wrap gap-2">
      {roles.map((r) => {
        const on = value.includes(r.value);
        return (
          <Button key={r.value} size="sm" variant={on ? "default" : "outline"} aria-pressed={on}
            onClick={() => onChange(on ? value.filter((x) => x !== r.value) : [...value, r.value])}>
            {r.label}
          </Button>
        );
      })}
    </div>
  );
}

export function EditStaffDrawer({ c, staff, roles, onClose }: {
  c: IamCopy; staff: Staff; roles: RoleChoice[]; onClose: () => void;
}) {
  const { t } = useI18n();
  const refresh = useIamRefresh();
  const [picked, setPicked] = useState<string[]>([...staff.roles]);
  const [scope, setScope] = useState({
    merchantNo: staff.merchantNo ?? "", communityNo: staff.communityNo ?? "", pickupNo: staff.pickupNo ?? "",
  });
  /**
   * 保存员工：角色与数据域**一次提交**，不拆成两个弹窗 ——
   * 先给受限角色、数据域留到下一步再配，中间这段时间等同全量。
   *
   * 两个接口串行而不是并行：数据域的校验依赖角色（全量角色不许配 scope），
   * 并行的话「先落 scope 再落 roles」会被旧角色拒掉。
   */
  const save = useMutation({
    mutationFn: async () => {
      if (picked.join() !== staff.roles.join()) await api.setStaffRoles(staff.staffNo, picked);
      const scopeChanged = scope.merchantNo !== (staff.merchantNo ?? "")
        || scope.communityNo !== (staff.communityNo ?? "")
        || scope.pickupNo !== (staff.pickupNo ?? "");
      // 只在受限角色下提交 scope —— 全量角色配 scope 后端直接拒
      if (scopeChanged && picked.some(isScopedRole)) await api.setStaffScope(staff.staffNo, scope);
    },
    onSuccess: () => { refresh(); onClose(); notify.success(c.toastStaffSaved); },
  });

  return (
    <Drawer
      open onOpenChange={(o) => !o && onClose()}
      title={fill(c.staffDrawerTitle, { name: staff.name })} desc={staff.username}
      footer={<>
        <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
        <Button loading={save.isPending} onClick={() => save.mutate()}>{c.save}</Button>
      </>}
    >
      <div className="space-y-4">
        <Field label={c.fieldRoles}>
          <RolePicker roles={roles} value={picked} onChange={setPicked} />
          {picked.length === 0 && <p className="mt-2 txt-caption text-warning-ink">{c.roleNoneHint}</p>}
        </Field>

        {picked.some(isScopedRole) ? (
          <>
            <Notice>{c.scopeNotice}</Notice>
            <Notice tone="info">{c.scopePayNote}</Notice>
            <div className="space-y-1">
              <Label htmlFor="sc-community">{c.fieldCommunityNo}</Label>
              <Input id="sc-community" className="w-full" placeholder={c.phCommunity} value={scope.communityNo}
                onChange={(e) => { const v = e.target.value; setScope((p) => ({ ...p, communityNo: v })); }} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="sc-merchant">{c.fieldMerchantNo}</Label>
              <Input id="sc-merchant" className="w-full" placeholder={c.phMerchant} value={scope.merchantNo}
                onChange={(e) => { const v = e.target.value; setScope((p) => ({ ...p, merchantNo: v })); }} />
            </div>
            <div className="space-y-1">
              <Label htmlFor="sc-pickup">{c.fieldPickupNo}</Label>
              <Input id="sc-pickup" className="w-full" placeholder={c.phPickup} value={scope.pickupNo}
                onChange={(e) => { const v = e.target.value; setScope((p) => ({ ...p, pickupNo: v })); }} />
            </div>
            <Field label={c.fieldHowItWorks}>{c.scopeHowHint}</Field>
          </>
        ) : (
          /* **不是留白**：留白会被读成「还没配」，而实际是「配了也不生效」 */
          <Field label={c.fieldScope}>{c.scopeAllHint}</Field>
        )}
      </div>
    </Drawer>
  );
}

export function CreateStaffDrawer({ c, roles, onClose, onInitialPassword }: {
  c: IamCopy; roles: RoleChoice[]; onClose: () => void; onInitialPassword: (v: InitialPassword) => void;
}) {
  const { t } = useI18n();
  const refresh = useIamRefresh();
  const [form, setForm] = useState({ username: "", realName: "", roles: [] as string[] });
  const username = form.username.trim();

  // 回调写在 useMutation 上而不是 mutate() 上：提交途中切了页签，这里已卸载，
  // 前者仍会执行 —— 否则唯一一次能看到的初始密码就丢了
  const create = useMutation({
    mutationFn: () => api.createStaff(username, form.realName.trim(), form.roles),
    onSuccess: (r) => {
      refresh();
      onClose();
      if (r.initialPassword) {
        onInitialPassword({ username: r.staff.username, password: r.initialPassword });
      } else {
        notify.success(r.deliveredTo ? fill(c.toastStaffMailQueued, { email: r.deliveredTo }) : c.toastStaffCreated);
      }
    },
  });

  return (
    <Drawer
      open onOpenChange={(o) => !o && onClose()} title={c.newStaffTitle} desc={c.newStaffDesc}
      footer={<>
        <Button variant="outline" onClick={onClose}>{t("common.cancel")}</Button>
        <Button loading={create.isPending}
          disabled={!EMAIL_RE.test(username) || !form.realName.trim() || form.roles.length === 0}
          onClick={() => create.mutate()}>{c.save}</Button>
      </>}
    >
      <div className="space-y-4">
        <div className="space-y-1">
          <Label htmlFor="ns-username">{c.fieldUsername}</Label>
          <Input id="ns-username" className="w-full" placeholder={c.phUsername} value={form.username}
            onChange={(e) => { const v = e.target.value; setForm((p) => ({ ...p, username: v })); }} />
          {/* 只在填过内容之后才报错——刚打开抽屉时字段是空的，不该一上来就红 */}
          {username.length > 0 && !EMAIL_RE.test(username) && (
            <p className="txt-caption text-destructive mt-1">{c.usernameNotEmail}</p>
          )}
        </div>
        <div className="space-y-1">
          <Label htmlFor="ns-name">{c.fieldRealName}</Label>
          <Input id="ns-name" className="w-full" placeholder={c.phRealName} value={form.realName}
            onChange={(e) => { const v = e.target.value; setForm((p) => ({ ...p, realName: v })); }} />
        </div>
        <Field label={c.fieldRoles}>
          <RolePicker roles={roles} value={form.roles} onChange={(v) => setForm((p) => ({ ...p, roles: v }))} />
        </Field>
        <Notice>{c.newStaffPasswordNotice}</Notice>
      </div>
    </Drawer>
  );
}
