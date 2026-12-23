# 助理串流的整合邊界

這頁補充 [README 的操作教學](../README.md#一次助理-delta-如何成為可點擊卡片)，聚焦於協定承載、前端 action 和可重現檢查。

## 協定和套件版號

瀏覽器用 `@ag-ui/client` 的 [`HttpAgent`](https://docs.ag-ui.com/sdk/js/client/http-agent) 以 HTTP POST 傳一則 user message 到 `/api/agent`，並解析 SSE 事件。AG-UI 1.0 的 [HTTP+SSE binding](https://docs.ag-ui.com/spec/1.0/basic/transports/http-sse) 定義 POST JSON run input 和 `text/event-stream` 回應。SDK 在 request 帶 `protocolVersion: "1.0"`。此端點是本專案的單輪子集。請求包含 `threadId`、`runId` 和一則 `messages`。輸入格式錯誤或操作不受支援時，在串流開始前回 HTTP 400。

每次成功 run 會送 `RUN_STARTED` 和 `RUN_FINISHED`。拆解任務時先送文字 start/content/end，再送 A2UI surface snapshot。查詢天氣時直接送 snapshot。發生串流中錯誤時送 `RUN_ERROR`。事件由 [AssistantController](../src/main/java/com/example/demo/assistant/AssistantController.java) 寫入，Stream-Source 只逐筆提供文字 delta。

本範例把 A2UI v1.0 operations 放進 AG-UI `ACTIVITY_SNAPSHOT` 的 `content.a2ui_operations`，並設 `activityType: "a2ui-surface"`。文字 delta 是內容進度，不會自行建立卡片，最終 snapshot 才宣告 UI surface 和元件。`activityType` 名稱參考 [AG-UI A2UI middleware 慣例](https://github.com/ag-ui-protocol/ag-ui/blob/main/middlewares/a2ui-middleware/src/index.ts)。這是應用程式的傳輸約定。A2UI v1.0 定義與傳輸無關的 JSON UI message semantics，AG-UI 是可承載它的其中一種 binding。A2UI protocol 版號和 npm package 版號各自獨立。

| 邊界 | 本專案實際作法 |
| --- | --- |
| AG-UI request | `HttpAgent` 送單輪 POST/SSE，`AssistantController.AgentRequest` 做 Bean Validation |
| SSE delta | `OutputStream` 寫 `data: JSON` 和空行。`RUN_FINISHED` 帶 `virtualThread` 觀察值 |
| Reactor 到 Stream-Source | 兩種任務來源共用 `Flux<String>` → `JdkFlowAdapter` → `FlowSourceAdapter` → `Source<String>` |
| A2UI surface | Basic Catalog 的 `Column`、`Text` 和本地 `SuggestionStep` |
| 使用者 action | `dispatchAction` → `DayfoldApp.handleA2uiAction` → `POST /api/todos` |
| 任務來源 | `dev,local` 透過 Spring AI 呼叫 Ollama，`dev,mock,local` 將輸入帶入模板 |

## 模型、輸入與回覆上限

[Spring AI 2.1.1 的 Ollama 設定](https://docs.spring.io/spring-ai/reference/integrations/models/ollama/chat.html) 直接放在 `spring.ai.ollama.chat` 下。預設為 [Twinkle AI 的 Gemma 3 4B T1](https://ollama.com/TwinkleAI/gemma-3-4B-T1-it)（`TwinkleAI/gemma-3-4B-T1-it`）。本例設 `temperature: 0`，讓相同任務的示範結果比較一致。這個版本的 `ollama show` 列出文字生成和工具呼叫，沒有列出思考模式，因此省略 `think`。換用支援[思考模式](https://docs.ollama.com/capabilities/thinking)的模型時，可依 [README](../README.md#啟動設定) 調整。

| 檢查位置 | 限制 | 作用 |
| --- | --- | --- |
| 首頁與 `Message.content` | 2,000 個 UTF-16 單元 | 去除前後空白後計算長度。頁面保留超長輸入並停用送出，直接呼叫 API 則在 SSE 開始前回 HTTP 400。部分 emoji 會佔兩個單元。 |
| Ollama 的 `num-ctx` | 8,192 tokens | 系統提示、聊天模板、使用者文字和生成內容共用。 |
| Ollama 的 `num-predict` | 1,024 tokens | 單次生成上限，遇到結束標記可提早停止。原本的 96 是專案設定。 |
| `AssistantController` | 2,048 個 UTF-16 單元 | 限制串流文字緩衝區，為清單編號、換行與前言留空間。 |
| `parseSteps` 與 Todo API | 每筆標題 200 個 UTF-16 單元 | 最多顯示三項，超長項目不會成為卡片。 |

例如模型先寫「以下是三項建議」，再列出三個編號步驟。文字事件會照原樣串流。產生卡片時優先採用編號或項目符號開頭的行，避免前言佔掉一個步驟。沒有清單符號時才逐行處理。詳見 [Java 字串長度](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/String.html)、[Jakarta Validation](https://jakarta.ee/specifications/bean-validation/3.1/jakarta-validation-spec-3.1) 與 [Ollama 參數](https://docs.ollama.com/modelfile)。

預設的模型下載策略是 `never`。使用 `dev,local` 前，請先手動執行 `./scripts/pull-ollama-model.sh`。使用 `dev,mock,local` 和跑自動化測試都不用下載模型。各尺寸與實際驗證範圍見[模型選擇筆記](crud-research.md#ollama-模型與實際檢查)。

## 在本機模擬任務拆解

依照[快速啟動](../README.md#快速啟動)執行 `dev,mock,local`。首頁預填「安排台南旅行」，可以直接按 **拆解任務** 或先修改內容。使用者送出任務後，伺服器依啟動時的 Spring profiles 產生建議。切換環境只需要重啟 `bootRun`，前端程式與任務請求完全相同。

[首頁程式](../src/main/resources/static/app.js) 在建構子設定 `this.prompt` 的初始值，透過 [Lit 的 `.value` 綁定](https://lit.dev/docs/templates/expressions/#property-expressions) 填入可編輯的文字。`placeholder` 只在欄位清空時提供提示。2026-12-23 以 Lit 3.3.3 和 Chrome 實測，載入首頁沒有送出任務，清空時按鈕會停用，切換到天氣再回來會保留修改。

| Spring profiles | `RUN_FINISHED.result.mode` | 送出任務後的結果 |
| --- | --- | --- |
| `dev,local` | `ollama` | Spring AI 串流回傳本機模型的建議 |
| `dev,mock,local` | `mock` | 顯示「模擬結果 · 未呼叫模型」和三個套用模板的步驟 |

```sh
curl -N http://localhost:8080/api/agent \
  -H 'Content-Type: application/json' -H 'Accept: text/event-stream' \
  -d '{"threadId":"demo","runId":"demo-run","protocolVersion":"1.0","messages":[{"id":"m1","role":"user","content":"安排台南旅行"}]}'
```

在模擬環境中，第一張卡片的標題為 `確認「安排台南旅行」的目標與期限`。模板把換行改成空格，最多保留任務前 80 個 Unicode 碼點，為標題長度限制保留空間。按 **加入待辦** 才會儲存建議。

[AG-UI 1.0 Run Input](https://docs.ag-ui.com/spec/1.0/basic/run-input) 允許省略 `forwardedProps`，由應用程式定義其內容。此專案只用 `forwardedProps.mode` 表達操作。省略或傳 `task` 時拆解任務，傳 `weather` 時查詢天氣。傳入 `mock`、`ollama` 或舊的 `sample` 都會觸發 [Spring MVC 驗證](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-validation.html)，回傳 HTTP 400 和 ProblemDetail。

回應中的 `result.mode` 是本專案用來標記實際來源的欄位。前端收到 [AG-UI 完成事件](https://docs.ag-ui.com/concepts/events) 後才用它標示模擬結果。頁面載入時不用查詢設定，也不會自動發出模型請求。

開發用的 `mock` 不執行 Spring AI 推論。整合測試另用 `@MockitoBean` 取代 `ChatModel`，才能獨立驗證真正的 `ChatClient` 呼叫路徑。詳見[啟動設定和實測](crud-research.md#執行設定與開發啟動)。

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

[MVC 非同步請求](https://docs.spring.io/spring-boot/appendix/application-properties/index.html#application-properties.web.spring.mvc.async.request-timeout)整體上限為 2 分鐘。`taskDeltas()` 用 [Reactor 3.9.1 的 `Flux.timeout`](https://projectreactor.io/docs/core/release/api/reactor/core/publisher/Flux.html) 分開計時。第一次要載入模型並讀完提示，最多等 90 秒。收到首段文字後，片段間最多等 30 秒。若模型逾時且串流仍可寫入，`RUN_ERROR` 會建議縮短輸入或稍後重試。`StreamingResponseBody` flush 和時序測試的 A/B 說明見[研究筆記](crud-research.md#javadoc-與-sse-flush-實測)。Stream-Source 是實驗性 pull-style library。這個範例展示單一 JVM 內 Reactor 到 JDK Flow 的橋接。

## 可重現檢查與限制

完整驗收指令見根目錄 [README 的驗收說明](../README.md#驗收)。先用[同一份任務請求](#在本機模擬任務拆解)對照兩組 profiles 的建議來源。以下請求會在兩種環境都呼叫 Open-Meteo，成功時會收到 `RUN_STARTED`、`ACTIVITY_SNAPSHOT` 和 `RUN_FINISHED`。

```sh
curl -N http://localhost:8080/api/agent \
  -H 'Content-Type: application/json' -H 'Accept: text/event-stream' \
  -d '{"threadId":"demo","runId":"weather-1","protocolVersion":"1.0","messages":[{"id":"m2","role":"user","content":"臺北"}],"forwardedProps":{"mode":"weather"}}'
```

在首頁送出任務後，點「加入待辦」並重新載入，檢查真實 HTTP 與 PostgreSQL 往返。`deliversStartedEventBeforeTheWorkCanFinish` 用 JDK `HttpClient` 串流讀取，把 weather mock 暫停在 `CompletableFuture`。收到 `RUN_STARTED` 後才完成 future，接著斷言 `ACTIVITY_SNAPSHOT` 和 `RUN_FINISHED`。測試使用 mocked weather service，不外連 Open-Meteo。

`AssistantTests` 以 `@Autowired` 注入 `ChatModel` 和 `WeatherService` mock，只在各案例設定 stub。Ollama 分支 stub `ChatModel.stream(Prompt)` 回傳含多個 delta 的 `Flux<ChatResponse>`。另一案例在部分輸出後產生 stream error，檢查 `RUN_ERROR` 並保留已送達的 delta。請求仍經過真實 `ChatClient`、AG-UI SSE、A2UI snapshot 組裝、Stream-Source 和 Spring MVC，只替換模型與天氣邊界。測試設定見[研究筆記](crud-research.md#測試中保留真資料服務並替換模型)。

這個做法對應 Spring AI 2.1.1 上游的 [`DefaultChatClientTests` fixture](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L87-L91) 與[串流測試](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L1480-L1496)。上游使用 Mockito mock `ChatModel`，stub `stream(Prompt)` 為有限 `Flux<ChatResponse>`，再讓真實 `ChatClient` 消費它。本專案再以 Spring Framework [`@MockitoBean`](https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-mockitobean.html) 將 mock 放進整合測試 context。

Testcontainers 保留 PostgreSQL 和 Redis，`contextLoads()` 只確認應用程式能載入。`WeatherServiceTests` 和 `MockAssistantTests` 都無須啟動 Spring 上下文。其餘測試設定和資料清理細節見[研究筆記](crud-research.md#測試中保留真資料服務並替換模型)。

時序測試 `deliversStartedEventBeforeTheWorkCanFinish` 確認 `RUN_STARTED` 會先於尚未完成的 weather 工作送達。Spring MVC response flush 和 A/B 結果見[研究筆記](crud-research.md#javadoc-與-sse-flush-實測)。

天氣查詢僅允許臺北、臺中、高雄，按下「查詢天氣」才使用 Open-Meteo。回傳的是目前天氣模型值，時間解析度為 15 分鐘。免費 API 只適用非商業用途，見[文件](https://open-meteo.com/en/docs)和[條款](https://open-meteo.com/en/terms)。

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
- [Spring AI Ollama chat](https://docs.spring.io/spring-ai/reference/integrations/models/ollama/chat.html)、[Spring AI 2.1.1 ChatModel stream interface](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-model/src/main/java/org/springframework/ai/chat/model/ChatModel.java#L44-L66)、[上游 `DefaultChatClientTests` mock setup](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L87-L91) 與 [stream fixture](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L1480-L1496)、[Spring Framework `@MockitoBean`](https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-mockitobean.html)、[Spring Data Redis](https://docs.spring.io/spring-data/redis/reference/redis.html)、[Twinkle AI 模型卡](https://huggingface.co/twinkle-ai/gemma-3-4B-T1-it)、[Stream-Source](https://github.com/spring-projects-experimental/stream-source)
