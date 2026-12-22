"use client";

// 第二层：组合件（components/ui/*，由原语拼成的通用交互单元，仍无业务语义）。
import * as React from "react";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { DataTable, type Column, type SortDir } from "@/components/ui/data-table";
import { Textarea } from "@/components/ui/textarea";
import { FormDialog } from "@/components/ui/form-dialog";
import { FormDrawer, type FieldDef } from "@/components/ui/form-drawer";
import { Drawer, Field } from "@/components/ui/drawer";
import { Toolbar } from "@/components/ui/toolbar";
import { TabHeader } from "@/components/ui/tab-header";
import { useConfirm } from "@/components/ui/confirm-dialog";
import { MultiSelect } from "@/components/ui/multi-select";
import { StatusBadge, statusOptions, type StatusMap } from "@/components/ui/status-badge";
import { FilterSelect } from "@/components/ui/filter-select";
import { Timeline, type TimelineItem } from "@/components/ui/timeline";
import { notify } from "@/lib/notify";
import { Section, Row, Flaw, Hint, Missing } from "./kit";
import { Probe } from "./probe";

export function CompositeSections() {
  return (
    <>
      <DataTableSection />
      <FormDrawerSection />
      <FormDialogSection />
      <DrawerSection />
      <ToolbarSection />
      <TabHeaderSection />
      <ConfirmSection />
      <MultiSelectSection />
      <StatusBadgeSection />
      <FilterSelectSection />
      <TimelineSection />
      <ToasterSection />
    </>
  );
}

// ────────────────────────────────────────────────────────────── DataTable
type Demo = { id: string; site: string; skuCount: number; status: keyof typeof DEMO_STATUS; archivedAt?: string | null };

const DEMO_STATUS = {
  DEPLOYED: { label: "已部署", tone: "success" },
  FAULT: { label: "故障", tone: "danger" },
  RETIRED: { label: "已退役", tone: "muted" },
} satisfies StatusMap<"DEPLOYED" | "FAULT" | "RETIRED">;

const DEMO_ROWS: Demo[] = [
  { id: "M901", site: "锦绣花园", skuCount: 12, status: "DEPLOYED" },
  { id: "M902", site: "阳光里", skuCount: 24, status: "FAULT" },
  { id: "M903", site: "梧桐苑", skuCount: 8, status: "RETIRED", archivedAt: "2026-06-01T10:00:00Z" },
];

