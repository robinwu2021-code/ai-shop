"use client";

// 弱主体准入：保证金 / 限品类 / 限额，以及门店经营模式。
//
// 为什么这四样在同一页：平台**无仓、不碰货**，「自营」只是资质代持的外壳。
// 准入矩阵里最弱的一档（小微）没有「入平台仓让平台验货」这条出路 —— 那个仓不存在。
// 平台在法律上是销售主体、承担全部产品责任，却没有任何货物控制手段；
// 这个缺口只能用**准入**和**钱**去补。
//
// 三样必须**同时生效**，所以放在同一个页面上配、不拆开：
//   · 只有保证金 → 成交额不封顶，敞口无上限，那笔钱形同虚设
//   · 只有限额   → 出事没钱赔
//   · 只有限品类 → 非入口类照样出事，只是赔得起
//
// 经营模式也在这页：它决定这家店的钱怎么走、票怎么开，
// 与「让不让他卖」是同一组决定。
import { majorToMinor, minorToMajor } from "@ai-shop/core/money";
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import type { AdmissionPolicy, LegalForm } from "@/lib/types";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { FormDrawer, type FieldDef } from "@/components/ui/form-drawer";
import { Input } from "@/components/ui/input";
import { ReadOnlyNotice } from "@/components/read-only-notice";
import { useCan } from "@/lib/use-can";
import { Toolbar } from "@/components/ui/toolbar";
import type { MerchantsCopy as Copy } from "./copy";
import { MerchantAdmission, limitText } from "./admission-merchant";

export function AdmissionTab({ c }: { c: Copy }) {
  const qc = useQueryClient();
  const [merchantNo, setMerchantNo] = useState("");
  const [queried, setQueried] = useState("");

  const policies = useQuery({ queryKey: ["admission-policies"], queryFn: () => api.admissionPolicies() });

  /*
   * 准入门槛的编辑入口。**写接口 `POST /ops/admission/policy/update` 一直都在，
   * 只是没有任何地方调它** —— 这三档数字于是只能由会改库的人去改，
   * 而它们恰恰是「最弱那档主体能做多大生意」的唯一闸门。
   *
   * 两个坑写在这里，因为它们都不报错：
   *   · 界面按元收、接口按分存 —— 不乘 100 的话「保证金 2000」会存成 20 元
   *   · 0 在这三个字段上是「免缴 / 不限」，不是「零元 / 零额度」，
   *     所以每个框下面都写了 0 的含义，别让人靠猜
   */
  const canEditPolicy = useCan()("merchant:admission:update");
  // 资金路径、门店经营模式：后端 OpsStoreModeController 判 merchant:mode:update（与押金的 admission:update 分开）
  const canEditMode = useCan()("merchant:mode:update");
  const [policyForm, setPolicyForm] = useState<Record<string, unknown> | null>(null);

  const savePolicy = useMutation({
    mutationFn: () => api.updateAdmissionPolicy({
      legalForm: policyForm!.legalForm as LegalForm,
      requiredDepositMinor: majorToMinor(Number(policyForm!.deposit)),
      singleOrderLimitMinor: majorToMinor(Number(policyForm!.single)),
      dailyAmountLimitMinor: majorToMinor(Number(policyForm!.daily)),
      banQualifiedCategory: policyForm!.banQualified ? 1 : 0,
      enabled: policyForm!.enabled ? 1 : 0,
      remark: String(policyForm!.remark ?? ""),
    }),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ["admission-policies"] });
      setPolicyForm(null);
      notify.success(c.adToastPolicySaved);
    },
  });

  const policyFields: FieldDef[] = [
    { key: "deposit", label: c.adPolicyDeposit, type: "number", required: true },
    { key: "single", label: c.adPolicySingle, type: "number", required: true },
    { key: "daily", label: c.adPolicyDaily, type: "number", required: true },
    { key: "banQualified", label: c.adPolicyBanQualified, type: "switch" },
    { key: "enabled", label: c.adPolicyEnabled, type: "switch" },
    { key: "remark", label: c.adPolicyRemark, type: "textarea" },
  ];

  const openPolicy = (p: AdmissionPolicy) => setPolicyForm({
    legalForm: p.legalForm,
    // 分 → 元。回填也要除，否则打开抽屉看到的是 200000 而不是 2000
    deposit: minorToMajor(p.requiredDepositMinor),
    single: minorToMajor(p.singleOrderLimitMinor),
    daily: minorToMajor(p.dailyAmountLimitMinor),
    banQualified: p.banQualifiedCategory === 1,
    enabled: p.enabled === 1,
    remark: p.remark ?? "",
  });

  const formLabel: Record<LegalForm, string> = {
    NATURAL_PERSON: c.adFormMicro,
    INDIVIDUAL: c.adFormIndividual,
    ENTERPRISE: c.adFormEnterprise,
  };

  const policyColumns: Column<AdmissionPolicy>[] = [
    { header: c.adColForm, cell: (p) => formLabel[p.legalForm] },
    { header: c.adColDeposit, cell: (p) => limitText(p.requiredDepositMinor, c.adFree), numeric: true },
    { header: c.adColSingle, cell: (p) => limitText(p.singleOrderLimitMinor, c.adUnlimited), numeric: true },
    { header: c.adColDaily, cell: (p) => limitText(p.dailyAmountLimitMinor, c.adUnlimited), numeric: true },
    {
      header: c.adColBanQualified,
      cell: (p) => (p.banQualifiedCategory === 1
        ? <Badge tone="warning">{c.adBanned}</Badge>
        : <Badge tone="muted">{c.adAllowed}</Badge>),
    },
    { header: c.adColRemark, cell: (p) => p.remark ?? "—" },
    {
      header: c.adColAction,
      cell: (p) => (canEditPolicy ? (
        <Button size="sm" variant="ghost" onClick={() => openPolicy(p)}>
          {c.adPolicyEdit}
        </Button>
      ) : null),
    },
  ];

  return (
    <div className="space-y-4">
      <div>
        <div className="mb-2 txt-strong">{c.adPolicyTitle}</div>
        {!canEditPolicy && (
          <ReadOnlyNotice what={c.adPolicyReadOnly} perm="merchant:admission:update" className="mb-2" />
        )}
        <DataTable columns={policyColumns} rows={policies.data ?? []} rowKey={(p) => p.legalForm} empty={c.adPolicyEmpty}
                   loading={policies.isLoading} error={policies.error} onRetry={() => policies.refetch()} />
      </div>

      <FormDrawer
        open={!!policyForm}
        onOpenChange={(o) => !o && setPolicyForm(null)}
        titleNew={c.adPolicyEdit}
        titleEdit={policyForm
          ? fill(c.adPolicyEditTitle, { form: formLabel[policyForm.legalForm as LegalForm] })
          : c.adPolicyEdit}
        isEdit
        fields={policyFields}
        value={policyForm ?? {}}
        onChange={setPolicyForm}
        onSubmit={() => savePolicy.mutate()}
        submitting={savePolicy.isPending}
      />

      <Toolbar>
        <Input
          className="w-64" placeholder={c.adSearchPlaceholder}
          value={merchantNo} onChange={(e) => setMerchantNo(e.target.value)}
        />
        <Button onClick={() => setQueried(merchantNo.trim())} disabled={!merchantNo.trim()}>
          {c.adSearch}
        </Button>
      </Toolbar>

      {queried && <MerchantAdmission c={c} merchantNo={queried} canEditPolicy={canEditPolicy} canEditMode={canEditMode} />}
    </div>
  );
}
