# App Battery Tools

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/app-battery-tools?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/app-battery-tools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/app-battery-tools/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/app-battery-tools/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/app-battery-tools?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/app-battery-tools/releases/latest)
![Android 15+](https://img.shields.io/badge/Android-15%2B-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | **简体中文** | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | [Bahasa Indonesia](README.id.md) | [Türkçe](README.tr.md) | [Español](README.es.md)

安装需要运行 Android 15（API 35）或更高版本的 `arm64-v8a` 设备。

这是一个用于减少所选应用不必要电池与内存消耗的 Vector / Xposed 模块。App Battery Tools `v0.9.28` 支持 Android 15 至 17（targetSdk 37）、libxposed API 102 以及完整的 10 种语言本地化。

您可以通过 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/app-battery-tools/releases/latest) 安装或更新稳定版。

## 开机后自动启动

您可以在设置中开启或关闭设备开机后的自动启动功能。未保存过选择时默认开启；已保存的关闭状态会被保留。自动启动只会恢复已配置的功能，不会覆盖总开关、权限或锁屏状态限制。该开关位于**关于**标签页中。关闭后，在打开受支持的应用时仍可按需获取设置。设置数据的准备会在首次解锁后进行，不会增加常驻服务或定时轮询。

## 开机后首次解锁

需要读取设置或已缓存分析结果的 Hook 初始化，会等待设备开机后的首次用户解锁后再执行。之后的普通锁屏不会重复执行初始化，原有的息屏省电和安全机制均保持不变。解锁状态通过事件通知传递，不进行轮询，也不新增常驻服务。

## 支持的功能（共 43 个应用和组件）