function DataTableSection() {
  const [sel, setSel] = React.useState<string[]>(["M902"]);
  const [sortKey, setSortKey] = React.useState<string | undefined>("skuCount");
  const [sortDir, setSortDir] = React.useState<SortDir>("asc");

  const cols: Column<Demo>[] = [
    { header: "编号", cell: (r) => <span className="font-medium">{r.id}</span>, sortKey: "id" },
    { header: "社区", cell: (r) => r.site },
    { header: "在售商品", cell: (r) => r.skuCount, numeric: true, sortKey: "skuCount" },
    { header: "状态", cell: (r) => <StatusBadge map={DEMO_STATUS} value={r.status} /> },
  ];

  return (
    <Section id="data-table" name="DataTable" layer="组合件" file="ui/data-table.tsx" purpose="列表页表格：列配置 + 加载/空态 + 行选择/展开/排序/行样式。">
      <Row label="loading" note="rows=undefined 且 loading=true 时才出骨架" stack>
        <DataTable columns={cols} rows={undefined} loading rowKey={(r: Demo) => r.id} />
      </Row>
      <Row label="empty（默认文案）" stack>
        <DataTable columns={cols} rows={[]} rowKey={(r) => r.id} />
      </Row>
      <Row label="empty（推荐写法：说清为什么空）" stack>
        <DataTable columns={cols} rows={[]} rowKey={(r) => r.id} empty="当前筛选条件下没有商家。清空「状态」筛选，或让 BD 先拉一家店入驻。" />
      </Row>
      <Row label="有数据" stack>
        <DataTable columns={cols} rows={DEMO_ROWS} rowKey={(r) => r.id} />
      </Row>
      <Row label="行选择（含半选表头）" note={`已选 ${sel.length} 行`} stack>
        <DataTable columns={cols} rows={DEMO_ROWS} rowKey={(r) => r.id} selectable selectedKeys={sel} onSelectedChange={setSel} />
      </Row>
      <Row label="排序（受控）" note={`当前 ${sortKey} ${sortDir}`} stack>
        <DataTable
          columns={cols} rows={DEMO_ROWS} rowKey={(r) => r.id}
          sortKey={sortKey} sortDir={sortDir}
          onSortChange={(k, d) => { setSortKey(k); setSortDir(d); }}
        />
      </Row>
      <Row label="可展开" note="第三行故意不给展开内容 —— 该行不出箭头" stack>
        <DataTable
          columns={cols} rows={DEMO_ROWS} rowKey={(r) => r.id}
          expandable={(r) => (r.status === "RETIRED" ? null : <div className="text-xs text-muted-foreground">展开内容：{r.id} 的经营类目…</div>)}
        />
      </Row>
      <Row label="rowClassName（已归档弱化）" stack>
        <DataTable
          columns={cols} rows={DEMO_ROWS} rowKey={(r) => r.id}
          rowClassName={(r) => (r.archivedAt ? "opacity-60" : undefined)}
        />
      </Row>
      <Row label="全能力叠加" stack>
        <DataTable
          columns={cols} rows={DEMO_ROWS} rowKey={(r) => r.id}
          selectable selectedKeys={sel} onSelectedChange={setSel}
          expandable={(r) => <div className="text-xs text-muted-foreground">{r.id} 明细</div>}
          sortKey={sortKey} sortDir={sortDir} onSortChange={(k, d) => { setSortKey(k); setSortDir(d); }}
          rowClassName={(r) => (r.archivedAt ? "opacity-60" : undefined)}
        />
      </Row>

      <Hint>
        曾经记着一条「翻页/改筛选时不出骨架」的缺陷 —— 2026-08-06 实测**不成立**：
        本项目没开 <code>placeholderData</code>，换筛选即换 queryKey，data 变 undefined，
        骨架照常渲染（实测 6 行 × 10 列占位格）。已删掉那条描述，别再照着它改。
      </Hint>
    </Section>
  );
}

// ────────────────────────────────────────────────────────────── FormDrawer
const DEMO_FIELDS: FieldDef[] = [
  { key: "code", label: "商家编号", required: true, readOnlyOnEdit: true, placeholder: "M901", section: "基本信息",
    pattern: { re: "^M\\d{3}$", msg: "格式应为 M + 3 位数字" } },
  { key: "name", label: "名称", required: true, maxLength: 20, section: "基本信息", help: "展示在运营端与 C 端的名称" },
  { key: "skuCount", label: "在售商品数", type: "number", required: true, min: 1, max: 999, section: "基本信息" },
  { key: "status", label: "状态", type: "select", required: true, section: "基本信息",
    options: [{ value: "", label: "请选择" }, ...statusOptions(DEMO_STATUS)] },
  { key: "online", label: "启用", type: "switch", section: "运行配置" },
  { key: "offlineReason", label: "停用原因", type: "text", section: "运行配置",
    disabledWhen: (v) => !!v.online, help: "「启用」打开时本字段自动禁用并清空（联动演示）" },
  { key: "onlineAt", label: "上线日期", type: "date", section: "运行配置" },
  { key: "countries", label: "适用国家", type: "multiselect", csv: true, required: true, section: "运行配置",
    options: [{ value: "AE", label: "阿联酋" }, { value: "SA", label: "沙特" }, { value: "QA", label: "卡塔尔" }] },
  { key: "secret", label: "结算账户号", type: "password", section: "运行配置" },
  { key: "memo", label: "备注", type: "textarea", rows: 3, maxLength: 50, section: "运行配置" },
];

