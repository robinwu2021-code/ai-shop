"use client";

// 操作的声明与承载（TDD-支付中心运营页面 §2.2 / §2.3）。
//
// 页面只声明「有哪些操作、谁能用、用什么载体」，承载由这里统一做：
// - 载体四种：drawer（查看、六项以上的编辑）、form（六项以内的表单，居中弹窗）、
//   dialog（只填理由的短弹框）、confirm（纯确认 / 强确认）。
// - **抽屉只有一个槽位**：再开一个抽屉是替换，并记住上一个以便「返回」；绝不叠第二层。
// - 弹窗可以叠在抽屉上：form 由 `FormPanel` 承载，确认与填理由由 `useConfirm` 承载。
// - 做完一个动作（或从子抽屉返回）后，抽屉里的对象换成最新一行，底栏按钮与版本号随之更新。
// - 抽屉或 form 弹窗的内容用 `useFinancialLock` 登记了「提交中 / 结果未明」时，关不掉。
// - 打开的抽屉或 form 弹窗同步到地址栏 `?action=<key>&id=<编号>`，刷新还原、链接可分享。
//
// 判权函数由调用方传入（`allow`）：`ui/` 不认权限码的来源，业务层传 `useCan()`。
import * as React from "react";
import { Drawer } from "./drawer";
import { FormPanel } from "./form-dialog";
import { Button } from "./button";
import { RowActions } from "./dropdown-menu";
import { useConfirm, type ConfirmOptions } from "./confirm-dialog";
import { FinancialLockContext } from "@/lib/financial-lock";

export type ActionKind = "drawer" | "form" | "dialog" | "confirm";
const KINDS: readonly ActionKind[] = ["drawer", "form", "dialog", "confirm"];
/** 内容由 render 画的载体；其余两种走 confirm + run */
const rendered = (kind: ActionKind) => kind === "drawer" || kind === "form";

export interface ActionContext<T> {
  /** 当前对象；页面级操作（新建）为 null。 */
  row: T | null;
  close: () => void;
  /** 在**同一个抽屉**里换成另一个抽屉操作（详情 → 编辑），记住来处以便返回。 */
  switchTo: (key: string) => void;
  /** 打开任一操作（抽屉则替换，弹框则叠上）。 */
  open: (key: string) => void;
  /** 由 switchTo 进来时才有：回到上一个抽屉。 */
  back?: () => void;
  /** 当前对象上可用的操作（已按权限码与 visible 过滤），详情底栏据此出按钮。 */
  available: () => ActionSpec<T>[];
}

export interface ActionSpec<T> {
  key: string;
  label: string;
  kind: ActionKind;
  /** 权限码；无则人人可用（页面本身已按查看码判过）。 */
  perm?: string;
  /** 按对象状态决定是否出现（如只有「开启」状态可关闭）。 */
  visible?: (row: T | null) => boolean;
  /** 决定 visible 的数据还在加载：地址栏深链接（?action=）等它就绪再还原，不当成「无权」清掉。 */
  pending?: () => boolean;
  /** 只在详情底栏出、不进行操作列：可用与否要看详情才知道的操作（列表行判不出来，放在行上会每行都亮）。 */
  detailOnly?: boolean;
  /** 危险操作：在「更多」里置底并以红色显示。 */
  danger?: boolean;
  // ── drawer / form ──
  title?: (row: T | null) => string;
  /** 仅 drawer；form 弹窗宽度固定 */
  width?: string;
  render?: (ctx: ActionContext<T>) => React.ReactNode;
  // ── dialog / confirm ──
  /** 弹框文案；dialog 自动要求填理由，强确认用 `requireText`。 */
  confirm?: (row: T | null) => Omit<ConfirmOptions, "action" | "requireReason">;
  run?: (row: T | null, reason: string) => Promise<unknown>;
}

/** 配置自检：开发期把写错的配置拦在页面外，而不是等运营点到才发现。 */
export function validateActions<T>(specs: ActionSpec<T>[]): void {
  const seen = new Set<string>();
  for (const s of specs) {
    if (seen.has(s.key)) throw new Error(`[ActionSpec] 重复的 key: ${s.key}`);
    seen.add(s.key);
    if (!KINDS.includes(s.kind)) throw new Error(`[ActionSpec] ${s.key}: kind 只能是 ${KINDS.join("/")}`);
    if (rendered(s.kind) && !s.render) throw new Error(`[ActionSpec] ${s.key}: ${s.kind} 必须有 render`);
    if (!rendered(s.kind) && (!s.run || !s.confirm)) throw new Error(`[ActionSpec] ${s.key}: ${s.kind} 必须有 confirm 与 run`);
  }
}

