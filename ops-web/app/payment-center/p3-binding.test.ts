import { expect, it } from "vitest";
import { eligibleAccounts, normalizeSn } from "./p3-binding";

const store = { storeNo: "S", merchantNo: "M" };
const account = { accountNo: "A", testMode: true, posProductOpen: true, blockers: [] };
const options = { ...store, blockers: [], accounts: [account] };
it("uses eligible accounts only for the selected merchant and store", () => {
  expect(eligibleAccounts(store,options)).toEqual([account]);
  for (const change of [{ merchantNo: "X" }, { storeNo: "Y" }, { blockers: ["BLOCK"] }])
    expect(eligibleAccounts(store,{...options,...change})).toEqual([]);
  for (const change of [{posProductOpen:false},{blockers:["BLOCK"]}])
    expect(eligibleAccounts(store,{...options,accounts:[{...account,...change}]})).toEqual([]);
});
it("normalizes the hardware serial without truncation", () => {
  expect(normalizeSn(" p3 a\t12 ")).toBe("P3A12");
  expect(normalizeSn(" ")).toBe("");
  expect(normalizeSn("A".repeat(65))).toBe("");
});
