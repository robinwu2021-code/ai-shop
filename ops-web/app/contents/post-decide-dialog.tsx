"use client";

// 处理一条种草内容：通过 / 驳回 / 下架，由打开它的按钮决定是哪一件。
// 驳回与下架必须写原因 —— 作者看到的就是这段话；通过时意见可不填。
import { useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { Post, PostStatus } from "@/lib/types";
import { FormDialog } from "@/components/ui/form-dialog";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { ContentsCopy } from "./copy";

export type PostDecision = Exclude<PostStatus, "PENDING">;

export function PostDecideDialog({ c, post, to, onClose, onDone }: {
  c: ContentsCopy; post: Post; to: PostDecision; onClose: () => void; onDone: () => void;
}) {
  const [remark, setRemark] = useState("");
  const action = { PASSED: c.actionPass, REJECTED: c.actionReject, OFFLINE: c.actionOffline }[to];
  const required = to !== "PASSED";
  const decide = useMutation({
    mutationFn: () => api.decidePost({ postNo: post.postNo, to, remark }),
    onSuccess: () => { notify.success(c.toastPostDecided); onDone(); },
  });
  return (
    <FormDialog open title={`${action} · ${post.title}`} desc={post.postNo} onClose={onClose} danger={required}
      submitText={action} submitting={decide.isPending} disabled={required && !remark.trim()}
      onSubmit={() => decide.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="po-remark" required={required}>{c.fieldPostRemark}</Label>
        <Textarea id="po-remark" value={remark} onChange={setRemark} rows={3}
          placeholder={required ? c.postRemarkPlaceholder : c.passRemarkPlaceholder} />
        {required && <p className="txt-caption text-muted-foreground">{c.postRemarkHint}</p>}
      </div>
    </FormDialog>
  );
}
