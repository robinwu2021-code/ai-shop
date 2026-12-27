# ADR-018 App 生产形态与推送通道

状态：2026-08-14 接受。2026-12-27 补充推送实现差异。
关联：[TDD-通知与消息推送](../design/TDD-通知与消息推送.md) §4.2 决策 1/2

## 决策

1. **App 生产形态走 uni-app 原生打包**。商家端与消费者端分别使用 `b-app`、`c-app` 工程。
   商家端 iOS 离线打包见[操作手册](../design/App离线打包-iOS操作手册.md)。
2. **推送供应商采用个推**。原决策通过 uni-push 2.0 集成。商家端离线包后来改用原生 SDK，消费者端的清单仍声明 uni-push 2.0。

## 当前实现

- [商家端清单](../../../b-app/src/manifest.json)不声明 uni-push 模块。打包时由仓外离线工程集成个推，避免运行时要求加载未打包的模块。
- [消费者端清单](../../../c-app/src/manifest.json)声明 uni-push 2.0，`offline` 为 `false`。这项声明不能证明安装包已通过推送验收。
- [共享推送代码](../../../packages/shared/src/ports/push.ts)通过 iOS 的 `GeTuiSdk` 获取 cid。后端由 `GetuiPushGateway` 调用个推接口。

## 发布核对

按端核对应用标识、原生依赖和推送凭据。用真机验证登录后上报 cid、换账号解绑、通知点击跳转和离线到达。厂商通道和 APNs 需分别验证。详见[签名与打包参数](../design/App签名与打包参数.md#5-推送的集成参数)。