function FormDrawerSection() {
  const [open, setOpen] = React.useState(false);
  const [isEdit, setIsEdit] = React.useState(false);
  const [submitting, setSubmitting] = React.useState(false);
  const [value, setValue] = React.useState<Record<string, unknown>>({ code: "M901", name: "邻家便利", online: true });

  const openWith = (edit: boolean, v: Record<string, unknown>, busy = false) => {
    setIsEdit(edit); setValue(v); setSubmitting(busy); setOpen(true);
  };

  return (
    <Section id="form-drawer" name="FormDrawer" layer="组合件" file="ui/form-drawer.tsx" purpose="配置化编辑抽屉：FieldDef[] → 表单 + 校验 + 分区 + 联动。">
      <Row label="新增（空表单）" note="点保存会一次性暴露全部必填错误">
        <Button size="sm" onClick={() => openWith(false, {})}>打开·新增</Button>
      </Row>
      <Row label="编辑（有值 + 主键只读）">
        <Button size="sm" variant="outline" onClick={() => openWith(true, { code: "M901", name: "邻家便利", skuCount: 12, status: "DEPLOYED", online: true, countries: "CN,SG", onlineAt: "2026-01-15", memo: "资质已复核" })}>打开·编辑</Button>
      </Row>
      <Row label="校验错误态" note="预置了越界/超长/格式错的值，打开即见红字 + 红 ring">
        <Button size="sm" variant="outline" onClick={() => openWith(true, { code: "WRONG-1", name: "这个名字非常非常非常非常非常非常长超过了二十个字上限", skuCount: 9999, status: "", online: false, memo: "备"​.repeat(60) })}>打开·全是错</Button>
      </Row>
      <Row label="submitting（保存按钮禁用）">
        <Button size="sm" variant="outline" onClick={() => openWith(true, { code: "M901", name: "提交中" }, true)}>打开·提交中</Button>
      </Row>
      <Row label="字段类型覆盖" note="text / number / select / switch / password / textarea / date / multiselect 全在同一个抽屉里">
        <span className="text-xs text-muted-foreground">打开上面任一个即可看到全部 8 种控件</span>
      </Row>

      <FormDrawer
        open={open} onOpenChange={setOpen}
        titleNew="新增商家" titleEdit="编辑商家" isEdit={isEdit}
        fields={DEMO_FIELDS} value={value} onChange={setValue}
        onSubmit={() => { notify.success("演示：提交成功"); setOpen(false); }}
        submitting={submitting}
      />

      <Hint>
        「保存按钮不因校验错误而禁用」是**刻意设计**（注释里有理由），不是缺陷 —— 别在 P2 顺手改掉。
      </Hint>
    </Section>
  );
}

// ────────────────────────────────────────────────────────────── FormDialog
function FormDialogSection() {
  const [open, setOpen] = React.useState(false);
  const [reason, setReason] = React.useState("");
  return (
    <Section id="form-dialog" name="FormDialog" layer="组合件" file="ui/form-dialog.tsx" purpose="单任务弹窗：一件事、一个提交按钮。">
      <Row label="驳回（理由必填）"><Button size="sm" onClick={() => { setReason(""); setOpen(true); }}>打开弹窗</Button></Row>
      <FormDialog open={open} onClose={() => setOpen(false)} title="驳回申请" desc="M901 · 邻家便利" danger
        submitText="确认驳回" disabled={!reason.trim()} onSubmit={() => setOpen(false)}>
        <Textarea value={reason} onChange={setReason} placeholder="写明原因" />
      </FormDialog>
    </Section>
  );
}

