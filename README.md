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
  - **图层跳过截图标记（`SkipLayer` / `SystemPrivacy`）**：在 `system_server` 创建与更新窗口 Surface 时（`WindowStateAnimator.createSurfaceLocked` / `prepareSurfaceLocked`），通过隐藏接口 `SurfaceControl.Transaction.setSkipScreenshot(surface, true)` 为受保护应用的 Task / 窗口 `SurfaceControl` 打上跳过截图标记。
  - **截图请求原生排除列表（`CaptureExclusions` / `CaptureArguments` / `CaptureDecorations`）**：拦截系统 `captureDisplay` / `captureDisplayInternal` / `captureLayers` 调用，将受保护应用窗口、`ActivityRecord`、`Task`、动画 Leash、`SurfaceFreezer` 快照以及所属 `Dimmer`（`mDimSurface`）阴影图层的原生 `mNativeObject` 指针动态追加到 `CaptureArgs.getNativeExcludeLayers()`（Android 12 为 `mNativeExcludeLayers`）中。
  - **合成效果**：SurfaceFlinger 在渲染生成截图 `HardwareBuffer` 时直接跳过并移除上述目标窗口图层（而非先截屏再涂抹），因此**不会**全局禁用系统截图，也**不会**修改应用自身的 `FLAG_SECURE`。
- **全屏桌面 GPU 缓冲补底（`DesktopBackdrop`）**：当受保护应用在主显示屏处于不透明全屏状态时，在主屏最底层（Z-order `Integer.MIN_VALUE`）挂载一个承载最近采样桌面（壁纸 + HOME Activity）GPU `HardwareBuffer` 的真实 `SurfaceControl` 图层（平时隐藏或被全屏窗口完全遮挡）；当截图合成将上方的受保护窗口图层排除后，SurfaceFlinger 会自然把底层这块桌面缓冲合成进最终截图。
  - 采样方式：重启或屏幕方向/尺寸变化后，返回系统桌面停留约 5 秒即可完成采样。
  - 隐私安全：桌面画面仅缓存在内存中（按用户、旋转方向、尺寸与显示根图层区分），绝不写入磁盘。
- **多任务预览保留（`TaskPreviewCapture`）**：Hook `AbsAppSnapshotController.createSnapshot`，通过线程局部 `SnapshotScope` 记录当前 Task `SurfaceControl` 的 `layerId` / `mNativeObject`；对于 `childrenOnly=true` 的多任务缩略图快照请求放行 `CaptureExclusions`，而父级 Task 的 `setSkipScreenshot(true)` 仍继续保护整屏截图与投屏镜像。

### 2. 安全隔离（拦截应用发起的截屏与录屏）

- **作用域**：勾选需要限制的**目标应用**（针对主动发起截图或录屏行为的应用）。
- **实现机制（`CaptureIsolation` / `BlankFrames`）**：
  - **`MediaProjection` 虚拟显示分流与纯色帧注入**：Hook `MediaProjection.createVirtualDisplay`，绝不把调用方传入的 `Surface` 交给系统合成器；而是新建内部 `ImageReader` 接收端（携带 `VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY` 标志）并在后台线程持续消耗图像以维持 `VirtualDisplay` 会话存活，同时由 `BlankFrames` 在后台线程按约 `67ms`（约 15fps）周期锁定调用方 `Surface`（`lockHardwareCanvas` / `lockCanvas`，同步跟踪 `VirtualDisplay.setSurface` / `release` / `stop`），持续绘制纯黑（`0xFF000000`）或纯白（`0xFFFFFFFF`）画面。
  - **`PixelCopy` 请求短路与位图擦除**：Hook `PixelCopy.request`（覆盖新版 `PixelCopy.Request` + `Executor` + `Consumer<Result>` 与旧版 `Bitmap` + `OnPixelCopyFinishedListener` + `Handler` 重载）及 `PixelCopy.Result.getBitmap()`，直接将目标 `Bitmap` 擦除或替换为所选纯色并回调 `PixelCopy.SUCCESS`，不触发真实屏幕像素拷贝。
  - **硬件截图缓冲（`HardwareBuffer`）构造期替换**：Hook `ScreenCapture$ScreenCaptureResult.getHardwareBuffer`、`SurfaceControl.screenshot`，以及 `ScreenCaptureInternal$ScreenshotHardwareBuffer`、`ScreenCapture$ScreenshotHardwareBuffer`、`SurfaceControl$ScreenshotHardwareBuffer` 与 `AccessibilityService$ScreenshotResult` 的构造函数，立即释放原始 `HardwareBuffer`（并清空 Gainmap 等附加缓冲）并替换为纯色 `Bitmap.Config.HARDWARE` 对应的 `HardwareBuffer`。