interface Slot<T> { key: string; row: T | null; from?: { key: string; row: T | null };
  /** 刚做完动作：row 要跟上列表里（或 resolve 取回）的最新一行 */
  follow?: boolean;
}

export interface UseActionHostOptions<T> {
  actions: ActionSpec<T>[];
  allow: (perm: string) => boolean;
  getRowId?: (row: T) => string;
  /** 传了才与地址栏同步；resolve 用编号找回对象（可异步取详情）。 */
  syncUrl?: { resolve: (id: string) => T | null | Promise<T | null> };
  /** 列表当前这一页的行；传了才能在动作做完后把抽屉里的旧行换新。 */
  rows?: readonly T[];
}

export interface ActionHost<T> {
  available: (row: T | null) => ActionSpec<T>[];
  open: (key: string, row: T | null) => void;
  close: () => void;
  current: { key: string; row: T | null } | null;
  /** 抽屉与弹框的挂载点，页面渲染一次即可。 */
  node: React.ReactNode;
}

const PARAM_ACTION = "action";
const PARAM_ID = "id";

function writeUrl(key: string | null, id: string | null) {
  if (typeof window === "undefined") return;
  const url = new URL(window.location.href);
  if (key) url.searchParams.set(PARAM_ACTION, key); else url.searchParams.delete(PARAM_ACTION);
  if (key && id) url.searchParams.set(PARAM_ID, id); else url.searchParams.delete(PARAM_ID);
  const next = `${url.pathname}${url.search}${url.hash}`;
  if (next !== `${window.location.pathname}${window.location.search}${window.location.hash}`) {
    window.history.replaceState(window.history.state, "", next);
  }
}

