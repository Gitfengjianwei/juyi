# 聚驿（JuYi）构建说明

## 环境要求

- JDK 17 或 21（Java 代码按 Java 17 语法编译）
- Android SDK：`platforms;android-35`、`build-tools;34.0.0`
- Gradle 8.14.3（AGP 8.7.3）
- 在项目根目录放置 `local.properties` 指向 Android SDK（不入库）：
  ```properties
  sdk.dir=/path/to/Android/sdk
  ```

## 签名配置（可选，用于可覆盖安装的 release 包）

项目根目录创建 `keystore.properties`（已在 `.gitignore` 中忽略，**请勿提交**）：

```properties
storeFile=../juyi-release.jks
storePassword=你的密码
keyAlias=你的别名
keyPassword=你的密码
```

未提供 `keystore.properties` 时，`app/build.gradle` 会跳过 release 签名配置，构建产出未签名 APK（`app-release-unsigned.apk`，需自行用 `apksigner` 签名后才能安装或覆盖升级）。

## 构建命令

```bash
# 需要先安装 Gradle 8.14.x，或使用 Android Studio 打开项目
gradle :app:assembleRelease

# 产物
app/build/outputs/apk/release/app-release.apk（已配置签名）
app/build/outputs/apk/release/app-release-unsigned.apk（未配置签名时）
```

## 真机调试包（与正式版并存）

debug 构建带 `applicationIdSuffix .debug`，包名为 `dev.codex.pickup.debug`，可与正式版同时安装、互不覆盖数据；
它使用独立的助手进程 `pickup-inbox-helper-debug` 和本机端口 `39762`（正式版仍为 `pickup-inbox-helper` / `39761`）。

```bash
gradle :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

## 目录说明

- `app/src/main/java/dev/codex/pickup/`：全部业务代码
  - `*Source.java`：五个渠道的页面导航、控件解析与 OCR 兜底
  - `ScanSession.java` / `ParcelAccess.java`：无障碍读取与 OCR 会话
  - `ShellHelper.java` / `HelperConnection.java` / `WirelessActivation.java`：虚拟屏后台助手与无线调试激活
  - `UpdateChecker.java`：基于 GitHub Releases 的在线更新
  - `MainActivity.java` / `PickupVisual.java`：界面与聚合看板
- `app/src/main/res/`：图标、文案与无障碍配置
- `Activate-Pickup.ps1` / `bootstrap.sh`：辅助激活脚本

## 调试

新增渠道在未匹配到结果时会通过 `android.util.Log.i("JuYiScan", ...)` 输出屏幕文字与坐标，可用于校准入口关键词与正则；默认正式包不会在界面展示调试日志。