// ────────────────────────────────────────────────────────────── Drawer / Field
function DrawerSection() {
  const [open, setOpen] = React.useState(false);
  const [wide, setWide] = React.useState(false);
  return (
    <Section id="drawer" name="Drawer / Field" layer="组合件" file="ui/drawer.tsx" purpose="右侧抽屉 + 详情行（Field 全站唯一一份）。">
      <Row label="默认宽（440px）"><Button size="sm" onClick={() => { setWide(false); setOpen(true); }}>打开抽屉</Button></Row>
      <Row label="宽抽屉（720px）"><Button size="sm" variant="outline" onClick={() => { setWide(true); setOpen(true); }}>打开宽抽屉</Button></Row>
      <Row label="Field · 默认（mb-4 自带间距）" stack>
        <div className="max-w-sm rounded-card bg-muted/40 p-4">
          <Field label="商家编号">M901</Field>
          <Field label="归属社区">杭州 · 邻家便利</Field>
          <Field label="状态"><StatusBadge map={DEMO_STATUS} value="DEPLOYED" /></Field>
        </div>
      </Row>
      <Row label="Field · 放进 grid（传 mb-0）" stack>
        <div className="grid max-w-lg grid-cols-2 gap-4 rounded-card bg-muted/40 p-4">
          <Field className="mb-0" label="商家编号">M901</Field>
          <Field className="mb-0" label="在售商品数">12</Field>
          <Field className="mb-0" label="空值">-</Field>
          <Field className="mb-0" label="超长值"><span className="break-all">{"很长的值".repeat(10)}</span></Field>
        </div>
      </Row>
      <Row label="Field 标签对比度"><Probe pick={(r) => r.querySelector(".text-xs")}><Field label="标签文字">值</Field></Probe></Row>

      <Drawer
        open={open} onOpenChange={setOpen}
        title="商家详情" desc="M901 · 锦绣花园"
        width={wide ? "w-[720px]" : undefined}
        footer={<><Button variant="outline" onClick={() => setOpen(false)}>关闭</Button><Button onClick={() => setOpen(false)}>确定</Button></>}
      >
        <Field label="编号">M901</Field>
        <Field label="状态"><StatusBadge map={DEMO_STATUS} value="FAULT" /></Field>
        <Field label="长内容">{"抽屉正文可滚动。".repeat(40)}</Field>
      </Drawer>

    </Section>
  );
}

// ────────────────────────────────────────────────────────────── Toolbar
function ToolbarSection() {
  const [q, setQ] = React.useState("");
  const [status, setStatus] = React.useState("");
  const [n, setN] = React.useState(0);
  return (
    <Section id="toolbar" name="Toolbar" layer="组合件" file="ui/toolbar.tsx" purpose="列表页工具条：搜索 + 筛选槽 + 导出/新增；选中时整条切批量操作条。">
      <Row label="仅搜索" stack><Toolbar search={q} onSearch={setQ} /></Row>
      <Row label="搜索 + 筛选 + 导出 + 新增" stack>
        <Toolbar search={q} onSearch={setQ} onExport={() => notify.info("演示：导出")} onAdd={() => notify.info("演示：新增")}>
          <FilterSelect value={status} onChange={setStatus} options={DEMO_STATUS} allLabel="全部状态" />
        </Toolbar>
      </Row>
      <Row label="canAdd=false（无权限时不出新增）" stack>
        <Toolbar search={q} onSearch={setQ} onAdd={() => {}} canAdd={false} onExport={() => {}} />
      </Row>
      <Row label="无搜索（onSearch 不传）" stack><Toolbar onAdd={() => {}} /></Row>
      <Row label="批量操作条（selectedCount>0）" stack>
        <Toolbar
          selectedCount={3}
          batchActions={<><Button size="sm" variant="secondary">批量启用</Button><Button size="sm" variant="destructive">批量归档</Button></>}
          onClearSelection={() => setN(n + 1)}
        />
      </Row>
      <Hint>搜索框用 <code>rounded-full</code> 是刻意的（对齐 C 端首页搜索），与表单 Input 的 11px 有意不同。</Hint>
    </Section>
  );
}

// ────────────────────────────────────────────────────────────── TabHeader
function TabHeaderSection() {
  const [v, setV] = React.useState("t1");
  return (
    <Section id="tab-header" name="TabHeader" layer="组合件" file="ui/tab-header.tsx" purpose="页内 tab 条：标题即当前子功能，悬停/点击标题才滑出 tab 条（含分期屏蔽）。">
      <Row label="多 tab（悬停标题展开）" note="鼠标移到标题上，或点标题固定展开" stack>
        <TabHeader
          tabs={[{ key: "t1", label: "商家档案" }, { key: "t2", label: "经营类目" }, { key: "t3", label: "审核记录" }]}
          value={v} onChange={setV}
          action={<Button size="sm">新增商家</Button>}
        />
      </Row>
      <Row label="单 tab（退化为纯标题）" stack>
        <TabHeader tabs={[{ key: "only", label: "系统参数" }]} value="only" onChange={() => {}} />
      </Row>
      <Row label="无 action" stack>
        <TabHeader tabs={[{ key: "a", label: "A" }, { key: "b", label: "B" }]} value="a" onChange={() => {}} />
      </Row>
      <Flaw>
        <b>「悬停才出现」是可发现性缺陷</b>：不悬停就完全看不到还有别的 tab。
        窄屏做了常显兜底，宽屏没有。（这是产品取舍，但值得在 P2 复议。）
      </Flaw>
    </Section>
  );
}

