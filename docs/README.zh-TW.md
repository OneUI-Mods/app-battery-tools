# App Battery Tools

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/app-battery-tools?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/app-battery-tools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/app-battery-tools/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/app-battery-tools/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/app-battery-tools?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/app-battery-tools/releases/latest)
![Android 15+](https://img.shields.io/badge/Android-15%2B-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | [简体中文](README.zh-CN.md) | **繁體中文** | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | [Bahasa Indonesia](README.id.md) | [Türkçe](README.tr.md) | [Español](README.es.md)

安裝需要執行 Android 15（API 35）或更新版本的 `arm64-v8a` 裝置。

這是一款用來減少指定應用程式不必要電池與記憶體消耗的 Vector / Xposed 模組。App Battery Tools `v0.9.28` 支援 Android 15 至 17（targetSdk 37）、libxposed API 102 以及完整的 10 種語言在地化。

您可以透過 [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) 或 [GitHub Releases](https://github.com/OneUI-Mods/app-battery-tools/releases/latest) 安裝或更新穩定版。

## 開機後自動啟動

您可以在設定中開啟或關閉裝置開機後的自動啟動功能。未儲存過設定時預設為開啟；先前已儲存的關閉狀態則會保留。自動啟動只會還原已設定的項目，不會覆寫功能總開關、權限或鎖定狀態限制。此開關位於**關於**分頁中。即使關閉，開啟支援的應用程式時仍可隨需取得設定。設定資料會在首次解鎖後進行準備，不會新增常駐服務或定期輪詢。

## 開機後首次解鎖

需要讀取設定或已快取分析結果的 Hook 初始化，會等待裝置開機後的首次使用者解鎖後才執行。之後一般的螢幕鎖定不會重複執行初始化，原有的螢幕關閉省電與安全性行為皆維持不變。解鎖狀態以事件通知方式傳遞，不進行輪詢，亦不新增常駐服務。

## 支援功能（共 43 個應用程式與元件）

| 應用程式或元件 | 可個別切換的處理項目 |
| --- | --- |
| Samsung 顯示調整 | 在相機使用結束後，讓專用的等待執行緒無須依賴垃圾回收（GC）即可進入閒置狀態 |
| 連結至 Windows | 共用信標資料庫、釋放交接失敗後的殘留用戶端、釋放中斷連線後遺留的 Nano 執行緒與 UDP 通訊端、清理未使用的連線候選、封鎖診斷工作、快取雙手機模式狀態與 Samsung MDX 功能檢查結果，並限制外部儲存空間的完整重新掃描 |
| 京急 App（Keikyu App） | 停止行銷 SDK 用於檢查權限變更與重新註冊鬧鐘的兩種定期鬧鐘 |
| Home Assistant | 將背景定位調整為每 5 分鐘一次（最短間隔 1 分鐘）、最小移動距離 50 公尺。由於最多會批次合併 15 分鐘的資料，位置更新可能會出現延遲。區域進出事件、高精確度模式與單次定位請求均保留原有設定 |
| Govee Home | 未連線至 Wi-Fi 時停止 BLE 探索，重新連線後恢復 |
| Sesame（セサミ） | 可分別設定在應用程式未顯示或螢幕關閉時、未連線至 Wi-Fi 時暫停 BLE 掃描。一律停止掃描（預設關閉）在應用程式顯示時也適用。所有視窗隱藏 1.5 秒後釋放 GPU 與字形快取。將裝置設定網頁中高 500px 和 400px 的空白縮小至 16px（預設開啟） |
| Earpiece EQ | 重複使用相同輸出裝置 ID 與驗證用正規表示式的運算結果 |
| ECOVACS HOME | 在 Matter 控制器停止後釋放專用多點傳送鎖，並在再次使用時重新取得 |
| Weathernews | 關閉 WxBeacon2 或變更間隔時，停止舊的定期計時器 |
| SmartThings | 當 mDNS 探索啟動中斷且未能移交給清理程序時，歸還專用鎖 |
| Tapo | 當 Matter 探索同步啟動失敗時，歸還該次呼叫所取得的鎖參考 |
| Simeji | 停用診斷 SDK 每 500 毫秒一次的 ANR 監控註冊，並在隱藏鍵盤後釋放 GPU、字形、離螢幕繪圖緩衝區、未使用的影像快取及閒置原生堆積記憶體（亦相容 Insets 路徑的輸入法切換） |
| Multiple Picture Wallpaper | 所有桌布引擎隱藏滿 4 秒後釋放 GPU 快取與閒置原生堆積；顯示中靜止滿 5 秒時，在不影響目前桌布材質的前提下回收可清除的 GPU 暫存緩衝區與閒置原生堆積 |
| Dynamic Island (mtisland) | 僅於繪製時才載入應用程式圖示、將影像記憶體快取上限限制為 16 MB，並回收閒置時的 GPU 暫存緩衝區 |
| Galaxy Store | 離開畫面後停止首頁橫幅影片並釋放解碼器；重新顯示時透過商店標準播放路徑恢復 |
| LANDrop | 確認所屬 Flutter 引擎已停止後，釋放探索用鎖 |
| Continuity Service | 即使部分停止請求擲出例外狀況，仍繼續執行其餘的 BLE 停止請求 |
| Digi Police | 關閉區域通知時抑制不必要的定位服務啟動，並在服務結束時釋放其註冊的接收器 |
| LINE | 封鎖日誌上傳、使用統計回報，以及免費試用與推薦項目的定期同步。通話與訊息通知鬧鐘、聊天備份、搜尋索引與加密金鑰驗證均不受影響 |
| Otora Monitor | 螢幕關閉時最長重複使用媒體工作階段清單 60 秒、亮屏閒置時 15 秒、播放中 2 秒；收到工作階段變更通知時立即使快取失效 |
| MicroG (Morphe) | 螢幕開啟時將連線檢查（心跳）排程於至少 15 分鐘後、重新連線重試排程於至少 5 分鐘後；螢幕關閉時分別延長至至少 30 分鐘與 15 分鐘，並抑制裝置喚醒。重新連線與通知可能會有所延遲 |
| 安全資料夾 (MicroG) / SystemUI | 安全資料夾的所有視窗隱藏 4 秒後，或螢幕關閉 2.5 秒後，僅強制停止資料夾內的 MicroG (Morphe)。分割畫面或彈出視窗仍可見時不會停止。主要使用者（使用者 0）的 MicroG 不受影響。再次啟動相容的應用程式前，可能收不到通知。 |
| DevCheck / SystemUI | 當使用者 0 的 DevCheck 隱藏並進入快取狀態後，螢幕開啟時等待 15 秒，螢幕關閉時等待 3 秒，再強制停止應用程式。其 Shizuku 輔助程序也會隨之結束。浮動監視器或服務執行時不會停止應用程式。 |
| Threads 與 Instagram | 將診斷資料上傳延後至少 6 小時並封鎖回報工作。在 Instagram 中亦會封鎖 Reels 預先載入與部分定期推播檢查，並將相同背景擷取工作的重新排程限制為每 2 小時最多一次 |
| Samsung Health | 抑制特定報告與自動同步鬧鐘喚醒裝置，並在螢幕關閉時延後至少 4 小時。封鎖日誌處理、飲水建議、首頁報告及飲食／飲水徽章更新。步數計算與健康資料同步工作維持啟用 |
| ChatGPT | 當應用程式所有畫面關閉後，抑制新的定位請求並限制回報處理。遠端工作階段服務維持運作 |
| Speedtest | 取消已排程的背景報告與分析工作、阻擋新增排程，並將相關鬧鐘延後至少 6 小時 |
| Reddit | 減少背景鬧鐘喚醒裝置，並封鎖使用分析、實驗設定同步與部分推薦更新 |
| X (Twitter) | 減少背景喚醒，並封鎖使用日誌上傳、已安裝應用程式檢查與分析資料清理。應用程式隱藏或螢幕關閉時，將相同工作的重新排程限制為每 30 分鐘最多一次 |
| YouTube 與 YouTube (Morphe) | 封鎖診斷資料上傳、背景播放裝置掃描與搜尋建議下載。通知註冊、離線影片與設定同步均不受影響 |
| 背景 GPU 與原生堆積記憶體釋放（Sesame、LINE、Threads、Instagram、Samsung Health、ChatGPT、Speedtest、Reddit、X (Twitter)、YouTube、YouTube (Morphe)、Google、Samsung Capture、設定、MacroDroid、Samsung Email、ECOVACS HOME、SmartThings、Tapo、Home Assistant、Govee Home、Weathernews、Keikyu App） | 所有視窗離開螢幕 1.5 秒後，回收未釋放的 GPU 材質、字形快取、隱藏的繪圖內容與閒置的 Scudo 原生堆積記憶體（Google 亦支援處理隱藏的覆蓋視窗） |
| OneDrive、UgreenConnect、Telegram、Nature Remo、GitHub、Google Photos、Muse | 這 7 個應用程式都使用 Android 框架 API，在所有視窗隱藏 1.5 秒後釋放 GPU 與字形快取。Muse（`com.facebook.aura`）的 FCM 通知不受影響。 |

DevCheck 內含 Pairip。請在 Vector 啟用 `com.android.systemui`，並將 `flar2.devcheck` 排除在作用範圍外。此選項預設開啟，由 UID 重要性或螢幕狀態變化觸發。SystemUI 會在停止前再次確認設定、UID、重要性與可見的工作。強制停止 DevCheck 後，Shizuku 或 Sui 會結束輔助程序 `flar2.devcheck:shzk`。

為避免與 Govee 的啟動保護機制衝突，模組只會在應用程式完成啟動後才開始準備。在此之前已開始的探索將於下一次註冊時生效。

為 Govee 或 Sesame 開啟 Wi-Fi 限制後，僅使用行動網路期間可能無法進行 BLE 裝置偵測、自動解鎖等功能。現有的藍牙連線不會中斷。由應用程式主動取消的探索在重新連線至 Wi-Fi 後也不會自動重啟。

在支援的 Samsung 裝置上，連結至 Windows（Link to Windows）會在同一處理程序內將各項 Samsung MDX 功能的支援狀態重複使用最多 10 分鐘，以減少啟動與重新整理時的重複查詢。此選項預設為開啟，功能可用性變更最長可能需要 10 分鐘才會反映。包含額外參數的請求與開啟更新畫面的指令仍會照常每次執行。

此外，連結至 Windows 亦可將雙手機模式狀態重複使用 60 秒，並將同一處理程序內的外部儲存空間完整掃描限制為每 30 分鐘最多一次。單一檔案、子資料夾或多路徑掃描一律照常執行。使用中的連線、通知同步與檔案傳輸間隔皆不變更。

Earpiece EQ 的音訊處理與存活確認週期不會變更。ECOVACS 的鎖僅於確認其控制器已停止後才會釋放，單純關閉畫面並不會無條件中斷 Matter 連線。

Weathernews 的修正自 Hook 載入後的感測器設定變更開始生效，並非用來回收已遺失參考的舊計時器。在 Simeji 中，受影響的診斷 SDK 將無法建立新的 ANR 報告，但文字輸入、選字轉換、主題與 Android 本身的異常終止處理皆不受影響。

背景 GPU 與原生堆積釋放只會在目標應用程式的所有視窗與可見介面皆已隱藏時執行。背景音訊播放、子母畫面（PiP）、通知與應用程式狀態皆會維持不變。採用 1.5 秒延遲是為了在 Samsung 背景凍結器暫停處理程序之前完成資源回收。

上表中自 LINE 至 YouTube (Morphe) 的 13 個應用程式均使用 Android 標準架構 API，因此不會進行應用程式內部程式碼分析。支援 GPU 釋放的應用程式可將其與省電選項分開切換。

啟用工作封鎖後，模組也會在應用程式啟動時取消已排程的相符工作（包含 WorkManager 工作）。關閉開關無法還原已取消的排程。若更新或同步出現延遲，請停用對應選項並重新啟動該應用程式。

**從 v0.9.18 或更早版本更新的使用者請注意** — 為避免 Pairip / LSPatch 造成啟動時當機，我們已將 KWGT 與 Raincord 移出支援清單。若 Vector 中 App Battery Tools 的作用域仍勾選了其中任一應用程式，請取消勾選。

LANDrop 僅在確認該畫面所擁有的引擎已關閉時才會釋放資源，絕不在背景傳輸或探索期間釋放。Continuity Service 的修正可確保原生的停止請求完整執行完畢。

本模組不保證固定的電池或記憶體節省比例。過往驗證紀錄請參閱 [0.5.0 實作與驗證紀錄（日文）](testing-0.5.0.md)。

## 殭屍程序偵測與工作結束工具

在**殭屍程序**分頁中，您可以隨需掃描重複殘留的 Shizuku / root 輔助服務、父應用程式結束後仍遺留的孤兒輔助服務，以及作業系統的 Defunct（殭屍）程序，並可個別或一次全部結束。

- 僅在開啟或重新整理該分頁時隨需檢查，不進行背景輪詢。
- `system_server`、Shizuku、Sui、Vector 等核心系統常駐程序一律受到保護，避免誤刪。
- 使用此功能需要透過 KernelSU 或相容的 root 管理工具授予 root（`su`）權限。

## Digi Police 設定

防止在**接收區域通知（エリア通知を受信する）**關閉時定位服務依然運作。當區域通知服務結束時，亦會一併釋放該服務所註冊的位置接收器。開啟該設定時，請求間隔、精確度、地圖與來電封鎖功能皆維持原有行為。

## 設定方式

1. 安裝穩定版，並在 Vector 中啟用此模組與您要套用的目標應用程式作用域。
2. 開啟 App Battery Tools 的**狀態**分頁，確認分析已完成。
3. 重新啟動目標應用程式，無須重新啟動系統。

**應用程式**分頁提供總開關與各應用程式專屬開關。連結至 Windows 的 7 個選項、Simeji 的 ANR 監控停用與記憶體釋放，以及 Dynamic Island 的各項設定皆可個別切換。重新啟動目標應用程式後，變更才會生效。模組載入 SystemUI 後，安全資料夾內的 MicroG 設定與 DevCheck 設定都會立即生效。

### 當機保護（CrashGuard）

若目標應用程式在啟動後不久連續發生當機，CrashGuard（`AppCrashGuard`）會自動在受影響的處理程序中阻擋 Hook 註冊。您可以在**狀態**分頁查看 Hook 遭到阻擋的應用程式清單。

排除原因後，請在**狀態**分頁點選**重設 CrashGuard & 分析快取**，以清除所有目標應用程式的保護狀態與模組內的 Hook 探索快取，並重新開始探索。各目標應用程式內的呼叫端快取會予以保留。待分析完成後，請重新啟動先前遭到阻擋的應用程式。

當模組版本、目標應用程式版本或作業系統組建變更時，CrashGuard 會在下次啟動時自動重設相關的保護狀態。

### 外觀、語言與授權條款

設定畫面採用 Material 3 設計。在支援的裝置上，可在**關於**分頁開啟 **Material You** 開關以啟用搭配桌布色彩的 Dynamic Color，或關閉以改用預設藍色主題，變更會立即套用。不支援的裝置一律使用預設藍色主題。

應用程式介面支援**全部 10 種語言**——繁體中文、簡體中文、日文、英文、韓文、俄文、葡萄牙文（巴西）、印尼文、土耳其文與西班牙文，並支援 Android 13 以上的個別應用程式語言設定（`locales_config.xml`）。

在**關於**分頁開啟**開放原始碼授權**，即可於單一全螢幕清單中檢視應用程式本身及所使用的開放原始碼程式庫。可依名稱、授權條款、ID 或版本搜尋，並點開任一項目複製授權內文。

## 背景運作方式

本模組應用程式本身沒有常駐服務、定期計時器、鬧鐘或排程工作。Hook 於目標應用程式內部執行；初次探索與 Binder 中繼資料擷取執行緒會在工作結束閒置 1 秒後自動關閉；殭屍程序掃描亦僅隨需執行。Android 可能會將處理程序保留在快取中，但模組不會執行定期監控。

DexKit 針對各目標應用程式的 Hook 探索結果（包含未找到相符項目的結果）只會儲存在本模組的私人資料中。首次使用時會執行探索，並於模組、目標應用程式或系統更新、探索規則變更或手動重設後重新探索。若探索中斷，連同初次在內最多會嘗試 3 次。

對於需要呼叫端分析的應用程式，模組會在目標應用程式內檢查哪些方法呼叫了受 Hook 的方法，以防止編譯器最佳化繞過 Hook。結果會儲存於目標應用程式的程式碼快取中，僅於無法重複使用時才在獨立執行緒中掃描。一般 Hook 回呼執行期間絕不掃描 DEX 檔案。

## 相容性與限制

為了縮小 APK 檔案大小，正式發佈版本採用 R8 程式碼壓縮與資源縮減，僅支援 `arm64-v8a` ABI，並僅封裝支援的 10 種語言地區設定（`en`、`ja`、`ko`、`zh-CN`、`zh-TW`、`ru`、`pt-BR`、`id`、`tr`、`es`）。

Digi Police 的路徑已於 3.7.0 版本完成驗證。Java 服務與位置註冊／解除目標均由 DexKit 驗證其型別、語意與唯一性。由於設定介面是以 Dart 實作，因此僅於經驗證的 AOT 版本啟用關閉狀態判斷；若設定模型有所變動，將會略過啟動抑制並於狀態畫面說明，絕不使用過期的設定值阻擋必要通知。

電池續航的改善幅度取決於原本發生不必要定位的時間長度，不保證一致的節省百分比。

原始碼公開於 [OneUI-Mods/app-battery-tools](https://github.com/OneUI-Mods/app-battery-tools)。

開發者資訊：[開發說明（日文）](development.md)、[發佈流程（日文）](releasing.md)、[調查總覽](investigation/README.en.md)。

[Build environment / 建置環境](build-environment.md)

## 支持開發

如果這個專案對你有幫助，歡迎透過 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的開發工作。

[![支持開發](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
