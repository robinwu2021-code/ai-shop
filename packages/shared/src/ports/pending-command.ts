// 端能力：待确认命令存在 uni 的本地存储里。规则都在 @ai-shop/core/pending-command，这里只接存储。
import {
  commandSlot, pendingCommand,
  type CommandFormat, type CommandSlot, type CommandStorage, type PendingOptions,
} from "@ai-shop/core/pending-command";

const uniStorage: CommandStorage = {
  get: (key) => uni.getStorageSync(key),
  set: (key, value) => uni.setStorageSync(key, value),
  remove: (key) => uni.removeStorageSync(key),
};

export function uniCommandSlot<T>(key: () => string, format?: CommandFormat<T>): CommandSlot<T> {
  return commandSlot(uniStorage, key, format);
}

/** @param key 每次读写时现算：门店、操作员是进页面之后才知道的 */
export function uniPendingCommand<T>(
  cell: { value: T | null }, key: () => string, options: PendingOptions & CommandFormat<T> = {},
) {
  return pendingCommand(cell, uniCommandSlot(key, options), options);
}
