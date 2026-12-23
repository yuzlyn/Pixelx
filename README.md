# Pixelx

Pixelx 是 Android 11 以上的音樂播放器。它直接沿用 PixelPlayer 的 Compose 介面、音樂庫、佇列和 Media3 播放引擎，並加入 LX-N Music 的自訂音源功能。應用程式 ID 為 `com.yuzlyn.pixelx`，可和 PixelPlayer 並存。

## 使用自訂音源

1. 在「設定 → 自訂音源」選擇「從檔案匯入」或「從網址匯入」。網址需直接回傳 LX Music 的 `.js` 腳本。每個腳本上限為 2 MiB。
2. 確認來源可信後點選音源名稱。初始化成功才會切換，若失敗會保留上一個可用音源。可保存多個音源，同時啟用一個。
3. 選擇偏好音質。若該歌曲或音源未提供這個音質，會依音源支援的順序選擇可用音質。
4. 在「搜尋」輸入關鍵字，再點選線上平台。點選歌曲後，Pixelx 會向音源請求播放網址。可用平台取決於腳本宣告的能力。
5. 再點一次已啟用的音源即可停用。點選垃圾桶並確認可刪除腳本。若腳本提供更新提示，可自行檢視連結並匯入新版本。

本專案不附第三方播放音源。只啟用信任且有權使用的腳本，優先使用 HTTPS。腳本可以發出網路請求並取得播放歌曲的資訊。詳見 [隱私說明](PRIVACY.md)。

## 相容範圍

- 使用 LX 的 `inited`、`request` 和 `musicUrl` 介面，支援網易雲音樂 `wy`、酷我 `kw`、酷狗 `kg`、QQ 音樂 `tx` 和咪咕 `mg` 的歌曲搜尋與分頁。
- 搜尋由內建的 LX-N 曲庫模組處理，播放時才由選取的音源解析網址。佇列保存歌曲資料，播放時重新解析，以免已過期的連結留在佇列中。
- 能否播放由腳本、平台、所在地及歌曲授權決定。此版本沒有接入 LX 帳號同步、腳本歌詞、腳本封面或 LX 離線下載。

## 建置與測試

使用 JDK 21、Android SDK 37 與專案內的 Gradle Wrapper。設定 `ANDROID_HOME` 或在 `local.properties` 指定 `sdk.dir`。

```sh
./gradlew :app:assembleDebug -Ppixelplayer.enableAbiSplits=false
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest -Ppixelplayer.enableAbiSplits=false \
  -Pandroid.testInstrumentationRunnerArguments.class=com.lostf1sh.pixelplayeross.data.lx.LxSessionTest
```

通用測試版位於 `app/build/outputs/apk/debug/app-debug.apk`，套件名稱為 `com.yuzlyn.pixelx.debug`。最後一項測試需連接 Android 裝置或模擬器。

### 在手機上測試動畫效能

比較動畫時，請用與正式版相同的 R8 最佳化和 Baseline Profile。下列命令產生可覆蓋本機 Debug 版的 APK，需使用相同的 Debug 金鑰。

```sh
./gradlew :app:assembleRelease -Ppixelx.localPerformanceBuild=true -Ppixelplayer.enableAbiSplits=false
adb install -r app/build/outputs/apk/release/app-release.apk
```

這個選項只供本機測試。套件名稱仍為 `com.yuzlyn.pixelx.debug`，應用程式顯示為「Pixelx」，無法附加除錯器。發佈時請省略 `-Ppixelx.localPerformanceBuild=true` 並重新建置，以使用正式套件名稱和簽章設定。

測試時先在首頁展開、收起播放器一次。執行 `adb shell dumpsys gfxinfo com.yuzlyn.pixelx.debug reset`，重複同一動作 8 輪，再執行 `adb shell dumpsys gfxinfo com.yuzlyn.pixelx.debug framestats`。分別記錄 `Janky frames` 和 `95th percentile`，並固定手機、歌曲與播放狀態。比較分頁切換或拖曳時，請為每一組動作重新計數。

## 程式來源與授權

- [PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer/tree/f10cd4a4ab91ed03c813fbda1d0b85237e5652d3) 提供 Android 專案、介面和播放功能。保留[上游說明](README-PixelPlayer.md)供查閱原版功能。
- [LX-N Music](https://github.com/souvenp/lx-netease-music-mobile/tree/2048457635a57a5ec1bf437bff827859c9ebef3c) 提供 QuickJS 橋接、預載腳本與曲庫模組。Pixelx 使用 Kotlin 協程、OkHttp 和 DataStore 連接 Android 與這些模組，無須另裝 React Native。
- Pixelx 使用 [GPLv3](LICENSE)。LX-N Music 的沿用部分保留 [Apache 2.0](LICENSE-LX-N) 授權。詳見[第三方聲明](THIRD_PARTY_NOTICES.md)。