- **注意事项**：修改录屏隔离规则后需重新创建录屏会话；不覆盖 root 命令、原生私有接口或未加入作用域的进程。

### 3. 取消安全标志位（按应用移除 `FLAG_SECURE`）

- **作用域**：仅需勾选**目标应用**（无需系统框架作用域，且仅在应用进程内 `onPackageReady` 安装，明确排除 `android` 系统进程），保存后需完整结束并重启目标应用。
- **实现机制（`SecureWindowIsolation` / `SecureFlagPolicy`）**：
  - **窗口层四重入口拦截与参数副本隔离**：对 `Window.addFlags` 与 `Window.clearFlags` 执行 ART 反内联（`deoptimize`），防止内联绕过 `Window.setFlags`；Hook `Window.setFlags`（清除 `flags` 中的 `FLAG_SECURE` 并强制把 `FLAG_SECURE` 置入 `mask` 以消除已有标志）、`Window.setAttributes` 以及 `WindowManagerGlobal.addView` / `updateViewLayout`（覆盖 Activity、Dialog、标准悬浮窗与直接修改 `LayoutParams` 场景）。每次均校验 `Context` 包名与 `LayoutParams.packageName` 归属，并基于 `LayoutParams.copyFrom` 副本提交参数，不篡改调用方持有对象及其他窗口标志。
  - **`SurfaceView` 反内联与 `mSurfaceFlags` 消费端清除**：Hook `SurfaceView.setSecure(boolean)` 强制改为 `false`；同时对 `SurfaceView.updateSurface` 执行反内联并 Hook `updateSurface` 与 `createBlastSurfaceControls`，在创建/更新 BLAST 图层前直接反射清除 `SurfaceView.mSurfaceFlags` 中的 `SurfaceControl.SECURE` 位，防止系统或厂商 ROM 内联 `setSecure` 导致 Hook 失效。
- **互斥提示**：该功能与 **超级截屏** 互斥（开启超级截屏时需保持原安全标志）；同时开启 **隐私隔离** 时，系统截图仍会排除该应用画面。

### 4. 超级截屏（音量手势截取真实前台图层并静默写入剪贴板）

- **作用域**：需要勾选 **系统框架（`system`）** 并重启设备（目标应用无需为此功能单独加入作用域；与 **取消安全标志位** 互斥）。
- **双路音量手势状态机（`SystemVolumeMonitor` / `SuperScreenshotInput`）**：
  - **系统音量变化监听（主路径）**：对 `AudioService` 中的 `adjustStreamVolume`、`setStreamVolume`、`onUnmuteStreamOnSingleVolDevice` 与 `sendVolumeUpdate` 执行反内联并 Hook `sendVolumeUpdate`，仅在目标应用拥有真实 WMS 前台焦点时，收集同一音量流、同一输出设备且同一 WMS 焦点版本（`FOCUS_REVISION`）下的真实音量变化 **升、升、降、降**。
  - **实体音量按键监听（补充路径）**：当系统音量到达上限或下限时，通过单个输入分发边界（`InputManagerService` / `InputManagerCallback` / `PhoneWindowManager` 的 `interceptKeyBeforeQueueing`）在不拦截原音量事件的前提下快照原始 `KeyEvent` **上、上、下、下**；自动拒绝 `FLAG_INJECTED` 注入事件、长按（超过 `650ms`）、相邻释放间隔超时（超过 `1000ms`）、重复按键及中途切换设备，并兼容音量上/下键分属不同硬件输入节点的机型。两路触发共用 `1200ms` 冷却与原子忙碌锁。