// ────────────────────────────────────────────────────────────── ConfirmDialog
function ConfirmSection() {
  const { confirm, dialog } = useConfirm();
  return (
    <Section id="confirm-dialog" name="ConfirmDialog / useConfirm" layer="组合件" file="ui/confirm-dialog.tsx" purpose="二次确认弹窗；requireText 用于主数据的强确认。">
      <Row label="普通确认">
        <Button size="sm" variant="outline" onClick={() => confirm({ title: "确认通过审核？", desc: "通过后商家立即可以上架商品并收款。" })}>打开</Button>
      </Row>
      <Row label="危险确认（danger）">
        <Button size="sm" variant="outline" onClick={() => confirm({ title: "归档商家 M901", desc: "归档后不再出现在默认列表，历史数据保留。", danger: true, confirmText: "归档" })}>打开</Button>
      </Row>
      <Row label="强确认（requireText）" note="输入框内容必须与 M901 完全一致，确认按钮才解锁">
        <Button size="sm" variant="outline" onClick={() => confirm({ title: "归档商家 M901", desc: "这是主数据，请输入编号确认。", danger: true, requireText: "M901" })}>打开</Button>
      </Row>
      <Row label="仅标题（无 desc）">
        <Button size="sm" variant="outline" onClick={() => confirm({ title: "确定要继续吗？" })}>打开</Button>
      </Row>
      {dialog}
    </Section>
  );
}

// ────────────────────────────────────────────────────────────── MultiSelect
const MS_OPTIONS = [
  { value: "AE", label: "阿联酋" }, { value: "SA", label: "沙特" },
  { value: "QA", label: "卡塔尔" }, { value: "KW", label: "科威特" },
];

function MultiSelectSection() {
  const [a, setA] = React.useState<string[]>([]);
  const [b, setB] = React.useState<string[]>(["AE", "SA"]);
  const [c, setC] = React.useState<string[]>(MS_OPTIONS.map((o) => o.value));
  return (
    <Section id="multi-select" name="MultiSelect" layer="组合件" file="ui/multi-select.tsx" purpose="轻量多选：触发区展示已选 chips，点开下拉勾选。">
      <Row label="空（占位）"><div className="w-64"><MultiSelect value={a} options={MS_OPTIONS} onChange={setA} placeholder="选择适用国家" /></div></Row>
      <Row label="部分选中"><div className="w-64"><MultiSelect value={b} options={MS_OPTIONS} onChange={setB} /></div></Row>
      <Row label="全选（chips 溢出）"><div className="w-64"><MultiSelect value={c} options={MS_OPTIONS} onChange={setC} /></div></Row>
      <Row label="disabled"><div className="w-64"><MultiSelect value={b} options={MS_OPTIONS} onChange={() => {}} disabled /></div></Row>
      <Row label="invalid（错误态）"><div className="w-64"><MultiSelect value={a} options={MS_OPTIONS} onChange={setA} invalid placeholder="必填" /></div></Row>
      <Row label="无可选项"><div className="w-64"><MultiSelect value={[]} options={[]} onChange={() => {}} placeholder="（无可选项）" /></div></Row>
      <Hint>
        本区块只**读**这个组件不改它 —— 另有一路在改 multi-select.tsx。此处呈现的是本次快照下的现状。
      </Hint>
    </Section>
  );
}

// ────────────────────────────────────────────────────────────── StatusBadge
function StatusBadgeSection() {
  return (
    <Section id="status-badge" name="StatusBadge / statusOptions" layer="组合件" file="ui/status-badge.tsx" purpose="「枚举 → 徽标」的统一渲染；映射表本身留在页面（业务语义）。">
      <Row label="按 StatusMap 渲染">
        {(Object.keys(DEMO_STATUS) as (keyof typeof DEMO_STATUS)[]).map((k) => (
          <StatusBadge key={k} map={DEMO_STATUS} value={k} />
        ))}
      </Row>
      <Row label="statusOptions 派生的下拉" note="顺序 = 映射表键序（改键序 = 改 UI）">
        <FilterSelect value="" onChange={() => {}} options={DEMO_STATUS} allLabel="全部状态" />
      </Row>
    </Section>
  );
}

