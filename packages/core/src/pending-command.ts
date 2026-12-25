// 待确认命令：带幂等键的写操作，先落盘再发，结果没弄清之前一直用同一个键重试。
//
// 弄错的代价是钱：把「不知道成没成」当成失败，店员会换个新键再收一次；
// 把「明确被拒」当成不知道，收银就锁在这一笔上。所以哪些错误算明确被拒由各页传进来，这里不替它们统一。

/** 参数不对、无权限、不存在、冲突：服务端没有执行 */
export const REJECTED_CODES: readonly number[] = [10400, 10403, 10404, 10409];
/** 另含「岗位不够」与「权益未开通」 */
export const REJECTED_OR_BLOCKED_CODES: readonly number[] = [...REJECTED_CODES, 70006, 40040];

function codeOf(error: unknown): number | undefined {
  const code = (error as { code?: unknown } | null | undefined)?.code;
  return typeof code === "number" ? code : undefined;
}

/** 错误码在名单里才算明确被拒 */
export function rejectedWith(codes: readonly number[]): (error: unknown) => boolean {
  return (error) => codes.includes(codeOf(error) ?? NaN);
}

/** 服务端给了业务码（断网、超时、响应不合契约都是 -1 或没有码）。不等于没执行，要再查一次原命令 */
export function serverAnswered(error: unknown): boolean {
  return (codeOf(error) ?? 0) > 0;
}

export interface CommandStorage {
  get(key: string): unknown;
  set(key: string, value: unknown): void;
  remove(key: string): void;
}

/** 一条命令存在哪。同一个键下存多条的（按会员分）自己实现 */
export interface CommandSlot<T> {
  read(): T | null;
  write(command: T): void;
  remove(command: T | null): void;
}

export interface CommandFormat<T> {
  /** 默认 JSON 文本。已经发出去的版本写了什么格式，这里就得一直认什么格式 */
  encode?: (command: T) => unknown;
  /** 默认 JSON.parse，坏记录会抛；要当作没有就返回 null */
  decode?: (raw: unknown) => T | null;
}

export function commandSlot<T>(storage: CommandStorage, key: () => string, format: CommandFormat<T> = {}): CommandSlot<T> {
  const encode = format.encode ?? ((command: T) => JSON.stringify(command));
  const decode = format.decode ?? ((raw: unknown) => JSON.parse(String(raw)) as T | null);
  return {
    read() {
      const raw = storage.get(key());
      return raw ? decode(raw) : null;
    },
    write: (command) => storage.set(key(), encode(command)),
    remove: () => storage.remove(key()),
  };
}

export interface PendingOptions {
  /**
   * 设备存不进去时怎么办：
   * - `disk-first`（默认）存不进就不算开始，下次重新组命令，一直存不进就一直发不出；
   * - `memory-first` 这一次不发，再点一次照发，但退出页面就找不回这个键；
   * - `every-time` 同上，且每次重试前都再存一遍，存不进就不发。
   */
  save?: "disk-first" | "memory-first" | "every-time";
  /** 哪些错误算明确被拒；不传就从不自动清 */
  rejected?: (error: unknown) => boolean;
}

/** @param cell 界面据此显示「待确认」的那个变量，Vue 的 ref 直接传进来 */
export function pendingCommand<T>(cell: { value: T | null }, slot: CommandSlot<T>, options: PendingOptions = {}) {
  const { save = "disk-first", rejected = () => false } = options;

  function replace(command: T): T {
    if (save === "disk-first") slot.write(command);
    cell.value = command;
    if (save !== "disk-first") slot.write(cell.value);
    return cell.value;
  }
  function clear(): void {
    slot.remove(cell.value);
    cell.value = null;
  }

  return {
    /** 重进页面：设备上有就接着用，没有则不动 `cell` */
    restore(): T | null {
      const saved = slot.read();
      if (saved) cell.value = saved;
      return saved && cell.value;
    },
    /** 这次要发的命令：有待确认的就用它，否则才组一条新的。发请求之前调用 */
    begin(build: () => T): T {
      if (!cell.value) return replace(build());
      if (save === "every-time") slot.write(cell.value);
      return cell.value;
    },
    /** 换成下一步的命令（保存完接着提交） */
    replace,
    /** 命令上补了进度，重新存 */
    persist(): void {
      if (cell.value) slot.write(cell.value);
    },
    /** 已有结果，设备上不用再留，但界面还要显示这一笔 */
    forget(): void {
      slot.remove(cell.value);
    },
    clear,
    /** 出错之后：明确被拒就清掉并返回 true，否则原样留着等重试 */
    settle(error: unknown): boolean {
      if (!rejected(error)) return false;
      clear();
      return true;
    },
  };
}