| 应用或组件 | 可独立开关的处理行为 |
| --- | --- |
| Samsung 显示调节 | 在相机使用结束后，让专用等待线程在不依赖垃圾回收（GC）的情况下进入休眠状态 |
| 连接至 Windows | 共享信标数据库，释放交接失败后残留的客户端，释放断开连接后遗留的 Nano 线程和 UDP 套接字，清理未使用的连接候选，阻止诊断任务，缓存双手机模式状态与 Samsung MDX 功能检测结果，并限制外部存储全盘重新扫描 |
| 京急应用（Keikyu App） | 停止营销 SDK 用于检查权限变更和重新注册闹钟的两种定期闹钟 |
| Home Assistant | 将后台定位调整为每 5 分钟一次（最短间隔 1 分钟），最小移动距离 50 米。由于最多会批量合并 15 分钟的数据，位置更新可能存在延迟。区域进出事件、高精度模式和单次定位请求保持原有设置 |
| Govee Home | 未连接 Wi-Fi 时停止 BLE 扫描，重新连接 Wi-Fi 后恢复 |
| Sesame（セサミ） | 可分别设置在应用不可见或息屏时、未连接 Wi-Fi 时暂停 BLE 扫描。始终停止扫描（默认关闭）在应用可见时也生效。所有窗口隐藏 1.5 秒后释放 GPU 和字形缓存。将设备设置网页中高 500px 和 400px 的空白缩小至 16px（默认开启） |
| Earpiece EQ | 复用相同输出设备 ID 和校验用正则表达式的计算结果 |
| ECOVACS HOME | 在 Matter 控制器停止后释放专用多播锁，并在复用时重新获取 |
| Weathernews | 在关闭 WxBeacon2 或更改检测间隔时停止旧的周期性定时器 |
| SmartThings | 当 mDNS 扫描启动被中断且未能移交给清理逻辑时，归还专用锁 |
| Tapo | 当 Matter 扫描同步启动失败时，归还该次调用所获取的锁引用 |
| Simeji | 禁用诊断 SDK 每 500 毫秒一次的 ANR 监控注册，并在隐藏键盘后释放 GPU、字形、离屏渲染缓冲区、未使用的图像缓存以及空闲原生堆内存（兼容 Insets 路径的输入法切换） |
| Multiple Picture Wallpaper | 当所有壁纸引擎隐藏满 4 秒后，释放 GPU 缓存和空闲原生堆；处于显示状态且静止满 5 秒时，在不影响当前显示壁纸纹理的前提下回收可清除的 GPU 临时缓冲区与空闲原生堆 |
| Dynamic Island (mtisland) | 仅在绘制时按需加载应用图标，将图像内存缓存上限限制为 16 MB，并回收空闲时的 GPU 临时缓存 |
| Galaxy Store | 离开界面后停止首页横幅视频并释放解码器；重新显示时通过商店标准播放路径恢复 |
| LANDrop | 在确认所属 Flutter 引擎已停止后，释放局域网发现锁 |
| Continuity Service | 即使部分停止请求抛出异常，也继续执行剩余的 BLE 停止请求 |
| Digi Police | 在关闭区域通知时阻止不必要的定位服务启动，并在服务结束时释放其注册的接收器 |
| LINE | 阻止日志上传、使用统计上报以及免费试用和推荐内容的定期同步。通话与消息提醒闹钟、聊天记录备份、搜索索引及加密密钥验证不受影响 |
| Otora Monitor | 息屏时最长复用媒体会话列表 60 秒，亮屏空闲时 15 秒，播放时 2 秒；收到会话变更通知时立即失效缓存 |
| MicroG (Morphe) | 亮屏时将心跳检测安排在至少 15 分钟后、重连尝试安排在至少 5 分钟后；息屏时分别延长至至少 30 分钟和 15 分钟，并抑制设备唤醒。重连或通知可能会有所延迟 |
| 安全文件夹 (MicroG) / SystemUI | 安全文件夹的所有窗口隐藏 4 秒后，或息屏 2.5 秒后，仅强制停止文件夹内的 MicroG (Morphe)。分屏或弹窗仍可见时不会停止。主用户（用户 0）的 MicroG 不受影响。再次启动兼容应用前可能无法收到通知。 |
| DevCheck / SystemUI | 当用户 0 的 DevCheck 不可见且进入缓存状态时，亮屏时等待 15 秒，息屏时等待 3 秒，然后强制停止该应用。其 Shizuku 辅助进程也会随之退出。悬浮监视器或服务运行时不会停止应用。 |
| Threads 和 Instagram | 将诊断数据上传延迟至少 6 小时并阻止统计上报任务。在 Instagram 中还会阻止 Reels 预加载及部分定期推送检查，并将同一后台拉取任务的重新调度限制为每 2 小时最多一次 |
| Samsung Health | 抑制部分报告和自动同步闹钟唤醒设备，并在息屏时推迟至少 4 小时。阻止日志处理、饮水建议、首页报告以及饮食/饮水角标更新。计步与健康数据同步任务保持启用 |
| ChatGPT | 当应用所有界面关闭后，抑制新的定位请求并限制统计上报。远程会话服务保持运行 |
| Speedtest | 取消已预约的后台报告与分析任务、阻止新建预约，并将相关闹钟延迟至少 6 小时 |
| Reddit | 减少后台闹钟导致的设备唤醒，并阻止统计分析、实验配置同步及部分推荐更新 |
| X (Twitter) | 减少后台唤醒，阻止使用日志上报、已安装应用检测和分析数据清理。在应用不可见或息屏时，将同一任务的重新调度限制为每 30 分钟最多一次 |
| YouTube 和 YouTube (Morphe) | 阻止诊断数据上传、后台播放设备扫描以及搜索建议下载。通知注册、离线视频和设置同步不受影响 |
| 后台 GPU 与原生堆内存释放（Sesame、LINE、Threads、Instagram、Samsung Health、ChatGPT、Speedtest、Reddit、X (Twitter)、YouTube、YouTube (Morphe)、Google、Samsung Capture、设置、MacroDroid、Samsung Email、ECOVACS HOME、SmartThings、Tapo、Home Assistant、Govee Home、Weathernews、Keikyu App） | 在所有窗口从屏幕隐藏 1.5 秒后，回收未释放的 GPU 纹理、字形缓存、隐藏的渲染上下文以及空闲的 Scudo 原生堆内存（Google 同时支持隐藏的悬浮窗） |
| OneDrive、UgreenConnect、Telegram、Nature Remo、GitHub、Google Photos、Muse | 这 7 个应用均通过 Android 框架 API 在所有窗口隐藏 1.5 秒后释放 GPU 和字形缓存。Muse（`com.facebook.aura`）的 FCM 通知不受影响。 |

