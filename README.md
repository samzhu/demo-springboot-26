# Spring Boot 4 Todo API 與串流助理

Dayfold 是一個 Spring Boot 4 教學專案。從建立一筆待辦開始，追蹤 REST API 如何寫入 PostgreSQL，再看串流助理如何把任務拆成可勾選的步驟。也可以用天氣查詢觀察同一套介面如何呈現不同資料。

## 快速啟動

準備 **JDK 25** 和已啟動的 **Docker**。本機啟動應用程式還需要 Docker Compose。專案附 Gradle Wrapper，日常開發無須安裝 Gradle 或 Node.js。

### 第一次體驗

從專案副本的上一層執行下列指令。若已在含有 `gradlew` 和 `compose.yaml` 的根目錄，略過第一行。

```sh
cd demo-springboot-26
./gradlew --no-daemon bootRun --args='--spring.profiles.active=dev,mock,local'
```

等日誌顯示 `Started DemoApplication`，開啟 [http://localhost:8080/](http://localhost:8080/)。直接按 **拆解任務**，勾選一項建議，再按 **加入已選取 1 項**。重新整理頁面，確認待辦仍在。按 `Ctrl+C` 停止應用程式。

這個模式用模擬回覆，不需要 API Key 或 Ollama。應用程式在主機 JVM 執行，Spring Boot 透過 Compose 啟動 PostgreSQL 和 Redis。第一次執行會下載 Gradle、相依套件和容器映像。

### 只想跑測試

以下指令都在專案根目錄執行。Testcontainers 會自行啟動 PostgreSQL 和 Redis，無須先跑 `bootRun` 或 Compose。

```sh
./gradlew --no-daemon clean test
```

看到 `BUILD SUCCESSFUL` 後，開啟 `build/reports/tests/test/index.html` 核對結果。詳見[驗收](#驗收)。

### 用 Spring profiles 啟動

| 使用方式 | 啟動時傳入的 profiles | 任務建議來源 |
| --- | --- | --- |
| [免模型體驗](#第一次體驗) | `dev,mock,local` | 本機模擬，不顯示供應商選單 |
| [使用模型](#使用模型-devlocal) | `dev,local` | 每次任務選 Ollama、Anthropic、OpenAI 或 Google GenAI 其中一家 |

#### 使用模型 `dev,local`

要試預設的 [Twinkle AI Gemma 3 4B T1](https://ollama.com/TwinkleAI/gemma-3-4B-T1-it)，第一次先執行下載腳本。這個模型針對台灣繁體中文微調，下載約 **2.9 GB**。若已有模型或只想試雲端供應商，可以略過這一步。

```sh
./scripts/pull-ollama-model.sh
```

腳本暫時啟動 Ollama，將模型放進 `ollama-models` 資料卷，只停止自己啟動的容器。接著在同一目錄啟動應用程式。

```sh
./gradlew --no-daemon bootRun --args='--spring.profiles.active=dev,local'
```

`dev,local` 會啟動 PostgreSQL、Redis 和 Ollama。`bootRun` 直接沿用資料卷，不會自動下載模型。第一次推論仍需載入模型。若主機已占用 11434 埠，請先看[啟動設定](#啟動設定)。

### 從建議新增一筆待辦

[首頁](http://localhost:8080/)的任務內容已預填「安排台南旅行」。

| 想試的功能 | 在「拆解任務」中操作 |
| --- | --- |
| 模擬回覆 | 以 `dev,mock,local` 啟動，直接按 **拆解任務**。畫面會標示「模擬結果 · 未呼叫模型」。 |
| 本機 Ollama | 以 `dev,local` 啟動。保留預填的 `http://127.0.0.1:11434` 或改填 `http://localhost:11434`，按 **查詢模型**。選一個黑字模型，再按 **拆解任務**。 |
| 雲端模型 | 以 `dev,local` 啟動。選 Anthropic、OpenAI 或 Google GenAI，選擇模型並輸入自己的 API Key，再按 **拆解任務**。任務會傳給選定的供應商，可能產生費用。 |

可以先改成自己的任務，按 `Shift+Enter` 換行，按 `Enter` 送出。建議會逐筆出現；勾選項目後，等助理完成再按 **加入已選取 N 項**，才會寫入 PostgreSQL。展開 **執行紀錄** 可查看 A2UI JSON、元件樹、Surface dataModel 和本地 Action。兩種環境都能直接新增待辦，也能在 **天氣查詢** 選擇城市，送出後才連線到 Open-Meteo。

試著在新增待辦或拆解任務欄輸入「搶演唱會門票」「週末休假」或「安排台南旅行」。不必送出，頁首就會換成舞台、海灘或列車。手動清空欄位會回到山景。換景只用[瀏覽器內的詞表](docs/assistant.md#頁首場景的本地詞表)，與送出後才收到的 [AG-UI 事件和 A2UI 卡片](#一次助理-delta-如何成為可點擊卡片)分開運作。

按 `Ctrl+C` 停止 `bootRun`，等這次啟動的服務停止後，再切換啟動方式。

### 如何看 Ollama 模型清單

**查詢模型** 只讀取該伺服器的 [`GET /api/tags`](https://docs.ollama.com/api/tags)。黑字代表已列在伺服器清單，灰字「未安裝」代表預設或原先選取的模型沒有出現在清單中。選最後一項 **自行輸入** 可以填完整模型 ID，例如 `qwen2.5:0.5b`。查詢與手動輸入都不會觸發下載。

![按查詢模型後，已安裝的模型排在前面，未安裝模型以灰字標示，最後一項可自行輸入](docs/images/ollama-models.png)

雲端三家各有獨立的金鑰輸入欄位，送出或切換供應商時清空。應用程式不儲存金鑰。瀏覽器與本機後端在請求期間都能接觸金鑰，請只在可信任的本機環境試用。供應商的模型權限與費用依帳號而異。詳見[每次任務選一家 AI 供應商](docs/assistant.md#每次任務選一家-ai-供應商)。

## 學習與延伸

| 目標 | 動手做 | 如何確認 |
| --- | --- | --- |
| 可學習 | 展開 **執行紀錄**，對照[一次任務的 JSON](docs/assistant.md#看懂一次任務的-json) | 找出代表執行完成的 `RUN_FINISHED`，再看 A2UI 元件如何綁定資料 |
| 可執行 | 使用[模擬模式](#第一次體驗)將一項建議加入清單 | 重新整理後待辦仍在，勾選但未加入的建議不會寫入資料庫 |
| 可測試 | 跟著 [TodoApiTests](src/test/java/com/example/demo/TodoApiTests.java) 讀一次[完整 CRUD 流程](#一次-todo-請求如何落到資料庫) | 對照 HTTP 回應與 PostgreSQL 中新增、更新、刪除的結果 |
| 可延伸 | 在 [app.js](src/main/resources/static/app.js) 的 `HERO_SCENES` 為旅行加入「郊遊」 | 輸入「週末郊遊」顯示列車，手動清空恢復山景。這個練習只需修改前端詞表 |

## 專案設計取捨

修改前先看 [AGENTS.md](AGENTS.md) 的查證流程。下表說明目前的選擇及變更時要檢查的影響，完整證據見[CRUD 研究筆記](docs/crud-research.md)與[助理整合說明](docs/assistant.md)。

| 選擇 | 原因與變更影響 |
| --- | --- |
| 依功能分 package，使用 Spring MVC、Spring Data JDBC 和 PostgreSQL | `TodoController` 處理 HTTP，`TodoService` 劃定更新和刪除的交易範圍，`TodoRepository` 執行 SQL。依寫入結果判斷 404，省去事前查詢。 |
| 靜態 HTML 與 Lit 呈現助理介面 | AG-UI 事件承載執行流程，A2UI 描述天氣與任務元件。Lit 呈現建議 checkbox 並保存 surface data model 的選取狀態；收到 `RUN_FINISHED` 且使用者按下加入後，瀏覽器才逐筆呼叫 Todo API。 |
| Spring profiles 決定是否模擬 | `mock` 隱藏供應商選單並省去 Ollama。PostgreSQL、Redis、天氣查詢和串流流程照常運作。 |
| 手動建立 Spring AI 模型 | [ChatModelFactory](src/main/java/com/example/demo/assistant/ChatModelFactory.java) 每次只建立所選的 `ChatModel`。四家共用 `ChatClient.create(model)`、提示與串流處理，啟動時不用提供雲端金鑰。 |

`developmentOnly` 依賴提供 Compose 支援。Spring Boot 讀取 [compose.yaml](compose.yaml) 並依動態映射的連接埠建立 PostgreSQL 和 Redis 連線。Ollama 透過設定的本機埠連線。Gradle `test` 使用 `test,local` 和 Testcontainers。`bootBuildImage` 是選用的 OCI image 工作，詳見[Spring Boot Gradle Plugin 文件](https://docs.spring.io/spring-boot/gradle-plugin/packaging-oci-image.html)。外部 `config/*.yaml` 不會包入應用程式，部署環境需自行設定資料服務連線和 schema 初始化。本專案未定義部署流程。

Javadoc 的 `PACKAGE` 可見度設定、JDK 25 UTF-8 預設和 `spring.properties` 逐次 flush 對 `RUN_STARTED` 時序的實測，見[研究筆記](docs/crud-research.md#javadoc-與-sse-flush-實測)。

[Spring Initializr 基礎模板，Spring AI 手動模組另見 build.gradle](https://start.spring.io/#!type=gradle-project&language=java&platformVersion=4.2.1&packaging=jar&configurationFileFormat=yaml&jvmVersion=25&groupId=com.example&artifactId=demo&packageName=com.example.demo&dependencies=docker-compose,web,data-jdbc,postgresql,testcontainers,stream-source,data-redis,actuator,springdoc-openapi,validation)

![首頁左側是待辦清單，右側可選 AI 供應商、模型與查詢 Ollama，任務預填「安排台南旅行」](docs/images/todo-assistant.png)

### 從原始碼直接開發

- 執行 `./gradlew --no-daemon javadoc` 產生 Javadoc，再開啟 `build/docs/javadoc/index.html`。Gradle 設為 `PACKAGE` 以納入 package-private 的 `TodoRepository`。JDK 25 的 Javadoc A/B 與說明見[研究筆記](docs/crud-research.md#javadoc-與-sse-flush-實測)。
- Todo 寫入路徑可從 [TodoController](src/main/java/com/example/demo/todo/TodoController.java) → [TodoService](src/main/java/com/example/demo/todo/TodoService.java) → [TodoRepository](src/main/java/com/example/demo/todo/TodoRepository.java) 閱讀。助理串流可從 [AssistantController](src/main/java/com/example/demo/assistant/AssistantController.java) 追到 [static/app.js](src/main/resources/static/app.js)。
- 展開首頁的 **執行紀錄** 可檢視 A2UI JSON、元件樹、Surface dataModel 和本地 Action。紀錄只保留經過篩選的資料，並會限制長度。專案 INFO 日誌記錄成功寫入與助理執行開始、結束，開發 profile 的 DEBUG 日誌記錄查詢結果與 A2UI 呈現資料筆數，WARN 日誌記錄失敗與中斷。專案不輸出 ERROR 日誌，也不記錄原始 prompt 或生成文字，第三方套件日誌依各自語言輸出。

Todo、模擬回覆和天氣查詢都不需要模型。日常開發、`bootRun` 和 `test` 都不需要 Node.js 或 npm。映像建置說明見[研究筆記](docs/crud-research.md#用-spring-boot-產生可交付-image)。

## 啟動設定

啟動指令透過 [`bootRun --args`](https://docs.spring.io/spring-boot/gradle-plugin/running.html) 傳入 [Spring profiles](https://docs.spring.io/spring-boot/reference/features/profiles.html)。兩組指令都用 `dev` 載入開發設定，將 `local` 放在最後以保留本機覆寫的位置。專案未提供 `application-local.yaml`。加入 `mock` 會略過 Ollama，改用模擬回覆。容器選擇和模型停用方式見[研究筆記](docs/crud-research.md#執行設定與開發啟動)。

| 設定位置 | 用途 |
| --- | --- |
| `src/main/resources/application.yaml` | 共用設定、Ollama 預設模型、2 分鐘 MVC async timeout |
| `config/application-dev.yaml` | 匯入可選 secrets、SQL 初始化、專案 DEBUG 日誌。未啟用 `mock` 時開啟 Compose 的 `ollama` profile 並設定 CPU 推論執行緒數 |
| `config/application-test.yaml` | 測試 profile 關閉 Docker Compose，並開啟 SQL 初始化 |
| `src/main/resources/spring.properties` | Spring Framework Servlet 回應逐次 flush 開關 |

設定檔可用下列指令建立，範例不含憑證或必要值。若已有本機設定，`-n` 會保留它。

```sh
cp -n config/application-secrets.properties.example config/application-secrets.properties
```

[下載腳本](scripts/pull-ollama-model.sh) 與 [Spring Boot 設定](src/main/resources/application.yaml) 都預設使用 `TwinkleAI/gemma-3-4B-T1-it`。模型比較、實測速度和調校方式見[研究筆記](docs/crud-research.md#ollama-模型與實際檢查)。

- 若主機的 11434 埠已被使用，在同一個終端機先 `export OLLAMA_PORT=11435`，再執行下載腳本與 `bootRun`。Compose 和首頁預填位址會一起改用 11435。結束後可用 `unset OLLAMA_PORT` 復原。
- 連到另一台可信任的 Ollama 時，在 `config/application-secrets.properties` 設定 `demo.ollama.allowed-urls=http://192.168.1.20:11434`，重新啟動後再把完整位址輸入頁面。請改用自己的端點，多個位址用逗號分隔。查詢和推論都會核對位址。

- 助理可輸入多行任務，去除前後空白後最多 2,000 個 UTF-16 單元。超過時會保留文字並提示修改。每筆 Todo 標題仍以 200 個單元為限。
- `num-ctx: 8192` 是提示和回覆共用的上下文，`num-predict: 1024` 是單次生成上限。兩者都以 token 計算，實際回覆可提早結束。
- `dev,local` 用 6 條 CPU 執行緒推論。若 Docker 分到的核心較少，可在 `config/application-secrets.properties` 設 `spring.ai.ollama.chat.num-thread=4` 後重新啟動。

想比較 Qwen3.5 4B，可以在同一個終端機設定以下環境變數。模型名稱會同時套用到腳本和 Spring Boot。第二行關閉 Qwen 的思考模式，讓它直接列出步驟。

```sh
export SPRING_AI_OLLAMA_CHAT_MODEL=qwen3.5:4b
export SPRING_AI_OLLAMA_CHAT_THINK=false
./scripts/pull-ollama-model.sh
./gradlew --no-daemon bootRun --args='--spring.profiles.active=dev,local'
```

用 `Ctrl+C` 停止後，執行 `unset SPRING_AI_OLLAMA_CHAT_MODEL SPRING_AI_OLLAMA_CHAT_THINK` 即可移除覆寫。模型保存在 Compose 的 `ollama-models` 具名資料卷，腳本會略過已存在的模型。`docker compose down -v` 會刪除資料卷。

測試不載入 `dev` secrets。Testcontainers 啟動真實 PostgreSQL 和 Redis。測試透過 Spring 的 `@MockitoBean` 替換 `ChatModelFactory`，不下載 Ollama image 或呼叫推論。專案未設定正式環境憑證。

模型第一次載入或讀取長文可能較慢。首段文字最多等 90 秒，之後片段間最多等 30 秒，整體 MVC 請求上限為 2 分鐘。回覆可能少於三項，請先確認內容再加入待辦。

天氣查詢時選「天氣查詢」，再選臺北、臺中或高雄並按「查詢天氣」。送出後才會連 Open-Meteo。結果是目前天氣模型值，時間解析度為 15 分鐘。免費 API 限非商業使用，詳見[使用條款](https://open-meteo.com/en/terms)。

若要驗證真實推論，請在 `dev,local` 送出「安排台南旅行」，確認收到建議與 `RUN_FINISHED`。推論期間可在另一個終端機執行 `docker compose exec -T ollama ollama ps`，核對模型名稱與 CPU 或 GPU 使用方式。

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

Spring Boot 提供靜態 HTML 與前端套件。使用者按下 **拆解任務** 後，[Lit 頁面](src/main/resources/static/app.js) 透過 AG-UI `HttpAgent` 向 `/api/agent` 發出單輪 POST，並接收 SSE。使用模型時，`forwardedProps` 指定供應商、模型及 Ollama 位址。模擬任務省略模型設定。伺服器以 `RUN_FINISHED.result.mode` 告知這次的建議來源。

用 `dev,mock,local` 依序操作。

1. 首頁已預填「安排台南旅行」，直接按 **拆解任務**。頁面回報「模擬結果 · 未呼叫模型」，不需 Ollama 或雲端金鑰。
2. 展開 **執行紀錄**。檢視 A2UI JSON、元件樹和 Surface dataModel。任務模式也會顯示本地 Action 與勾選值。天氣模式會顯示天氣 A2UI 更新。每筆完整建議到達時，頁面收到一個 `ACTIVITY_SNAPSHOT` 並更新卡片；只有 `RUN_FINISHED` 才允許確認已選項目。
3. 勾選一項或多項建議。等助理完成後，按 **加入已選取 N 項**。頁面逐筆呼叫 `POST /api/todos` 並顯示結果；生成建議本身不會寫入 PostgreSQL。

執行紀錄會顯示前端收到並套用的 A2UI 操作。若要查看原始 SSE frame，送出前開啟開發者工具的 Network，選取 `POST /api/agent`，再查看 Response 或 EventStream。

下方 curl 是另一個 `POST /api/agent` 請求，會再跑一次任務。追蹤來源和重新評估條件見[上游議題追蹤表](docs/assistant.md#上游議題追蹤與重新評估)。

```sh
curl -N http://localhost:8080/api/agent \
  -H 'Content-Type: application/json' -H 'Accept: text/event-stream' \
  -d '{"threadId":"demo","runId":"demo-run","protocolVersion":"1.0","messages":[{"id":"m1","role":"user","content":"安排台南旅行"}]}'
```

![歷史截圖：舊版 AG-UI 事件面板；目前請使用首頁的「執行紀錄」查看 A2UI JSON、元件樹、Surface dataModel 和本地 Action](docs/images/ag-ui-events.png)

[AssistantController](src/main/java/com/example/demo/assistant/AssistantController.java) 先送 `RUN_STARTED`。模擬模板與 Spring AI 模型都提供 `Flux<String>`，先透過 Reactor `JdkFlowAdapter` 轉成 JDK `Flow.Publisher`，再交給 Stream-Source `FlowSourceAdapter` 逐筆讀取。每筆完整建議都觸發標準 AG-UI `ACTIVITY_SNAPSHOT`，以本專案約定的 `activityType: "a2ui-surface"` 和 `content.a2ui_operations` 承載 A2UI v1.0 操作。首筆建立 `assistant` surface；後續只更新累計元件。前端 `MessageProcessor` 套用操作，Lit renderer 顯示卡片和 checkbox。

### 用 Java 組出一張 A2UI 畫面

`A2uiSurface` 接受不可變元件樹，`messages()` 回傳可由 Jackson 3 序列化的 v1.0 訊息。自訂元件在應用層指定 catalog 和欄位。

```java
import java.util.Map;

import com.example.demo.a2ui.*;
import tools.jackson.databind.json.JsonMapper;

class A2uiExample {
	public static void main(String[] args) throws Exception {
		var surface = A2uiSurface.create("assistant", Column.of("root",
				Text.of("heading", "旅行建議"),
				new CatalogLeaf("step1", "SuggestionStep", "urn:dayfold:todo:v1",
						Map.of("title", "查詢交通"))));
		System.out.println(JsonMapper.builder().build().writeValueAsString(surface.messages()));
	}
}
```

完整 JSON、ID 限制、驗證範圍和選用小套件的原因見[Java A2UI 元件樹說明](docs/assistant.md#用-java-組合-a2ui-畫面)。

```mermaid
sequenceDiagram
    participant B as 瀏覽器
    participant A as AssistantController
    participant R as A2UI renderer
    participant T as Todo API
    B->>A: POST /api/agent
    A-->>B: RUN_STARTED 與文字 delta
    Note over A: 緩衝片段，直到一筆完整且有效的建議
    A-->>B: ACTIVITY_SNAPSHOT（獨立 messageId）
    B->>R: 首筆建立 surface 與 step1
    R->>R: 初始化 selected/step1 至 selected/step3 為 false
    B->>R: 使用者勾選 step1
    R->>R: Action 更新 selected/step1
    A-->>B: 後續 activity 累計元件，不重設勾選
    A-->>B: TEXT_MESSAGE_END 與 STEP_FINISHED
    A-->>B: RUN_FINISHED
    B->>T: 使用者確認後 POST 已選項目
    alt HTTP 成功
        T-->>B: 201 Created
        B->>B: 標記已加入
    else HTTP 4xx
        T-->>B: 明確失敗
        B->>B: 標記失敗，可重試
    else 結果不明
        B->>T: GET /api/todos 核對結果
        T-->>B: 最新 Todo 清單
        B->>B: 標記待確認，不重送
    end
```

```mermaid
flowchart TB
    B[瀏覽器 - 靜態 HTML、Lit、A2UI renderer]
    TC[TodoController]
    DB[TodoService、JDBC、PostgreSQL]
    AC[AssistantController]
    Mock[模擬模板]
    Factory[ChatModelFactory]
    Model[ChatClient 與選定的 ChatModel]
    Ollama[Ollama 模型清單]
    SS[Stream-Source]
    Weather[WeatherService、Open-Meteo]
    B -->|GET、POST、PUT、DELETE /api/todos| TC
    TC --> DB
    B -->|POST /api/agent| AC
    AC -->|dev,mock,local| Mock
    B -->|按查詢模型| AC
    AC -->|查詢已安裝模型| Factory
    Factory -->|GET /api/tags| Ollama
    AC -->|dev,local 拆解任務| Factory
    Factory -->|每次選一家| Model
    Mock -->|模擬文字 delta| SS
    Model -->|模型文字 delta| SS
    SS -->|逐筆文字 delta| AC
    AC -->|weather 查詢| Weather
    AC -->|SSE - AG-UI events、逐筆 A2UI update| B
    B -->|RUN_FINISHED 後確認並逐筆新增 Todo| TC
```

取得建議時不會寫入資料庫。使用者勾選 `SuggestionStep` 後，選取值寫入 surface data model。收到 `RUN_FINISHED` 後，確認按鈕才逐筆呼叫既有 Todo API。天氣卡片只顯示資料。A2UI 識別值使用 `step1`，因為規格要求符合 Unicode identifier 語法，`step-1` 不符合。Lit 管理頁面狀態並渲染元件。HTMX 也能用伺服器產生的 HTML 片段更新 DOM，適合片段式頁面。本例用 Lit renderer 呈現 A2UI schema。

AG-UI SDK 送出 `protocolVersion: "1.0"`。[HTTP+SSE 傳輸規格](https://docs.ag-ui.com/spec/1.0/basic/transports/http-sse)和 [HttpAgent 文件](https://docs.ag-ui.com/sdk/js/client/http-agent)說明 POST 輸入與 SSE 事件格式。完整欄位、事件序列和限制見[助理整合說明](docs/assistant.md)。

在兩種環境用同一條 curl 指令觀察 SSE。成功時收到 `RUN_STARTED`、文字事件、工作 step 事件、activity 和 `RUN_FINISHED`。任務建議逐筆觸發 activity；天氣首次建立 surface，後續只更新資料模型。開啟首頁的「執行紀錄」可檢視對應的 A2UI JSON、元件樹、資料模型和本地 Action。查看最後的 `result.mode`，可分辨 `ollama` 與 `mock`。

```sh
curl -N http://localhost:8080/api/agent \
  -H 'Content-Type: application/json' -H 'Accept: text/event-stream' \
  -d '{"threadId":"demo-thread","runId":"demo-run","protocolVersion":"1.0","messages":[{"id":"demo-message","role":"user","content":"安排台南旅行"}]}'
```

使用 Ollama 時，若模型不存在，頁面會提示檢查服務與模型。天氣查詢由使用者送出，外部服務無法連線時會送 `RUN_ERROR`。Spring Boot 已啟用虛擬執行緒，成功事件的 `RUN_FINISHED.result.virtualThread` 可觀察執行旗標。本專案保留 `spring.http.response.flush.enabled=true`，以便 `StreamingResponseBody` 的 flush 及時送出 `RUN_STARTED`。這是 Spring Framework classpath 屬性，由 [spring.properties](src/main/resources/spring.properties) 載入。A/B 證據與適用範圍見[研究筆記](docs/crud-research.md#javadoc-與-sse-flush-實測)。

## 驗收

三個整合測試類別使用相同的 Spring 測試設定，共用一個應用程式上下文及一組 PostgreSQL 與 Redis 容器。測試用 `@MockitoBean` 取代 `ChatModelFactory` 與 `WeatherService`，無須下載 Ollama 或連線到氣象服務。詳見[研究筆記](docs/crud-research.md#測試中保留真資料服務並替換模型)。

```sh
java -version
javac -version
docker info
./gradlew --no-daemon clean test
grep '<testsuite ' build/test-results/test/TEST-*.xml
grep 'contextLoads' build/test-results/test/TEST-*.xml
```

接受條件是 Gradle 顯示 `BUILD SUCCESSFUL`、`contextLoads()` 有執行，且測試報告 skipped、failures、errors 都是 0。瀏覽器報告位於 `build/reports/tests/test/index.html`。Docker 暫不可用時，可先用 `./gradlew --no-daemon testClasses` 確認編譯，但不能當成完整驗收。以當次 XML 和 HTML 報告核對測試數量。

`TodoApiTests` 驗證真實 HTTP CRUD、PostgreSQL 持久化、輸入驗證和 OpenAPI。`DemoApplicationTests` 驗證 Spring context 並對真實 Redis 執行 PING/PONG。`AssistantTests` 驗證 AG-UI 事件、A2UI payload、錯誤與分段串流，透過 mock 的 `ChatModel.stream(Prompt)` 驗證 HTTP 送出的事件、長文限制和逾時提示。`ChatModelFactoryTests` 以 JDK 的 HTTP 伺服器確認只送出 `GET /api/tags`。`MockAssistantTests` 直接驗證模擬建議、標題長度和天氣查詢，無須啟動另一個 Spring 上下文。天氣服務使用模擬回應，不外連 Open-Meteo。測試實際數量以本次 XML 報告為準。[A2uiSurfaceTests](src/test/java/com/example/demo/a2ui/A2uiSurfaceTests.java) 示範如何驗證元件 ID、資料綁定與必要欄位。兩份報告的核對結果見[驗收紀錄](docs/crud-research.md#2026-12-27-驗收)。

## 專案導覽

| 路徑 | 內容 |
| --- | --- |
| [todo/](src/main/java/com/example/demo/todo/) | REST controller、輸入 record、service、JDBC repository |
| [assistant/](src/main/java/com/example/demo/assistant/) | 模型清單、Spring AI 模型建立、AG-UI SSE 端點與 Open-Meteo 用戶端 |
| [a2ui/](src/main/java/com/example/demo/a2ui/) | 用 Java 組合元件樹、資料綁定和 Surface 訊息，搭配[實作教學](docs/assistant.md#用-java-組合-a2ui-畫面)閱讀 |
| [`src/main/resources/static/`](src/main/resources/static/) | 修改頁面時直接編輯 `index.html`、`styles.css` 或 `app.js`。第三方套件已打包成 `vendor.js` |
| [`frontend/`](frontend/README.md) | 僅供維護第三方套件，更新套件或重建 `vendor.js` 時才使用 |
| `src/test/java/com/example/demo/` | PostgreSQL、Redis Testcontainers context、Todo、助理與天氣測試 |
| [docs/assistant.md](docs/assistant.md) | AG-UI/A2UI 整合邊界、限制與延伸檢查 |
| [docs/crud-research.md](docs/crud-research.md) | REST、PostgreSQL 與版本查核筆記 |

下表列出截至 2026-12-22 的專案版本與查核來源。精確依賴以 [build.gradle](build.gradle)、[Gradle Wrapper](gradle/wrapper/gradle-wrapper.properties)、[frontend/package.json](frontend/package.json) 和 [lockfile](frontend/package-lock.json) 為準。

| 元件 | 專案版本 | 版本來源 |
| --- | --- | --- |
| Java、Gradle Wrapper | 25、9.9.4 | [Java SE](https://www.oracle.com/java/technologies/java-se-glance.html)、[Gradle 9.9.4](https://docs.gradle.org/9.9.4/release-notes.html) |
| Spring Boot、Spring Framework、Spring Data JDBC | 4.2.1、7.1.1、4.2.1 | [Boot releases](https://github.com/spring-projects/spring-boot/releases)、[Framework releases](https://github.com/spring-projects/spring-framework/releases)、[Data Relational releases](https://github.com/spring-projects/spring-data-relational/releases) |
| Spring AI、Stream-Source、springdoc-openapi | 2.1.1、0.8.0、3.2.1 | [Spring AI BOM](https://repo.maven.apache.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml)、[Stream-Source](https://github.com/spring-projects-experimental/stream-source)、[springdoc releases](https://github.com/springdoc/springdoc-openapi/releases) |
| PostgreSQL、Redis 與 Ollama images | `postgres:latest` (19.0)、`redis:latest`、`ollama/ollama:latest` | [PostgreSQL 19.0](https://www.postgresql.org/docs/release/19.0/)、[Testcontainers releases](https://github.com/testcontainers/testcontainers-java/releases) |
| Jackson Databind、JUnit、Testcontainers | 3.1.9、6.1.3、2.0.5 | [Jackson metadata](https://repo.maven.apache.org/maven2/tools/jackson/core/jackson-databind/maven-metadata.xml)、[JUnit 6.1.3](https://docs.junit.org/6.1.3/release-notes.html)、[Testcontainers releases](https://github.com/testcontainers/testcontainers-java/releases) |
| 前端 bundle | Lit 3.3.3、`@ag-ui/client` 1.0.6、`@a2ui/lit` 0.17.2、`@a2ui/web_core` 0.19.0、Zod 4.6.7 | [Lit](https://registry.npmjs.org/lit)、[AG-UI client](https://registry.npmjs.org/%40ag-ui%2fclient)、[A2UI Lit](https://registry.npmjs.org/%40a2ui%2flit)、[A2UI web_core](https://registry.npmjs.org/%40a2ui%2fweb_core)、[Zod](https://registry.npmjs.org/zod) |

A2UI v1.0 是協定版本，與 npm 套件版號分開。容器使用 `latest` tag，表中的 PostgreSQL 19.0 是查核時對應版本。

## 技術資料來源

- [Spring Boot `bootBuildImage` 與 Cloud Native Buildpacks](https://docs.spring.io/spring-boot/gradle-plugin/packaging-oci-image.html)、[Spring Boot Docker Compose](https://docs.spring.io/spring-boot/how-to/docker-compose.html)、[Spring Boot profiles](https://docs.spring.io/spring-boot/reference/features/profiles.html)、[外部化設定](https://docs.spring.io/spring-boot/reference/features/external-config.html)、[開發期服務](https://docs.spring.io/spring-boot/reference/features/dev-services.html)、[虛擬執行緒](https://docs.spring.io/spring-boot/reference/features/task-execution-and-scheduling.html)
- [Spring Framework `spring.properties` 附錄](https://docs.spring.io/spring-framework/reference/appendix.html#spring-properties)、[MVC 非同步請求與 SSE](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html)、[ProblemDetail](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html)
- [Spring Data JDBC](https://docs.spring.io/spring-data/relational/reference/jdbc/)、[PostgreSQL `UPDATE`](https://www.postgresql.org/docs/current/sql-update.html)、[Spring Boot Testcontainers](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html)
- [AG-UI JS client](https://docs.ag-ui.com/sdk/js/client/overview)、[AG-UI A2UI middleware activity 慣例](https://github.com/ag-ui-protocol/ag-ui/blob/main/middlewares/a2ui-middleware/src/index.ts)、[A2UI v1.0 規格](https://a2ui.org/specification/v1.0-a2ui/)、[A2UI Lit 元件](https://a2ui.org/guides/authoring-universal-components/)、[HTMX](https://htmx.org/docs/)、[Lit](https://lit.dev/docs/)
- [Stream-Source](https://github.com/spring-projects-experimental/stream-source)、[Reactor JdkFlowAdapter](https://projectreactor.io/docs/core/release/api/reactor/adapter/JdkFlowAdapter.html)、[Spring AI Ollama](https://docs.spring.io/spring-ai/reference/integrations/models/ollama/chat.html)、[Spring AI 2.1.1 streaming mock 範例](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L1480-L1496)、[Spring Framework `@MockitoBean`](https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-mockitobean.html)、[Twinkle AI 模型卡與評測](https://huggingface.co/twinkle-ai/gemma-3-4B-T1-it)、[Ollama 模型參數](https://docs.ollama.com/modelfile)、[Ollama 思考模式](https://docs.ollama.com/capabilities/thinking)
- [Open-Meteo API](https://open-meteo.com/en/docs) 與[使用條款](https://open-meteo.com/en/terms)、[OpenAI 智慧介面文章](https://openai.com/zh-Hant/index/gpt-6-for-everyone/)。智慧介面以可互動的 UI 組合回答。A2UI schema-driven generative UI 則用協定描述 component tree，由 renderer 依 catalog 呈現。本例以 A2UI surface 和 Lit catalog 實作這種描述與渲染分工。
- [Spring Boot 設定整理參考 skill](https://github.com/samzhu/agent-skills/tree/main/skills/springboot-config-organizer)
