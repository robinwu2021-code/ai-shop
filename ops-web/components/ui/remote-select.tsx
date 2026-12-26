"use client";

// 可搜索下拉：候选在后端，边搜边取，取完一页还能继续。
//
// 什么时候用它：候选会越长越多（商家、门店、小区、商品、券）。此前这些下拉只取前 100 / 200 条，
// 排在后面的选不到，页面也看不出少了。固定的短枚举、一次能取全的继续用 Select / FilterSelect。
//
// 值仍是编号。已选项的名称单独查、单独缓存，所以不在当前搜索结果里也显示名称。
import * as React from "react";
import { useInfiniteQuery, useQueries, useQueryClient } from "@tanstack/react-query";
import { Check, ChevronDown, X } from "lucide-react";
import { isApiError } from "@/lib/api/error";
import { useI18n } from "@/lib/i18n";
import type { OptionSource, RemoteOption } from "@/lib/option-sources";
import { cn } from "@/lib/utils";
import { Button } from "./button";
import { chipName } from "./filter-select";
import type { FilterChip } from "./filter-chip";
import { ERR_RING, Input, useDebouncedPush } from "./input";
import { Popover, PopoverContent, PopoverTrigger } from "./popover";

const PAGE_SIZE = 20;
const NAME_STALE_MS = 5 * 60_000;

/** 状态码 403，或业务码「无权限」「岗位不够」 */
const isForbidden = (e: unknown) => isApiError(e) && [403, 10403, 70006].includes(e.code);

const nameKey = (source: { entity: string }, value: string) => ["option-name", source.entity, value];

/** 编号 → 名称。查不到时用编号本身 */
export function useOptionNames<T>(source: OptionSource<T>, values: readonly string[]): Record<string, string> {
  const results = useQueries({
    queries: values.map((value) => ({
      queryKey: nameKey(source, value),
      queryFn: async () => {
        const row = await source.find!(value);
        return (row && source.option(row)?.label) ?? null;
      },
      enabled: !!value && !!source.find,
      staleTime: NAME_STALE_MS, retry: false,
    })),
  });
  return Object.fromEntries(values.map((value, i) => [value, results[i].data ?? value]));
}

