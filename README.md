<p align="center">
  <img src="assets/icon.png" width="108" alt="我是奶龙图标" />
</p>

<h1 align="center">我是奶龙</h1>

<p align="center">
  包名：<code>com.whoiswei.bushinailong</code> · 现代 LSPosed 模块（<code>libxposed API 101–102</code>）· Android 12+
</p>

<p align="center">
  <img src="assets/disclaimer.svg" width="100%" alt="免责声明：此应用纯属是用于保护个人隐私，其焦点强制伪装和超级截屏禁止用于学习通等线上考试作弊，否则产生的一切后果和本人无关。" />
</p>

> [!CAUTION]
> ### <font color="red"><b>此应用纯属是用于保护个人隐私，其焦点强制伪装和超级截屏禁止用于学习通等线上考试作弊，否则产生的一切后果和本人无关。</b></font>

## 项目简介

**我是奶龙** 是一款面向 Android 12 及以上系统的按应用粒度隐私保护 LSPosed 模块，基于现代 `libxposed` API（`101–102`）构建。模块支持按单个应用独立配置屏幕画面隔离、防偷截屏与防偷录屏、应用安全标志移除、真实前台图层超级截屏、截图检测屏蔽以及焦点与前台状态伪装，不依赖旧版 Xposed 全局共享配置或已弃用接口。

---

## 功能介绍

### 1. 隐私隔离（系统级截图排除与全屏桌面补底）

- **作用域**：仅需勾选 **系统框架（`system`）** 并在保存或升级后重启设备，目标应用本身无需加入作用域。
- **实现机制（SurfaceFlinger 合成层排除目标窗口）**：
  - **图层跳过截图标记**：在 `system_server` 创建与更新窗口 Surface 时，通过隐藏接口 `SurfaceControl.Transaction.setSkipScreenshot(surface, true)` 为受保护应用的 Task / 窗口 `SurfaceControl` 打上跳过截图标记。
  - **截图请求原生排除列表**：拦截系统 `captureDisplay` / `captureDisplayInternal` / `captureLayers` 调用，将受保护应用窗口、`ActivityRecord`、`Task`、动画 Leash、`SurfaceFreezer` 快照以及所属 `Dimmer`（`mDimSurface`）阴影图层的原生 `mNativeObject` 指针动态追加到 `CaptureArgs.getNativeExcludeLayers()`（Android 12 为 `mNativeExcludeLayers`）中。
  - **合成效果**：SurfaceFlinger 在渲染生成截图 `HardwareBuffer` 时直接跳过并移除上述目标窗口图层（而非先截屏再涂抹），因此**不会**全局禁用系统截图，也**不会**修改应用自身的 `FLAG_SECURE`。
- **全屏桌面 GPU 缓冲补底**：当受保护应用在主显示屏处于不透明全屏状态时，在主屏最底层（Z-order `Integer.MIN_VALUE`）挂载一个承载最近采样桌面（壁纸 + HOME Activity）GPU `HardwareBuffer` 的真实 `SurfaceControl` 图层（平时被全屏窗口完全遮挡或隐藏）；当截图合成将上方的受保护窗口图层排除后，SurfaceFlinger 会自然把底层这块桌面缓冲合成进最终截图。
  - 采样方式：重启或屏幕方向/尺寸变化后，返回系统桌面停留约 5 秒即可完成采样。
  - 隐私安全：桌面画面仅缓存在内存中（按用户、旋转方向、尺寸与显示根图层区分），绝不写入磁盘。
- **多任务预览保留**：常规多任务卡片预览通过限定线程、目标图层与 `children-only` 的方式独立放行，不影响正常切换任务。

### 2. 安全隔离（拦截应用发起的截屏与录屏）

- **作用域**：勾选需要限制的**目标应用**（针对主动发起截图或录屏行为的应用）。
- **实现机制**：拦截目标进程中标准的 Java 层 `MediaProjection`、PixelCopy（包括旧式 Bitmap 回调与新版 Request 回调）、无障碍截图结果以及系统截图缓冲对象。
- **隔离效果**：将上述采集输出的画面替换为纯色（支持按应用单独配置输出 **黑色** 或 **白色**），或使无法处理的受保护 PixelCopy 请求明确失败。
- **注意事项**：修改录屏隔离规则后需重新创建录屏会话；不覆盖 root 命令、原生私有接口或未加入作用域的进程。

### 3. 取消安全标志位（按应用移除 `FLAG_SECURE`）