// ────────────────────────────────────────────────────────────── FilterSelect
function FilterSelectSection() {
  const [a, setA] = React.useState("");
  const [b, setB] = React.useState("MONTH");
  return (
    <Section id="filter-select" name="FilterSelect" layer="组合件" file="ui/filter-select.tsx" purpose="列表页筛选下拉；传 StatusMap 时选项自动派生。">
      <Row label="StatusMap 派生 + 全部项"><FilterSelect value={a} onChange={setA} options={DEMO_STATUS} allLabel="全部状态" /></Row>
      <Row label="数组 options + 无空值项（必选型）">
        <FilterSelect value={b} onChange={setB} options={[{ value: "MONTH", label: "按月结算" }, { value: "WEEK", label: "按周结算" }]} />
      </Row>
      <Row label="已选中某项"><FilterSelect value="FAULT" onChange={() => {}} options={DEMO_STATUS} allLabel="全部状态" /></Row>
      <Row label="空选项列表"><FilterSelect value="" onChange={() => {}} options={[]} allLabel="全部（无可选）" /></Row>
      <Row label="disabled" note="无权限/加载中时置灰，而不是藏起来 —— 忽隐忽现会让人以为这页少了个功能" stack>
        <FilterSelect value="" onChange={() => {}} options={DEMO_STATUS} allLabel="全部状态" disabled />
      </Row>
    </Section>
  );
}

// ────────────────────────────────────────────────────────────── Timeline
const TL_ITEMS: TimelineItem[] = [
  { key: "1", badge: { label: "人工退款", tone: "warning" }, meta: "OP-20260730-001 · 2026-07-30 14:02 · 张三",
    change: <span className="tabular-nums">¥120.00 → ¥0.00</span>, text: "用户反馈生鲜到货腐坏，核实后全额退款。" },
  { key: "2", badge: { label: "+10 分", tone: "success" }, meta: "CR-20260729-118 · 2026-07-29 09:31 · 系统", change: <span className="tabular-nums">620 → 630</span> },
  { key: "3", meta: "2026-07-28 18:00 · 李四", text: "仅有说明、无徽标无变化值的形态。" },
];

function TimelineSection() {
  return (
    <Section id="timeline" name="Timeline" layer="组合件" file="ui/timeline.tsx" purpose="审计时间线：时间 + 操作人 + 前后值 + 说明。">
      <Row label="有数据（三种形态）" stack><Timeline items={TL_ITEMS} empty="暂无留痕" /></Row>
      <Row label="loading" stack><Timeline items={[]} loading empty="暂无留痕" /></Row>
      <Row label="empty（推荐写法）" stack><Timeline items={[]} empty="该订单没有人工干预记录 —— 全部由系统自动结算。" /></Row>
    </Section>
  );
}

// ────────────────────────────────────────────────────────────── Toaster
function ToasterSection() {
  return (
    <Section id="toaster" name="Toaster" layer="组合件" file="ui/toaster.tsx" purpose="全局 toast（挂在 Providers 里），3.2s 自动消失。">
      <Row label="三种类型" note="右下角出现；RTL 下自动靠左（用了 insetInlineEnd）">
        <Button size="sm" variant="outline" onClick={() => notify.success("已通过审核")}>success</Button>
        <Button size="sm" variant="outline" onClick={() => notify.error("保存失败：商家不存在")}>error</Button>
        <Button size="sm" variant="outline" onClick={() => notify.info("演示信息")}>info</Button>
      </Row>
      <Row label="堆叠">
        <Button size="sm" variant="outline" onClick={() => { notify.success("第 1 条"); notify.error("第 2 条"); notify.info("第 3 条"); }}>连发 3 条</Button>
      </Row>
      <Row label="超长文案"><Button size="sm" variant="outline" onClick={() => notify.error("分账失败：商家 M901 的分账接收方尚未报备，请先在「分账接收方报备」里完成报备后重试")}>长文案</Button></Row>
    </Section>
  );
}
