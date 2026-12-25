import { customerMock } from "./mocks/customer";
import { printMock } from "./mocks/print";
import { eInvoiceMock } from "./mocks/invoice";
import { storeOrderMock } from "./mocks/store-order";
// Mock 实现（组合根）。按域切片在 lib/api/mocks/*.ts，全部走 lib/mock/db 内存数据 + 模拟延迟。
// 切片之间方法名不得重叠（后者会静默覆盖前者），由 contract.test.ts 断言。
import type { Api } from "./contract";
import { dashboardMock } from "./mocks/dashboard";
import { merchantMock } from "./mocks/merchant";
import { orderMock } from "./mocks/order";
import { paymentMock } from "./mocks/payment";
import { payOpsMock } from "./mocks/payops";
import { communityMock } from "./mocks/community";
import { fulfillmentMock } from "./mocks/fulfillment";
import { storeMock } from "./mocks/store";
import { marketingMock } from "./mocks/marketing";
import { memberMock } from "./mocks/member";
import { reviewMock } from "./mocks/review";
import { afterSaleMock } from "./mocks/aftersale";
import { groupMock } from "./mocks/group";
import { productMock } from "./mocks/product";
import { inventoryMock } from "./mocks/inventory";
import { jobMock } from "./mocks/job";
import { financeMock } from "./mocks/finance";
import { iamMock } from "./mocks/iam";
import { growthMock } from "./mocks/growth";
import { riskMock } from "./mocks/risk";
import { messageMock } from "./mocks/message";
import { contentMock } from "./mocks/content";
import { systemMock } from "./mocks/system";
import { commerceMock } from "./mocks/commerce";

/** 各域 mock 切片。contract.test.ts 用它逐片校验 key 集合、检测重复实现。 */
export const MOCK_SLICES = {
  customer: customerMock,
  print: printMock,
  dashboard: dashboardMock,
  merchant: merchantMock,
  order: orderMock,
  payment: paymentMock,
  payops: payOpsMock,
  community: communityMock,
  fulfillment: fulfillmentMock,
  store: storeMock,
  marketing: marketingMock,
  member: memberMock,
  review: reviewMock,
  aftersale: afterSaleMock,
  group: groupMock,
  product: productMock,
  inventory: inventoryMock,
  job: jobMock,
  finance: financeMock,
  iam: iamMock,
  growth: growthMock,
  risk: riskMock,
  message: messageMock,
  content: contentMock,
  system: systemMock,
  commerce: commerceMock,
  eInvoice: eInvoiceMock,
  storeOrder: storeOrderMock,
} as const;

export const mockApi: Api = {
  ...customerMock, ...printMock, ...dashboardMock, ...merchantMock, ...orderMock, ...paymentMock, ...payOpsMock,
  ...communityMock, ...fulfillmentMock, ...storeMock,
  ...marketingMock, ...reviewMock, ...afterSaleMock, ...groupMock, ...productMock, ...financeMock, ...iamMock, ...growthMock, ...riskMock, ...messageMock, ...contentMock, ...systemMock, ...memberMock, ...inventoryMock, ...jobMock, ...commerceMock, ...eInvoiceMock, ...storeOrderMock,
};
