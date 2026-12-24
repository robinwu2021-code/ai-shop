"use client";

// 类目授权（P-11.1.3）：决定「能卖什么」。认证标（决定「用户看到什么背书」）在 verify-tab。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import type { Merchant } from "@/lib/types";
import { usePaging } from "@/lib/use-paging";
import { type Column } from "@/components/ui/data-table";
import { Drawer, DrawerSection, Field } from "@/components/ui/drawer";
import { Toolbar } from "@/components/ui/toolbar";
import { Notice } from "@/components/ui/notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Textarea } from "@/components/ui/textarea";
import { PagedTable } from "@/components/ui/paged-table";
import type { MerchantsCopy } from "./copy";
import { useApprovedMerchants } from "./use-approved-merchants";
import { useI18n } from "@/lib/i18n";

export function CategoryTab({ c, canGrant }: { c: MerchantsCopy; canGrant: boolean }) {
  const qc = useQueryClient();
  const i18n = useI18n();
  const [keyword, setKeyword] = useState("");
  const { page, setPage, size, setSize } = usePaging();
  const [current, setCurrent] = useState<Merchant | null>(null);
  const [codes, setCodes] = useState<string[]>([]);
  const [reason, setReason] = useState("");

  const list = useApprovedMerchants(keyword, page, size);
  const authCodes = useQuery({ queryKey: ["auth-codes"], queryFn: () => api.listAuthCodes() });

  const save = useMutation({
    mutationFn: () => api.setMerchantAuthCodes({ merchantNo: current!.merchantNo, codes, reason }),
    onSuccess: (r) => {
      qc.invalidateQueries({ queryKey: ["merchants"] });
      setCurrent(null);
      /*
       * 撤了码且有在架商品受影响时，提示要**带上那个数**。
       * 一句「已保存」会让运营以为这次改动只影响未来 —— 而那些货下次上架就会被拒。
       */
      if (r.affected > 0) {
        notify.info(fill(c.toastAuthRevoked, { n: r.affected }));
      } else {
        notify.success(c.toastAuthSaved);
      }
    },
  });

  /** 这次会撤掉哪些码 —— 在按下保存**之前**就要说清楚 */
  const willRevoke = (current?.categoryCodes ?? []).filter((x) => !codes.includes(x));

  const open = (m: Merchant) => { setCurrent(m); setCodes([...m.categoryCodes]); setReason(""); };
  const nameOf = (code: string) => authCodes.data?.find((a) => a.code === code)?.name ?? code;

  const columns: Column<Merchant>[] = [
    { header: c.colNo, cell: (m) => m.merchantNo, numeric: true, align: "start" },
    { header: c.colName, cell: (m) => m.name },
    { header: c.colCommunity, cell: (m) => m.communityNos.join("、") },
    {
      header: c.colAuthCodes,
      cell: (m) => (
        <div className="flex flex-wrap gap-1">
          {m.categoryCodes.map((code) => <Badge key={code} tone="info">{nameOf(code)}</Badge>)}
        </div>
      ),
    },
    {
      header: c.colQualifications,
      cell: (m) =>
        m.qualifications?.length
          ? m.qualifications.join("、")
          : <span className="text-muted-foreground">{c.noQualification}</span>,
    },
    {
      header: c.colActions,
      cell: (m) => (canGrant
        ? <Button size="sm" variant="ghost" onClick={() => open(m)}>{c.actionGrant}</Button>
        : null),
    },
  ];

  return (
    <>
      <Toolbar search={keyword} onSearch={(v) => { setKeyword(v); setPage(1); }} searchPlaceholder={c.searchPlaceholder} />
      <PagedTable
        query={list}
        page={page}
        size={size}
        onPage={setPage}
        onSize={setSize}
        loading={list.isLoading}
        columns={columns}
        rowKey={(m) => m.merchantNo}
        empty={c.emptyApproved}
      />

      <Drawer
        open={!!current}
        onOpenChange={(o) => !o && setCurrent(null)}
        title={current ? fill(c.grantTitle, { name: current.name }) : ""}
        width="w-[560px]"
        footer={canGrant ? (
          <>
            <Button variant="outline" onClick={() => setCurrent(null)}>{i18n.t("common.cancel")}</Button>
            <Button loading={save.isPending} onClick={() => save.mutate()}>{c.btnSaveAuth}</Button>
          </>
        ) : null}
      >
        {current && (
          <div>
            <DrawerSection first title={c.secQualification}>
              <p className="txt-body">
                {current.qualifications?.length ? current.qualifications.join("、") : c.noQualification}
              </p>
            </DrawerSection>

            <DrawerSection title={c.secAuthCodes}>
              {/*
                按证一键勾选：把「这家店传了什么证」与「该授哪些码」对上。
                此前这件事只能靠人逐条比对文案 —— 而没人比过，线上一条授权都没有。
                **只勾不保存**：授权仍旧要人按下保存，这一步省的是逐个打勾，不是那个决定。
              */}
              {canGrant && (current.qualifications?.length ?? 0) > 0 && (
                <div className="mb-3">
                  <Button size="sm" variant="secondary" onClick={() => {
                    const held = new Set(current.qualifications ?? []);
                    const unlocked = (authCodes.data ?? [])
                      .filter((a) => !a.requiredQualification || held.has(a.requiredQualification))
                      .map((a) => a.code);
                    // 并集而不是替换：他可能已经手工勾了几个不靠证的码
                    setCodes((p) => Array.from(new Set([...p, ...unlocked])));
                  }}>
                    {c.grantByQual}
                  </Button>
                </div>
              )}
              <div className="space-y-2">
                {authCodes.data?.map((a) => {
                  // 缺资质的直接禁掉：勾上再保存报错，等于让人白点一次。
                  // `?? []` 不是防御性冗余：后端此前不下发 qualifications，
                  // 少了它这一行会在真接口下抛 TypeError（见 types/merchant.ts 的注）。
                  //
                  // **平台自营主体不受这条限制**：它的证件就是平台自己的证件，
                  // 逐个主体再登记一遍，登出来的既没人核验、也与平台的真实执照无关，
                  // 只是为了把这个框点开（2026-09-16 建虹选鲜果时就是这么干的，
                  // 补出来那条营业执照编号是空的 —— 半截记录比没有更坏）。
                  // 判据只能是 selfOperated，**不能是 fundsMode**：归集同时盖着代销，
                  // 拿它判会顺手放开所有代销商户，而且不报错。
                  const blocked =
                    !!a.requiredQualification &&
                    !current.selfOperated &&
                    !(current.qualifications ?? []).includes(a.requiredQualification);
                  return (
                    <label key={a.code} className="flex items-start gap-2">
                      <Checkbox
                        checked={codes.includes(a.code)}
                        disabled={!canGrant || blocked}
                        onChange={(v) => setCodes((p) => (v ? [...p, a.code] : p.filter((x) => x !== a.code)))}
                      />
                      <span>
                        <span className="txt-body">{a.name}</span>
                        {a.requiredQualification && (
                          <span className="ml-2 txt-caption text-muted-foreground">
                            {blocked
                              ? fill(c.needQualificationMissing, { q: a.requiredQualification })
                              : fill(c.needQualification, { q: a.requiredQualification })}
                          </span>
                        )}
                      </span>
                    </label>
                  );
                })}
              </div>
              {willRevoke.length > 0 && (
                <Notice tone="warning" className="mt-3">
                  {fill(c.authRevokeWarn, { s: willRevoke.map(nameOf).join("、") })}
                </Notice>
              )}
            </DrawerSection>

            <DrawerSection title={c.secAuthReason}>
              <Field className="mb-0" label={c.fieldReason}>
                <Textarea value={reason} onChange={setReason} placeholder={c.authReasonPlaceholder} rows={2} />
              </Field>
            </DrawerSection>
          </div>
        )}
      </Drawer>
    </>
  );
}