- **WMS 真实前台核验与图层隔离取图（`ForegroundCapture` / `SuperCaptureApi`）**：
  - 对 WMS 焦点调用链执行反内联并 Hook `updateFocusedWindowLocked` 递增 `FOCUS_REVISION`。在持有 `mGlobalLock` 时读取主屏 `mCurrentFocus`，校验可见应用窗口类型（`1..1999`，排除启动页）、`owningPackage`、`owningUid`、`ActivityRecord`、`ActivityInfo`，并遍历 `ActivityRecord.forAllWindows` 拒绝任何包含其他包可见子窗口的场景（即使共享 UID 也不放行）。应用侧伪造的焦点或前台状态无法篡改 `mCurrentFocus`。
  - 通过 `LayerCaptureArgs.Builder` 构造仅截取该 `ActivityRecord` 子树的请求（`setChildrenOnly(true)`、`setUid(ownerUid)`；Android 12–16 使用 `setCaptureSecureLayers(true)` 与 `setAllowProtected(false)`，Android 17 / SDK 37 符号解析 `SECURE_CONTENT_POLICY_CAPTURE` 与 `PROTECTED_CONTENT_POLICY_REDACT`），并由绑定该次参数对象实例的线程局部 `SuperCapturePermit` 临时放行 `CaptureExclusions`（全局不豁免其他截屏）；若返回缓冲带有 `HardwareBuffer.USAGE_PROTECTED_CONTENT` 则直接拒绝。
  - 截图结果仅包含该 Activity 子图层，不包含输入法键盘、系统状态栏、音量浮层或其他应用悬浮窗。
- **FD 流式传输、两阶段校验与 `ClipboardService` 终态回执/静默通知（`SuperScreenshot` / `SuperCaptureProvider` / `SuperClipboardPublication`）**：
  - `begin` 校验包名、UID 与持久化规则版本号 `captureRevision`，分配 128 位 `token` 与 `ParcelFileDescriptor` 流 URI 传输 PNG，避免大图片塞入 Binder Bundle；`prepare` 校验 PNG 文件头与尺寸（单张上限 `32 MiB` / `1600` 万像素，缓存自动按 `128 MiB` 容量与 `24` 小时期限淘汰）。
  - `publish` 在 `RuleStore.publicationLock()` 内再次核对 `captureRevision`、解锁状态与严格 `AppOpsManager.MODE_ALLOWED`（拒绝未解析的 `MODE_DEFAULT`），附带一次性 Binder `Authority` 令牌并标记 `ClipDescription.EXTRA_IS_SENSITIVE = true`。
  - 在 `system_server` 内对 `ClipboardService` 与 `ClipboardImpl` 反内联，并 Hook `setPrimaryClipInternalNoClassifyLocked`、`revokeUris`、`sendClipChangedBroadcast` 与 `clipboardAccessAllowed`：在 `revokeUris` 跨进程撤销旧 URI 后再次复核真实前台与解锁状态（若期间状态失效则立即终止新图并调用 `grantItemPermission` 恢复旧剪贴板读取者权限）；确认系统实际保存了本次 URI 与发布 UID 后才返回成功；在本次广播期间仅对 `com.android.systemui` 的 `OP_READ_CLIPBOARD` 返回 `false` 以实现**静默写入**，同时保留输入法与目标粘贴应用的正常读取通知。
- **AppOps 后台剪贴板权限说明**：部分厂商 ROM 默认将模块的 `WRITE_CLIPBOARD` 设为 `foreground` 模式，导致离开模块界面后仅第一张可写、后续被拒绝。若遇到此情况，可通过 ADB 仅对本模块放行后台剪贴板写入：
  ```bash
  adb shell "su -c 'cmd appops set com.whoiswei.bushinailong WRITE_CLIPBOARD allow'"
  ```

### 5. 屏蔽截图检测与旧版图库监听兼容

