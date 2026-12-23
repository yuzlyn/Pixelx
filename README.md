<div align="center">
  <img src="assets/icon.png" width="112" height="112" alt="Pixelx">
  <h1>Pixelx</h1>
  <p>在同一個 Android 播放器裡，聽本機音樂、搜尋線上曲庫，管理自己的 LX 音源。</p>
  <p><a href="https://github.com/yuzlyn/Pixelx/releases/latest"><strong>下載最新版本</strong></a> · <a href="CHANGELOG.md">版本紀錄</a> · <a href="PRIVACY.md">隱私說明</a> · <a href="LICENSE">GPLv3</a></p>
</div>

## 下載與安裝

Pixelx 需要 **Android 11 或以上版本**。大多數手機請選第一個 APK，兩個版本只需安裝其中一個。

| 裝置架構 | v0.8.0 安裝檔 |
| --- | --- |
| 64 位元 ARM，適合大多數手機 | [下載 arm64-v8a](https://github.com/yuzlyn/Pixelx/releases/download/v0.8.0/Pixelx-0.8.0-1000000-arm64-v8a.apk) |
| 32 位元 ARM 系統 | [下載 armeabi-v7a](https://github.com/yuzlyn/Pixelx/releases/download/v0.8.0/Pixelx-0.8.0-1000000-armeabi-v7a.apk) |

下載後開啟 APK，依照 Android 提示安裝。你可以用 [SHA256SUMS.txt](https://github.com/yuzlyn/Pixelx/releases/download/v0.8.0/SHA256SUMS.txt) 核對檔案。

正式版 `com.yuzlyn.pixelx` 可與 PixelPlayer、測試版 `com.yuzlyn.pixelx.debug` 並存。它們各自保存設定、播放清單和音源。從測試版轉到正式版時，請重新匯入音源，確認所需資料都已保留再移除舊版。

## 開始使用

- **本機播放**　授予音樂存取權限後即可瀏覽專輯、藝人和播放清單。本機播放無須設定 LX 音源。
- **播放控制**　從迷你播放器展開播放畫面，查看佇列、歌詞或調整等化器。首頁側欄已移除，聆聽統計與音訊書籤移到「設定」。
- **線上搜尋**　啟用相容音源後，可在搜尋頁選擇網易雲音樂、酷我音樂、酷狗音樂、QQ 音樂或咪咕音樂。實際顯示的平台由音源決定。

### 匯入音源與切換音質

1. 開啟「設定 → 自訂音源」，選擇「從檔案匯入」或「從網址匯入」。請使用 LX Music 的 `.js` 檔案，或直接回傳腳本內容的網址。每個腳本上限為 2 MiB。
2. 點選音源名稱。看到「已啟用」後，就能在「播放與下載音質」選擇音質。播放時如果該曲目沒有指定音質，會選用其他可播放的音質。
3. 到「搜尋」輸入歌名或歌手，再選擇線上平台。點選歌曲時，播放器會向音源請求播放網址。若取不到連結，預設會以歌名和歌手搜尋同一音源支援的其他平台，比對歌手、歌名與時長。可在「自訂音源」關閉「自動切換平台」。
4. 可以保存多個音源，同時啟用一個。點選另一個音源即可切換，初始化失敗會保留原音源。再點一次已啟用的音源即可停用。若要移除，點選垃圾桶並確認。

> **安全提醒**　Pixelx 不附第三方播放音源。腳本可發出網路請求並取得你播放的線上歌曲資訊。請只啟用信任且有權使用的腳本，優先使用 HTTPS。收到腳本更新提示時，請先確認連結來源再匯入。

### 下載線上歌曲（main 分支，尚未包含在 v0.8.0 發行版）

在搜尋結果點歌曲右側的 **⋮ → 下載**。下載開始時會向目前啟用的音源請求設定的音質，自動切換平台時也會保留要求的音質。實際音訊規格取決於腳本與平台回傳的檔案。打開同一個選單就能查看進度、重試或移除下載。請只下載你有權保存的歌曲。

LX 下載預設存入手機的 **Music/Pixelx**，完成後立即掃描並更新本機音樂庫。舊版已完成的 LX 私有下載會在啟動時移入本機目錄。請在 **設定 → 下載 → 音源下載目錄** 選擇其他本機資料夾。更改目錄只套用到之後存入的歌曲。音樂庫會沿用你的資料夾及歌曲長度篩選設定。

下載時會盡量將歌名、歌手、專輯、曲序、年份、封面及歌詞寫進音樂檔，保留原有標籤。歌詞優先使用原平台提供的時間軸。若已在「設定 → 音樂庫管理」開啟「來自 LRCLIB 的線上歌詞」，找不到時也會嘗試比對 LRCLIB。平台未提供的資料可能留空，封面或歌詞取得失敗不會中斷下載。

從播放佇列再次播放會優先讀取本機檔案。移除下載會一併移除這個檔案。如需保留獨立副本，可另設「額外匯出資料夾」。

### 為什麼能搜到歌曲，卻無法播放？

搜尋由內建的 LX-N 曲庫模組處理，播放網址由你啟用的音源提供。歌曲能否播放取決於腳本、平台、所在地及歌曲授權。佇列會保存歌曲資料，線上播放時重新解析網址，避免沿用過期連結。

Pixelx 支援 LX 的 `inited`、`request` 和 `musicUrl` 介面，以及 `wy`、`kw`、`kg`、`tx`、`mg` 五個曲庫的搜尋與分頁。此版本尚未接入 LX 帳號同步、腳本歌詞或腳本封面。

## 建置與測試

<details>
<summary>開發環境、單元測試與裝置測試</summary>

使用 JDK 21、Android SDK 37 與專案內的 Gradle Wrapper。設定 `ANDROID_HOME` 或在 `local.properties` 指定 `sdk.dir`。

```sh
./gradlew :app:assembleDebug -Ppixelplayer.enableAbiSplits=false
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest -Ppixelplayer.enableAbiSplits=false \
  -Pandroid.testInstrumentationRunnerArguments.class=com.lostf1sh.pixelplayeross.data.lx.LxSessionTest
```

通用測試版位於 `app/build/outputs/apk/debug/app-debug.apk`，套件名稱為 `com.yuzlyn.pixelx.debug`。最後一項測試需連接 Android 裝置或模擬器。

</details>

<details>
<summary>在手機上測試動畫效能</summary>

比較動畫時，請用與正式版相同的 R8 最佳化和 Baseline Profile。下列命令產生可覆蓋本機 Debug 版的 APK，需使用相同的 Debug 金鑰。

```sh
./gradlew :app:assembleRelease -Ppixelx.localPerformanceBuild=true -Ppixelplayer.enableAbiSplits=false
adb install -r app/build/outputs/apk/release/app-release.apk
```

這個選項只供本機測試。套件名稱仍為 `com.yuzlyn.pixelx.debug`，應用程式顯示為「Pixelx」，無法附加除錯器。發佈時請省略 `-Ppixelx.localPerformanceBuild=true` 並重新建置，以使用正式套件名稱和簽章設定。

測試時先在首頁展開、收起播放器一次。執行 `adb shell dumpsys gfxinfo com.yuzlyn.pixelx.debug reset`，重複同一動作 8 輪，再執行 `adb shell dumpsys gfxinfo com.yuzlyn.pixelx.debug framestats`。分別記錄 `Janky frames` 和 `95th percentile`，並固定手機、歌曲與播放狀態。比較分頁切換或拖曳時，請為每一組動作重新計數。

</details>

<details>
<summary>建置自行簽署的正式版</summary>

使用 JDK 21 和 Android SDK 37。在專案根目錄的 `keystore.properties` 設定 `storeFile`、`storePassword`、`keyAlias` 和 `keyPassword`。請將金鑰存放在版本庫外，妥善備份金鑰與密碼，並在後續更新沿用相同的簽章。

```sh
./gradlew :app:assembleRelease -Ppixelplayer.enableAbiSplits=true
```

兩個 ARM 安裝檔位於 `app/build/outputs/apk/release/`。可用 Android SDK Build Tools 的 `apksigner verify --verbose --print-certs` 加上 APK 路徑檢查簽章。自行簽署的版本需使用相同金鑰才能覆蓋更新。

</details>

## 維護者與授權

Pixelx 由 [@yuzlyn](https://github.com/yuzlyn) 維護。請到 [GitHub Issues](https://github.com/yuzlyn/Pixelx/issues) 回報問題，避免附上音源腳本、私人網址或帳號資料。

- [PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer/tree/f10cd4a4ab91ed03c813fbda1d0b85237e5652d3) 提供 Android 專案、介面和播放功能。保留[上游說明](README-PixelPlayer.md)供查閱原版功能。
- [LX-N Music](https://github.com/souvenp/lx-netease-music-mobile/tree/2048457635a57a5ec1bf437bff827859c9ebef3c) 提供 QuickJS 橋接、預載腳本與曲庫模組。Pixelx 使用 Kotlin 協程、OkHttp 和 DataStore 連接 Android 與這些模組，無須另裝 React Native。
- Pixelx 使用 [GPLv3](LICENSE)。LX-N Music 的沿用部分保留 [Apache 2.0](LICENSE-LX-N) 授權。詳見[第三方聲明](THIRD_PARTY_NOTICES.md)。