- **作用域**：仅需勾选**目标应用**（无需系统框架作用域），保存后需完整结束并重启目标应用。
- **实现机制**：
  - 覆盖目标应用内的 `Window.setFlags`、`Window.setAttributes`、`WindowManagerGlobal.addView` / `updateViewLayout`（涵盖 Activity、Dialog、标准悬浮窗及直接传入 `LayoutParams` 的场景）。
  - 同时覆盖 `SurfaceView.setSecure` 与 `SurfaceView.updateSurface` / `createBlastSurfaceControls` 入口，直接清除 `mSurfaceFlags` 中的 `SurfaceControl.SECURE` 位，防止系统或厂商 ROM 内联 `setSecure` 导致 Hook 失效。
- **隔离边界**：每次调用都会校验窗口或 View 归属包名，仅修改目标包自身窗口的安全标志，保留其余所有布局标志，不修改调用方传入的原始 `LayoutParams` 对象。
- **互斥提示**：该功能与 **超级截屏** 互斥（开启超级截屏时需保持原安全标志）；同时开启 **隐私隔离** 时，系统截图仍会排除该应用画面。

### 4. 超级截屏（音量手势截取真实前台图层并静默写入剪贴板）

- **作用域**：需要勾选 **系统框架（`system`）** 并重启设备（目标应用无需为此功能单独加入作用域；与 **取消安全标志位** 互斥）。
- **触发方式**：在屏幕点亮且已解锁状态下，当前台为已启用超级截屏的目标应用时，支持两种触发路径：
  1. **系统音量变化监听（主路径）**：通过 `AudioService.sendVolumeUpdate` 监听同一音量流、同一输出设备下的真实音量变化 **升、升、降、降**。
  2. **实体音量按键监听（补充路径）**：当系统音量已到达上限或下限时，支持短按手机实体音量键 **上、上、下、下**（单次按住不超过 650ms，相邻释放间隔不超过 1 秒，自动拒绝虚拟注入按键、长按及混合设备拼凑）；两路触发共用 1.2 秒冷却与忙碌锁。
- **真实前台校验与图层面隔离**：
  - 严格依据 `system_server` 中 WMS 的真实焦点窗口 `mCurrentFocus`、`ActivityInfo`、UID 与 Activity `SurfaceControl` 根图层定位目标，通过 SurfaceFlinger 特权 `captureLayers`（`childrenOnly=true`、`captureSecureLayers=true`、`allowProtected=false`）截取目标 Activity 子树。
  - **完全忽略应用侧伪造**：应用通过 **前台与焦点伪装** 获得的假焦点或假前台状态绝不会被识别为真实前台，后台伪装应用无法抢截真实前台画面。
  - 截图结果仅包含该 Activity 图层，不包含输入法键盘、系统状态栏、音量浮层或其他应用悬浮窗。
- **两阶段校验与静默剪贴板写入**：
  - PNG 通过文件描述符传输至模块私有缓存（单张上限 32 MiB / 1600 万像素，缓存自动按时间与空间淘汰），并在 `prepare` 与 `ClipboardService` 最终写入（含 `revokeUris` 之后）多次复核真实前台、锁屏状态与规则版本号，一旦状态失效立即撤销并恢复旧剪贴板权限。
  - 仅在系统剪贴板实际确认保存了本次图片 URI 及发布 UID 时才视为成功（拒绝模糊的 `MODE_DEFAULT`）。
  - 写入成功时**静默处理**，不弹出模块 Toast，并在该次广播期间屏蔽 `com.android.systemui` 的剪贴板预览提示，输入法与目标粘贴应用仍可正常读取图片 URI。
- **AppOps 后台剪贴板权限说明**：部分厂商 ROM 默认将模块的 `WRITE_CLIPBOARD` 设为 `foreground` 模式，导致离开模块界面后仅第一张可写、后续报错。若遇到此情况，可通过 ADB 仅对本模块放行后台剪贴板写入：
  ```bash
  adb shell "su -c 'cmd appops set com.whoiswei.bushinailong WRITE_CLIPBOARD allow'"
  ```

### 5. 屏蔽截图检测与旧版图库监听兼容

- **作用域**：需要勾选**目标应用**；若需阻止系统临时截屏浮层抢占窗口焦点，还需勾选 **系统框架（`system`）**。
- **拦截范围**：
  - **系统截图回调与广播**：拦截 Android 14+ 标准截屏回调，以及动态、静态清单、有序系统截屏广播（正常广播继续分发，被拦截的系统广播仍完成 `PendingResult` 回执）。
  - **进程内通知**：拦截 AndroidX / Support `LocalBroadcastManager` 的同步、异步及待分发队列中的截屏事件。
  - **MediaStore 查询与读取过滤**：在投影、聚合（如 `COUNT`）、排序与 `LIMIT` 前排除截图条目，覆盖 `ContentProviderClient`、系统终端查询入口及 `r` / `rw` / Typed Asset 文件打开路径。
