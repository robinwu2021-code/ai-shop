# Platstore 核款拒绝接口

## 0 需求对照
档位 1，依据《PRD-支付域》和商城核款审查。AC1 已明确拒绝的核款、对账、打款和退款申请允许纠正。AC2 未知结果保留待恢复，避免重复付出资金。

## 1 协议
沿用已签名的内部 POST。仅资金端口明确拒绝并且命中业务码白名单时返回 HTTP 422 和 X-Platstore-Refusal 响应头。其他异常保留 503，不传递异常原文。成功响应不变。旧版本遇到未知失败仍按待恢复处理。

## 2 实施计划
在 PlatstoreHostContractTest 中验证签名、明确拒绝和不确定结果，再修改 InternalPlatstoreHostController 的资金调用。Platstore 的 ShopHostClient 校验操作、状态和拒绝码后还原领域拒绝。两端协议测试分别执行。

## 5 验收
AC1、AC2 对应 PlatstoreHostContractTest.onlyDefiniteLedgerRefusalsReturn422。

验证前，明确拒绝的断言失败，返回 `Response status expected:<422> but was:<503>`。改动后在 Java 21 执行 `mvn -o -B -pl shop-app -am test -Dtest=PlatstoreHostContractTest -Dsurefire.failIfNoSpecifiedTests=false`，得到 `Tests run: 3, Failures: 0, Errors: 0, Skipped: 0` 和 `BUILD SUCCESS`。

## 6 实施对照

已实现。工作区变更为控制器 InternalPlatstoreHostController、契约测试 PlatstoreHostContractTest 和本文。签名校验与成功响应保留。联调使用独立的 Platstore 服务进程。
