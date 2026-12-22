"use client";

// 处理工单的两件事，各一个弹窗：分派、登记代客操作。关闭没有要填的，走确认框。
import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { Ticket } from "@/lib/types";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { MessageCopy } from "./copy";

interface Props {
  c: MessageCopy;
  ticket: Ticket;
  onClose: () => void;
  /** 服务端回的最新工单，开着的详情要接着显示它 */
  onDone: (t: Ticket) => void;
}

export function AssignTicketDialog({ c, ticket, onClose, onDone }: Props) {
  const qc = useQueryClient();
  const [assignee, setAssignee] = useState(ticket.assignee ?? "");
  const assign = useMutation({
    mutationFn: () => api.assignTicket(ticket.ticketNo, assignee),
    onSuccess: (t) => { qc.invalidateQueries({ queryKey: ["tickets"] }); notify.success(c.toastAssigned); onDone(t); },
  });
  return (
    <FormDialog open title={c.assignTicketTitle} desc={`${ticket.ticketNo} · ${ticket.title}`} onClose={onClose}
      submitText={c.btnAssign} submitting={assign.isPending} disabled={!assignee.trim()} onSubmit={() => assign.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="tk-assignee" required>{c.fieldAssignee}</Label>
        <Input id="tk-assignee" className="w-full" placeholder={c.assigneePlaceholder} value={assignee}
          onChange={(e) => setAssignee(e.target.value)} />
      </div>
    </FormDialog>
  );
}

/** 代客操作是替用户改数据或退款，没有留痕就查不出是谁做的（矩阵 P-14.2.3） */
export function ProxyActionDialog({ c, ticket, onClose, onDone }: Props) {
  const qc = useQueryClient();
  const [text, setText] = useState("");
  const add = useMutation({
    mutationFn: () => api.addProxyAction(ticket.ticketNo, text),
    onSuccess: (t) => { qc.invalidateQueries({ queryKey: ["tickets"] }); notify.success(c.toastProxyLogged); onDone(t); },
  });
  return (
    <FormDialog open title={c.fieldProxy} desc={`${ticket.ticketNo} · ${ticket.title}`} onClose={onClose}
      submitText={c.btnLogProxy} submitting={add.isPending} disabled={!text.trim()} onSubmit={() => add.mutate()}>
      <div className="space-y-1">
        <Label required>{c.colProxy}</Label>
        <Textarea value={text} onChange={setText} placeholder={c.proxyPlaceholder} />
      </div>
    </FormDialog>
  );
}
