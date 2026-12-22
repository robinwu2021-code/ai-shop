"use client";

// 一次性初始密码。**关掉就取不到了** —— 后端也不再返回，所以它只活在 page.tsx 的 state 里，
// 不进查询缓存。挂在页面而不是账号页签下面：切页签会卸载页签，不该把它冲掉。
import { fill } from "@/lib/use-copy";
import { Button } from "@/components/ui/button";
import { Drawer } from "@/components/ui/drawer";
import { Notice } from "@/components/ui/notice";
import type { IamCopy } from "./copy";

export interface InitialPassword { username: string; password: string }

export function InitialPasswordDrawer({ c, value, onClose }: { c: IamCopy; value: InitialPassword | null; onClose: () => void }) {
  return (
    <Drawer
      open={!!value}
      onOpenChange={(o) => !o && onClose()}
      title={c.initialPasswordTitle}
      desc={value ? fill(c.initialPasswordDesc, { username: value.username }) : undefined}
      footer={<Button variant="outline" onClick={onClose}>{c.gotIt}</Button>}
    >
      {value && (
        <div className="space-y-4">
          <Notice tone="warning">{c.initialPasswordWarn}</Notice>
          <code className="block rounded-card bg-muted px-4 py-3 txt-strong tracking-widest">{value.password}</code>
        </div>
      )}
    </Drawer>
  );
}
