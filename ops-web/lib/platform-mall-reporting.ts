import { groupedMajorOfMinorText, minorUnitsOf } from "@ai-shop/core/money";
/** Aggregate money may exceed int64 and net can be negative. Never coerce to Number. */
export function formatReportingMinor(currency: string, minor: string): string {
  if (!/^-?(0|[1-9]\d*)$/.test(minor)) return `${currency} ?${minor}`;
  const negative = minor.startsWith("-");
  const digits = negative ? minor.slice(1) : minor;
  return `${currency} ${negative ? "-" : ""}${groupedMajorOfMinorText(digits, minorUnitsOf(currency))}`;
}
export function validReportingRange(from: number, to: number): boolean {
  return Number.isSafeInteger(from) && Number.isSafeInteger(to) && from >= 0 && to > from && to - from <= 366 * 86400000;
}
