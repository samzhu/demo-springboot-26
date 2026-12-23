# Spring Boot 示範專案

同事取得乾淨的專案副本後，應能用內建的 Gradle Wrapper 編譯並跑完所有測試。保持範例簡單，避免依賴個人電腦上的設定或服務。

## 開發環境

- 依 [build.gradle](build.gradle) 使用 JDK 25，讓 `JAVA_HOME` 和 `PATH` 指向同一套 JDK。無須另裝 Gradle。
- 未指定 profile 時，應用程式預設使用 `dev,local`。`bootRun` 可透過 Docker Compose 啟動開發用的 PostgreSQL 和 Redis。
- Gradle 的 `test` 任務指定 `test,local`。[測試設定](config/application-test.yaml) 會關閉 Spring Boot 的 Docker Compose 整合，由 [Testcontainers](src/test/java/com/example/demo/TestcontainersConfiguration.java) 啟動 PostgreSQL 和 Redis。無須先執行 `docker compose up`。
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
- [助理測試](src/test/java/com/example/demo/AssistantTests.java) 用 `@MockitoBean` 替換 Spring AI 的 `ChatModel`，不啟動 Ollama 或下載模型。天氣測試使用模擬回應，不連線到 Open-Meteo。這些測試未涵蓋真實模型推論或外部氣象服務的可用性。

若無法使用 Docker，先用 `./gradlew --no-daemon testClasses` 確認編譯，再換到可用 Docker 的環境跑完整測試。回報實際執行的指令、結果或阻礙。不得停用或跳過測試，也不得將僅編譯成功當成驗收通過。

## 變更範圍

保留他人未提交的變更，不提交憑證、`build/` 或 `.gradle/`。未經明確授權，不改寫 Git 歷史、強制推送或發布。
