"use client";

// 会员名单：按手机号后四位反查，点会员进人档。
import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { usePaging } from "@/lib/use-paging";
import { Notice } from "@/components/ui/notice";
import { PagedTable } from "@/components/ui/paged-table";
import { Toolbar } from "@/components/ui/toolbar";
import type { MembersCopy } from "./copy";
import { memberColumns } from "./member-columns";

export function MembersTab({ c, onOpenPerson }: { c: MembersCopy; onOpenPerson: (personNo: string) => void }) {
  const [tail, setTail] = useState("");
  const { page, size, setPage, setSize } = usePaging();
  /*
   * 只在**恰好四位**时才查。三位就发请求的话，后端会拒（400），
   * 而运营看到的是一个红色报错 —— 他会以为是系统坏了，而不是「还没输完」。
   */
  const members = useQuery({
    queryKey: ["ops-members", tail, page, size],
    queryFn: () => api.listOpsMembers({ phoneTail: tail.length === 4 ? tail : undefined, page, size }),
  });
  return (
    <>
      <Notice className="mb-3">{c.searchTailHint}</Notice>
      {/* 用 Toolbar 自带的 search 槽：放进来的筛选要能出现在筛选回显里，否则用户以为没筛 */}
      <Toolbar
        search={tail}
        onSearch={(v) => { setTail(v.replace(/\D/g, "").slice(0, 4)); setPage(1); }}
        searchPlaceholder={c.searchTail}
      />
      <PagedTable
        query={members} page={page} size={size} onPage={setPage} onSize={setSize}
        columns={memberColumns(c, onOpenPerson)} empty={c.emptyMembers} rowKey={(m) => m.memberNo}
      />
    </>
  );
}