function OptionPanel<T>({ source, values, multiple, label, emptyText, onPick, onClear }: {
  source: OptionSource<T>;
  values: readonly string[];
  multiple?: boolean;
  label?: string;
  emptyText?: string;
  onPick: (option: RemoteOption, row: T) => void;
  onClear?: () => void;
}) {
  const { t } = useI18n();
  const listId = React.useId();
  const [keyword, setKeyword] = React.useState("");
  const { local, push } = useDebouncedPush(keyword, setKeyword);
  const [active, setActive] = React.useState(0);
  const listRef = React.useRef<HTMLDivElement>(null);
  // 搜索词进 queryKey：晚到的旧结果落在旧词名下，不会盖住新结果
  const q = useInfiniteQuery({
    queryKey: ["options", source.entity, source.scope ?? {}, keyword.trim()],
    queryFn: ({ pageParam }) => source.load({ keyword: keyword.trim() || undefined, page: pageParam, size: PAGE_SIZE }),
    initialPageParam: 1,
    getNextPageParam: (last, pages) => {
      const loaded = pages.reduce((n, p) => n + p.records.length, 0);
      return last.records.length && loaded < last.total ? pages.length + 1 : undefined;
    },
  });
  // 搜索词改了还没发出去：眼前的是旧结果，不给选
  const typing = local.trim() !== keyword.trim();
  const pages = q.data?.pages ?? [];
  const loaded = pages.reduce((n, p) => n + p.records.length, 0);
  // 翻页途中有人新建，同一条会在两页各出现一次
  const items = [...new Map(pages.flatMap((p) => p.records).flatMap((row) => {
    const option = source.option(row);
    return option ? [[option.value, { option, row }] as const] : [];
  })).values()];
  const ready = !typing && !!q.data;
  const rowCount = items.length + (q.hasNextPage ? 1 : 0);

  React.useEffect(() => { setActive(0); }, [keyword]);
  React.useEffect(() => {
    listRef.current?.querySelector(`[data-index="${active}"]`)?.scrollIntoView?.({ block: "nearest" });
  }, [active]);

  const more = () => { if (!q.isFetchingNextPage) void q.fetchNextPage(); };
  const pick = (index: number) => {
    if (index === items.length) { if (q.hasNextPage) more(); return; }
    const item = items[index];
    if (item && !item.option.disabled) onPick(item.option, item.row);
  };
  const onKeyDown = (e: React.KeyboardEvent) => {
    if (e.nativeEvent.isComposing) return; // 拼音选字的回车不是选中
    if (e.key === "Enter") {
      e.preventDefault(); // 弹窗里的回车不能顺带提交表单
      if (typing) push(local, true);
      else if (ready) pick(active);
      return;
    }
    const step = e.key === "ArrowDown" ? 1 : e.key === "ArrowUp" ? -1 : 0;
    if (!step || !ready || !rowCount) return;
    e.preventDefault();
    setActive((i) => (i + step + rowCount) % rowCount);
  };
  const rowClass = (on: boolean) => cn("flex w-full cursor-pointer items-center gap-2 rounded-field px-2 py-1.5 text-start txt-body", on && "bg-accent");

  return (
    <>
      <Input value={local} placeholder={t("picker.search")} aria-label={label ? `${label} · ${t("picker.search")}` : t("picker.search")}
        role="combobox" aria-expanded aria-autocomplete="list" aria-controls={listId}
        aria-activedescendant={ready && rowCount ? `${listId}-${active}` : undefined}
        onChange={(e) => push(e.target.value)} onKeyDown={onKeyDown} />
      <div ref={listRef} id={listId} role="listbox" aria-label={label} aria-multiselectable={multiple || undefined}
        aria-busy={!ready && !q.isError} className="mt-1 max-h-64 overflow-y-auto">
        {ready && items.map(({ option }, i) => {
          const on = values.includes(option.value);
          return (
            <div key={option.value} id={`${listId}-${i}`} data-index={i} data-value={option.value} role="option"
              aria-selected={on} aria-disabled={option.disabled || undefined}
              className={cn(rowClass(i === active), option.disabled && "cursor-not-allowed opacity-50")}
              onMouseMove={() => setActive(i)} onClick={() => pick(i)}>
              <Check className={cn("size-3.5 shrink-0", !on && "opacity-0")} />
              <span className="min-w-0 [overflow-wrap:anywhere]">{option.label}</span>
            </div>
          );
        })}
        {ready && q.hasNextPage && (
          <div id={`${listId}-${items.length}`} data-index={items.length} data-value="" role="option" aria-selected={false}
            className={cn(rowClass(active === items.length), "text-muted-foreground")}
            onMouseMove={() => setActive(items.length)} onClick={more}>
            {q.isFetchingNextPage ? t("picker.loading")
              : `${q.isFetchNextPageError ? `${t("picker.moreFailed")} · ` : ""}${t("picker.more", { n: loaded, total: pages.at(-1)?.total ?? loaded })}`}
          </div>
        )}
      </div>
      <div className="px-2 txt-caption text-muted-foreground" role="status">
        {!ready && !q.isError && t("picker.loading")}
        {ready && !items.length && !q.hasNextPage && ((!keyword.trim() && emptyText) || t("picker.empty"))}
      </div>
      {!typing && q.isError && !q.data && (
        <div role="alert" className="space-y-2 px-2 py-1 txt-caption text-[var(--destructive-ink)]">
          <p>{isForbidden(q.error) ? t("picker.forbidden") : `${t("picker.failed")}：${q.error.message}`}</p>
          {!isForbidden(q.error) && <Button type="button" size="sm" variant="outline" onClick={() => void q.refetch()}>{t("table.retry")}</Button>}
        </div>
      )}
      {onClear && values.length > 0 && <Button type="button" size="sm" variant="ghost" className="mt-1" onClick={onClear}>{t("picker.clear")}</Button>}
    </>
  );
}

interface CommonProps<T> {
  source: OptionSource<T>;
  id?: string;
  disabled?: boolean;
  invalid?: boolean;
  className?: string;
  /** 一条候选都没有（不是没搜到）时说什么 */
  emptyText?: string;
  "aria-label"?: string;
}

const TRIGGER = "flex min-h-[var(--ctl-h)] items-center gap-2 rounded-field bg-secondary px-3.5 py-1 text-start txt-body transition-colors disabled:cursor-not-allowed disabled:opacity-50";

