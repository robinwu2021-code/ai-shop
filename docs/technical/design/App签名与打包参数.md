# App 签名与打包参数

## 1. 应用标识

商家端 iOS Bundle ID 为 `top.hxmall.bapp`，消费者端发布标识仍待定。清单分别见 [b-app](../../../b-app/src/manifest.json) 与 [c-app](../../../c-app/src/manifest.json)。
本仓保留 iOS、微信小程序和 H5。商家端离线工程按 [iOS 操作手册](App离线打包-iOS操作手册.md)构建。

## 5. 推送的集成参数

商家端通过原生个推 SDK 获取 cid。消费者端清单仍声明 uni-push 2.0。详见 [ADR-018](../ADR/ADR-018-App生产形态与推送通道.md)。

## 6. 高德地图 Key

在本机 `b-app/.env.local` 配置绑定商家端 Bundle ID 的 `AMAP_KEY_IOS`。由 [配置脚本](../../../b-app/offline/ios/gen-uniapp-config.py) 读取，避免将原生密钥放进前端 bundle。环境变量见 [模板](../../../b-app/.env.local.example)。

## 7. 苹果侧资源（2026-09-28 办齐）

打 iOS 包要的东西**全部在仓库外**：密钥文件在 `~/work/env/apple/`（700，文件 600），
标识记在同目录的 `apple.env`。**这一节只记标识，不记任何密钥内容** —— 与高德 Key 同一条规矩，
但更严：`.p8` 一旦泄露，别人能以我们的名义发推送、传包。

| 项 | 值 | 谁用它 |
| --- | --- | --- |
| Team ID | `72TUZXTHY5`（NearGo L.L.C-FZ，组织账号） | 签名、APNs 的 `iss`、描述文件 |
| Bundle ID | `top.hxmall.bapp` | 全部 |
| App Store Connect App ID | `6816814379`（「虹选商家」，主语言简体中文，SKU `hxmall-bapp`） | 传包、TestFlight |
| 发布证书 | `7L852DQR7M`，Apple Distribution，2027-09-28 到期 | `codesign` |
| 描述文件 | `HXMall Merchant AppStore`（IOS_APP_STORE） | 打包 |
| APNs 密钥 | Key ID `HM4F5HVQTN`，Sandbox & Production，Team Scoped | 后端直连 APNs / 个推 iOS |
| 传包密钥 | ASC Key ID `PVSW227SPD`，Issuer `4aa221ae-ce21-4e62-b6a3-fc8d7c7961c7`，权限「App 管理」 | `xcrun altool` 传 TestFlight |

**App ID 上开了三个能力**：Push Notifications、Sign in with Apple、Associated Domains。
后两个是为微信 Universal Links 与 Apple 登录预留的 —— **首版都不接**（理由见下）。

### 签名不弹窗的做法

证书私钥**不进 login 钥匙串**：那个要交互式输开机密码才能给 `codesign` 授权，脚本里过不去。
改成专用钥匙串 `hxmall-ios.keychain-db`，密码由脚本生成并记在 `apple.env`：

```bash
security create-keychain -p "$PW" hxmall-ios.keychain-db
security import ios_distribution.p12 -k hxmall-ios.keychain-db -P "$P12PW" -T /usr/bin/codesign -A
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$PW" hxmall-ios.keychain-db
security list-keychains -d user -s login.keychain-db hxmall-ios.keychain-db
```

⚠️ `openssl pkcs12 -export` **别加 `-legacy`**：本机 `/usr/bin/openssl` 是 LibreSSL，不认这个参数，
而它的默认格式正好是 macOS 钥匙串能收的。（加了会静默不产出文件 —— 报错在 stderr，
被 `2>/dev/null` 吞掉后看起来像成功。）

### 首版 TestFlight 的范围

**不接微信、不接 Apple 登录**，理由各不相同：

- **微信**：iOS 应用要先在 `hxmall.top` 挂 Universal Links，开放平台审核另算时间。
- **Apple 登录**：后端 `AuthServiceImpl` 的 `GRANT_APPLE` 只有一个 TODO，
  **不校验 identityToken 就信任请求里的 principal**（见那里的注释）。接上去等于把账号送人。

两者是**互相绑定的**：苹果只在「App 提供了第三方登录」时才强制要求 Apple 登录。
首版两个都不带，就不触发这条审核规则；等后端验签补好、微信审下来，同一版一起加。