export function useActionHost<T>({ actions, allow, getRowId, syncUrl, rows }: UseActionHostOptions<T>): ActionHost<T> {
  if (process.env.NODE_ENV !== "production") validateActions(actions);
  const { confirm, dialog } = useConfirm();
  const [slot, setSlot] = React.useState<Slot<T> | null>(null);
  const [form, setForm] = React.useState<{ key: string; row: T | null } | null>(null);
  const byKey = React.useMemo(() => new Map(actions.map((a) => [a.key, a])), [actions]);

  const permitted = React.useCallback((a: ActionSpec<T>, row: T | null) =>
    (!a.perm || allow(a.perm)) && (!a.visible || a.visible(row)), [allow]);

  const available = React.useCallback((row: T | null) => actions.filter((a) => permitted(a, row)), [actions, permitted]);

  const idOf = React.useCallback((row: T | null) => (row && getRowId ? getRowId(row) : null), [getRowId]);

  const sync = React.useCallback((next: { key: string; row: T | null } | null) => {
    if (syncUrl) writeUrl(next?.key ?? null, next ? idOf(next.row) : null);
  }, [syncUrl, idOf]);

  const setDrawer = React.useCallback((next: Slot<T> | null) => {
    setSlot(next);
    setForm(null);
    sync(next);
  }, [sync]);

  /** 抽屉里正开着同一个对象时让它换成最新一行；从列表行直接做的动作，列表自己会刷新 */
  const followRow = React.useCallback((row: T | null) => {
    const id = idOf(row);
    if (id) setSlot((s) => (s && idOf(s.row) === id ? { ...s, follow: true } : s));
  }, [idOf]);

  const runDialog = React.useCallback((a: ActionSpec<T>, row: T | null) => {
    void confirm({ ...a.confirm!(row), requireReason: a.kind === "dialog", action: async (reason) => {
      await a.run!(row, reason);
      followRow(row);
    } });
  }, [confirm, followRow]);

  const open = React.useCallback((key: string, row: T | null, from?: Slot<T>["from"]) => {
    const a = byKey.get(key);
    if (!a || !permitted(a, row)) return;
    if (a.kind === "drawer") setDrawer({ key, row, from });
    else if (a.kind === "form") { setForm({ key, row }); sync({ key, row }); }
    else runDialog(a, row);
  }, [byKey, permitted, setDrawer, sync, runDialog]);

  const close = React.useCallback(() => setDrawer(null), [setDrawer]);
  const closeForm = () => { setForm(null); sync(slot); followRow(form?.row ?? null); };

  // 换新行：先认列表里的同号行；它已离开当前筛选（处理完就不在「待处理」里）时用 resolve 取回；
  // 都没有就关抽屉 —— 留着旧行等于留着已经不该再点的按钮。
  const latest = React.useRef({ idOf, syncUrl, close });
  latest.current = { idOf, syncUrl, close };
  React.useEffect(() => {
    if (!slot?.follow || !rows) return;
    const id = latest.current.idOf(slot.row);
    if (!id) return;
    const listed = rows.find((r) => latest.current.idOf(r) === id);
    if (listed) {
      if (listed !== slot.row) setSlot({ ...slot, row: listed });
      return;
    }
    let alive = true;
    void Promise.resolve().then(() => latest.current.syncUrl?.resolve(id) ?? null).catch(() => null).then((row) => {
      if (!alive) return;
      if (row) setSlot({ ...slot, row, follow: false }); else latest.current.close();
    });
    return () => { alive = false; };
  }, [slot, rows]);

  // 抽屉里有没收尾的提交（useFinancialLock 登记）时不许关
  const locks = React.useRef(new Set<string>());
  const lock = React.useCallback((id: string, locked: boolean) => {
    if (locked) locks.current.add(id); else locks.current.delete(id);
  }, []);

  // 进页时按地址栏还原（只做一次）。无权、找不到对象都静默不开；操作还在加载（pending）就等下一轮。
  const restored = React.useRef(false);
  React.useEffect(() => {
    if (restored.current || !syncUrl || typeof window === "undefined") return;
    const params = new URLSearchParams(window.location.search);
    const key = params.get(PARAM_ACTION);
    if (!key) { restored.current = true; return; }
    const a = byKey.get(key);
    if (a?.pending?.()) return;
    restored.current = true;
    if (!a || !rendered(a.kind)) { writeUrl(null, null); return; }
    const id = params.get(PARAM_ID);
    void Promise.resolve(id ? syncUrl.resolve(id) : null).then((row) => {
      if ((id && !row) || !permitted(a, row)) { writeUrl(null, null); return; }
      if (a.kind === "form") setForm({ key, row }); else setSlot({ key, row });
    });
  }, [syncUrl, byKey, permitted]);

  const spec = slot ? byKey.get(slot.key) : undefined;
  const ctx: ActionContext<T> | null = slot ? {
    row: slot.row,
    close,
    open: (key) => open(key, slot.row),
    switchTo: (key) => open(key, slot.row, { key: slot.key, row: slot.row }),
    back: slot.from ? () => setDrawer({ key: slot.from!.key, row: slot.from!.row, follow: true }) : undefined,
    available: () => available(slot.row),
  } : null;

  const formSpec = form ? byKey.get(form.key) : undefined;
  const formCtx: ActionContext<T> | null = form ? {
    row: form.row,
    close: closeForm,
    open: (key) => open(key, form.row),
    switchTo: (key) => open(key, form.row),
    available: () => available(form.row),
  } : null;

  const node = (
    <>
      {spec && ctx && (
        <Drawer
          // key 随操作与对象变：替换内容时整块重挂，表单状态不串
          key={`${slot!.key}:${idOf(slot!.row) ?? "new"}`}
          open
          onOpenChange={(o) => { if (!o && locks.current.size === 0) close(); }}
          title={spec.title?.(slot!.row) ?? spec.label}
          width={spec.width}
        >
          <FinancialLockContext.Provider value={lock}>{spec.render!(ctx)}</FinancialLockContext.Provider>
        </Drawer>
      )}
      {formSpec && formCtx && (
        <FormPanel
          key={`${form!.key}:${idOf(form!.row) ?? "new"}`}
          title={formSpec.title?.(form!.row) ?? formSpec.label}
          onClose={() => { if (locks.current.size === 0) closeForm(); }}
        >
          <FinancialLockContext.Provider value={lock}>{formSpec.render!(formCtx)}</FinancialLockContext.Provider>
        </FormPanel>
      )}
      {dialog}
    </>
  );

  return { available, open: (k, r) => open(k, r), close, current: form ?? (slot ? { key: slot.key, row: slot.row } : null), node };
}

/**
 * 表格操作列：最多 2 个直接按钮（规范-运营端-列表与抽屉 §2），其余（以及所有危险操作）进「更多」。
 * 第一个通常是「查看」—— 由声明顺序决定，这里不重排。
 */
export function RowActionButtons<T>({ row, host, max = 2, only }: {
  row: T; host: ActionHost<T>; max?: number;
  /** 只出这些 key（行操作）。host 同时承载页面级操作（新建），不过滤的话它们会出现在每一行 */
  only?: ReadonlySet<string>;
}) {
  const items = host.available(row).filter((a) => !only || only.has(a.key));
  if (!items.length) return null;
  const plain = items.filter((a) => !a.danger);
  const direct = plain.slice(0, max);
  const rest = [...plain.slice(max), ...items.filter((a) => a.danger)];
  return (
    <div className="flex items-center justify-end gap-1">
      {direct.map((a) => (
        <Button key={a.key} size="sm" variant="ghost" data-row-action={a.key} onClick={() => host.open(a.key, row)}>
          {a.label}
        </Button>
      ))}
      <RowActions actions={rest.map((a) => ({ label: a.label, danger: a.danger, onSelect: () => host.open(a.key, row) }))} />
    </div>
  );
}