- **旧版图库监听兼容（子开关）**：开启后可过滤已注册媒体 `ContentObserver` 的截图变更通知、混合 URI 批次及无 URI 通知回调（关闭后新事件立即恢复分发）；注意该选项可能会影响目标应用内相册列表的自动刷新。

### 6. 前台与焦点伪装

- **作用域**：勾选**目标应用**，保存后完整重启目标应用生效。
- **伪装范围**：
  - 在应用进程内伪装标准 Java 焦点查询与回调：`Activity.hasWindowFocus()`、应用自定义 `View`、`Window.Callback` 包装器、`ViewTreeObserver` 窗口焦点监听、应用侧 `top-resumed` 回调，以及本进程通过 `ActivityManager` 查询的前台重要性状态（统一向应用报告有焦点、处于前台）。
- **保持真实系统交互**：通过调用栈归因与框架分层隔离，保持 `ViewRootImpl`、`ActivityThread`、`View.AttachInfo` 及输入法客户端的真实焦点状态，**不干扰**输入法弹出/收起、分屏、小窗及真实窗口切换；`onPause` / `onStop` 生命周期保持真实，不阻止系统冻结或回收后台进程。

### 7. 现代 LSPosed 管理与诊断

- **自动作用域申请**：在应用内开启需要目标应用或系统框架作用域的功能时，自动通过官方 `XposedService` 检查并弹窗请求作用域；若被拒绝、超时或服务未连接，自动回滚开关状态。
- **双通道规则同步**：使用基于包名散列分组的 `RemotePreferences` 快照与支持 Binder UID 鉴权的私有 `RuleProvider` 同步配置，在目标应用 `Application` 构造及 `attachBaseContext` 前即加载规则。
- **界面管理与诊断**：支持按应用名称/包名搜索、按“全部 / 已配置”筛选、显示/隐藏系统应用、已配置应用置顶排序，以及在“运行状态”面板查看系统钩子加载状态与超级截屏最近一次执行状态。

---

## 功能与作用域速查表

| 功能开关 | 所需 LSPosed 作用域 | 生效方式 | 适用说明与边界 |
| --- | --- | --- | --- |
| **隐私隔离** | `系统框架` | 保存后等待同步（首次/升级需重启设备） | `setSkipScreenshot` + `excludeLayers` 在合成层排除目标窗口，底层桌面 `HardwareBuffer` 补底 |
| **安全隔离** | 目标应用 | 重建目标应用录屏/截图会话 | 拦截目标发起的截屏/录屏为纯黑或纯白 |
| **取消安全标志位** | 目标应用 | 保存后完整重启目标应用 | 移除 Window 与 SurfaceView 的安全标志；与超级截屏互斥 |
| **超级截屏** | `系统框架` | 保存后重启设备 | 音量升升降降截取真实前台 Activity 子图并静默写入剪贴板 |
| **屏蔽截图检测** | 目标应用（+ `系统框架` 防浮层抢焦点） | 重启目标应用（系统侧需重启设备） | 拦截系统回调、广播、LocalBroadcast 与 MediaStore 查询 |
| **旧版图库监听兼容** | 目标应用 | 需先开启“屏蔽截图检测” | 过滤媒体库 `ContentObserver` 变更，可能影响相册刷新 |
| **前台与焦点伪装** | 目标应用 | 保存后完整重启目标应用 | 伪装应用层焦点与前台查询，保持真实输入法与系统窗口切换 |

---

## 运行环境与自行编译

### 运行环境要求

- **系统版本**：Android 12（API 31）及以上（`targetSdk 36`，已适配至 Android 17 / SDK 37 接口）
- **框架要求**：支持现代 Xposed API `101+` 的框架（如 LSPosed 现代 API 版本）
- **用户范围**：当前管理界面与超级截屏主要针对主用户及默认显示屏设计

### 编译与测试命令

项目使用 **JDK 21**、**Gradle 9.6.1**、**Android Gradle Plugin 9.3.0** 与 **Android SDK 37**（Java 源代码级别 17）：

```bash
# 编译调试版 APK
./gradlew assembleDebug

# 运行单元测试与 Lint 检查
./gradlew testDebugUnitTest lintDebug
```

编译产物位于 `app/build/outputs/apk/debug/app-debug.apk`。若需覆盖安装自己编译的版本，请确保使用一致的签名密钥。
