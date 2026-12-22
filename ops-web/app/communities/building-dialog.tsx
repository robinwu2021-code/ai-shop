"use client";

// 建一栋楼。**只有运营能建** —— 归属是声明的，让商家自己挑父级会挑错，而挑错不报错：
// 一栋楼挂到隔壁小区下面，它就跟着隔壁小区的经营范围走，而两边的商品池不同。
//
// 这一屏刻意只有四个字段。**没有「街道」那一栏**：街道从所属聚落继承，
// 让运营再填一次就会有不一致的那一天，而「楼挂的街道和它所在小区不是同一个」
// 这种数据错的症状是它在「按街道覆盖」里悄悄归到了别人那儿，没有任何人会发现。
import { useState } from "react";
import type { Community } from "@/lib/types";
import { Input, Select } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { FormDialog } from "@/components/ui/form-dialog";
import { Label } from "@/components/ui/label";
import type { COMMUNITIES_COPY } from "./copy";

type Copy = (typeof COMMUNITIES_COPY)["zh"];

export function BuildingDialog({
  c, candidates, saving, onSave, onClose,
}: {
  c: Copy;
  /** 可当父级的聚落。**已经是楼栋的不在里面** —— 归属只做两层 */
  candidates: Community[];
  saving: boolean;
  onSave: (draft: { name: string; address?: string; parentNo: string }) => void;
  onClose: () => void;
}) {
  const [name, setName] = useState("");
  const [address, setAddress] = useState("");
  const [parentNo, setParentNo] = useState("");
  const parent = candidates.find((x) => x.communityNo === parentNo);
  const valid = name.trim().length > 0 && !!parent;

  return (
    <FormDialog open title={c.buildingTitle} onClose={onClose}
      submitText={c.save} disabled={!valid} submitting={saving}
      onSubmit={() => onSave({ name: name.trim(), address: address.trim() || undefined, parentNo })}>
      <div className="space-y-1">
        <Label htmlFor="b-name" required>{c.buildingName}</Label>
        <Input id="b-name" className="w-full" value={name} placeholder={c.buildingNamePlaceholder}
               onChange={(e) => setName(e.target.value)} />
      </div>

      <div className="space-y-1">
        <Label htmlFor="b-parent" required>{c.buildingParent}</Label>
        <Select id="b-parent" className="w-full" value={parentNo} onChange={(e) => setParentNo(e.target.value)}>
          <option value="">{c.buildingParentEmpty}</option>
          {candidates.map((x) => (
            <option key={x.communityNo} value={x.communityNo}>
              {x.name}{x.regionPath ? ` · ${x.regionPath.split(" / ").pop()}` : ""}
            </option>
          ))}
        </Select>
        <div className="mt-1 txt-caption text-muted-foreground">{c.buildingTwoLevels}</div>
        {/*
          继承来的街道要**当场显示出来**：不显示的话运营无从确认自己挑对了父级，
          而挑错父级的后果（这栋楼跟着别人的经营范围走）在任何界面上都看不见。
        */}
        {parent && (
          <div className="mt-1 txt-caption text-muted-foreground">
            {c.buildingParentHint}
            {parent.regionPath ? ` · ${parent.regionPath}` : ""}
          </div>
        )}
      </div>

      <div className="space-y-1">
        <Label htmlFor="b-addr">{c.buildingAddress}</Label>
        <Input id="b-addr" className="w-full" value={address} onChange={(e) => setAddress(e.target.value)} />
      </div>

      <Notice tone="info">{c.buildingFenceHint}</Notice>
    </FormDialog>
  );
}