DevCheck 集成了 Pairip。请在 Vector 中启用 `com.android.systemui`，并将 `flar2.devcheck` 排除在作用域之外。此选项默认开启，由 UID 重要性或屏幕状态变化触发。SystemUI 会在停止前再次检查设置、UID、重要性和可见任务。强制停止 DevCheck 后，Shizuku 或 Sui 会关闭辅助进程 `flar2.devcheck:shzk`。

为避免与 Govee 的启动保护机制冲突，模块仅在应用完成启动后才开始准备。此前已经启动的扫描将在下一次注册时生效。

为 Govee 或 Sesame 开启 Wi-Fi 限制后，仅使用移动数据期间可能无法进行 BLE 设备发现、自动解锁等功能。现有的蓝牙连接不会被断开。由应用自行取消的扫描在重新连接 Wi-Fi 后也不会自动重启。

在受支持的 Samsung 设备上，连接至 Windows（Link to Windows）会在同一进程内将各项 Samsung MDX 功能的支持状态缓存最多 10 分钟，以避免启动和刷新时反复查询。该选项默认开启，功能可用性变更最长可能需要 10 分钟才能生效。包含额外参数的请求以及打开更新界面的操作仍会照常每次执行。

此外，连接至 Windows 还可将双手机模式判定结果复用 60 秒，并将同一进程内的外部存储全盘扫描限制为每 30 分钟最多一次。单个文件、子文件夹或多路径扫描始终照常放行。活跃连接、通知同步和文件传输间隔均不做改动。

Earpiece EQ 的音频处理和存活检查周期不会被修改。ECOVACS 的锁仅在确认其控制器已停止后才会释放，关闭界面并不会无条件终止 Matter 连接。

Weathernews 的修正从 Hook 加载后的传感器设置变更开始生效，无法回收已经丢失引用的旧定时器。在 Simeji 中，受影响的诊断 SDK 将无法生成新的 ANR 报告，但文字输入、转换、主题以及 Android 系统自身的崩溃处理不受影响。

后台 GPU 和原生堆释放仅在目标应用的所有窗口和可见界面均隐藏时才会执行。后台音频播放、画中画（PiP）、通知以及应用状态均会完整保留。之所以设定 1.5 秒延迟，是为了在 Samsung 后台冻结器挂起进程之前完成资源回收。

上表中从 LINE 到 YouTube (Morphe) 的 13 个应用仅使用 Android 标准框架 API，因此无需分析应用内部代码。支持 GPU 释放的应用均可将其与省电选项分开独立开关。

启用任务拦截后，模块会在应用启动时取消已预约的匹配任务（包括 WorkManager 任务）。关闭开关无法恢复已经被取消的任务预约。如果更新或同步出现延迟，请关闭对应选项并重启应用。

**从 v0.9.18 或更早版本升级的用户请注意**：为防止 Pairip / LSPatch 引发启动崩溃，我们已移除对 KWGT 和 Raincord 的支持。如果 Vector 中 App Battery Tools 的作用域仍勾选了这两款应用中的任意一个，请取消勾选。

LANDrop 仅在确认该界面所拥有的引擎已关闭时才会释放资源，绝不会在后台传输或扫描期间释放。Continuity Service 的修正旨在确保原生的停止请求能够执行到底。

本模块不保证统一的省电或内存缩减比例。历史测试记录请参阅 [0.5.0 实现与验证记录（日语）](testing-0.5.0.md)。

## 僵尸进程检测与任务查杀

在**僵尸进程**标签页中，您可以按需扫描重复残留的 Shizuku / root 辅助服务、父应用退出后仍滞留的孤儿辅助服务以及系统的 Defunct（僵尸）进程，并可逐个或一键结束。

- 仅在打开或刷新该标签页时按需扫描，不进行后台轮询。
- `system_server`、Shizuku、Sui、Vector 等核心系统守护进程始终受到保护，防止误杀。
- 使用该功能需要通过 KernelSU 或兼容的 root 管理器授予 root（`su`）权限。

## Digi Police 设置

防止在**接收区域通知（エリア通知を受信する）**关闭的情况下定位服务仍然运行。当区域通知服务停止时，也会一并释放该服务注册的位置信息接收器。开启该设置时，请求间隔、定位精度、地图和来电拦截功能均保持原有行为。

## 配置步骤