- **作用域**：需要勾选**目标应用**；若需阻止系统临时截屏浮层抢占窗口焦点，还需勾选 **系统框架（`system`）**。
- **拦截机制**：
  - **Android 14+ 系统截图回调拦截（`BehaviorIsolation`）**：对 `IScreenCaptureObserver$Stub.onTransact` 及合成 Lambda 执行反内联，Hook `ScreenCaptureCallbackHandler$ScreenCaptureObserver.onScreenCaptured` 直接短路回调。
  - **动态、静态清单与进程内截屏广播拦截（`ScreenshotBroadcasts`）**：
    - 动态广播：反内联 `LoadedApk$ReceiverDispatcher.performReceive`，Hook `ReceiverDispatcher$Args.getRunnable` / `run`，命中系统截屏广播（含 `com.oplus.screenshot.intent.PREVIEW`、`miui.intent.action.SCREENSHOT` 及指向截图 URI 的媒体广播）时调用 `PendingResult.finish()`，在完成有序广播回执的同时跳过应用 `onReceive`。
    - 静态清单广播：反内联 `ActivityThread$H.handleMessage`，Hook `ActivityThread.handleReceiver` 拦截并结束 `PendingResult`。
    - 进程内广播：同时适配 `androidx` 与 `support.v4` 的 `LocalBroadcastManager`，拦截 `sendBroadcast`、`sendBroadcastSync` 与 `executePendingBroadcasts`（在 `mReceivers` 锁下从 `mPendingBroadcasts` 队列移除如 `ScreenshotComplete`、`action_orderdetail_screenshot`、`com.taobao.pink.feedback.action.screenshot` 等事件）。
  - **`MediaStore` SQL 过滤、游标兜底与文件读取阻断（`MediaIsolation` / `MediaSelection` / `ScreenshotCursor`）**：
    - Hook `ContentResolver` 与 `ContentProviderClient` 的全部 `query` 重载及 Android 17 `lambda$query$` 终端入口，在投影、聚合（如 `COUNT(*)`）、排序与 `LIMIT` 执行前注入带括号的 `WHERE` 排除条件（拒绝不安全 SQL 片段），并由 `ScreenshotCursor` 在游标读取层二次过滤。
    - Hook `openFileDescriptor`、`openAssetFileDescriptor`、`openTypedAssetFileDescriptor`、`openFile`、`openAssetFile`、`openTypedAssetFile` 及对应终端 Lambda，借助 `ThreadLocal` 防重入保护校验目标 URI 可见性，对截图或无法验证项抛出 `FileNotFoundException`（保留纯写入模式）。
  - **`ContentObserver` 投递期过滤与旧版图库监听兼容（`MediaIsolation`）**：反内联 `IContentObserver$Stub.onTransact` 等分发入口，Hook `ContentObserver$Transport.onChange` / `onChangeEtc`、`dispatchChange`、Lambda 与 `NotificationRunnable.run`，在投递时剔除单条/数组/集合中的截图 URI；开启 **旧版图库监听兼容** 后，对已登记的媒体 `ContentObserver` 一并过滤宽泛媒体表变更与无 URI 通知（关闭开关后新事件立即恢复分发，无需重启，但可能影响应用内相册自动刷新）。
  - **系统临时截屏浮层防抢焦点（`ScreenshotFocusIsolation`）**：在 `system_server` 中 Hook `WindowManagerService.addWindow` 与 `relayoutWindow`；当受信任的系统窗口会话（如 `com.android.systemui`）在受保护 `mCurrentFocus` 上方添加或重排临时截屏浮层时，通过副本为其附加 `FLAG_NOT_FOCUSABLE` 并跟踪窗口 Binder 令牌，防止后续 `relayoutWindow` 重新抢占焦点。

### 6. 前台与焦点伪装

