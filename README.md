# Spring Boot 4 Todo API 與串流助理

這個 Spring Boot 範例以靜態 HTML、Lit 和 AG-UI/A2UI 串流呈現 Todo 建議。首頁會把「準備週會簡報」拆成三個預先寫好的步驟，按「加入待辦」才呼叫 Todo API 寫入 PostgreSQL。此路徑標示為「範例 · 免模型」。天氣只在送出查詢時連 Open-Meteo。本機 Ollama 任務拆解為選用功能。

![Todo 與助理實際畫面，含手動新增的待辦項目](docs/images/todo-assistant.png)

## 先動手試三步

1. 依下方指令啟動並開啟 [http://localhost:8080/](http://localhost:8080/)。
2. 在任一建議卡片按「加入待辦」，確認 Todo 出現在清單中。
3. 展開「AG-UI 事件」查看從 `RUN_STARTED`、文字 delta、A2UI snapshot 到 `RUN_FINISHED` 的事件序列。自訂任務輸入只在「本機 Ollama」模式提供。

## 建置並啟動 Docker image

Spring Boot Gradle Plugin 透過 Cloud Native Buildpacks 建立應用程式 image，不需要專案 Dockerfile 或另外安裝 `pack`。建置端需要 JDK 25、Gradle Wrapper 和 Docker daemon。執行已建好的 image 只需要 Docker 與 Compose。首次建置可能需從 Docker Hub 下載 buildpacks builder/runtime image，並從 Gradle Plugin Portal 和 Maven Central 下載套件。

```sh
java -version
javac -version
docker info
docker compose version
./gradlew --no-daemon clean test
./gradlew --no-daemon bootBuildImage
```

Gradle task 在 [build.gradle](build.gradle) 將 image 標記為 `demo-springboot-26:0.0.1-SNAPSHOT`。image 包含應用程式與 JRE，不包含 PostgreSQL、Redis 或 Ollama。它只建在目前 Docker daemon，未推送 registry。先用 Compose 啟動 app 與 PostgreSQL、Redis，並等 health endpoint 回應。

```sh
docker compose --profile app up -d
curl -fsS --retry 20 --retry-delay 1 --retry-connrefused http://localhost:8080/actuator/health
```

首頁在 [http://localhost:8080/](http://localhost:8080/)。`pull_policy: never` 讓 app 使用本機 buildpack image。缺少 PostgreSQL 或 Redis image 時 Docker 會從 registry 拉取。`APP_PORT=8081 docker compose --profile app up -d` 可改用本機 8081 port。image 預設依 Docker daemon 的平台原生建置，跨架構環境請在目標平台上重建。

停止 app 和核心服務時執行 `docker compose --profile app down`。如果也啟動 Ollama，使用 `docker compose --profile app --profile ai down`。Compose 沒有設定具名資料卷。PostgreSQL image 使用匿名 volume，`down` 預設會保留 volume，但下次建立的新容器通常不會自動重新掛載舊 volume。要保留待辦資料時先匯出資料或配置具名 volume。

### 從原始碼直接開發

若要用 Spring Boot 開發期 Compose 整合啟動依賴服務，可用 JDK 25 執行。

```sh
./gradlew --no-daemon bootRun
```

這個路徑預設啟動 PostgreSQL 與 Redis，不會啟動 profile 為 `ai` 的 Ollama。若要一起啟動 Ollama，請用下方指令啟用 Compose 的 `ai` profile。

```sh
./gradlew --no-daemon bootRun --args='--spring.docker.compose.profiles.active=ai'
```

- 執行 `./gradlew --no-daemon javadoc` 產生 JavaDoc，再開啟 `build/docs/javadoc/index.html`。
- Todo 寫入路徑可從 [TodoController](src/main/java/com/example/demo/todo/TodoController.java) → [TodoService](src/main/java/com/example/demo/todo/TodoService.java) → [TodoRepository](src/main/java/com/example/demo/todo/TodoRepository.java) 閱讀。助理串流可從 [AssistantController](src/main/java/com/example/demo/assistant/AssistantController.java) 追到 [static/app.js](src/main/resources/static/app.js)。
- 展開首頁的「AG-UI 事件」可看英文事件名稱與繁體中文說明。專案 INFO 日誌記錄成功寫入與助理執行開始、結束，開發 profile 的 DEBUG 日誌記錄查詢結果與 A2UI 呈現資料筆數，WARN 日誌記錄失敗與中斷。專案不輸出 ERROR 日誌，也不記錄原始 prompt 或生成文字，第三方套件日誌依各自語言輸出。

首頁範例和 Todo 不需模型。天氣查詢在送出時才連 Open-Meteo。瀏覽器使用不需 Node.js。image 與 Compose 設定說明見[容器建置研究](docs/crud-research.md#用-spring-boot-產生可交付-image)。

## 設定與可選模式

`application.yaml` 設定預設 profiles 為 `dev,local`，只有在沒有明確啟用其他 profile 時才會套用。`dev` 可選擇匯入未追蹤的 `config/application-secrets.properties`。沒有此檔也能啟動。`local` 設定 Docker Compose、SQL 初始化和 Ollama 預設模型。環境變數與命令列可覆寫檔案設定。測試使用 `test,local`。外部 `config/application-test.yaml` 優先於 jar 內的 `application-local.yaml`，因此測試會關閉 Spring Boot 開發期 Compose。

| 設定位置 | 用途 |
| --- | --- |
| `src/main/resources/application.yaml` | 共用設定、預設 profile、虛擬執行緒 |
| `src/main/resources/application-local.yaml` | 本機 Compose、SQL 初始化、Ollama、2 分鐘 MVC async timeout |
| `config/application-dev.yaml` | 匯入可選的本機 secrets 檔，並將專案日誌設為 DEBUG |
| `config/application-test.yaml` | 測試 profile 關閉 Docker Compose |
| `src/main/resources/spring.properties` | Spring Framework Servlet 回應逐次 flush 開關 |

設定檔可用下列指令建立，範例不含憑證或必要值。若已有本機設定，`-n` 會保留它。

```sh
cp -n config/application-secrets.properties.example config/application-secrets.properties
```

測試不載入 `dev` secrets。Testcontainers 啟動真實 PostgreSQL 和 Redis。測試以 Spring `@MockitoBean ChatModel` 取代 Ollama 模型，不下載 Ollama image 或呼叫推論。`bootJar` 不包含 `developmentOnly` 的 Compose 自動化，因此 app image 透過根目錄 `compose.yaml` 連到 PostgreSQL、Redis。專案未設定正式環境憑證。

### 選用 Ollama 模式

Ollama 是 Compose 的 `ai` profile 選用服務。先啟動 app 與 Ollama，再下載模型。

```sh
docker compose --profile app --profile ai up -d
docker compose --profile ai exec ollama ollama pull qwen2.5:0.5b
```

回首頁選「本機 Ollama」，輸入任務並按「拆解任務」。小模型可能回覆較慢或少於三項。Compose app 的預設模型為 `qwen2.5:0.5b`。`SPRING_AI_OLLAMA_CHAT_MODEL` 可在直接以 `bootRun` 執行時指定已下載模型。MVC 非同步請求上限為 2 分鐘，模型文字片段間的閒置上限為 30 秒。使用此模式需要額外下載 Ollama image 和模型。

天氣查詢時選「天氣查詢」，再選臺北、臺中或高雄並按「查詢天氣」。送出後才會連 Open-Meteo。結果是目前天氣模型值，時間解析度為 15 分鐘。免費 API 限非商業使用，詳見[使用條款](https://open-meteo.com/en/terms)。

另一次瀏覽器實測中，送出「準備週會簡報」後，`qwen2.5:0.5b` 透過串流回傳三項建議。點選「制定週會簡報內容」後，PostgreSQL 新增一筆 Todo，重新載入仍可看到。模型輸出與耗時依環境而異。這項手動模型實測與免 Ollama 的自動化測試分開。

## 一次 Todo 請求如何落到資料庫

`POST /api/todos` 的 JSON 先由 [TodoController](src/main/java/com/example/demo/todo/TodoController.java) 經 `@Valid` 驗證 [TodoInput](src/main/java/com/example/demo/todo/TodoInput.java)。`title` 必須含非空白字元且最多 200 個 UTF-16 單元。省略或傳入 null 的 `completed` 會正規化成 `false`。[TodoService](src/main/java/com/example/demo/todo/TodoService.java) 呼叫 [TodoRepository](src/main/java/com/example/demo/todo/TodoRepository.java)，PostgreSQL identity 欄位產生 ID，再回傳 `201`、Todo 和 `Location`。`GET` 讀取同一筆資料時會查 PostgreSQL。

瀏覽器透過同一組 REST API 操作資料，`TodoService` 集中處理 repository 呼叫，讓 controller 共用 Todo 的寫入與查詢流程。POST 和 PUT 使用獨立的 `TodoInput`，只接受 `title`、`completed`。資料庫在新增時產生 `id`，修改和刪除則從 URL 取得 ID，因此請求本文不接受用戶端指定的識別值。

```mermaid
sequenceDiagram
    participant U as 用戶端
    participant A as Spring MVC + TodoService
    participant DB as JDBC + PostgreSQL
    U->>A: POST /api/todos
    A->>DB: INSERT
    DB-->>A: Todo + identity ID
    A-->>U: 201 + Location
    U->>A: GET /api/todos
    A->>DB: SELECT all
    DB-->>A: Todo list
    A-->>U: 200 + JSON array
    U->>A: GET /api/todos/{id}
    A->>DB: SELECT by ID
    DB-->>A: row or no row
    A-->>U: 200 Todo or 404 ProblemDetail
    U->>A: PUT /api/todos/{id}
    A->>DB: UPDATE ... RETURNING
    DB-->>A: updated row or no row
    A-->>U: 200 Todo or 404 ProblemDetail
    U->>A: DELETE /api/todos/{id}
    A->>DB: DELETE
    DB-->>A: affected row count
    A-->>U: 204 or 404 ProblemDetail
```

一般 `ListCrudRepository` 方法由 Spring Data JDBC 提供交易。Service 對 repository 的呼叫可加入更大的交易範圍。這裡自訂的 PostgreSQL `UPDATE ... RETURNING` 與計數型 DELETE 分別放在 [`TodoService.replace`](src/main/java/com/example/demo/todo/TodoService.java) 和 [`TodoService.delete`](src/main/java/com/example/demo/todo/TodoService.java) 的 `@Transactional` 中。PostgreSQL `RETURNING` 一次回傳更新列，空結果可直接代表 404，避免先查再更新。刪除則利用受影響列數區分 204 和 404。參考 [Spring Data JDBC 交易](https://docs.spring.io/spring-data/relational/reference/jdbc/transactions.html)和 [PostgreSQL UPDATE](https://www.postgresql.org/docs/current/sql-update.html)。

五個 API 操作如下。錯誤使用 RFC 9457 `ProblemDetail` 和 `application/problem+json`。

| 方法 | 路徑 | 成功結果 |
| --- | --- | --- |
| POST | `/api/todos` | 201，Todo 與 `Location` |
| GET | `/api/todos` | 200，Todo 陣列，空清單為 `[]` |
| GET | `/api/todos/{id}` | 200，單筆 Todo |
| PUT | `/api/todos/{id}` | 200，完整取代後的 Todo |
| DELETE | `/api/todos/{id}` | 204，無本文 |

空白標題、超過 200 字元或 JSON 格式錯誤都回 400。GET、PUT 或 DELETE 找不到 ID 時回 404。成功刪除回 204 且沒有本文。以下 curl 可直接確認無效標題回 400。

```sh
curl -i http://localhost:8080/api/todos \
  -H 'Content-Type: application/json' \
  -d '{"title":"   "}'

curl -i http://localhost:8080/api/todos \
  -H 'Content-Type: application/json' \
  -d '{not-json'
```

下列一段 shell 指令會建立、列出、讀取、更新、刪除這次新增的資料，最後確認已刪除的 ID 回 404。

```sh
(
  base=http://localhost:8080
  location=$(curl -sS -D - -o /dev/null "$base/api/todos" \
    -H 'Content-Type: application/json' -d '{"title":"Write tests"}' |
    awk 'tolower($1) == "location:" { sub(/\r$/, "", $2); print $2 }')
  test -n "$location" || exit 1
  curl -i "$base/api/todos"
  curl -i "$base$location"
  curl -i -X PUT "$base$location" -H 'Content-Type: application/json' \
    -d '{"title":"Review tests","completed":true}'
  curl -i -X DELETE "$base$location"
  curl -i "$base$location"
)
```

Swagger UI 在 [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html)，OpenAPI JSON 在 [http://localhost:8080/v3/api-docs](http://localhost:8080/v3/api-docs)。在 Swagger 展開 `POST /api/todos`，按 **Try it out**，輸入 `{"title":"Write tests"}` 後按 **Execute**。用回傳 ID 試 GET、PUT 和 DELETE。

## 一次助理 delta 如何成為可點擊卡片

Spring Boot 直接提供 HTML 與前端 bundle。[Lit app](src/main/resources/static/app.js) 用 AG-UI `HttpAgent` 對 `/api/agent` 發出單輪 POST，並接收 SSE。AG-UI 1.0 的 HTTP+SSE 傳輸以 POST 傳入 run input，再以 SSE 傳回事件。`TEXT_MESSAGE_CONTENT` delta 是一小段新文字。頁面收到後仍需等待 UI 描述。

展開首頁的「AG-UI 事件」，對照終端機的 `助理執行完成 RUN_FINISHED，模式=sample，使用虛擬執行緒=true`。範例中的三次 `TEXT_MESSAGE_CONTENT` 各帶來一段文字，直到 `ACTIVITY_SNAPSHOT` 才出現可點選的卡片。按「加入待辦」後，才會看到 `已新增待辦事項` 的日誌。

![AG-UI 事件面板依序顯示執行開始、三段文字、A2UI 卡片更新與執行完成](docs/images/ag-ui-events.png)

[AssistantController](src/main/java/com/example/demo/assistant/AssistantController.java) 先送 `RUN_STARTED`。固定範例與 Spring AI 模型文字都經過 Stream-Source 逐筆讀取。Ollama 的 Spring AI `Flux<String>` 先透過 Reactor `JdkFlowAdapter` 轉成 JDK `Flow.Publisher`，再交給 Stream-Source `FlowSourceAdapter`。Controller 接著送出 `ACTIVITY_SNAPSHOT`，其中的 A2UI v1.0 `createSurface` 和 `updateComponents` 操作描述畫面。前端 `MessageProcessor` 套用 snapshot，Lit renderer 依元件描述顯示卡片。`ACTIVITY_SNAPSHOT` 是本例承載 A2UI 操作的應用層約定。

```mermaid
flowchart TB
    B[瀏覽器 - 靜態 HTML、Lit、A2UI renderer]
    TC[TodoController]
    DB[TodoService、JDBC、PostgreSQL]
    AC[AssistantController]
    Sample[固定 sample]
    Model[Spring AI ChatModel]
    SS[Stream-Source]
    Weather[WeatherService、Open-Meteo]
    B -->|GET、POST、PUT、DELETE /api/todos| TC
    TC --> DB
    B -->|POST /api/agent| AC
    Sample -->|固定文字 delta| SS
    Model -->|模型文字 delta| SS
    SS -->|逐筆文字 delta| AC
    AC -->|weather 查詢| Weather
    AC -->|SSE - AG-UI events、A2UI 最終 snapshot| B
    B -->|點擊建議後新增 Todo| TC
```

首頁範例只送出程式內預先寫好的三項建議，不呼叫模型，也不寫入資料庫。使用者按卡片後，`SuggestionStep` 透過本地 action callback 呼叫既有 Todo API。天氣卡片只顯示資料。A2UI 識別值使用 `step1`，因為規格要求符合 Unicode identifier 語法，`step-1` 不符合。Lit 管理頁面狀態並渲染元件。HTMX 也能用伺服器產生的 HTML 片段更新 DOM，適合片段式頁面。本例用 Lit renderer 呈現 A2UI schema。建置中有 Thymeleaf starter，但首頁使用靜態 HTML，沒有用 Thymeleaf 模板。

AG-UI SDK 送出 `protocolVersion: "1.0"`。[HTTP+SSE 傳輸規格](https://docs.ag-ui.com/spec/1.0/basic/transports/http-sse)和 [HttpAgent 文件](https://docs.ag-ui.com/sdk/js/client/http-agent)說明 POST 輸入與 SSE 事件格式。完整欄位、事件序列和限制見[助理整合說明](docs/assistant.md)。前端依賴與 bundle 更新方式見[frontend README](frontend/README.md)。

可用 curl 直接觀察 sample 的 SSE。預期事件依序為 `RUN_STARTED`、文字 start/content/end、`ACTIVITY_SNAPSHOT`、`RUN_FINISHED`。這是固定 sample，沒有經過模型推論。

```sh
curl -N http://localhost:8080/api/agent \
  -H 'Content-Type: application/json' -H 'Accept: text/event-stream' \
  -d '{"threadId":"demo-thread","runId":"demo-run","protocolVersion":"1.0","messages":[{"id":"demo-message","role":"user","content":"準備週會簡報"}],"forwardedProps":{"mode":"sample"}}'
```

「本機 Ollama」模式才呼叫 Ollama 模型。若模型不存在，頁面會顯示錯誤。天氣查詢由使用者送出，外部服務無法連線時會送 `RUN_ERROR`。Spring Boot 已啟用虛擬執行緒，成功事件的 `RUN_FINISHED.result.virtualThread` 可觀察執行旗標。`OutputStream.flush()` 不保證 Servlet 回應逐次送出。[Spring Framework `spring.properties`](https://docs.spring.io/spring-framework/reference/appendix.html#spring-properties) 中的 `spring.http.response.flush.enabled=true` 會啟用對應行為。此 classpath 設定位於 [spring.properties](src/main/resources/spring.properties)，與 Boot YAML profile 分開載入。

## 驗收

完整測試需要 Docker daemon 和可連線的映射連接埠，不用先執行 Compose。測試 profile 以 Testcontainers 啟動 PostgreSQL 和 Redis，並對真 Redis 執行 PING/PONG。`AssistantTests` 將 `ChatModel` mock，因此測試不拉 Ollama image 或執行模型推論。

```sh
java -version
javac -version
docker info
./gradlew --no-daemon clean test
grep '<testsuite ' build/test-results/test/TEST-*.xml
grep 'contextLoads' build/test-results/test/TEST-*.xml
```

主 checkout 的完整報告有 24 個測試案例，0 skipped、0 failures、0 errors。`TodoApiTests` 12、`AssistantTests` 9、`DemoApplicationTests` 2、`WeatherServiceTests` 1。接受條件是 Gradle 顯示 `BUILD SUCCESSFUL`、`contextLoads()` 有執行，且測試報告 skipped、failures、errors 都是 0。瀏覽器報告位於 `build/reports/tests/test/index.html`。Docker 暫不可用時，可先用 `./gradlew --no-daemon testClasses` 確認編譯，但不能當成完整驗收。

`TodoApiTests` 驗證真實 HTTP CRUD、PostgreSQL 持久化、輸入驗證和 OpenAPI。`DemoApplicationTests` 驗證 Spring context 並對真實 Redis 執行 PING/PONG。`AssistantTests` 驗證 AG-UI 事件、A2UI payload、錯誤與分段串流，透過 mock 的 `ChatModel.stream(Prompt)` 驗證 Spring AI 到 UI 的路徑。測試用 mock 天氣服務，不外連 Open-Meteo。測試實際數量以本次 XML 報告為準。

## 專案導覽

| 路徑 | 內容 |
| --- | --- |
| `src/main/java/com/example/demo/todo/` | REST controller、輸入 record、service、JDBC repository |
| `src/main/java/com/example/demo/assistant/` | AG-UI SSE endpoint 與 Open-Meteo client |
| `src/main/resources/static/` | 靜態頁、Lit app、樣式和已打包 vendor bundle |
| `frontend/` | npm 依賴與可選 bundle 更新工具，不參與一般執行 |
| `src/test/java/com/example/demo/` | PostgreSQL、Redis Testcontainers context、Todo、助理與天氣測試 |
| [docs/assistant.md](docs/assistant.md) | AG-UI/A2UI 整合邊界、限制與延伸檢查 |
| [docs/crud-research.md](docs/crud-research.md) | REST、PostgreSQL 與版本查核筆記 |

下表列出截至 2026-12-22 的專案版本與查核來源。精確依賴以 [build.gradle](build.gradle)、[Gradle Wrapper](gradle/wrapper/gradle-wrapper.properties)、[frontend/package.json](frontend/package.json) 和 [lockfile](frontend/package-lock.json) 為準。

| 元件 | 專案版本 | 版本來源 |
| --- | --- | --- |
| Java、Gradle Wrapper | 25、9.9.4 | [Java SE](https://www.oracle.com/java/technologies/java-se-glance.html)、[Gradle 9.9.4](https://docs.gradle.org/9.9.4/release-notes.html) |
| Spring Boot、Spring Framework、Spring Data JDBC | 4.2.1、7.1.1、4.2.1 | [Boot releases](https://github.com/spring-projects/spring-boot/releases)、[Framework releases](https://github.com/spring-projects/spring-framework/releases)、[Data Relational releases](https://github.com/spring-projects/spring-data-relational/releases) |
| Spring AI、Stream-Source、springdoc-openapi | 2.1.1、0.8.0、3.2.1 | [Spring AI BOM](https://repo.maven.apache.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml)、[Stream-Source](https://github.com/spring-projects-experimental/stream-source)、[springdoc releases](https://github.com/springdoc/springdoc-openapi/releases) |
| PostgreSQL、Redis images，以及選用 Ollama | `postgres:latest` (19.0)、`redis:latest`、`ollama/ollama:latest` | [PostgreSQL 19.0](https://www.postgresql.org/docs/release/19.0/)、[Testcontainers releases](https://github.com/testcontainers/testcontainers-java/releases) |
| Jackson Databind、JUnit、Testcontainers | 3.1.9、6.1.3、2.0.5 | [Jackson metadata](https://repo.maven.apache.org/maven2/tools/jackson/core/jackson-databind/maven-metadata.xml)、[JUnit 6.1.3](https://docs.junit.org/6.1.3/release-notes.html)、[Testcontainers releases](https://github.com/testcontainers/testcontainers-java/releases) |
| 前端 bundle | Lit 3.3.3、`@ag-ui/client` 1.0.6、`@a2ui/lit` 0.17.2、`@a2ui/web_core` 0.19.0、Zod 4.6.7 | [Lit](https://registry.npmjs.org/lit)、[AG-UI client](https://registry.npmjs.org/%40ag-ui%2fclient)、[A2UI Lit](https://registry.npmjs.org/%40a2ui%2flit)、[A2UI web_core](https://registry.npmjs.org/%40a2ui%2fweb_core)、[Zod](https://registry.npmjs.org/zod) |

A2UI v1.0 是協定版本，與 npm 套件版號分開。容器使用 `latest` tag，表中的 PostgreSQL 19.0 是查核時對應版本。

## 技術資料來源

- [Spring Boot `bootBuildImage` 與 Cloud Native Buildpacks](https://docs.spring.io/spring-boot/gradle-plugin/packaging-oci-image.html)、[Docker Compose profiles](https://docs.docker.com/compose/how-tos/profiles/)、[Docker image save/load](https://docs.docker.com/reference/cli/docker/image/save/)、[Spring Boot profiles](https://docs.spring.io/spring-boot/reference/features/profiles.html)、[外部化設定](https://docs.spring.io/spring-boot/reference/features/external-config.html)、[開發期服務](https://docs.spring.io/spring-boot/reference/features/dev-services.html)、[虛擬執行緒](https://docs.spring.io/spring-boot/reference/features/task-execution-and-scheduling.html)
- [Spring Framework `spring.properties` 附錄](https://docs.spring.io/spring-framework/reference/appendix.html#spring-properties)、[MVC 非同步請求與 SSE](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html)、[ProblemDetail](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html)
- [Spring Data JDBC](https://docs.spring.io/spring-data/relational/reference/jdbc/)、[PostgreSQL `UPDATE`](https://www.postgresql.org/docs/current/sql-update.html)、[Spring Boot Testcontainers](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html)
- [AG-UI JS client](https://docs.ag-ui.com/sdk/js/client/overview)、[AG-UI A2UI middleware activity 慣例](https://github.com/ag-ui-protocol/ag-ui/blob/main/middlewares/a2ui-middleware/src/index.ts)、[A2UI v1.0 規格](https://a2ui.org/specification/v1.0-a2ui/)、[A2UI Lit 元件](https://a2ui.org/guides/authoring-universal-components/)、[HTMX](https://htmx.org/docs/)、[Lit](https://lit.dev/docs/)
- [Stream-Source](https://github.com/spring-projects-experimental/stream-source)、[Reactor JdkFlowAdapter](https://projectreactor.io/docs/core/release/api/reactor/adapter/JdkFlowAdapter.html)、[Spring AI Ollama](https://docs.spring.io/spring-ai/reference/integrations/models/ollama/chat.html)、[Spring AI 2.1.1 streaming mock 範例](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L1480-L1496)、[Spring Framework `@MockitoBean`](https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-mockitobean.html)、[Qwen2.5 0.5B 模型頁](https://ollama.com/library/qwen2.5:0.5b)
- [Open-Meteo API](https://open-meteo.com/en/docs) 與[使用條款](https://open-meteo.com/en/terms)、[OpenAI 智慧介面文章](https://openai.com/zh-Hant/index/gpt-6-for-everyone/)。智慧介面以可互動的 UI 組合回答。A2UI schema-driven generative UI 則用協定描述 component tree，由 renderer 依 catalog 呈現。本例以 A2UI surface 和 Lit catalog 實作這種描述與渲染分工。
- [Spring Boot 設定整理參考 skill](https://github.com/samzhu/agent-skills/tree/main/skills/springboot-config-organizer)
