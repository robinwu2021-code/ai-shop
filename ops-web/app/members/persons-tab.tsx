"use client";

// 人档：输入一个人档号，看他在几家店的会员身份。
// 要完整手机号得走「查看完整手机号」：单独权限码、必填理由、每次写审计。
import { useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import { fill } from "@/lib/use-copy";
import { Button } from "@/components/ui/button";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { DataTable } from "@/components/ui/data-table";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import type { MembersCopy } from "./copy";
import { memberColumns } from "./member-columns";

export function PersonsTab({ c, canReveal, initialPersonNo }: {
  c: MembersCopy;
  canReveal: boolean;
  /** 从会员名单点进来的那个人 */
  initialPersonNo: string;
}) {
  const [personNo, setPersonNo] = useState(initialPersonNo);
  const person = useQuery({
    queryKey: ["ops-person", personNo],
    queryFn: () => api.getOpsPerson(personNo),
    enabled: !!personNo,
  });

  const reveal = useMutation({
    mutationFn: ({ no, reason }: { no: string; reason: string }) => api.revealMemberPhone(no, reason),
    onSuccess: (r) => notify.success(fill(c.revealDone, { phone: r.phone })),
    onError: (e: Error) => notify.error(e.message),
  });
  const { confirm, dialog } = useConfirm();
  const askReveal = (no: string) => void confirm({
    title: c.reveal, desc: c.revealHint,
    requireReason: true, reasonHint: c.revealReason,
    action: (reason) => {
      if (reason.length < 4) { notify.error(c.revealReason); return Promise.reject(new Error(c.revealReason)); }
      return reveal.mutateAsync({ no, reason });
    },
  });

  return (
    <div className="space-y-3">
      <Notice>{c.personHint}</Notice>
      {/* 这不是筛选而是「输入一个人档号」，所以不放进 Toolbar */}
      <Input
        className="w-64" placeholder="PS-…" aria-label={fill(c.personTitle, { no: "" }).trim()} value={personNo}
        onChange={(e) => setPersonNo(e.target.value.trim())}
      />
      {person.data && (
        <>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <span className="txt-body">
              {fill(c.personTitle, { no: person.data.personNo })}
              {" · "}···{person.data.phoneTail ?? "----"}
              {" · "}{person.data.userNo ?? c.noAccount}
            </span>
            {canReveal && (
              <Button size="sm" variant="outline" onClick={() => askReveal(person.data!.personNo)}>{c.reveal}</Button>
            )}
          </div>
          <DataTable
            columns={memberColumns(c)}
            rows={person.data.memberships}
            rowKey={(m) => m.memberNo}
            empty={c.emptyMemberships}
            loading={person.isLoading}
            error={person.error}
            onRetry={() => person.refetch()}
          />
        </>
      )}
      {dialog}
    </div>
  );
}
