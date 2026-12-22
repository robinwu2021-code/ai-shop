"use client";

// 入驻审核的两个决定，各一个弹窗：通过（定服务范围 + 授经营类目）、驳回（写理由）。
//
// 此前两件事与申请资料挤在同一个抽屉里：驳回理由框排在服务范围与授权勾选下面，
// 两组输入只有一组会被用到，而按钮在底栏并排 —— 点之前要自己分辨哪些该填。
import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import type { MerchantApply } from "@/lib/types";
import { CheckboxField } from "@/components/ui/checkbox";
import { FilterSelect } from "@/components/ui/filter-select";
import { FormDialog } from "@/components/ui/form-dialog";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Textarea } from "@/components/ui/textarea";
import type { MerchantsCopy } from "./copy";

interface DecideProps {
  c: MerchantsCopy;
  apply: MerchantApply;
  onClose: () => void;
  /** 服务端回的最新申请单；通过后详情要接着显示入驻结果 */
  onDone: (result: MerchantApply) => void;
}

const toggle = (list: string[], v: string) => (list.includes(v) ? list.filter((x) => x !== v) : [...list, v]);

export function ApplyApproveDialog({ c, apply, onClose, onDone }: DecideProps) {
  const qc = useQueryClient();
  const [scope, setScope] = useState(apply.serviceScope || "COMMUNITY");
  const [communityNos, setCommunityNos] = useState<string[]>([...(apply.communityNos ?? [])]);
  // 上一轮审核已经定过就沿用，别让运营重勾一遍 —— 重勾只会多出「这次忘了勾」
  const [grantCodes, setGrantCodes] = useState<string[]>([...(apply.categoryCodes ?? [])]);
  const [note, setNote] = useState("");

  // 社区目录只取启用中的 —— 归档的小区不该还能被指派
  const communities = useQuery({
    queryKey: ["communities", "for-audit"],
    queryFn: () => api.listCommunities({ page: 1, size: 200 }),
  });
  const authCodes = useQuery({ queryKey: ["auth-codes"], queryFn: () => api.listAuthCodes() });

  const approve = useMutation({
    mutationFn: () => api.auditApply(apply.applyNo, true, note, scope, communityNos, grantCodes),
    onSuccess: (r) => {
      qc.invalidateQueries({ queryKey: ["applies"] });
      notify.success(c.toastApproved);
      onDone(r);
    },
  });

  /**
   * 「仅本社区」却一个都没选 = 通过之后对谁都不可见。
   * 后端也会拒，这里先拦是为了给出人话原因，而不是一个 400。
   */
  const scopeReady = scope !== "COMMUNITY" || communityNos.length > 0;

  return (
    <FormDialog
      open wide title={c.applyApproveTitle} desc={`${apply.name} · ${apply.applyNo}`} onClose={onClose}
      submitText={c.applyApproveConfirm} submitting={approve.isPending} disabled={!scopeReady}
      onSubmit={() => approve.mutate()}
    >
      <div>
        <Label>{c.applyScopeLabel}</Label>
        <FilterSelect
          className="mt-2 w-full" aria-label={c.applyScopeLabel} value={scope} onChange={setScope}
          options={[
            { value: "COMMUNITY", label: c.applyScopeCommunity },
            { value: "CITY", label: c.applyScopeCity },
            { value: "PLATFORM", label: c.applyScopePlatform },
          ]}
        />
      </div>

      {scope === "COMMUNITY" && (
        <div>
          <Label>{c.applyCommunities}</Label>
          <div className="mt-2 flex flex-wrap gap-3">
            {(communities.data?.records ?? []).map((cm) => (
              <CheckboxField
                key={cm.communityNo} label={cm.name} checked={communityNos.includes(cm.communityNo)}
                onChange={() => setCommunityNos((p) => toggle(p, cm.communityNo))}
              />
            ))}
          </div>
          {!scopeReady && <Notice tone="warning" className="mt-2">{c.applyScopeNeedCommunity}</Notice>}
        </div>
      )}

      {/*
        经营类目授权**与通过同一次提交**，所以留在这个弹窗里而不拆成第三个：
        分两步做会留下「通过了但一个码都没授」的店，商家建品上架被拒却不知道去哪申请。
        一个都不勾是合法的：只卖无门槛类目的商家不需要任何码。
      */}
      <div>
        <Label>{c.applyGrantLabel}</Label>
        <p className="mt-1 txt-caption text-muted-foreground">{fill(c.applyGrantSaid, { s: apply.category || "—" })}</p>
        <div className="mt-2 flex flex-wrap gap-3">
          {(authCodes.data ?? []).map((a) => (
            <CheckboxField
              key={a.code} label={a.name} checked={grantCodes.includes(a.code)}
              onChange={() => setGrantCodes((p) => toggle(p, a.code))}
            />
          ))}
        </div>
      </div>

      <div>
        <Label>{c.applyReasonLabel}</Label>
        <Textarea value={note} onChange={setNote} rows={2} />
      </div>
    </FormDialog>
  );
}

export function ApplyRejectDialog({ c, apply, onClose, onDone }: DecideProps) {
  const qc = useQueryClient();
  const [reason, setReason] = useState("");
  const reject = useMutation({
    mutationFn: () => api.auditApply(
      apply.applyNo, false, reason, apply.serviceScope || "COMMUNITY", apply.communityNos ?? [], apply.categoryCodes ?? [],
    ),
    onSuccess: (r) => {
      qc.invalidateQueries({ queryKey: ["applies"] });
      notify.success(c.toastRejected);
      onDone(r);
    },
  });
  return (
    <FormDialog
      open danger title={c.applyRejectTitle} desc={`${apply.name} · ${apply.applyNo}`} onClose={onClose}
      submitText={c.applyRejectConfirm} submitting={reject.isPending}
      // 驳回必须写理由 —— 不写就等于让对方猜着改，而重来的人有一部分不会回来
      disabled={!reason.trim()} onSubmit={() => reject.mutate()}
    >
      <div>
        <Label required>{c.applyReasonLabel}</Label>
        <Textarea value={reason} onChange={setReason} placeholder={c.applyReasonPh} />
      </div>
    </FormDialog>
  );
}
