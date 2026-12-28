# 聚驿（JuYi）

个人自用的多平台取件聚合工具：把 **淘宝、京东、拼多多、抖音、抖音商城、多多买菜** 六个渠道的待取件码与驿站信息汇总到一个看板里。

> 本项目基于开源项目 [lixia051/tianji-pickup](https://github.com/lixia051/tianji-pickup)（MIT License）二次开发，已移除原版不在 MIT 授权范围内的立绘素材并替换为自制包裹图标。

## 功能

- **多平台聚合**：底部横滑标签 `全部 / 淘宝 / 京东 / 拼多多 / 抖音 / 抖音商城 / 多多买菜`，点「全部」依次扫描合并到一个看板。
- **后台虚拟屏扫描**：由 shell 权限的后台助手创建独立 `VirtualDisplay`，在不打断主屏操作的情况下打开购物 App 读取订单。
- **控件优先、OCR 兜底**：优先读取无障碍节点文本；控件不足时调用本地 ML Kit 中文 OCR 补充取件码、驿站与地址。
- **离线本地解析**：数据只保存在手机本机，不登录/收集电商账号密码，不上传服务器。
- **多码归组与核销**：同一取件码多笔订单自动归组，支持亮码/复制、本地标记「已取」。
- **在线更新（GitHub Releases）**：检查最新 Release、下载 APK、校验 SHA-256 / 包名 / versionCode 后调起系统安装器。

## 渠道

| 渠道 | 来源 App | 说明 |
|---|---|---|
| 淘宝 | 淘宝 App → 我的订单/待收货 | 取件码、驿站、商品标题 |
| 拼多多 | 拼多多 App → 待收货 | 取件码与驿站 |
| 抖音 | 抖音 App → 我的订单 → 待收货/使用 | 取件码、驿站 |
| 抖音商城 | 抖音商城 App（com.ss.android.ugc.livelite）→ 我 → 我的订单 → 待收货 | 取件码、驿站（独立渠道，与抖音主 App 互不替代） |
| 京东 | 京东 App → 我的 → 待收货 → 查看物流 | 取件码、驿站名称与地址（OCR 兜底） |
| 多多买菜 | 拼多多 App 内「多多买菜」频道 → 待提货 | 提货码、自提点名称/地址 |

## 构建

详见 [BUILD.md](BUILD.md)。需要 JDK 17+、Android SDK（platform 35 / build-tools 34）与 Gradle 8.14.x。

```powershell
gradle :app:assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

签名相关的 `juyi-release.jks`、`keystore.properties` 属于私钥材料，**不包含在本仓库中**，需自行生成并放在项目根目录（均已被 `.gitignore` 忽略）。

## 使用须知与风险

- 需要开启「聚驿」无障碍服务并激活后台助手（USB 或无线调试配对）。扫描期间保持手机亮屏解锁。
- 六个渠道均通过读屏 + 自动点击实现，**并非电商平台官方接口**；App 改版、弹窗广告、系统限制或账号风控都可能导致某渠道暂时失效。
- 仅在个人自用设备上使用，请遵守各平台服务条款；因使用产生的账号或设备风险由使用者自行承担。
- 本仓库只存放公开源码与发行说明，不包含任何用户订单数据、签名证书或访问令牌。

## 自动构建与发版（GitHub Actions）

仓库内置工作流 [`.github/workflows/release.yml`](.github/workflows/release.yml)：推送 `v*` tag 或在 Actions 页面手动运行 `Build and Release APK` 时，自动编译 release APK 并创建 GitHub Release、上传 `juyi-<版本>.apk` 附件；Release 正文自动写入 `versionCode:` 与 `sha256:`，供 App 检查更新使用。

使用前需在仓库 **Settings → Secrets and variables → Actions** 添加 4 个 Repository secrets（不会出现在源码或日志中）：

| Secret 名称 | 内容 |
|---|---|
| `JUYI_KEYSTORE_BASE64` | `juyi-release.jks` 的 Base64 文本（单行） |
| `JUYI_KEYSTORE_PASSWORD` | `keystore.properties` 里的 `storePassword` |
| `JUYI_KEY_ALIAS` | `keystore.properties` 里的 `keyAlias` |
| `JUYI_KEY_PASSWORD` | `keystore.properties` 里的 `keyPassword` |

发版流程：

1. 修改 `app/build.gradle` 中的 `versionCode`（必须递增）和 `versionName`；
2. 提交并推送到 `main`；
3. 创建并推送 tag，例如 `git tag v1.3.1 && git push origin v1.3.1`（或在 Actions 页面手动 Run workflow）；
4. 等待工作流完成，Releases 会出现 `v1.3.1` 及 APK 附件；手机端「检查更新」即可发现。

> 只有仓库源码没有 Release 附件时，App 的检查更新会提示「未找到 Release」。

## License

MIT，详见 [LICENSE](LICENSE)。原始版权归 [lixia051/tianji-pickup](https://github.com/lixia051/tianji-pickup) 作者所有；二次修改部分同样以 MIT 发布。
