"use client";

// 单任务弹窗：居中，只装**一件事**要填的那几项，底栏固定「取消 + 一个提交」。
//
// 与另外两种载体的分工（规范-运营端-列表与抽屉 §3）：
//   - 抽屉 Drawer      看详情；或字段多（> 6）、要嵌表格的编辑
//   - FormDialog       对这一行做一件事：驳回、改运单号、裁决、指派……（≤ 6 项）
//   - useConfirm       没有要填的，或只填一句理由
//
// 可以叠在详情抽屉上（看着详情填），也可以从操作列直接打开。
// 只有一个提交按钮是刻意的：需要第二个提交按钮，说明这里装了两件事，该拆成两个弹窗。
import * as React from "react";
import * as Dialog from "@radix-ui/react-dialog";
import { X } from "lucide-react";
import { useI18n } from "@/lib/i18n";
import { cn } from "@/lib/utils";
import { Button } from "./button";
import { useFooterSlot } from "./drawer";

/** 两种弹窗共用的外壳：遮罩、标题、可滚动正文、底栏 */
function Shell({ open, onClose, title, desc, wide, children }: {
  open: boolean; onClose: () => void; title: string; desc?: string; wide?: boolean; children: React.ReactNode;
}) {
  const { t } = useI18n();
  return (
    <Dialog.Root open={open} onOpenChange={(o) => { if (!o) onClose(); }}>
      <Dialog.Portal>
        <Dialog.Overlay className="fixed inset-0 z-[var(--z-dialog)] bg-black/40 animate-in fade-in" />
        <Dialog.Content
          data-surface="form-dialog"
          {...(desc ? {} : { "aria-describedby": undefined })}
          className={cn(
            "fixed left-1/2 top-1/2 z-[var(--z-dialog)] flex max-h-[85dvh] -translate-x-1/2 -translate-y-1/2 flex-col",
            "overflow-hidden rounded-sheet bg-card shadow-pop outline-none animate-in zoom-in",
            wide ? "w-[min(92vw,640px)]" : "w-[min(92vw,440px)]",
          )}
        >
          <div className="flex shrink-0 items-start justify-between gap-4 p-5 pb-3">
            <div className="min-w-0">
              <Dialog.Title className="txt-heading [overflow-wrap:anywhere]">{title}</Dialog.Title>
              {desc && (
                <Dialog.Description className="mt-0.5 txt-body text-muted-foreground [overflow-wrap:anywhere]">
                  {desc}
                </Dialog.Description>
              )}
            </div>
            <Dialog.Close
              aria-label={t("confirm.cancel")}
              className="focus-ring rounded-field p-1 text-muted-foreground transition-colors hover:bg-accent"
            >
              <X className="size-4" />
            </Dialog.Close>
          </div>
          {children}
        </Dialog.Content>
      </Dialog.Portal>
    </Dialog.Root>
  );
}

/**
 * 弹窗里放一份自带按钮的表单（`ActionForm` 等）：按钮经 `DrawerFooter` 进弹窗底栏。
 * 由 `ActionHost` 的 form 操作渲染；页面自己拼弹窗用下面的 `FormDialog`。
 */
export function FormPanel({ onClose, title, children }: { onClose: () => void; title: string; children: React.ReactNode }) {
  const foot = useFooterSlot();
  return (
    <Shell open onClose={onClose} title={title}>
      {foot.provide(<div className="min-h-0 flex-1 overflow-y-auto px-5 pb-5 pt-1">{children}</div>)}
      {foot.bar}
    </Shell>
  );
}

export function FormDialog({
  open, onClose, title, desc, submitText, onSubmit, submitting, danger, disabled, locked, wide, children,
}: {
  open: boolean;
  /** ✕、Esc、点遮罩、「取消」都走它；提交中不会触发 */
  onClose: () => void;
  title: string;
  /** 这件事作用在谁身上：编号或名称 */
  desc?: string;
  submitText: string;
  onSubmit: () => void;
  submitting?: boolean;
  danger?: boolean;
  /** 必填项没填时用；能给出具体错误的，让点击后报错，不要灰掉按钮 */
  disabled?: boolean;
  /** 资金命令结果未明时锁住：不能关、不能再提交，只能用弹窗里的「查询原记录」收尾 */
  locked?: boolean;
  /** 要并排放选项（社区、授权码勾选）时用 */
  wide?: boolean;
  children: React.ReactNode;
}) {
  const { t } = useI18n();
  return (
    <Shell open={open} onClose={() => { if (!submitting && !locked) onClose(); }} title={title} desc={desc} wide={wide}>
      <div className="min-h-0 flex-1 space-y-4 overflow-y-auto px-5 pb-5 pt-1">{children}</div>
      <div className="flex shrink-0 justify-end gap-2 bg-muted/40 p-4">
        <Button variant="outline" disabled={submitting || locked} onClick={onClose}>{t("confirm.cancel")}</Button>
        <Button variant={danger ? "destructive" : "default"} disabled={disabled || locked} loading={submitting} onClick={onSubmit}>
          {submitText}
        </Button>
      </div>
    </Shell>
  );
}
