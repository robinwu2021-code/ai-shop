"use client";

// 角色的两个小表单：新建（名字 + 角色码）、改名（只有名字）。
import { useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { RoleDef } from "@/lib/types";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { useIamRefresh } from "./use-iam-refresh";
import type { IamCopy } from "./copy";

/** 自定义角色码：大写字母开头，只能有大写字母/数字/下划线——与后端 `ROLE_CODE` 同一条正则。 */
const ROLE_CODE_RE = /^[A-Z][A-Z0-9_]{1,31}$/;
/**
 * 从角色展示名派生一个建议码：取 ASCII 字母/数字，非法字符转下划线，转大写。
 * 名字里没有一个 ASCII 字符时（纯中文）没法派生，交回给使用方决定兜底。
 */
function suggestRoleCode(name: string): string {
  return name.replace(/[^a-zA-Z0-9]+/g, "_").replace(/^_+|_+$/g, "").toUpperCase();
}

export function CreateRoleDialog({ c, onClose, onCreated }: { c: IamCopy; onClose: () => void; onCreated: (r: RoleDef) => void }) {
  const refresh = useIamRefresh();
  /**
   * `codeTouched`：角色码是不是被用户手动改过。
   *
   * 角色码跟着名字自动派生（见 {@link suggestRoleCode}）——
   * 但只要用户碰过码字段一次，就不再替他改，否则他刚手动订正完
   * 一个字符，名字随手一改，码又被冲掉，等于白改。
   */
  const [form, setForm] = useState({ roleCode: "", name: "", codeTouched: false });
  const create = useMutation({
    mutationFn: () => api.createRole(form.roleCode.trim(), form.name.trim()),
    onSuccess: (r) => { refresh(); notify.success(c.toastRoleCreated); onCreated(r); },
  });
  return (
    <FormDialog
      open title={c.newRoleTitle} desc={c.newRoleDesc} onClose={onClose}
      submitText={c.save} submitting={create.isPending}
      disabled={!form.name.trim() || !ROLE_CODE_RE.test(form.roleCode)} onSubmit={() => create.mutate()}
    >
      <div className="space-y-1">
        <Label htmlFor="nr-name">{c.fieldRoleName}</Label>
        <Input id="nr-name" className="w-full" placeholder={c.phRoleName} value={form.name}
          onChange={(e) => {
            const name = e.target.value;
            setForm((p) => ({ ...p, name, roleCode: p.codeTouched ? p.roleCode : suggestRoleCode(name) }));
          }} />
      </div>
      <div className="space-y-1">
        <Label htmlFor="nr-code">{c.fieldRoleCode}</Label>
        <Input id="nr-code" className="w-full" placeholder={c.phRoleCode} value={form.roleCode}
          onChange={(e) => {
            const roleCode = e.target.value.toUpperCase();
            setForm((p) => ({ ...p, roleCode, codeTouched: true }));
          }} />
        {form.name.trim() && !form.roleCode && (
          <p className="txt-caption text-muted-foreground mt-1">{c.roleCodeNoSuggestion}</p>
        )}
        {form.roleCode.length > 0 && !ROLE_CODE_RE.test(form.roleCode) && (
          <p className="txt-caption text-destructive mt-1">{c.roleCodeInvalid}</p>
        )}
      </div>
    </FormDialog>
  );
}

/** 只改展示名。角色码是授权的键（sys_role_point / sys_role_member 都指着它），改了等于换一个角色 */
export function RenameRoleDialog({ c, role, onClose }: { c: IamCopy; role: RoleDef; onClose: () => void }) {
  const refresh = useIamRefresh();
  const [name, setName] = useState(role.name);
  const rename = useMutation({
    mutationFn: () => api.renameRole(role.roleCode, name.trim()),
    onSuccess: () => { refresh(); notify.success(c.toastRoleRenamed); onClose(); },
  });
  return (
    <FormDialog
      open title={c.renameRoleTitle} desc={role.roleCode} onClose={onClose}
      submitText={c.save} submitting={rename.isPending} disabled={!name.trim()} onSubmit={() => rename.mutate()}
    >
      <div className="space-y-1">
        <Label htmlFor="rr-name">{c.fieldRoleName}</Label>
        <Input id="rr-name" className="w-full" placeholder={c.phRoleName} value={name} onChange={(e) => setName(e.target.value)} />
        <p className="txt-caption text-muted-foreground">{c.renameRoleDesc}</p>
      </div>
    </FormDialog>
  );
}