- **作用域**：勾选**目标应用**，保存后完整重启目标应用生效（全部在目标应用进程内实现，不修改 `system_server` 真实焦点）。
- **实现机制（`FocusIsolation` / `FocusCallPolicy` / `FocusDispatchScope` / `ForegroundStatePolicy` / `BehaviorIsolation`）**：
  - **运行期类层次、接口默认方法与动态代理容错**：Hook `Activity.attach`、`View` 构造方法、`View.dispatchAttachedToWindow`、`Window.setCallback` 与 `ViewTreeObserver.addOnWindowFocusChangeListener`，遍历父类与全部接口（覆盖 Java/Kotlin 接口 `default` 实现），自动跳过桥接/合成方法与 `$ProxyN` 动态代理类（改由代理 `InvocationHandler.invoke` 层拦截 `Window.Callback` 焦点转发），并容忍动态插件 `ClassLoader` 异常与单类反内联拒绝，不再因单个动态类触发全局熔断；同时对 `ViewRootImpl.dispatchFocusEvent` / `handleWindowFocusChanged` / `windowFocusChanged`、`View`/`ViewGroup`/`DecorView` 的焦点与可见性分发、`ViewTreeObserver.dispatchOnWindowFocusChange`、`ActivityThread.reportTopResumedActivityChanged` 及 `Activity.dispatchMultiWindowModeChanged` / `dispatchPictureInPictureModeChanged` 执行 ART 反内联。
  - **调用栈归因分流与 `WebView` 边界（`FocusCallPolicy`）**：参数化调用栈归因（跳过反射、`java.lang.invoke.`、字符串拼接桥接、`LSPHooker_` 与 `libxposed` 栈帧），区分应用调用与框架/输入法调用。将 `android.webkit.WebView` 视为应用可见的焦点与窗口可见性边界：向 `WebView.onWindowFocusChanged(true)` 与 `onWindowVisibilityChanged(VISIBLE)` 放行正向状态以防止网页触发 `window.blur` 或 `visibilitychange`，同时由框架父类 `View` 钩子恢复真实状态；`hasWindowFocus()` 与 `getWindowVisibility()` 对应用与 `WebView`/Chromium 调用方返回正向值，而对 `InputMethodManager` 等框架调用方始终返回真实的 `AttachInfo` 状态。
  - **双向作用域隔离与回调分发保护（`FocusDispatchScope`）**：对应用侧与框架侧的 `onWindowFocusChanged`、`dispatchWindowFocusChanged`、`onTopResumedActivityChanged`、`onMultiWindowModeChanged`、`onPictureInPictureModeChanged`、`onWindowVisibilityChanged` 与 `onVisibilityAggregated` 实行按事件类型隔离的 `ThreadLocal` 作用域。支持跨 `Window.Callback` 包装器（如 `WindowCallbackWrapper`、动态代理）及自定义 `ViewGroup` 直接分发链路将真实值准确还原给框架父类，确保 `ViewRootImpl`、`Activity`、`Dialog`、`SurfaceView`、`TextureView` 与 `TextView`/`Editor` 内部状态保持真实；同时直接接管 `ViewTreeObserver.dispatchOnWindowFocusChange`，保证 Lambda、代理等监听器仅对应用侧报告有焦点，对框架监听器保持真实。
  - **小窗、多窗、画中画、遮挡与窗口状态伪装（严格按调用方分流）**：
    - 多窗与画中画：对应用侧调用方将 `Activity.isInMultiWindowMode()`、`isInPictureInPictureMode()` 伪装为 `false`，并将 `WindowConfiguration.getWindowingMode()`、`inMultiWindowMode(int)`、`isFloating(int)`、`tasksAreFloating()`、`isAlwaysOnTop()` 伪装为全屏非浮动状态，同时清洗 `WindowConfiguration.toString()` 与 `Configuration.toString()` 中的多窗/小窗模式标记；对框架调用方始终返回真实配置，不篡改窗口尺寸与布局。
    - `WindowId`、`TrustedPresentationListener` 与输入遮挡：对应用侧调用方将 `WindowId.isFocused()` 伪装为 `true`，拦截非框架 `WindowId$FocusObserver` 的失焦消息；在 Android 15+ 上清空 `WindowManagerGlobal$TrustedPresentationListener.onTrustedPresentationChanged` 的脱离可信列表；对应用侧调用方清除 `MotionEvent.getFlags()` 中的窗口遮挡位（`FLAG_WINDOW_IS_OBSCURED` / `FLAG_WINDOW_IS_PARTIALLY_OBSCURED`）。
    - 可见性与恢复态查询：在宿主 Activity 未结束、视图已挂载且自身至 `DecorView` 的可见链路均为 `VISIBLE` 时，对应用侧调用方将 `View.getWindowVisibility()` 伪装为 `VISIBLE`、`Activity.isResumed()` 伪装为 `true`；`onPause` / `onStop` 生命周期本身保持真实，避免破坏 `FragmentManager`、`onActivityResult` 与系统权限弹窗流程。
  - **进程与任务前台状态伪装（`BehaviorIsolation`）**：Hook `ActivityManager.getMyMemoryState` 与 `getRunningAppProcesses`，覆盖同 UID 进程，将 `importance` 设为 `IMPORTANCE_FOREGROUND` 并按版本兼容方式同步修正 `isFocused=true`、`processState=PROCESS_STATE_TOP`、`lastTrimLevel=0`、`lru=0` 与原因字段；对应用侧调用方 Hook `ActivityManager.getRunningTasks` 与 `ActivityManager$AppTask.getTaskInfo`，清洗本应用 `TaskInfo` 的焦点、可见性与 `WindowConfiguration` 窗口模式。

