<div align="center">

# P.U.L.S.E.

### 負載與系統效能調校工具（Performance Utility for Load and System Efficiency）

*免 Root 的掌機效能調校工具 — 賦予您的掌機一顆智慧大腦。*

**繁體中文** | [English](README.md)

![GitHub Downloads (all assets, all releases)](https://img.shields.io/github/downloads/keiretrogaming/pulse/total)
![GitHub Release](https://img.shields.io/github/v/release/keiretrogaming/pulse)
![Android](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)
![No root required](https://img.shields.io/badge/root-not%20required-brightgreen)
![License](https://img.shields.io/badge/license-GPL%20v2.0-blue)

<img src="docs/screenshots/hero.png" alt="PULSE 主畫面" width="720">

</div>

---

## 什麼是 PULSE？

掌機玩家總是希望同時兼顧兩件看似互相矛盾的事：**穩定流暢的幀率**，以及**持久的電池續航（還有不再狂嘯的風扇）**。原廠韌體通常只提供幾個粗略的「效能模式」就打發了事；我們需要的是能調整每一個細節的旋鈕——而且還要足夠聰明，能針對每款遊戲即時自動調整。

這就是 **PULSE** 誕生的原因。

它是一款分叢集 CPU/GPU 調校工具，內建閉迴路 **AutoTDP** 控制器（以最低功耗維持目標幀率）、閉迴路**自訂風扇**控制器、遊戲內**懸浮視窗**與**快捷列**、可讀取本機真實硬體健康度與規格的**裝置頁面**，以及搖桿 **RGB** 燈效控制——而且這一切都**不需要 Magisk，也不需要使用者授予 Root 權限**。它透過裝置內建的 `PServer` 系統服務寫入受保護的 sysfs 節點，採用與 ClusterTune 相同的免 Root 技術（請參閱[授權與致謝](#授權與致謝)）。

只要您的裝置內建該服務，PULSE 即可隨裝即用；若不支援，PULSE 會直接顯示裝置不相容，絕不會要求您進行 Root。

## 支援裝置

| 裝置 | 處理器 (SoC) | `ro.soc.model` | GPU | Android |
| --- | --- | --- | --- | --- |
| **AYN Odin 3** / **Odin 3 Portal** | Qualcomm Dragonwing Q8 | `CQ8725S` | Adreno 830 | 15 |
| **AYN Thor** (Base / Pro / Max) | Snapdragon 8 Gen 2 | `QCS8550` | Adreno 740 | 13 |
| **Retroid Pocket Nova** / **Pocket 6** | Snapdragon 8 Gen 2 | `QCS8550` | Adreno 740 | 13 |
| **AYANEO Pocket FIT Elite** *（實驗性）* | Snapdragon 8 Elite | `SM8750P` | Adreno 830 | 16 |

> PULSE 會在執行時即時從 sysfs 讀取裝置的 CPU 叢集、各核心頻率範圍與 GPU 功耗檔位，因此能自動適配硬體所提供的參數。其他具備 `PServerBinder` 服務的 AYN 與 Retroid 掌機也可能可以運作，但上述機型是經過實際調校與測試的清單。Pocket 6 曾於 2.0 早期版本測試；AYANEO 則使用 AYANEO 自家的輔助程式取代 PServer，目前仍屬實驗性質。

> [!WARNING]
> **PULSE 會變更 CPU 與 GPU 的頻率上限。** 這會影響系統穩定性、發熱量、電池續航與效能，**並不保證對您的硬體絕對安全**。請在充分了解頻率限制的作用並願意承擔風險的情況下使用。裝置核心（Kernel）的溫控限制始終擁有最高優先權，但調整旋鈕的人仍然是您自己。

---

## 功能特色

### AutoTDP — 智慧核心

這是 2.0 最大的亮點。**AutoTDP 是一個閉迴路控制器，能即時自動調整 CPU 與 GPU 時脈，在盡可能最低的功耗下維持目標 FPS。** 只要開啟並設定目標（例如 60），剩下的交給它——畫面流暢時自動壓低時脈省電，場景變重時瞬間拉回效能，並持續學習每款遊戲的效能底線。

它以**延遲幀（late frames）**而非單純平均幀率作為判斷依據，能記住每款遊戲的需求（DroidDeck 中的 PC 遊戲也會逐一記憶），並在裝置過熱觸發 Android 降頻前提前收斂。目標幀率會對應您螢幕實際能維持的更新率（例如 120 Hz 螢幕可選 30、40、60 與 120）。

內建三種效率與流暢度策略，可全域設定或依遊戲個別指定：

| 模式 | 優先考量 | 在 Odin 3 上的持續功耗上限約為… |
| --- | --- | --- |
| **節能（Efficient）** | 最低功耗、最安靜、最涼爽 | ~11 W |
| **平衡（Balanced）** | 兼顧省電與穩定 | ~12.5 W |
| **流暢（Smooth）** | 優先確保幀率，維持較高時脈 | ~14 W |

這裡的瓦數是**持續功耗的上限，而非目標值**。AutoTDP 會用維持目標幀率所需的最低功耗來運作，因此輕負載遊戲的實際功耗會遠低於此上限。若某個場景在該上限內無法維持目標幀率，會優先確保畫面流暢，並在懸浮視窗提示功耗已超出上限。

#### 實測效果如何？

同一台 Odin 3、同一段遊玩過程，在《Queen's Domain》最重度的場景中每 90 秒輪流切換 AutoTDP 與原廠模式：

<div align="center"><img src="docs/screenshots/result-power.jpg" alt="AutoTDP 與原廠模式輪流實測：同樣 60 fps 下，11.97 W 對比 17.93 W" width="760"></div>

同樣維持 60 fps，**功耗降低 33%**，峰值溫度降低 7 °C，延遲幀表現幾乎一致。越重度的遊戲省電空間越大；在輕量遊戲中差異則在測試誤差範圍內：

<div align="center"><img src="docs/screenshots/result-games.jpg" alt="各遊戲功耗對比：Coffee Talk Tokyo 原廠 3.46 W / AutoTDP 3.28 W；Queen's Domain 原廠 17.93 W / AutoTDP 11.97 W" width="760"></div>

<sub>測試條件：Odin 3、節能模式、雙方皆鎖定 60 fps，功耗為含風扇之整機功耗。《Queen's Domain》：2026/11/24 測，55% 解析度縮放，5 組 90 秒輪替，雙方皆由 PULSE 控制風扇（AutoTDP 約 45%，原廠多數時間達 100%）。《Coffee Talk Tokyo》：2026/11/28 測，4 組 75 秒輪替，雙方皆使用 AYN 智慧風扇。實際表現會依裝置與遊戲而異。</sub>

<details>
<summary><b>指南：發揮 AutoTDP 的最大效益</b></summary>

<br>

<div align="center"><img src="docs/screenshots/autotdp.png" alt="AutoTDP 面板" width="640"></div>

- **開啟、選擇目標 FPS、開始遊玩。** 即使不進行個別遊戲設定，AutoTDP 也會成為所有前景遊戲的預設模式。
- **依當下需求挑選策略：** 長時間續航與模擬器選**節能**，想在重度遊戲榨乾每一幀選**流暢**，不確定時選**平衡**。
- **個別遊戲設定優先。** 為特定遊戲設定專屬模式或目標幀率，PULSE 會自動記住。
- **合理期待：** 小型掌機面對真正極限的 AAA 大作仍受限於物理定律——若單一 CPU 核心已經滿載且無法再拉高時脈，任何調校工具都無法憑空變出 60 fps。AutoTDP 能做到的是以更涼爽、省電的方式維持可達成的最佳幀率，避免高溫狂轉，並在偵測到目標無法達成時停止無謂的耗電。
- **風扇：** AutoTDP 會沿用您在調校頁面選定的風扇模式（靜音、智慧、運動或自訂）。

</details>

### 自訂風扇（閉迴路控制）

PULSE 可透過單一**「維持目標溫度」**開關，以兩種方式直接控制風扇：

- **維持目標溫度** — 透過 PI 控制器將晶片維持在您指定的溫度，只使用必要的最低轉速。涼爽時安靜無聲，需要時才拉高轉速。
- **手動曲線** — 類似 EVGA 的溫度與風扇轉速百分比曲線，支援拖曳節點、曲線偏移滑桿（更靜 ↔ 更涼），以及自動校正功能來學習風扇的真實轉速範圍。

此控制在 Android 系統介面、遊戲中以及 AutoTDP 運作期間皆會持續生效，不會在您切換出遊戲的瞬間突然恢復成吵雜的原廠風扇曲線。

<details>
<summary><b>指南：風扇調校建議</b></summary>

<br>

<div align="center"><img src="docs/screenshots/fan.png" alt="自訂風扇面板" width="640"></div>

- **多數玩家只需使用「維持目標溫度」。** 設定目標（例如 78–80 °C）即可放心遊玩——PI 控制器會用最小的風扇轉速幫您守住溫度。
- **將風扇目標溫度設在或略高於 AutoTDP 模式的舒適點。** 當 AutoTDP 透過降頻已經能控制溫度時，稍高的風扇目標可讓風扇保持怠速，達到最安靜的組合。
- **偏好手動曲線？** 關閉「維持目標溫度」，直接拖曳節點，並使用「曲線偏移」整體微調而無須重繪。建議先執行一次**自動校正**，讓曲線對應您風扇的真實工作週期範圍。
- **物理限制：** 在極重負載下，晶片即使風扇全速 100% 仍可能達到 88–94 °C。沒有任何曲線能讓真正高溫的晶片安靜下來，但好的曲線能讓它在其他所有時刻保持安靜。

</details>

### 手動控制 — 時脈、效能等級與功耗目標

當您想要親自掌控一切時：

- **分叢集 CPU 上限** — 每個 cpufreq 策略都有獨立滑桿，精準對應裝置支援的真實頻率檔位。
- **GPU 上限** — 透過 Adreno 功耗等級索引（power-level index）設定（GPU 調速器真正遵循的控制項）。
- **CPU 與 GPU 下限** — 將時脈維持在最大值的指定百分比以上，換取更穩定的幀生成時間。
- **限制超大核超頻峰值** — 僅壓低超大核的最高加速檔位，在不影響其他核心的情況下有效降溫。
- **四種效能等級** — 全速、平衡、省電與自訂。由於 Snapdragon 沒有可程式化的瓦數上限，每個等級都是由 CPU + GPU 上限組成、貼合各裝置真實 OPP 的功耗包絡。
- **功耗目標（Power Target）** — 類似 TDP 的單一主滑桿，同步縮放所有 CPU 叢集與 GPU 上限（亦支援僅限 CPU 模式）。
- **顯示設定** — 解析度縮放（降低渲染解析度以釋放 GPU 餘裕，完全可還原）與螢幕更新率切換。

### 遊戲內懸浮視窗

即時顯示 **FPS**（平均、低幀與趨勢圖）、CPU/GPU 時脈、負載與溫度、RAM、即時功耗與預估剩餘電池續航，浮動顯示於任何遊戲上方。提供三種版面（精簡、詳細、完整），各自獨立調整大小，並支援依遊戲個別設定：永遠顯示、永遠隱藏，或僅在有設定檔的遊戲中顯示。

<div align="center"><img src="docs/screenshots/overlay.png" alt="懸浮視窗三種版面" width="640"></div>

### 快捷列（Quick Access bar）

預設關閉，但非常建議開啟：從螢幕右側邊緣滑出、或透過手把快捷鍵與邊緣滑塊開啟的面板，無需離開遊戲即可即時調整效能模式、目標幀率、策略、風扇、燈效、懸浮視窗、亮度與音量。支援切換僅套用於「個別遊戲」或「全域」。

<div align="center"><img src="docs/screenshots/quickaccess.png" alt="快捷列" width="640"></div>

### 裝置頁面（Under the Hood）

讀取您手中這台裝置的真實狀態：電池健康度與充電循環次數、儲存空間磨耗、充電器實際輸入功率、螢幕資訊與散熱狀態。背後的**詳細規格表**會列出晶片、記憶體、儲存與面板資訊，並標示每個數值的讀取來源。一切皆為即時讀取，絕不查表硬寫；若裝置未回報該項目，則顯示為「—」。

<div align="center"><img src="docs/screenshots/device.png" alt="裝置頁面" width="640"></div>

### 搖桿 RGB 燈效

提供三種方式驅動搖桿 LED：**電池電量**、**溫度熱度**（隨晶片溫度變化），或**手動**設定左右搖桿顏色與亮度。關閉則會將燈效交還給系統原本的控制。

### 設定檔與自動化

支援個別遊戲設定檔，開啟遊戲時自動套用，離開後自動恢復。可儲存、匯出並分享自訂時脈設定。亦支援開機自動套用、休眠專用設定檔，以及快速設定資訊磚（可顯示目前模式並開啟模式面板、切換下一個模式或直接開啟應用程式）。

<div align="center"><img src="docs/screenshots/tile.png" alt="快速設定資訊磚面板" width="640"></div>

### 六款主題

**Signal**（預設）、**Crimson**、**Cyberpunk**、**Ronin**、**Ad Astra** 與 **Eclipse** — 全數採用適合 OLED 的深色風格，各自擁有專屬配色、字體、造型與背景。整個應用程式皆完整支援手把操作與 Android 大字體設定。

<div align="center"><img src="docs/screenshots/themes.png" alt="PULSE 六款主題" width="720"></div>

<details>
<summary>各主題外觀簡介</summary>

- **Signal** — 青綠色調的星座遙測星圖風格。
- **Crimson** — 垂死恆星的餘燼：紅巨星夕照下的熔岩行星（靜態背景）。
- **Cyberpunk** — 霓虹洋紅與青藍配色、切角造型與透視網格。
- **Ronin** — 墨黑與緋紅：血月下的孤獨浪人意境。
- **Ad Astra** — 星空之上的光線追蹤黑洞視覺效果。
- **Eclipse** — 遮蔽恆星的環狀行星，專為 OLED 螢幕設計的極致純黑風格（靜態背景）。

</details>

---

## 安裝與首次啟動

1. 從 [Releases](https://github.com/keiretrogaming/pulse/releases) 頁面**下載最新 APK** 並安裝（可能需要允許「安裝未知應用程式」）。
2. 首次啟動時依提示**授予兩項權限**：
   - **使用情況存取權** — 讓 PULSE 能判斷目前前景是哪一款遊戲（用於個別遊戲設定檔與 AutoTDP）。
   - **顯示在其他應用程式上層** — 讓懸浮視窗與快捷列能顯示於遊戲上方。
3. **就這樣 — 永遠不會跳出 Root 權限請求。** 若您的裝置缺少 `PServerBinder` 服務，PULSE 會直接提示裝置不相容。

系統需求：Android 12 以上（`minSdk 31`）。

### 快速上手（前 5 分鐘）

1. 開啟 PULSE — 調校頁面會顯示即時時脈、溫度與功耗。
2. 在模式底下選擇 **AutoTDP**，將目標設為 **60**，策略保持**節能**。
3. （選用）將風扇設為**自訂**，並開啟**維持目標溫度**（約 80 °C）。
4. 啟動遊戲，PULSE 會在背景自動進行調校。
5. 想在重度大作獲得每一幀的極致表現？將該遊戲的策略切換為**流暢**即可。

---

## 設定項目參考

<details>
<summary><b>AutoTDP 設定</b></summary>

- **啟用 AutoTDP** — 開啟閉迴路控制器作為前景遊戲的預設模式。
- **目標幀率** — 要維持的幀率（選項依裝置螢幕而定）。
- **策略** — 節能 / 平衡 / 流暢（如上所述的功耗與反應權衡）。
- **積極休眠核心** — 在不需要超大核的遊戲中將其離線，並在掉幀的瞬間恢復。
- **個別遊戲** — 為特定遊戲指定專屬模式與目標幀率，永遠優先於全域設定。

</details>

<details>
<summary><b>風扇設定</b></summary>

- **風扇模式** — 靜音 / 智慧 / 運動（原廠模式）或 **自訂**（由 PULSE 接手控制）。
- **維持目標溫度** — 開啟 = 透過 PI 控制器維持目標溫度；關閉 = 依循您的自訂曲線。
- **目標溫度** — PI 控制器要維持的溫度。
- **曲線編輯器** — 拖曳節點；「曲線偏移」可整體平移曲線；「自動校正」可學習風扇的真實範圍。
- **反應速度** — 風扇朝目標轉速爬升的靈敏度。

</details>

<details>
<summary><b>手動效能設定</b></summary>

- **效能等級** — 全速、平衡、省電、自訂。
- **功耗目標** — 同步縮放所有叢集與 GPU 的主滑桿（可選僅限 CPU）。
- **分叢集 CPU 上限 / GPU 上限 / 下限 / 超大核峰值限制** — 精細的手動控制。
- **調速器（Governor）** — Performance / Balanced / Power Save。
- **解析度縮放 / 螢幕更新率** — 顯示相關控制。

</details>

<details>
<summary><b>懸浮視窗（OSD）設定</b></summary>

- **啟用懸浮視窗** — 在遊戲上方顯示即時遙測數據（需「顯示在其他應用程式上層」權限）。
- **顯示項目** — 自由勾選要顯示的數據（FPS、時脈、溫度、功耗、剩餘電量時間、遊玩計時器等）。
- 懸浮視窗會在遊戲中顯示，並在 PULSE 本身、主畫面與系統介面中自動隱藏。

</details>

<details>
<summary><b>RGB、設定檔與自動化</b></summary>

- **RGB 模式** — 關閉 / 電池 / 熱度 / 手動自訂左右搖桿顏色與亮度。
- **已儲存設定** — 儲存 / 編輯 / 刪除 / 重新排序 / 匯入 / 匯出。
- **自動化** — 開機自動套用、休眠切換、快速設定資訊磚行為。
- **主題** — Signal / Crimson / Cyberpunk / Ronin / Ad Astra / Eclipse。

</details>

---

## 免 Root 運作原理

這些掌機的原廠韌體都內建了具備特權的系統服務（`PServerBinder`）。PULSE 透過反射（Reflection）取得該服務並以 root 身分執行簡短的 shell 指令來寫入節點——不需要 Magisk、不需授權 Root、也無須解鎖任何東西：

```sh
# CPU 叢集 - 將選定的頻率 (kHz) 寫入 scaling_max_freq
chmod 666 /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq
echo 2745600 > /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq   # kHz
chmod 444 /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq

# GPU - 透過 Adreno power-level index (0 = 最快) 限制，而非直接寫入頻率。
# 必須先將 min_pwrlevel 放寬至最慢檔位，否則核心會把上限彈回。
chmod 666 /sys/class/kgsl/kgsl-3d0/min_pwrlevel
echo 13 > /sys/class/kgsl/kgsl-3d0/min_pwrlevel
chmod 444 /sys/class/kgsl/kgsl-3d0/min_pwrlevel
chmod 666 /sys/class/kgsl/kgsl-3d0/max_pwrlevel
echo 6 > /sys/class/kgsl/kgsl-3d0/max_pwrlevel                # power-level index（此處約 660 MHz）
chmod 444 /sys/class/kgsl/kgsl-3d0/max_pwrlevel
```

若系統中不存在 `PServerBinder`，應用程式會優雅地降級並回報裝置不相容——絕不會要求使用者授予 Root 權限。

> **單位說明：** cpufreq 節點接收的是以 kHz 為單位的頻率；kgsl 上限接收的則是功耗等級索引（`0` = 最快），而非頻率。PULSE 內部統一以 kHz 處理頻率，並在寫入邊界轉換為對應的功耗等級索引。

---

## 常見問題與疑難排解

<details>
<summary><b>PULSE 顯示我的裝置不相容。</b></summary>

這代表您的韌體未開放 PULSE 所需的 `PServerBinder` 服務。在不進行 Root 的前提下沒有替代方案，而 PULSE 也刻意不走 Root 路線。

</details>

<details>
<summary><b>AutoTDP 在重度遊戲中無法維持 60 fps。</b></summary>

若某顆 CPU 核心已經跑滿且晶片已達頻率上限，這屬於硬體物理極限——沒有任何調校工具能再擠出更多幀數。AutoTDP 會偵測到此狀況並停止無意義地拉高功耗，改以更涼爽省電的方式維持可達成的最佳幀率。若您希望以更高的發熱與功耗換取更積極的幀率保護，請嘗試切換至**流暢**模式。

</details>

<details>
<summary><b>高負載遊戲時風扇很大聲。</b></summary>

重度負載下晶片確實會產生高熱，而高熱就需要風量帶走——這是物理定律。建議將**自訂風扇**設為**維持目標溫度**並選擇合理溫度，搭配 AutoTDP 的**節能**策略，即可獲得散熱條件允許下最安靜的體驗。

</details>

<details>
<summary><b>懸浮視窗沒有顯示。</b></summary>

請確認已同時授予**顯示在其他應用程式上層**與**使用情況存取權**，且設定中的懸浮視窗開關已開啟。此外，懸浮視窗在 PULSE 本身、主畫面與 Android 系統介面中會刻意自動隱藏。

</details>

<details>
<summary><b>DroidDeck 中的 PC 遊戲跑超過設定的目標幀率，或出現畫面撕裂。</b></summary>

DroidDeck 0.7.11 會忽略 Android 的個別應用程式幀率上限，因此請直接在遊戲內（或 Steam 設定中）限制與 AutoTDP 相同的目標幀率。若出現畫面撕裂或黑色閃爍線條，請至 Steam 設定 → 顯示 → Session Display 關閉 zero-copy 選項。另外，開啟快速設定資訊磚面板時 DroidDeck 遊戲仍會在背景繼續運行，請在安全畫面時再開啟。

</details>

<details>
<summary><b>我要解除安裝 PULSE。</b></summary>

請先關閉主開關，這會將時脈、風扇、更新率與燈效控制權完整交還給系統。

</details>

<details>
<summary><b>如何回報問題？</b></summary>

請至「設定 → 診斷與關於 → 分享診斷資訊」。當機報告一律會自動保存；若非當機問題，請先開啟「詳細記錄」並重現問題後再分享診斷檔案，並於 GitHub Issue 中附上該檔案。

</details>

---

## 從原始碼建置

```bash
./gradlew testDebugUnitTest assembleDebug
```

Debug APK 會輸出至 `app/build/outputs/apk/debug/`。若存在 `ANDROID_KEYSTORE_*` 環境變數或 `local.properties`，系統會自動套用簽署設定；否則會使用預設的 debug 金鑰。

---

## 開發與 AI 協助聲明

PULSE 在開發過程中大量借助了 AI 程式設計助手（Anthropic Claude）的協助。相當比例的原始碼，以及本 README 與專案文件的大部分內容，皆是在維護者指導與審閱下由 AI 協助撰寫。每一項變更在發布前皆經過建置、單元測試與實機驗證。

此聲明基於透明原則公開——若您正在評估、貢獻或 Fork 本專案，您有權了解它的開發方式。

---

## 授權與致謝

本專案採用 **GNU General Public License v2.0** 授權 — 詳見 [LICENSE](LICENSE)。

PULSE 使用了由 **ClusterTune** 首創的免 Root `PServer` 技術；完整致謝與第三方聲明請見 [NOTICE.md](NOTICE.md)。在任何 Fork 或再散布中請保留此出處聲明（GPL 條款要求）。

---

<div align="center">

*為掌機社群用心打造。如果 PULSE 讓您的掌機更安靜、更涼爽、續航更持久，這就是全部的意義。*

</div>