1. 安装稳定版，在 Vector 中启用本模块并勾选要生效的目标应用作用域。
2. 打开 App Battery Tools 的**状态**标签页，确认分析已完成。
3. 重启目标应用即可，无需重启手机系统。

**应用**标签页中包含总开关和各应用独立开关。连接至 Windows 的 7 个选项、Simeji 的 ANR 监控禁用与内存释放，以及 Dynamic Island 的各项功能均可单独开关。重启目标应用后更改生效。模块加载到 SystemUI 后，安全文件夹中的 MicroG 设置和 DevCheck 设置均可即时生效。

### 崩溃保护（CrashGuard）

如果某个目标应用在启动后不久反复崩溃，CrashGuard（`AppCrashGuard`）会自动在该应用的对应进程中阻止 Hook 注册。您可以在**状态**标签页查看被拦截 Hook 的应用。

排除故障原因后，在**状态**标签页点击**重置 CrashGuard & 分析缓存**，即可清除所有目标应用的保护状态以及模块内的 Hook 目标探索缓存并重新开始分析。各目标应用内部的调用方缓存会被保留。等待分析完成后，重新启动此前被拦截的应用即可。

当模块版本、目标应用版本或系统构建版本发生变化时，CrashGuard 会在下次启动时自动重置相应的保护状态。

### 外观、语言与许可证

设置界面采用 Material 3 设计。在受支持的设备上，可在**关于**标签页中打开 **Material You** 开关以启用随壁纸变化的动态取色（Dynamic Color），关闭则切换为默认蓝色主题，更改即时生效。不支持动态取色的设备默认使用蓝色主题。

应用界面支持**全部 10 种语言**——简体中文、繁体中文、日语、英语、韩语、俄语、葡萄牙语（巴西）、印度尼西亚语、土耳其语和西班牙语，并支持 Android 13 及以上系统的按应用语言设置（`locales_config.xml`）。

在**关于**标签页中打开**开源许可证**，即可在单个全屏列表中查看本应用自身及所使用的全部开源库。支持按名称、许可证、ID 或版本搜索，点开任意条目即可复制许可证正文。

## 后台运行机制

本模块应用本身不包含任何常驻服务、周期定时器、闹钟或计划任务。Hook 在目标应用进程内运行；首次分析与 Binder 元数据获取线程会在任务结束空闲 1 秒后自动退出；僵尸进程扫描也仅在手动触发时运行。Android 可能会将进程保留在缓存中，但模块不会执行任何定期监控。

DexKit 对各目标应用的 Hook 目标探索结果（包括未找到匹配项的结果）仅保存在本模块的私有数据目录中。首次使用时执行探索，之后仅在模块、目标应用或系统更新、分析规则变更或手动重置后才会重新探索。若探索过程被中断，连同首次在内最多尝试 3 次。

对于需要调用方分析的应用，模块会在目标应用内部检查哪些方法调用了被 Hook 的方法，以防编译器优化导致 Hook 失效。分析结果保存在目标应用的代码缓存中，仅在无法复用时才会开启独立线程重新扫描。常规 Hook 回调执行期间绝不会扫描 DEX 文件。

## 兼容性与限制

为减小 APK 体积，发布版本启用了 R8 代码压缩与资源缩减，仅包含 `arm64-v8a` 架构，并仅打包受支持的 10 种语言资源（`en`、`ja`、`ko`、`zh-CN`、`zh-TW`、`ru`、`pt-BR`、`id`、`tr`、`es`）。

Digi Police 的 Hook 路径基于 3.7.0 版本验证。Java 服务与位置注册/注销目标通过 DexKit 校验类型、语义与唯一性。由于其设置界面由 Dart 实现，因此仅在经过验证的 AOT 版本上启用关闭状态检测；若设置数据模型发生变化，将跳过启动拦截并在状态页面说明原因，绝不会使用过期的设置值误拦必要通知。

续航改善幅度取决于原本发生不必要定位的时长，无法保证固定的省电百分比。

源代码公开于 [OneUI-Mods/app-battery-tools](https://github.com/OneUI-Mods/app-battery-tools)。

开发者文档：[开发说明（日语）](development.md)、[发布流程（日语）](releasing.md)、[调研索引](investigation/README.en.md)。

[Build environment / 构建环境](build-environment.md)

## 支持开发

如果这个项目对你有帮助，欢迎通过 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的开发工作。

[![支持开发](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