### 7. 现代 LSPosed 管理、双通道同步与诊断

- **现代 `libxposed` API 101–102 入口（`IsolationModule`）**：通过 `META-INF/xposed/java_init.list`、`module.prop`（`autoHotReload=false`）与 `scope.list` 声明模块入口与属性，全部钩子基于 `XposedInterface.Chain.proceed()` 拦截器与本地反射缓存 `Reflect` 实现，不使用旧版 `XSharedPreferences` 或全局可读文件。
- **双通道规则同步与超早启动加载（`RemoteRules` / `RuleStore` / `RuleProvider` / `RuleClient` / `RuleSourcePolicy`）**：
  - **通道 1（`RemotePreferences` 散列快照）**：按包名 SHA-256 散列分组（`rule_<64hex>`）发布 `{schema: 1, bits}`（关闭时显式写 `0`），不暴露完整已配置应用索引。
  - **通道 2（Binder UID 鉴权 `RuleProvider`）**：`RuleStore.save` 定向调用 `grantUriPermission` 建立 Android 11+ 包可见性；`RuleProvider.call` 通过 `CallerPolicy` 校验 `Binder.getCallingUid()`（`all` 仅限模块自身与 `system` UID `1000`，`get`/`report` 仅限对应包名 UID，禁用 `query`/`insert`/`update`/`delete`）。
  - **超早阶段加载与保守合并**：在 `onPackageReady`（早于 `Application` 构造与 `attachBaseContext`，覆盖冷启动广播接收器）通过 `ActivityThread.currentActivityThread().getSystemContext().createPackageContext(pkg, 0)` 构造仅含资源的上下文读取权威规则；进入 `Application.attach` 后绑定真实上下文，结合 `ContentObserver` 与 `2000ms` 轮询同步。
- **自动作用域申请与启动代数校验（`ScopeRequests` / `MainActivity`）**：开启需要目标应用或系统框架作用域的开关时，通过 `XposedService.requestScope` 自动去重申请（60 秒超时或被拒自动回滚开关）；运行状态报告绑定 `Settings.Global.BOOT_COUNT` 与 `BuildConfig.VERSION_CODE`，防止把重启前或旧版本报告误判为当前已就绪。

---

## 功能与作用域速查表

| 功能开关 | 所需 LSPosed 作用域 | 生效方式 | 适用说明与边界 |
| --- | --- | --- | --- |
| **隐私隔离** | `系统框架` | 保存后等待同步（首次/升级需重启设备） | `setSkipScreenshot` + `excludeLayers` 在合成层排除目标窗口，底层桌面 `HardwareBuffer` 补底 |
| **安全隔离** | 目标应用 | 重建目标应用录屏/截图会话 | `ImageReader` 分流 `VirtualDisplay` + `BlankFrames` 绘纯色，拦截 `PixelCopy` 与 `HardwareBuffer` |
| **取消安全标志位** | 目标应用 | 保存后完整重启目标应用 | 反内联清除 `Window`、`LayoutParams` 副本与 `SurfaceView.mSurfaceFlags` 安全位；与超级截屏互斥 |
| **超级截屏** | `系统框架` | 保存后重启设备 | 音量升升降降触发，`mCurrentFocus` 核验后 `captureLayers` 取图并静默写入剪贴板 |
| **屏蔽截图检测** | 目标应用（+ `系统框架` 防浮层抢焦点） | 重启目标应用（系统侧需重启设备） | 拦截系统回调、动态/清单/本地广播与 `MediaStore` 查询，系统侧防截屏浮层抢焦点 |
| **旧版图库监听兼容** | 目标应用 | 需先开启“屏蔽截图检测” | 在投递期过滤媒体库 `ContentObserver` 变更，可能影响相册自动刷新 |
| **前台与焦点伪装** | 目标应用 | 保存后完整重启目标应用 | 调用栈分流焦点/可见性/多窗/遮挡查询、`FocusDispatchScope` 隔离回调、覆盖 `WebView`/`WindowId`/`TrustedPresentationListener` 与进程任务状态，保持输入法、布局与生命周期真实 |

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
