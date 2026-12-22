"use client";

// 回答一条提问。已回答的不能改 —— 要改先隐藏再重新回答。
import { useState } from "react";
import { useMutation } from "@tanstack/react-query";
import { api } from "@/lib/api";
import { notify } from "@/lib/notify";
import type { Question } from "@/lib/types";
import { FormDialog } from "@/components/ui/form-dialog";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import type { ContentsCopy } from "./copy";

export function AnswerDialog({ c, question, onClose, onDone }: {
  c: ContentsCopy; question: Question; onClose: () => void; onDone: () => void;
}) {
  const [answer, setAnswer] = useState("");
  const save = useMutation({
    mutationFn: () => api.answerQuestion({ questionNo: question.questionNo, answer }),
    onSuccess: () => { notify.success(c.toastAnswered); onDone(); },
  });
  return (
    <FormDialog open title={c.actionAnswer} desc={question.content} onClose={onClose}
      submitText={c.btnAnswer} submitting={save.isPending} disabled={!answer.trim()} onSubmit={() => save.mutate()}>
      <div className="space-y-1">
        <Label htmlFor="qa-answer" required>{c.colAnswer}</Label>
        <Textarea id="qa-answer" value={answer} onChange={setAnswer} rows={3} placeholder={c.answerPlaceholder} />
        <p className="txt-caption text-muted-foreground">{c.answerHint}</p>
      </div>
    </FormDialog>
  );
}
