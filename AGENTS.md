# Spring Boot 示範專案

同事取得乾淨的專案副本後，應能用內建的 Gradle Wrapper 編譯並跑完所有測試。保持範例簡單，避免依賴個人電腦上的設定或服務。

## 維護教學範例

依 [README 的學習與延伸](README.md#學習與延伸)檢查變更，讓第一次取得專案的開發者能獨立完成示範。

- **可學習**。提供可操作的例子、可觀察的結果與原始碼入口，分清楚協定規範和專案選擇。
- **可執行**。保留免模型的快速啟動路徑，選用服務的準備步驟放在後面。
- **可測試**。從使用者能觀察到的行為驗收，分別記錄真實服務、模擬回應與未驗項目。
- **可延伸**。先在負責該行為的功能目錄修改。只有出現實際共用需求時才抽出共用程式。

頁面插畫與圖示使用原創素材。延伸現有場景時直接繪製 SVG，需要點陣插畫時可用 `$imagegen` 從文字描述生成。外部圖片只供研究，不複製、描摹或直接連結為頁面素材。教學截圖請從本專案實際操作擷取，避免露出金鑰或私人資料。

## 修改前先查證

做技術決定前先查資料，不以記憶、舊範例、搜尋摘要或未查證的預設值代替依據。

1. 先讀 [專案設計取捨](README.md#專案設計取捨)、相關程式、測試、[Gradle Wrapper](gradle/wrapper/gradle-wrapper.properties) 和 [建置設定](build.gradle)。用 [研究筆記中的 Gradle 指令](docs/crud-research.md#檢視實際解析依賴)查看解析版本，必要時用 `dependencyInsight` 查單一依賴。
2. 先上網查符合解析版本的官方文件、發行說明、遷移指南和範例，再比對目前最新穩定版的差異。以官方版本文件和程式碼為準，不只看搜尋結果摘要。
3. 行為不明時查同版本的原始碼或 Javadoc。要判斷設定是否必要，用同一案例一次只改一項，對照修改前後的結果。例如驗證 SSE 時，要看工作完成前能否收到 `RUN_STARTED`。缺少實證時保留現況，不預先新增抽象層。
4. 清楚區分文件承諾與本專案選擇，標出尚未驗證的部分。把日期、適用版本、官方連結、決定與理由、執行指令、實際結果和限制記在相關研究文件，例如 [CRUD 與技術選擇](docs/crud-research.md)或[助理整合說明](docs/assistant.md)。不要盲目升級依賴。

新增整合測試時，沿用 [DemoApplicationTests](src/test/java/com/example/demo/DemoApplicationTests.java) 的 Spring 測試註解直接宣告設定，不建立自訂測試註解或基底類別來重用設定。相同註解設定讓同一測試 JVM 重用一個上下文和一組 PostgreSQL、Redis 容器，而且設定直接可讀。對透過 HTTP 寫入資料的測試，請像 [TodoApiTests](src/test/java/com/example/demo/TodoApiTests.java) 一樣在 `@AfterEach` 清理資料，避免測試順序影響結果。

程式識別字用英文，開發文件、Javadoc、註解和應用程式日誌用繁體中文，保留協定與 API 原名。

## 開發環境

- 依 [build.gradle](build.gradle) 使用 JDK 25，讓 `JAVA_HOME` 和 `PATH` 指向同一套 JDK。無須另裝 Gradle。
- 本機以 Gradle `bootRun` 在主機 JVM 執行應用程式。`compose.yaml` 只管理 PostgreSQL、Redis 和 Ollama，不要把應用程式加入 Compose。啟動開發環境不需要先建置 JAR 或映像。
- `application.yaml` 不設定預設 profile。啟動時由指令傳入。Gradle 的 `developmentOnly` 依賴提供 Compose 整合。`dev` 匯入可選 secrets、初始化 PostgreSQL 表格並開啟專案 DEBUG 日誌。
- 只使用模擬建議時執行 `./gradlew --no-daemon bootRun --args='--spring.profiles.active=dev,mock,local'`。Compose 仍啟動 PostgreSQL 與 Redis，天氣查詢仍連 Open-Meteo。`mock` 只將任務建議改為有標示的模擬回覆，`local` 保留給本機覆寫。開發用 `mock` 與測試用 `@MockitoBean` 分開。
- 使用預設 Ollama 模型時，首次手動執行 `./scripts/pull-ollama-model.sh` 下載 `TwinkleAI/gemma-3-4B-T1-it`，接著執行 `./gradlew --no-daemon bootRun --args='--spring.profiles.active=dev,local'`。腳本只停止自己啟動的 Ollama。模型存於 `ollama-models` 具名資料卷，自訂模型時讓腳本和應用程式共用 `SPRING_AI_OLLAMA_CHAT_MODEL`。
- 更換預設模型時，同步修改 [下載腳本](scripts/pull-ollama-model.sh) 的 `default_model` 和 [application.yaml](src/main/resources/application.yaml) 的 `spring.ai.ollama.chat.model`。用 `--help` 檢查腳本提示，並依[模型研究筆記](docs/crud-research.md#ollama-模型與實際檢查)核對 Ollama 標籤、模型能力與授權。調校 CPU 推論時，先比較模型首次載入和後續請求的耗時，區分輸入長度、生成上限和逾時設定。
- 啟動時的 Spring profiles 決定是否模擬。`dev,mock,local` 隱藏模型設定。`dev,local` 由使用者每次選一家供應商與一個模型。使用雲端模型時可以略過模型下載。保持 [Spring AI 手動設定](docs/assistant.md#每次任務選一家-ai-供應商)，每次用選定的 `ChatModel` 建立 `ChatClient`，共用提示與串流處理，失敗時不轉送給其他供應商。
- 首頁只從 `/api/agent/models` 讀取選項。按「查詢模型」才由後端對允許的 Ollama 位址送出 `GET /api/tags`。Compose 以 `127.0.0.1:11434` 發布 Ollama，透過 `OLLAMA_PORT` 同步調整主機埠與預設 URL。每次變更要核對可用、未安裝與自行輸入三種選項。
- 三家雲端各用獨立的密碼欄位，金鑰只隨當次請求的 `X-API-Key` 標頭傳送。禁止保存在設定、瀏覽器儲存區、資料庫、日誌或 AG-UI 事件。真實雲端測試會傳出任務內容並可能產生費用。天氣、模擬、Ollama 不使用雲端金鑰。
- [開發設定](config/application-dev.yaml) 只在未啟用 `mock` 時選用 Compose 的 `ollama` profile。切換前先正常停止原本的 `bootRun`，啟動後以 `docker compose --profile ollama ps --status running --services` 核對實際服務。
- Gradle 的 `test` 任務指定 `test,local`。[測試設定](config/application-test.yaml) 會關閉 Spring Boot 的 Docker Compose 整合，由 [Testcontainers](src/test/java/com/example/demo/TestcontainersConfiguration.java) 啟動 PostgreSQL 和 Redis。無須先執行 `docker compose up`。`bootRun` 用於本機開發，`test` 用於驗收，`bootBuildImage` 是獨立的選用映像建置工作。
- 執行環境必須能存取 Docker daemon、啟動容器並連到映射的連接埠。首次執行需能下載 Gradle 發行檔、從 Gradle Plugin Portal 和 Maven Central 取得套件，並從 Docker Hub 拉取測試映像檔。

<a id="verification"></a>

## 編譯與驗收

在專案根目錄執行以下指令。`test` 會一併編譯主程式和測試。

```sh
java -version
javac -version
docker info
./gradlew --no-daemon clean test
grep '<testsuite ' build/test-results/test/TEST-*.xml
grep 'contextLoads' build/test-results/test/TEST-*.xml
```

確認 Gradle 顯示 `BUILD SUCCESSFUL`。用瀏覽器開啟 `build/reports/tests/test/index.html`，核對 XML 中各測試套件的 `tests` 數量與報告總數，確認 `contextLoads()` 確實執行，且 `skipped`、`failures`、`errors` 都是 0。

- `contextLoads()` 只確認 Spring 應用程式能載入。Todo 測試透過 HTTP 驗證 CRUD 和 PostgreSQL 的實際資料變化，Redis 測試則檢查 PING 是否收到 PONG。
- [助理測試](src/test/java/com/example/demo/AssistantTests.java) 用 `@MockitoBean` 替換 `ChatModelFactory`，以 mock `ChatModel` 驗證真實 `ChatClient`。模型清單測試使用本機 HTTP 測試伺服器，不啟動 Ollama 或下載模型。[模擬模式測試](src/test/java/com/example/demo/assistant/MockAssistantTests.java) 直接驗證串流，不另起 Spring 上下文。天氣測試使用模擬回應，不連線到 Open-Meteo。這些測試未涵蓋真實模型推論或外部氣象服務的可用性。

若無法使用 Docker，先用 `./gradlew --no-daemon testClasses` 確認編譯，再換到可用 Docker 的環境跑完整測試。回報實際執行的指令、結果或阻礙。不得停用或跳過測試，也不得將僅編譯成功當成驗收通過。

## 變更範圍

[`frontend/`](frontend/README.md) 僅供維護第三方套件。日常開發、`bootRun` 和 `test` 無須執行 npm 或重建 `vendor.js`。修改頁面時直接編輯 [靜態資源](src/main/resources/static/)。

保留他人未提交的變更，不提交憑證、`build/` 或 `.gradle/`。未經明確授權，不改寫 Git 歷史、強制推送或發布。
