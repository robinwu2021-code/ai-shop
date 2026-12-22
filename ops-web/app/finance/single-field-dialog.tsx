"use client";

// 只填一个编号就提交的弹窗：发票流水号、发票号码、网银流水号、付款凭证号。
// 编号都是必填的 —— 没有号的「已开」「已付」事后对不上，所以没填不给提交。
import { useState } from "react";
import { FormDialog } from "@/components/ui/form-dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";

export function SingleFieldDialog({ title, desc, label, placeholder, hint, submitText, submitting, onSubmit, onClose, children }: {
  title: string;
  /** 作用在谁身上：单号、金额 */
  desc?: string;
  label: string;
  placeholder?: string;
  hint?: string;
  submitText: string;
  submitting: boolean;
  onSubmit: (value: string) => void;
  onClose: () => void;
  /** 提交前必须看到的风险提示 */
  children?: React.ReactNode;
}) {
  const [value, setValue] = useState("");
  return (
    <FormDialog open title={title} desc={desc} onClose={onClose} submitText={submitText} submitting={submitting}
      disabled={!value.trim()} onSubmit={() => onSubmit(value.trim())}>
      {children}
      <div className="space-y-1">
        <Label htmlFor="single-field" required>{label}</Label>
        <Input id="single-field" className="w-full" value={value} placeholder={placeholder}
          onChange={(e) => setValue(e.target.value)} />
        {hint && <p className="txt-caption text-muted-foreground">{hint}</p>}
      </div>
    </FormDialog>
  );
}
