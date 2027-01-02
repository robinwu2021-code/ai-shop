"use client";

// 单一任务的编辑面板。由 ActionHost 的 form（≤ 6 项，居中弹窗）或 drawer（更多项）操作渲染：
//   render: (ctx) => <ActionForm fields={F} initial={...} draft={{ operator, page, action: "edit", id }} onSubmit={save} onDone={ctx.close} />
//
// - 表单用 FormDrawer 的 inDrawer 形态：字段原地渲染、按钮进**当前**抽屉或弹窗的底栏，不叠层。
// - 接 useDraft：改动自动存本地，关抽屉、切页面、刷新都不丢；提交成功清掉；敏感字段不进草稿。
// - 一个 ActionForm = 一件事。字段多到要分段时，先考虑拆成几个操作（TDD §2.2 规则 3）。
import * as React from "react";
import { FormDrawer, type FieldDef } from "./form-drawer";
import { DraftNotice } from "./draft-notice";
import { useDraft } from "@/lib/use-draft";
import type { DraftRef } from "@/lib/draft";
import { Button } from "./button";
import { Notice } from "./notice";
import { useFinancialLock } from "@/lib/financial-lock";
import { notify } from "@/lib/notify";
import { useI18n } from "@/lib/i18n";

export function ActionForm<V extends Record<string, unknown>>({
  fields, initial, draft, baseVersion, isEdit = false, onSubmit, onDone, successMessage, notify: toast = true, after, recovery,
}: {
  fields: FieldDef[];
  initial: V;
  /** 草稿定位；null = 不存草稿（操作人未知时）。 */
  draft: DraftRef | null;
  /** 服务端当前版本，用于识别「草稿基于旧版本」。 */
  baseVersion?: string | number | null;
  isEdit?: boolean;
  onSubmit: (values: V) => Promise<unknown>;
  /** 提交成功或取消后调用，通常是 ctx.close。 */
  onDone: () => void;
  successMessage?: string;
  /** 调用方已自行提示成功 / 失败（如支付中心的 useRun）时传 false，避免两条 toast */
  notify?: boolean;
  /** 表单下方随当前值变化的只读内容（如模板预览）；不参与提交 */
  after?: (values: V) => React.ReactNode;
  /**
   * 资金命令必传：请求发出去却没拿到明确答复（超时、断网、5xx）时，表单锁住不许关、不许改，
   * 先查原记录；查到已生效就收尾，没查到才能用同一份内容原样重试。
   */
  recovery?: {
    /** 这个错误说明「不知道做没做成」；明确被拒绝的返回 false，表单照常可改可关 */
    unknown: (e: unknown) => boolean;
    /** 查原记录：已生效返回 true */
    lookup: () => Promise<boolean>;
  };
}) {
  const { t } = useI18n();
  const sensitiveKeys = React.useMemo(() => fields.filter((f) => f.sensitive).map((f) => f.key), [fields]);
  const d = useDraft<V>({ ref: draft, initial, sensitiveKeys, baseVersion });
  const [submitting, setSubmitting] = React.useState(false);
  const [outcome, setOutcome] = React.useState<"unknown" | "absent" | null>(null);
  const [looking, setLooking] = React.useState(false);
  useFinancialLock(React.useId(), submitting || outcome !== null);

  const submit = async () => {
    setSubmitting(true);
    try {
      await onSubmit(d.values);
      d.clear();
      if (toast) notify.success(successMessage ?? t("common.success"));
      onDone();
    } catch (e) {
      setOutcome(recovery?.unknown(e) ? "unknown" : null);
      if (toast) notify.error(t("actionKit.submitFailed", { msg: e instanceof Error ? e.message : String(e) }));
    } finally {
      setSubmitting(false);
    }
  };

  const lookup = async () => {
    setLooking(true);
    try {
      if (!(await recovery!.lookup())) { setOutcome("absent"); return; }
      d.clear();
      notify.success(t("actionKit.outcomeDone"));
      onDone();
    } catch (e) {
      notify.error(t("actionKit.lookupFailed", { msg: e instanceof Error ? e.message : String(e) }));
    } finally {
      setLooking(false);
    }
  };

  const cancel = () => {
    // 草稿已在本地；告诉人可以稍后继续，而不是让他以为改动没了
    if (d.dirty && draft) { d.flush(); notify.info(t("actionKit.draftKept")); }
    onDone();
  };

  return (
    <>
      <DraftNotice restored={d.restored} conflict={d.conflict} persistFailed={d.persistFailed} onDiscard={d.discard} />
      <FormDrawer
        inDrawer
        open
        onOpenChange={(o) => { if (!o) cancel(); }}
        titleNew=""
        titleEdit=""
        isEdit={isEdit}
        fields={fields}
        value={d.values}
        onChange={(v) => d.setValues(v as V)}
        onSubmit={() => void submit()}
        submitting={submitting}
        locked={!!recovery && (submitting || outcome !== null)}
      />
      {outcome && (
        <div className="space-y-2">
          <Notice tone="warning">{t(outcome === "absent" ? "actionKit.outcomeAbsent" : "actionKit.outcomeUnknown")}</Notice>
          <Button variant="outline" loading={looking} disabled={submitting} onClick={() => void lookup()}>{t("actionKit.outcomeLookup")}</Button>
          {outcome === "absent" && <Button className="ms-2" loading={submitting} disabled={looking} onClick={() => void submit()}>{t("actionKit.outcomeRetry")}</Button>}
        </div>
      )}
      {after?.(d.values)}
    </>
  );
}