/** 单选。`onChange` 的第二个参数是选中那一行的完整数据，清空时没有 */
export function RemoteSelect<T>({ source, value, onChange, placeholder, id, disabled, invalid, className, emptyText, "aria-label": label }: CommonProps<T> & {
  value: string;
  onChange: (value: string, row?: T) => void;
  /** 没选时显示什么，如「全部商家」 */
  placeholder?: string;
}) {
  const { t } = useI18n();
  const client = useQueryClient();
  const [open, setOpen] = React.useState(false);
  const names = useOptionNames(source, value ? [value] : []);
  return (
    // modal：放在抽屉、弹窗里时，不这样列表滚不动
    <Popover modal open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <button type="button" id={id} disabled={disabled} aria-haspopup="listbox" aria-invalid={invalid || undefined}
          aria-label={label && `${label}：${value ? names[value] : placeholder ?? t("form.selectPlaceholder")}`}
          className={cn("focus-ring", TRIGGER, invalid && ERR_RING, className)}>
          <span className={cn("min-w-0 flex-1 truncate", !value && "text-muted-foreground")}>
            {value ? names[value] : placeholder ?? t("form.selectPlaceholder")}
          </span>
          <ChevronDown className="size-4 shrink-0 text-muted-foreground" />
        </button>
      </PopoverTrigger>
      <PopoverContent className="w-[max(var(--radix-popover-trigger-width),18rem)] max-w-[92vw] p-2">
        <OptionPanel source={source} values={value ? [value] : []} label={label} emptyText={emptyText}
          onPick={(o, row) => {
            client.setQueryData(nameKey(source, o.value), o.label);
            onChange(o.value, row);
            setOpen(false);
          }}
          onClear={() => { onChange(""); setOpen(false); }} />
      </PopoverContent>
    </Popover>
  );
}

/** 工具栏里的筛选：多一份选中态回显。名称由页面用 `useOptionNames` 取来传入，回显与下拉显示同一个 */
export function RemoteFilterSelect<T>({ chipLabel: _chipLabel, ...props }: Parameters<typeof RemoteSelect<T>>[0] & { chipLabel?: string }) {
  return <RemoteSelect {...props} className={cn("max-w-56", props.className)} />;
}
RemoteFilterSelect.toChip = (p: { value: string; onChange: (v: string) => void; chipLabel?: string; disabled?: boolean; "aria-label"?: string }): FilterChip | null =>
  p.value && !p.disabled ? { name: chipName(p["aria-label"]), label: p.chipLabel ?? p.value, clear: () => p.onChange("") } : null;

/** 多选。已选的列在上面逐个可移除，顺序即选中顺序 */
export function RemoteMultiSelect<T>({ source, values, onChange, knownNames, id, disabled, invalid, className, emptyText, "aria-label": label }: CommonProps<T> & {
  values: string[];
  onChange: (values: string[]) => void;
  /** 页面本来就有的名称（接口随已选项一起给的），不用再逐个查 */
  knownNames?: Record<string, string>;
}) {
  const { t } = useI18n();
  const client = useQueryClient();
  const [open, setOpen] = React.useState(false);
  const names = useOptionNames(source, values);
  return (
    <div className={cn("space-y-2", className)}>
      {values.length > 0 && (
        <ul className="flex flex-wrap gap-1.5" aria-label={label}>
          {values.map((v) => {
            const name = names[v] === v ? knownNames?.[v] ?? v : names[v];
            return (
              <li key={v} className="inline-flex max-w-full items-center gap-1 rounded-chip bg-accent px-2.5 py-1 txt-caption">
                <span className="truncate">{name}</span>
                <button type="button" disabled={disabled} aria-label={t("picker.remove", { name })}
                  className="rounded-control text-muted-foreground hover:text-foreground focus-ring disabled:opacity-50"
                  onClick={() => onChange(values.filter((x) => x !== v))}><X className="size-3.5" /></button>
              </li>
            );
          })}
        </ul>
      )}
      <Popover modal open={open} onOpenChange={setOpen}>
        <PopoverTrigger asChild>
          <button type="button" id={id} disabled={disabled} aria-haspopup="listbox" aria-invalid={invalid || undefined}
            aria-label={label && `${label}：${t("picker.add")}`} className={cn("focus-ring", TRIGGER, "w-full", invalid && ERR_RING)}>
            <span className="min-w-0 flex-1 truncate text-muted-foreground">{t("picker.add")}</span>
            <ChevronDown className="size-4 shrink-0 text-muted-foreground" />
          </button>
        </PopoverTrigger>
        <PopoverContent className="w-[max(var(--radix-popover-trigger-width),18rem)] max-w-[92vw] p-2">
          <OptionPanel multiple source={source} values={values} label={label} emptyText={emptyText}
            onPick={(o) => {
              client.setQueryData(nameKey(source, o.value), o.label);
              onChange(values.includes(o.value) ? values.filter((v) => v !== o.value) : [...values, o.value]);
            }}
            onClear={() => onChange([])} />
        </PopoverContent>
      </Popover>
    </div>
  );
}
