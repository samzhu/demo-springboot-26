# 助理串流的整合邊界

這頁補充 [README 的操作教學](../README.md#一次助理-delta-如何成為可點擊卡片)，聚焦於協定承載、前端 action 和可重現檢查。

## 協定和套件版號

瀏覽器用 `@ag-ui/client` 的 [`HttpAgent`](https://docs.ag-ui.com/sdk/js/client/http-agent) 以 HTTP POST 傳一則 user message 到 `/api/agent`，並解析 SSE 事件。AG-UI 1.0 的 [HTTP+SSE binding](https://docs.ag-ui.com/spec/1.0/basic/transports/http-sse) 定義 POST JSON run input 和 `text/event-stream` 回應。SDK 在 request 帶 `protocolVersion: "1.0"`。此端點是本專案的單輪子集，只接受 `sample`、`ollama`、`weather` 三種 mode。請求包含 `threadId`、`runId` 和一則 `messages`。輸入錯誤會在串流開始前回 HTTP 400。

每次成功 run 會送 `RUN_STARTED` 和 `RUN_FINISHED`。Sample 與 Ollama mode 另送文字 start/content/end，再送 A2UI surface snapshot。Weather mode 直接送 snapshot。發生串流中錯誤時送 `RUN_ERROR`。事件由 [AssistantController](../src/main/java/com/example/demo/assistant/AssistantController.java) 寫入，Stream-Source 只逐筆提供文字 delta。自動化測試以 mock `ChatModel` 驗證 Ollama 分支的 Spring AI 到 AG-UI/A2UI 路徑，執行測試時不需要 Ollama container 或模型檔。

本範例把 A2UI v1.0 operations 放進 AG-UI `ACTIVITY_SNAPSHOT` 的 `content.a2ui_operations`，並設 `activityType: "a2ui-surface"`。文字 delta 是內容進度，不會自行建立卡片，最終 snapshot 才宣告 UI surface 和元件。`activityType` 名稱參考 [AG-UI A2UI middleware 慣例](https://github.com/ag-ui-protocol/ag-ui/blob/main/middlewares/a2ui-middleware/src/index.ts)。這是應用程式的傳輸約定。A2UI v1.0 定義與傳輸無關的 JSON UI message semantics，AG-UI 是可承載它的其中一種 binding。A2UI protocol 版號和 npm package 版號各自獨立。

| 邊界 | 本專案實際作法 |
| --- | --- |
| AG-UI request | `HttpAgent` 送單輪 POST/SSE，`AssistantController.AgentRequest` 做 Bean Validation |
| SSE delta | `OutputStream` 寫 `data: JSON` 和空行。`RUN_FINISHED` 帶 `virtualThread` 觀察值 |
| Reactor 到 Stream-Source | Sample 與 Spring AI 回傳的 `Flux<String>` → `JdkFlowAdapter` → `FlowSourceAdapter` → `Source<String>` |
| A2UI surface | Basic Catalog 的 `Column`、`Text` 和本地 `SuggestionStep` |
| 使用者 action | `dispatchAction` → `DayfoldApp.handleA2uiAction` → `POST /api/todos` |
| 模型 | Ollama mode 呼叫 Spring AI。Sample 是程式內固定文字 |

Spring AI Ollama chat 的 `model` 和 `num-predict` 是直接的 `spring.ai.ollama.chat.*` 屬性。此專案設定為 `spring.ai.ollama.chat.model` 和 `spring.ai.ollama.chat.num-predict`。Spring AI 2.1.1 預設 pull strategy 為 `never`，所以啟動不會自動下載模型。可在[官方 Ollama chat 文件](https://docs.spring.io/spring-ai/reference/integrations/models/ollama/chat.html)查看屬性名。一般測試不需要模型，因為會在 Spring test context 裡覆寫 `ChatModel`。

## 為什麼不能直接用 HTMX 訂閱 `/api/agent`？

兩種做法都能用 SSE 傳送更新，發出請求的方式和瀏覽器收到的資料卻不同。這個範例用 Lit 顯示 A2UI 元件。若頁面由伺服器產生，也可以考慮 [Spring MVC 的 HTML 片段](https://docs.spring.io/spring-framework/reference/web/webmvc-view/mvc-fragments.html)與 [HTMX 的 SSE 擴充套件](https://htmx.org/extensions/sse/)。

| 步驟 | 目前的 AG-UI 與 A2UI | 可選的 HTMX 方案 |
| --- | --- | --- |
| 發出請求 | `HttpAgent` 以 `POST /api/agent` 送出 JSON | 瀏覽器的 `EventSource` 以 GET 訂閱既有工作 |
| 更新畫面 | 讀取 SSE `data` 內的 JSON，依 `type` 處理文字或 A2UI 快照 | 依 SSE 的 `event` 名稱，將 `data` 內的 HTML 片段放入指定區域 |
| 結束串流 | `RUN_FINISHED` 或 `RUN_ERROR` 結束本次執行 | 以下範例約定收到 `done` 時關閉連線 |

`TEXT_MESSAGE_END` 只代表一則文字訊息結束。此時若關閉連線，就收不到下一筆 `ACTIVITY_SNAPSHOT`，畫面也不會出現建議卡片。

以下是替代方案的示意。專案沒有實作這個 GET 端點。假設表單 POST 已建立工作 `abc`，回傳的 HTML 可以這樣指定訂閱位置和更新目標。

```html
<section hx-ext="sse" sse-connect="/chat/runs/abc/events" sse-close="done">
  <div sse-swap="answer"></div>
</section>
```

伺服器可用 [Thymeleaf 的 `th:text`](https://www.thymeleaf.org/doc/tutorials/3.1/usingthymeleaf.html#unescaped-text) 跳脫模型文字。若回覆是 `demo<b>`，下面的 `answer` 事件會讓頁面顯示原文。每筆 SSE 事件都以空行結束。

```text
event: answer
data: <span>demo&lt;b&gt;</span>

event: done
data: ok

```

重連時，GET 先檢查目前工作階段是否擁有這次執行，再以最新的完整快照取代舊內容，接著送出後續更新。只有建立工作的 POST 才啟動推論，重連不會讓模型重跑。

先前的獨立實驗用固定回覆驗證了 HTML 跳脫，也觀察到關閉 Stream-Source 時，模擬的上游訂閱收到 `cancel()`。瀏覽器重連和斷線後模型是否停止推論仍須分別測試。

## A2UI action 的信任邊界

伺服器傳 A2UI 元件資料。`SuggestionStep` 把 title 當文字顯示。按鈕觸發本地 action callback，頁面檢查非空白 title 後用 Todo REST API 建立資料。建議資料只會在使用者點擊後寫入 PostgreSQL。Todo API 會再次驗證輸入。

A2UI component id 使用 `step1`、`weather0` 這類識別值。v1.0 規格的識別值遵守 Unicode identifier 規則，`step-1` 含連字號而不符合。自訂 `SuggestionStep` 宣告 `@catalogId: "urn:dayfold:todo:v1"`。頁面註冊相同 catalog，透過公開的 `dispatchAction` callback 回傳本地 action。A2UI catalog 描述 renderer 可呈現的元件。參考 [A2UI v1.0](https://a2ui.org/specification/v1.0-a2ui/) 和[自訂 Lit 元件指南](https://a2ui.org/guides/authoring-universal-components/)。

## 虛擬執行緒與逐筆串流

`spring.threads.virtual.enabled=true` 啟用 Spring Boot 虛擬執行緒。MVC `StreamingResponseBody` 在非同步請求執行時，程式把上游文字轉成 JDK `Flow.Publisher`，再交給實驗性 [Stream-Source](https://github.com/spring-projects-experimental/stream-source) 以 `Source.receiveNext()` / `next()` 拉取。`try` 區塊結束時關閉 source。Reactor 的 [`JdkFlowAdapter`](https://projectreactor.io/docs/core/release/api/reactor/adapter/JdkFlowAdapter.html) 是兩種 publisher API 之間的橋接器。

此串流同時受兩種 timeout 約束。`application-local.yaml` 的 `spring.mvc.async.request-timeout=2m` 是整體 MVC async request 上限。`AssistantController.taskDeltas()` 的 Reactor timeout 是相鄰模型文字 delta 間 30 秒。`src/main/resources/spring.properties` 的 `spring.http.response.flush.enabled=true` 啟用 Servlet response wrapper 對逐次 `OutputStream.flush()` 的支援。Framework 屬性由 classpath 根目錄的 `spring.properties` 載入，和 Boot YAML profile 分開。見 [Spring Properties 附錄](https://docs.spring.io/spring-framework/reference/appendix.html#spring-properties)和 [`ServletServerHttpResponse` Javadoc](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/http/server/ServletServerHttpResponse.html)。Stream-Source 是實驗性 pull-style library。這個範例展示單一 JVM 內 Reactor 到 JDK Flow 的橋接。

## 可重現檢查與限制

完整驗收指令見根目錄 [README 的驗收說明](../README.md#驗收)。下列 curl 不呼叫模型，可先檢查 endpoint 與 SSE framing。

```sh
curl -N http://localhost:8080/api/agent \
  -H 'Content-Type: application/json' \
  -H 'Accept: text/event-stream' \
  -d '{"threadId":"demo-thread","runId":"demo-run","protocolVersion":"1.0","messages":[{"id":"demo-message","role":"user","content":"準備週會簡報"}],"forwardedProps":{"mode":"sample"}}'
```

接著在頁面點「加入待辦」並重新載入，檢查真實 HTTP 與 PostgreSQL 往返。`deliversStartedEventBeforeTheWorkCanFinish` 用 JDK `HttpClient` 串流讀取，把 weather mock 暫停在 `CompletableFuture`。收到 `RUN_STARTED` 後才完成 future，接著斷言 `ACTIVITY_SNAPSHOT` 和 `RUN_FINISHED`。測試使用 mocked weather service，不外連 Open-Meteo。

`AssistantTests` 的 Ollama 分支以 `@MockitoBean(enforceOverride = true) ChatModel` 取代 Spring context 中的真實模型。測試先提供 `ChatOptions`，再 stub `ChatModel.stream(Prompt)` 回傳 `Flux<ChatResponse>`。回應包含跨多個 delta 的文字片段，讓片段邊界落在標題與步驟內容中。另一個案例先送一段文字再丟出 stream error，檢查伺服器送 `RUN_ERROR` 並保留已到達的 delta。測試仍會經過真實 `ChatClient`、AG-UI SSE 序列、A2UI snapshot 組裝、Stream-Source 和 Spring MVC 回應，只替換模型邊界。`@MockitoBean` 由 Spring Framework 測試支援提供，不需額外的 Spring AI 測試套件，也不會 mock `ChatClient` 本身。

這個做法對應 Spring AI 2.1.1 上游的 [`DefaultChatClientTests` fixture](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L87-L91) 與[串流測試](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L1480-L1496)。上游使用 Mockito mock `ChatModel`，stub `stream(Prompt)` 為有限 `Flux<ChatResponse>`，再讓真實 `ChatClient` 消費它。本專案再以 Spring Framework [`@MockitoBean`](https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-mockitobean.html) 將 mock 放進整合測試 context。

Testcontainers 測試 profile 保留 PostgreSQL 與 Redis。Todo 測試使用真 PostgreSQL 執行 HTTP CRUD 和持久化。`DemoApplicationTests` 的 Redis probe 對真 Redis 執行 PING/PONG。`contextLoads()` 單獨只確認 Spring context 能載入。mock 避免 Ollama image 與模型下載，卻不會把資料庫和快取的整合測試改成 mock。根目錄 [README](../README.md#驗收) 記錄完整報告數字和驗收指令。

獨立診斷時暫時移除 `spring.http.response.flush.enabled=true`，天氣分支的同一時序測試會在終端事件順序檢查失敗。恢復屬性後，完整 Testcontainers 測試通過。這項證據涵蓋 embedded Spring MVC/Tomcat 和受控 weather branch。

天氣 mode 僅允許臺北、臺中、高雄，按下「查詢天氣」才使用 Open-Meteo。回傳的是目前天氣模型值，時間解析度為 15 分鐘。免費 API 只適用非商業用途，見[文件](https://open-meteo.com/en/docs)和[條款](https://open-meteo.com/en/terms)。

OpenAI 的[智慧介面文章](https://openai.com/zh-Hant/index/gpt-6-for-everyone/)介紹以互動 UI 組合回答的產品概念。A2UI 是 schema-driven generative UI 協定，描述 component tree 和資料，再由 renderer 依 catalog 呈現。本頁以 A2UI operations 描述 surface，由 `@a2ui/web_core` 的 `MessageProcessor` 處理，再交給 `@a2ui/lit` 以 [Lit](https://lit.dev/docs/) 呈現。HTMX 則用伺服器產生的 HTML 片段更新 DOM，適合以片段為主的頁面。

## 版本查核

截至 2026-12-22，本專案鎖定版本與當日 Maven metadata、npm registry `dist-tags.latest` 查核一致。A2UI v1.0 是協定版本，npm 版號是 renderer/client 套件的獨立發行線。

| 元件 | 本專案版號 | 發行來源 |
| --- | --- | --- |
| Spring AI | 2.1.1 | [Maven Central BOM metadata](https://repo.maven.apache.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml) |
| Reactor Core | 3.9.1 | [Maven Central metadata](https://repo.maven.apache.org/maven2/io/projectreactor/reactor-core/maven-metadata.xml) |
| Stream-Source | 0.8.0 | [Maven metadata](https://repo.maven.apache.org/maven2/io/spring/streamsource/stream-source/maven-metadata.xml) · [專案說明](https://github.com/spring-projects-experimental/stream-source) |
| `@ag-ui/client` | 1.0.6 | [npm registry dist-tags](https://registry.npmjs.org/%40ag-ui%2fclient) |
| `@a2ui/lit` | 0.17.2 | [npm registry dist-tags](https://registry.npmjs.org/%40a2ui%2flit) |
| `@a2ui/web_core` | 0.19.0 | [npm registry dist-tags](https://registry.npmjs.org/%40a2ui%2fweb_core) |
| Lit | 3.3.3 | [npm registry dist-tags](https://registry.npmjs.org/lit) |
| Zod | 4.6.7 | [npm registry dist-tags](https://registry.npmjs.org/zod) |
| esbuild | 0.28.2 | [npm registry dist-tags](https://registry.npmjs.org/esbuild) |

Spring AI 2.1.1、Reactor 3.9.1 和 Stream-Source 0.8.0 來自 Gradle runtime dependency resolution。前端各版號與 lockfile 一致。完整 pins 見 [build.gradle](../build.gradle)、[package.json](../frontend/package.json) 和 [package-lock.json](../frontend/package-lock.json)。

## 主要來源

- [AG-UI HttpAgent](https://docs.ag-ui.com/sdk/js/client/http-agent) 與 [A2UI middleware activity 慣例](https://github.com/ag-ui-protocol/ag-ui/blob/main/middlewares/a2ui-middleware/src/index.ts)
- [A2UI v1.0 規格](https://a2ui.org/specification/v1.0-a2ui/) 和 [A2UI Lit authoring](https://a2ui.org/guides/authoring-universal-components/)
- [Spring Boot virtual threads](https://docs.spring.io/spring-boot/reference/features/task-execution-and-scheduling.html)、[Spring MVC async processing](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html)、[Framework `spring.properties`](https://docs.spring.io/spring-framework/reference/appendix.html#spring-properties) 與 [`ServletServerHttpResponse` Javadoc](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/http/server/ServletServerHttpResponse.html)
- [Spring AI Ollama chat](https://docs.spring.io/spring-ai/reference/integrations/models/ollama/chat.html)、[Spring AI 2.1.1 ChatModel stream interface](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-model/src/main/java/org/springframework/ai/chat/model/ChatModel.java#L44-L66)、[上游 `DefaultChatClientTests` mock setup](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L87-L91) 與 [stream fixture](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L1480-L1496)、[Spring Framework `@MockitoBean`](https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-mockitobean.html)、[Spring Data Redis](https://docs.spring.io/spring-data/redis/reference/redis.html)、[Qwen2.5 0.5B](https://ollama.com/library/qwen2.5:0.5b)、[Stream-Source](https://github.com/spring-projects-experimental/stream-source)
