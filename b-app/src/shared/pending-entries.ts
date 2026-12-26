// 一个存储键下按编号分条存的待确认命令：同一处可以有好几笔各自没弄清的（几笔退款、发给几批人）。
import { pendingCommand, rejectedWith } from "@ai-shop/core/pending-command";
import { uniCommandSlot } from "@shared/ports/pending-command";

export interface RefusalCodes {
  /** 后端认过请求号之后才判的拒绝：不论第几次发，收到就说明这个号没有做成过 */
  afterLookup: readonly number[];
  /** 认请求号之前就判的：只说明这一次没执行，前一次结果不明的话不能清 */
  beforeLookup: readonly number[];
}

/** @param cell 页面据此显示待确认的那几条；这里先把设备上存的读进来 */
export function pendingEntries<T>(cell: { value: Record<string, T> }, key: string, refusals: RefusalCodes) {
  const box = uniCommandSlot<Record<string, T>>(() => key);
  const without = (all: Record<string, T>, id: string) => Object.fromEntries(Object.entries(all).filter(([k]) => k !== id));
  cell.value = box.read() ?? {};

  return (id: string) => {
    let resent = false;
    const command = pendingCommand<T>({
      get value() { return cell.value[id] ?? null; },
      set value(v) { cell.value = v ? { ...cell.value, [id]: v } : without(cell.value, id); },
    }, {
      read: () => box.read()?.[id] ?? null,
      write: (v) => box.write({ ...box.read(), [id]: v }),
      remove: () => {
        const rest = without(box.read() ?? {}, id);
        if (Object.keys(rest).length) box.write(rest);
        else box.remove(null);
      },
    }, {
      rejected: (e) => rejectedWith(resent ? refusals.afterLookup : [...refusals.afterLookup, ...refusals.beforeLookup])(e),
    });
    return {
      ...command,
      begin(build: () => T) {
        resent = !!(command.restore() ?? cell.value[id]);
        return command.begin(build);
      },
    };
  };
}
