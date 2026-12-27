# 助理串流的整合邊界

這頁補充 [README 的操作教學](../README.md#一次助理-delta-如何成為可點擊卡片)，聚焦於協定承載、前端 action 和可重現檢查。

## 協定和套件版號

瀏覽器用 `@ag-ui/client` 的 [`HttpAgent`](https://docs.ag-ui.com/sdk/js/client/http-agent) 以 HTTP POST 傳一則 user message 到 `/api/agent`，並解析 SSE 事件。AG-UI 1.0 的 [HTTP+SSE binding](https://docs.ag-ui.com/spec/1.0/basic/transports/http-sse) 定義 POST JSON run input 和 `text/event-stream` 回應。SDK 在 request 帶 `protocolVersion: "1.0"`。此端點是本專案的單輪子集。請求包含 `threadId`、`runId` 和一則 `messages`。輸入格式錯誤或操作不受支援時，在串流開始前回 HTTP 400。

每次成功 run 會送 `RUN_STARTED` 和 `RUN_FINISHED`。任務建議逐筆完整後，在文字串流期間送 A2UI activity；每個 activity 有獨立 `messageId`。天氣查詢直接送 A2UI activity。發生串流中錯誤時送 `RUN_ERROR`。事件由 [AssistantController](../src/main/java/com/example/demo/assistant/AssistantController.java) 寫入，Stream-Source 只逐筆提供文字 delta。

本範例把 A2UI v1.0 operations 放進 AG-UI `ACTIVITY_SNAPSHOT` 的 `content.a2ui_operations`，並設 `activityType: "a2ui-surface"`。文字 delta 和 A2UI activity 交錯傳送。第一筆任務 activity 建立 UI surface 和元件；後續 activity 只更新累計元件。`activityType` 名稱參考 [AG-UI A2UI middleware 慣例](https://github.com/ag-ui-protocol/ag-ui/blob/main/middlewares/a2ui-middleware/src/index.ts)。這是應用程式的傳輸約定。A2UI v1.0 定義與傳輸無關的 JSON UI message semantics，AG-UI 是可承載它的其中一種 binding。A2UI protocol 版號和 npm package 版號各自獨立。Spring AI 的 [Craig Walls 進度範例](https://www.linkedin.com/pulse/spring-ai-recipe-reporting-agent-execution-progress-craig-walls-qzngc/)用 `GraphAgent` listener 顯示 graph 內 agent 的執行路徑。本例沒有 `GraphAgent`；本例的 `STEP_STARTED` 和 `STEP_FINISHED` 是 AG-UI run 中的應用程式步驟。事件型別和 run 完成語意見 [AG-UI events](https://docs.ag-ui.com/concepts/events)。

| 邊界 | 本專案實際作法 |
| --- | --- |
| AG-UI request | `HttpAgent` 送單輪 POST/SSE，`AssistantController.AgentRequest` 做 Bean Validation |
| SSE delta | `OutputStream` 寫 `data: JSON` 和空行。`RUN_FINISHED` 帶 `virtualThread` 觀察值 |
| Reactor 到 Stream-Source | 兩種任務來源共用 `Flux<String>` → `JdkFlowAdapter` → `FlowSourceAdapter` → `Source<String>` |
| A2UI surface | Basic Catalog 的 `Column`、`Text` 和本地 `SuggestionStep`。任務每筆完整建議送一個 activity，元件 ID 穩定並累計更新 |
| 使用者 action | Lit checkbox action 更新 `/selected/stepN`。`RUN_FINISHED` 後確認才逐筆呼叫 `POST /api/todos` |
| 任務來源 | `dev,local` 每次只呼叫使用者選定的模型。`dev,mock,local` 將輸入帶入模板 |

## 看懂一次任務的 JSON

首頁的 **執行紀錄** 可展開檢視經篩選的 A2UI JSON、元件樹、Surface dataModel 和本地 Action。任務與天氣模式都會列出 A2UI 操作；任務模式另列勾選 Action。紀錄有長度上限，超出時會標示截斷。要看原始 SSE frame，送出前開啟開發者工具的 Network，查看 `POST /api/agent` 的 Response 或 EventStream。README 的 curl 範例會另送一次請求。以下只節錄部分事件和欄位，欄位名稱與巢狀位置對應實際輸出。

請求由 `@ag-ui/client` 的 `HttpAgent` 建立。`threadId` 是對話識別值，`runId` 是本次執行識別值，`messages` 放使用者任務。AG-UI SDK 也會傳 `protocolVersion`。

```json
{
  "threadId": "demo",
  "runId": "demo-run",
  "protocolVersion": "1.0",
  "messages": [{"id": "m1", "role": "user", "content": "安排台南旅行"}]
}
```

伺服器先送 AG-UI `RUN_STARTED`，後續文字事件以 `delta` 逐段傳送。以下節錄 `RUN_STARTED` 和一段文字事件。實際 SSE 每個 `data` frame 之間有空行，模擬文字沒有編號前綴。

```text
data: {"type":"RUN_STARTED","threadId":"demo","runId":"demo-run","protocolVersion":"1.0"}

data: {"type":"TEXT_MESSAGE_CONTENT","messageId":"message-id","delta":"確認「安排台南旅行」的目標與期限\n"}
```

第一筆完整建議抵達時，Controller 在文字串流期間建立標準 AG-UI `ACTIVITY_SNAPSHOT`。每筆 activity 的 `messageId` 各自獨立。`activityType` 的 `a2ui-surface` 值和 `content.a2ui_operations` 欄位是本專案的承載約定。首筆內含兩筆 A2UI v1.0 操作；後續 activity 只含累計更新的 `updateComponents`。

```json
{
  "type": "ACTIVITY_SNAPSHOT",
  "messageId": "activity-1",
  "activityType": "a2ui-surface",
  "replace": true,
  "content": {"a2ui_operations": [
    {"version":"1.0","createSurface":{"surfaceId":"assistant","catalogId":"https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json","sendDataModel":true,"dataModel":{"selected":{"step1":false}}}},
    {"version":"1.0","updateComponents":{"surfaceId":"assistant","components":[
      {"id":"root","component":"Column","children":["step1"]},
      {"id":"step1","component":"SuggestionStep","@catalogId":"urn:dayfold:todo:v1","title":"確認「安排台南旅行」的目標與期限"}
    ]}}
  ]}
}
```

下一筆 activity 使用新的 `messageId`，只送一個 `updateComponents` operation。更新的 `root.children` 與元件陣列保留先前建議，再附加新步驟：

```json
{"type":"ACTIVITY_SNAPSHOT","messageId":"activity-2","activityType":"a2ui-surface","replace":true,"content":{"a2ui_operations":[{"version":"1.0","updateComponents":{"surfaceId":"assistant","components":[{"id":"root","component":"Column","children":["step1","step2"]},{"id":"step1","component":"SuggestionStep","@catalogId":"urn:dayfold:todo:v1","title":"確認「安排台南旅行」的目標與期限"},{"id":"step2","component":"SuggestionStep","@catalogId":"urn:dayfold:todo:v1","title":"整理交通與住宿資料"}]}}]}}
```

`createSurface.dataModel` 先帶入 `/selected/step1: false`。前端建立 task surface 後，使用 `updateDataModel` 將 `/selected/step1`、`/selected/step2`、`/selected/step3` 都初始化為 `false`。後續 `updateComponents` 不寫 data model，因此不會重置使用者的勾選。

Controller 的 `taskOperations` 和 `weatherOperations` 建立元件樹，再由 `A2uiSurface.messages()` 產生 A2UI 操作。`activity` 包裝操作，每次產生新的 `messageId`。前端 `receiveAgentEvent` 把 `a2ui_operations` 交給 `MessageProcessor`。`@a2ui/lit` renderer 依註冊的 catalog 顯示元件。首頁「執行紀錄」檢視經篩選的 A2UI JSON、元件樹和 Surface dataModel；任務模式另列本地 Action。checkbox 透過本地 action 更新 `/selected/stepN`。收到 `RUN_FINISHED` 後，確認 handler 逐筆呼叫既有 Todo API。生成建議本身不會寫入資料庫。

這幾個名稱負責不同工作。Spring AI 的 `ChatClient` 和選定的 `ChatModel` 產生任務文字，不定義本例的瀏覽器事件面板或 A2UI payload。AG-UI 定義 agent 和前端之間的執行事件及 HTTP+SSE 傳輸。A2UI 定義以 JSON 描述 surface 和元件的格式。Lit 是頁面元件和渲染技術，`@a2ui/lit` 依 A2UI 資料建立 Lit 元件。這是本專案組合方式，不代表 Spring AI 原生支援 A2UI。

## 模型、輸入與回覆上限

[OllamaSettings](../src/main/java/com/example/demo/assistant/OllamaSettings.java) 讀取 `spring.ai.ollama.chat` 下的參數並組成 [Spring AI 2.1.1 的 OllamaChatOptions](https://docs.spring.io/spring-ai/reference/integrations/models/ollama/chat.html#_manual_configuration)。這些參數只套用於 Ollama。預設為 [Twinkle AI 的 Gemma 3 4B T1](https://ollama.com/TwinkleAI/gemma-3-4B-T1-it)（`TwinkleAI/gemma-3-4B-T1-it`）。本例設 `temperature: 0`，讓相同任務的示範結果比較一致。這個版本的 `ollama show` 列出文字生成和工具呼叫，沒有列出思考模式，因此省略 `think`。換用支援[思考模式](https://docs.ollama.com/capabilities/thinking)的模型時，可依 [README](../README.md#啟動設定) 調整。

| 檢查位置 | 限制 | 作用 |
| --- | --- | --- |
| 首頁與 `Message.content` | 2,000 個 UTF-16 單元 | 去除前後空白後計算長度。頁面保留超長輸入並停用送出，直接呼叫 API 則在 SSE 開始前回 HTTP 400。部分 emoji 會佔兩個單元。 |
| Ollama 的 `num-ctx` | 8,192 tokens | 系統提示、聊天模板、使用者文字和生成內容共用。 |
| Ollama 的 `num-predict` | 1,024 tokens | 單次生成上限，遇到結束標記可提早停止。原本的 96 是專案設定。 |
| `AssistantController` | 2,048 個 UTF-16 單元 | 限制串流文字緩衝區，為清單編號、換行與前言留空間。 |
| `parseSteps` 與 Todo API | 每筆標題 200 個 UTF-16 單元 | 最多顯示三項，超長項目不會成為卡片。 |

例如模型先寫「以下是三項建議」，再列出三個編號步驟。文字事件照原樣串流。只有完整且符合標題限制的行才成為建議，卡片會在該行完成後立即更新。優先採用編號或項目符號開頭的行，避免前言佔掉一個步驟；沒有清單符號時才逐行處理。詳見 [Java 字串長度](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/String.html)、[Jakarta Validation](https://jakarta.ee/specifications/bean-validation/3.1/jakarta-validation-spec-3.1) 與 [Ollama 參數](https://docs.ollama.com/modelfile)。

只有手動執行 `./scripts/pull-ollama-model.sh` 才會下載預設模型。使用雲端供應商、執行 `dev,mock,local` 和跑自動化測試都不用下載模型。各尺寸與實際驗證範圍見[模型選擇筆記](crud-research.md#ollama-模型與實際檢查)。

## 在本機模擬任務拆解

依照[快速啟動](../README.md#快速啟動)執行 `dev,mock,local`。首頁預填「安排台南旅行」，可以直接按 **拆解任務** 或先修改內容。這個環境沒有模型選單。要測試本機或雲端模型，請停止 `bootRun`，以 `dev,local` 重啟，之後即可[逐次選擇供應商](#每次任務選一家-ai-供應商)。

[首頁程式](../src/main/resources/static/app.js) 在建構子設定 `this.prompt` 的初始值，透過 [Lit 的 `.value` 綁定](https://lit.dev/docs/templates/expressions/#property-expressions) 填入可編輯的文字。`placeholder` 只在欄位清空時提供提示。2026-12-23 以 Lit 3.3.3 和 Chrome 實測，載入首頁沒有送出任務，清空時按鈕會停用，切換到天氣再回來會保留修改。

| Spring profiles | `RUN_FINISHED.result.mode` | 送出任務後的結果 |
| --- | --- | --- |
| `dev,local` | `ollama` | Spring AI 串流回傳本機模型的建議。下方範例省略供應商，使用預設本機模型。 |
| `dev,local` | `openai`、`anthropic` 或 `google-genai` | 使用所選模型與單次金鑰取得建議 |
| `dev,mock,local` | `mock` | 顯示「模擬結果 · 未呼叫模型」和三個套用模板的步驟 |

```sh
curl -N http://localhost:8080/api/agent \
  -H 'Content-Type: application/json' -H 'Accept: text/event-stream' \
  -d '{"threadId":"demo","runId":"demo-run","protocolVersion":"1.0","messages":[{"id":"m1","role":"user","content":"安排台南旅行"}]}'
```

在模擬環境中，第一張卡片的標題為 `確認「安排台南旅行」的目標與期限`。模板把換行改成空格，最多保留任務前 80 個 Unicode 碼點，為標題長度限制保留空間。完整建議會逐筆出現；等 `RUN_FINISHED` 後，勾選建議並按 **加入已選取 N 項** 才會儲存。

[AG-UI 1.0 Run Input](https://docs.ag-ui.com/spec/1.0/basic/run-input) 允許省略 `forwardedProps`，由應用程式定義其內容。本專案用 `forwardedProps.mode` 表達操作，`forwardedProps.provider` 指定供應商。省略或傳 `task` 時拆解任務，傳 `weather` 時查詢天氣。若把 `mode` 填為 `mock`、`ollama` 或舊的 `sample`，會觸發 [Spring MVC 驗證](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-validation.html)，回傳 HTTP 400 和 ProblemDetail。

回應中的 `result.mode` 是本專案用來標記實際來源的欄位。前端收到 [AG-UI 完成事件](https://docs.ag-ui.com/concepts/events) 後才用它標示這次的結果。載入頁面時只向應用程式讀取模型選項，不會連線到模型服務。

開發用的 `mock` 不執行 Spring AI 推論。整合測試另用 `@MockitoBean` 取代 `ChatModelFactory`，才能獨立驗證真正的 `ChatClient` 呼叫路徑。詳見[啟動設定和實測](crud-research.md#執行設定與開發啟動)。

## 頁首場景的本地詞表

2026-12-27 保留瀏覽器端的小型詞表，讓輸入任務時立即預覽相關插畫，不必等待 AI、增加請求或引入依賴。程式先對輸入做 NFKC 正規化並轉小寫，再依序測試演唱會、休假、旅行的關鍵字與英文詞形；找到第一個符合項目就設定頁首 `data-scene`，都沒符合時回到預設山景。輸入事件會略過仍在組字中的內容，並在組字結束或表單送出時再判斷。

這是有限的字詞比對，不理解語意；多種詞同時出現時由上述順序決定，未收錄的說法不會切換場景。清空欄位會即時回到預設山景。減少動態效果的使用者不會看到頁首淡入轉場，狀態點也不會呼吸動畫，因為樣式依 `prefers-reduced-motion` 停用這些效果。

實作分布在 [app.js](../src/main/resources/static/app.js)（詞表和輸入事件）、[index.html](../src/main/resources/static/index.html)（山景與三張場景插畫）及 [styles.css](../src/main/resources/static/styles.css)（場景顯示、淡入與減少動態效果）。場景只改頁首視覺狀態，不改 A2UI；天氣 surface 仍使用原本 `/weather` data model 和伺服器回傳的城市、天氣、溫度、濕度、風速、時間與來源欄位。

參考 [MDN：`prefers-reduced-motion`](https://developer.mozilla.org/en-US/docs/Web/CSS/@media/prefers-reduced-motion)、[MDN：`InputEvent.isComposing`](https://developer.mozilla.org/en-US/docs/Web/API/InputEvent/isComposing) 和 [A2UI v1.0 規格](https://a2ui.org/specification/v1.0-a2ui/)。

## 為什麼不能直接用 HTMX 訂閱 `/api/agent`？

兩種做法都能用 SSE 傳送更新，發出請求的方式和瀏覽器收到的資料卻不同。這個範例用 Lit 顯示 A2UI 元件。若頁面由伺服器產生，也可以考慮 [Spring MVC 的 HTML 片段](https://docs.spring.io/spring-framework/reference/web/webmvc-view/mvc-fragments.html)與 [HTMX 的 SSE 擴充套件](https://htmx.org/extensions/sse/)。

| 步驟 | 目前的 AG-UI 與 A2UI | 可選的 HTMX 方案 |
| --- | --- | --- |
| 發出請求 | `HttpAgent` 以 `POST /api/agent` 送出 JSON | 瀏覽器的 `EventSource` 以 GET 訂閱既有工作 |
| 更新畫面 | 讀取 SSE `data` 內的 JSON，依 `type` 處理文字或 A2UI 快照 | 依 SSE 的 `event` 名稱，將 `data` 內的 HTML 片段放入指定區域 |
| 結束串流 | `RUN_FINISHED` 或 `RUN_ERROR` 結束本次執行 | 以下範例約定收到 `done` 時關閉連線 |

`TEXT_MESSAGE_END` 只代表一則文字訊息結束。任務卡片 activity 會在文字串流中逐筆送達，因此客戶端仍須讀取到 `RUN_FINISHED` 或 `RUN_ERROR` 才能判定整次執行結果。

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

伺服器傳 A2UI 元件資料。`SuggestionStep` 把 title 當文字顯示，checkbox 由自訂 Lit 元件呈現。元件 action 只更新 surface data model 的選取值。收到 `RUN_FINISHED` 後，頁面才逐筆呼叫 Todo REST API；Todo API 會再次驗證輸入。

A2UI component id 使用 `step1`、`weather0` 這類識別值。v1.0 規格的識別值遵守 Unicode identifier 規則，`step-1` 含連字號而不符合。自訂 `SuggestionStep` 宣告 `@catalogId: "urn:dayfold:todo:v1"`。頁面註冊相同 catalog，透過公開的 `dispatchAction` callback 回傳本地 action。A2UI catalog 描述 renderer 可呈現的元件。參考 [A2UI v1.0](https://a2ui.org/specification/v1.0-a2ui/) 和[自訂 Lit 元件指南](https://a2ui.org/guides/authoring-universal-components/)。

<a id="java-社群套件能簡化這個範例嗎"></a>

## 用 Java 組合 A2UI 畫面

`A2uiSurface`、`Column`、`Text` 和 `CatalogLeaf` 是本專案的教學型純 Java 元件樹。它不依賴 Spring、AG-UI 或 AI。它只實作本例用到的元件與兩種 A2UI v1.0 訊息，不是完整 SDK。

### 建立元件樹

`A2uiSurface.create` 固定採用 A2UI Basic Catalog。根元件 ID 必須是 `root`。用巢狀 Java 物件組合 `Column` 和 `Text`。應用程式用 `CatalogLeaf` 加入自訂 catalog 元件。

```java
import java.util.Map;

import com.example.demo.a2ui.A2uiSurface;
import com.example.demo.a2ui.CatalogLeaf;
import com.example.demo.a2ui.Column;
import com.example.demo.a2ui.Text;
import tools.jackson.databind.json.JsonMapper;

class A2uiExample {
	public static void main(String[] args) throws Exception {
		var surface = A2uiSurface.create("assistant", Column.of("root",
				Text.of("heading", "旅行建議"),
				new CatalogLeaf("step1", "SuggestionStep", "urn:dayfold:todo:v1",
						Map.of("title", "查詢交通"))));
		var json = JsonMapper.builder().build();
		System.out.println(json.writeValueAsString(surface.messages()));
	}
}
```

這段程式印出兩筆 A2UI v1.0 message。第一筆建立 surface，第二筆送出攤平後的元件清單。`children` 欄位只放 ID，renderer 依 ID 組回階層。

```json
[
  {
    "version": "1.0",
    "createSurface": {
      "surfaceId": "assistant",
      "catalogId": "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json"
    }
  },
  {
    "version": "1.0",
    "updateComponents": {
      "surfaceId": "assistant",
      "components": [
        {"id": "root", "component": "Column", "children": ["heading", "step1"]},
        {"id": "heading", "component": "Text", "text": "旅行建議"},
        {"id": "step1", "component": "SuggestionStep", "@catalogId": "urn:dayfold:todo:v1", "title": "查詢交通"}
      ]
    }
  }
]
```

`Component` 是 sealed interface，只允許 `Column`、`Text` 和 `CatalogLeaf`。套件用窮盡 switch 編碼每一種型別。建構子檢查 root、重複 ID、必要欄位和自訂欄位。ID 與自訂屬性名稱使用 `[A-Za-z_][A-Za-z0-9_]*` ASCII 子集。A2UI 規格依 UAX #31 接受 Unicode 識別值，所以本例範圍更窄。

`CatalogLeaf` 使用 `Map<String, String>`，不替通用元件預設 `title`。它拒絕 `id`、`component`、`catalogId` 和任何 `@` 開頭欄位，也拒絕保留元件 `Surface` 和冒用 Basic Catalog 的 catalog ID。助理 Controller 的 `suggestionStep(id, title)` 工廠只建立 `SuggestionStep`，要求 title 非空白且最多 200 個 UTF-16 單元。

`CatalogLeaf.catalogId` 只覆寫該元件使用的 catalog。它不會改變 root `Column`、`Text` 或同一棵樹其他元件的 catalog。本例的 renderer 註冊 `urn:dayfold:todo:v1`，所以只有 `SuggestionStep` 使用該 catalog。renderer 必須提供相同 catalog 定義才能呈現自訂元件。

### 看任務與天氣怎麼使用

`AssistantController.taskOperations` 緩衝文字片段，只在完整行驗證後加入累計的 `SuggestionStep` 元件樹。模型正常結束時，解析器也會處理最後一行，即使最後一行沒有換行。首筆使用 `messages(true, dataModel)` 建立 surface 並啟用 `sendDataModel`；後續只取元件更新。頁面以 `/selected/step1`、`/selected/step2` 和 `/selected/step3` 保存勾選值，初始皆為 `false`。自訂 Lit checkbox 用 A2UI action 更新對應值。收到 `RUN_FINISHED` 後，確認按鈕才逐筆呼叫 Todo API。HTTP 4xx 會把該項標記為失敗並允許重試；逾時或其他結果不明時，前端重新讀取 Todo 清單並標記為待確認，不會重送該項。先由使用者核對清單，再決定後續處理。

`weatherOperations` 建立 `weather` surface 的 `Column` root 和七個 `Text` 元件，並以一次 `updateDataModel` 更新 `/weather`。每個 `Text.text` 使用 A2UI v1.0 `@path`，例如：

```json
{"version":"1.0","updateDataModel":{"surfaceId":"weather","path":"/weather","value":{"city":"臺北","condition":"多雲","temperature":"氣溫 22.5 °C","humidity":"濕度 70%","windSpeed":"風速 8.2 km/h","time":"資料時間 2026-12-22T10:00","source":"資料來源 Open-Meteo"}}}
```

資料更新後，前端用 `MessageProcessor.getRendererDataModel("1.0")` 讀取 renderer data model，依每個 `Text.text["@path"]` 解析值，再送一筆 `updateComponents` 把 `Text.text` 設成字串。這是本例為 renderer 相容所做的處理；保留 v1.0 `@path` message，並在套用元件時解析綁定。後續查詢既有 `weather` surface 時，後端只送 `updateDataModel`，前端再更新七個 `Text` 元件。

任務與天氣操作都由 `activity` 放進 `ACTIVITY_SNAPSHOT.content.a2ui_operations`。每個 task activity 使用獨立 `messageId`。AG-UI 事件、錯誤處理和 SSE 順序沿用既有流程。

### 為何採用專案內小套件

2026-12-25 的第一次 POC 用 45 項既有測試比較五種組合。下表的「原始寫法」指尚未加入 Java 元件樹的 controller。數字保留為當時紀錄，不能代表目前的檔案行數或測試總數。

| POC 方案 | 額外執行期 JAR | Controller 的 `Map.of` 呼叫 | Controller 行數 | POC 通過／執行 |
| --- | ---: | ---: | ---: | ---: |
| 原始寫法 | 0 | 18 | 463 | 45／45 |
| `com.ag-ui.community:java-core:0.1.1` | 1 | 10 | 469 | 45／45 |
| `com.kutaybuyukkorukcu.a2ui.runtime:a2ui-runtime-core:3.0.0` | 3 | 14 | 464 | 45／45 |
| 上述兩者並用 | 4 | 6 | 470 | 45／45 |
| `io.github.ag-ui-4j:core:0.2.0` | 1 | 10 | 469 | 45／45 |

<details>
<summary>2026-12-25 社群套件 POC 原始證據與重跑方法</summary>

以下內容是 2026-12-25 的 POC 記錄，基準為 JDK 25、Spring Boot 4.2.1、Spring AI 2.1.1、Jackson 3.1.9 和當時 45 項測試。這些診斷描述當時獨立副本的套件組合，不代表目前小套件的功能或驗收結果。

**AG-UI 事件。** [AG-UI 將 Java SDK 移出主儲存庫](https://github.com/ag-ui-protocol/ag-ui/pull/2056)後，也檢查了 [ag-ui-4j 的發行版](https://github.com/ag-ui-4j/ag-ui/releases/tag/V0.2.0)。兩組 Java record 直接交給 Jackson 3 時，七種事件都缺 `type`，角色變成 `ASSISTANT`。[RunStartedEvent](https://github.com/ag-ui-4j/ag-ui/blob/V0.2.0/core/src/main/java/io/github/agui4j/core/event/RunStartedEvent.java) 也沒有 `protocolVersion`。實驗在輸出時移除空值，補上事件類型、小寫角色及[雙方宣告的協定版本](https://docs.ag-ui.com/spec/1.0/basic/run-input)。另測 [ag-ui-spring-server-core 4.1.0](https://repo.maven.apache.org/maven2/com/ag-ui/community/ag-ui-spring-server-core/4.1.0/) 的 `JacksonSerializer`，它使用 Jackson 2，能處理類型和角色，仍需補上版本。

**A2UI 畫面。** [Spring A2UI Runtime 3.0.0](https://github.com/kutaybuyukkorukcu/spring-a2ui-runtime/releases/tag/3.0.0) 提供 `CreateSurface`、`UpdateComponents` 和 `ComponentDefinition`。直接用 [Spring Boot 預設的 Jackson 3](https://docs.spring.io/spring-boot/4.2/reference/features/json.html) 會缺少操作名稱與版本，且把元件屬性包在 `properties` 下。實驗用套件的 [A2UiJacksonModule](https://github.com/kutaybuyukkorukcu/spring-a2ui-runtime/blob/3.0.0/packages/a2ui-runtime-core/src/main/java/com/kutaybuyukkorukcu/a2ui/runtime/protocol/A2UiJacksonModule.java) 搭配獨立的 Jackson 2 mapper，先轉成清單，再交回 Jackson 3。元件 ID 格式有建構時檢查，但這條輸出路徑不會自動執行完整的元件驗證。

### 為何畫面正常，呼叫驗證器卻失敗

[Spring AI Client Chat 2.1.1](https://repo.maven.apache.org/maven2/org/springframework/ai/spring-ai-client-chat/2.1.1/spring-ai-client-chat-2.1.1.pom) 要求 `json-schema-validator` 3.0.1，[A2UI Runtime Core 3.0.0](https://repo.maven.apache.org/maven2/com/kutaybuyukkorukcu/a2ui/runtime/a2ui-runtime-core/3.0.0/a2ui-runtime-core-3.0.0.pom) 要求 1.5.2。以正常天氣文字、數值型的錯誤文字及自訂建議卡片分別呼叫 `A2UiMessageValidator.validate`，再用獨立 JVM 只換驗證器 JAR 做對照。

| 驗證器版本 | A2UI 元件驗證 | 建立 Spring AI 的 `StructuredOutputValidationAdvisor` |
| --- | --- | --- |
| Gradle 解析的 3.0.1 | [元件驗證器](https://github.com/kutaybuyukkorukcu/spring-a2ui-runtime/blob/3.0.0/packages/a2ui-runtime-core/src/main/java/com/kutaybuyukkorukcu/a2ui/runtime/validation/A2UiCatalogSchemaValidator.java#L93) 拋出 `NoClassDefFoundError: com/networknt/schema/SpecVersion$VersionFlag` | 成功 |
| 獨立對照組 1.5.2 | 天氣文字通過，錯誤值被拒絕，跨 catalog 的卡片收到 `UNKNOWN_COMPONENT_TYPE` | [建構時](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/main/java/org/springframework/ai/chat/client/advisor/StructuredOutputValidationAdvisor.java#L108) 拋出 `NoClassDefFoundError: com/networknt/schema/SpecificationVersion` |

[A2UI v1.0](https://a2ui.org/specification/v1.0-a2ui/) 允許元件用 `@catalogId` 覆寫畫面的預設 catalog。對照組已註冊 `urn:dayfold:todo:v1`，但 [3.0.0 的驗證邏輯](https://github.com/kutaybuyukkorukcu/spring-a2ui-runtime/blob/3.0.0/packages/a2ui-runtime-core/src/main/java/com/kutaybuyukkorukcu/a2ui/runtime/validation/A2UiMessageValidator.java#L194-L212) 仍依畫面的 Basic Catalog 查找 `SuggestionStep`。把元件另登記到 Basic 並拿掉 `@catalogId` 才通過，這會改變既有的元件約定。專案目前未使用上述 Advisor，這項對照說明強制降版會影響未來的結構化輸出。

### 如何複查

在獨立副本加入表列依賴後，先核對衝突來源，再跑完整測試。重測時應分別檢查事件輸出及驗證器，單靠既有測試無法涵蓋尚未採用的驗證器。

```sh
./gradlew --no-daemon dependencyInsight --dependency com.networknt:json-schema-validator --configuration runtimeClasspath
./gradlew --no-daemon clean test
grep '<testsuite ' build/test-results/test/TEST-*.xml
grep 'contextLoads' build/test-results/test/TEST-*.xml
```

五組 XML 與 Chrome 開啟的 HTML 報告均為 45 項通過，零失敗、錯誤或跳過。每組各載入一次 Spring 上下文，共用該輪的 PostgreSQL 和 Redis。另以虛擬執行緒擷取 Controller 輸出，將隨機訊息 ID 按出現順序對應，忽略 JSON 物件欄位順序後，任務 8 筆、天氣 3 筆、錯誤 2 筆事件逐一相同。

這是 POC 當時以舊版 Chrome 前端重播各組事件的歷史結果，確認舊版點擊前無寫入、點擊後只送一次 Todo POST、天氣顯示七段文字、錯誤時清除舊畫面。重播時攔截了 POST，真實 HTTP 與 PostgreSQL 由整合測試另行驗證。未呼叫外部模型或天氣服務；目前互動請依 README 的「執行紀錄」與勾選確認教學操作。

若未來增加工具呼叫、狀態同步等事件，可再評估 AG-UI 的型別效益。A2UI 端則先等驗證器能與 Spring AI 共存，並用同一張跨 catalog 卡片複測。

</details>

POC 發現社群套件直接用 Jackson 3 輸出時仍需補協定欄位或轉換格式。A2UI Runtime 還與 Spring AI 帶入的 networknt validator 版本衝突。本套件只表達目前需要的元件和訊息，讓 Jackson 3 序列化一般 Map，不加執行期相依。代價是它不涵蓋 A2UI 其他元件、資料模型更新、函式呼叫或完整 catalog 驗證。

Spring AI 2.1.1 解析 `json-schema-validator` 3.0.1。A2UI Runtime 3.0.0 宣告 1.5.2。先前的獨立 POC 在 3.0.1 呼叫該套件的 A2UI catalog validator 時遇到 `NoClassDefFoundError`。本專案只用 networknt 驗證官方 wire schema，並把依賴放在測試範圍。

### 測試驗證到哪裡

測試資源保存 A2UI 官方 v1.0 `agent_to_renderer.json`、`common_types.json` 和 Apache-2.0 LICENSE。來源固定為 [a2ui-project/a2ui revision `c2e13e5a6018f0a4305a808212bcfe155e8262e0`](https://github.com/a2ui-project/a2ui/tree/c2e13e5a6018f0a4305a808212bcfe155e8262e0/specification/v1_0/json)。測試不連網。Java regex 不支援 schema 的 XID properties，所以測試載入器只把兩個 pattern 改成與本套件 ID 限制相同的 ASCII 子集。原始 schema 檔案不修改。

`AssistantTests` 透過 HTTP 取得任務和天氣輸出，再逐筆驗證 A2UI envelope 和 common component 欄位。缺少 `version` 的反例會失敗。測試也檢查 `Text.text`、`Column.children` 和 `SuggestionStep.title`。這些檢查不代表完整 Basic 或 Todo catalog schema 驗證，也不涵蓋 renderer 的互動行為。`build.gradle` 只有在測試範圍直接宣告 `json-schema-validator:3.0.1`。Spring AI 2.1.1 也會在 runtime 傳遞引入 3.0.1。純 Java 元件套件不呼叫驗證器。schema 驗證使用本機測試資源，不需要連外。Gradle 第一次下載 Wrapper 和相依套件仍需要網路。

### 重跑測試

在可啟動 Docker 容器的 JDK 25 環境執行下列命令。Testcontainers 會啟動 PostgreSQL 和 Redis。schema 檔案留在測試資源內。

```sh
./gradlew --no-daemon clean test
./gradlew --no-daemon javadoc
grep '<testsuite ' build/test-results/test/TEST-*.xml
grep 'contextLoads' build/test-results/test/TEST-*.xml
```

2026-12-25 的歷史驗收報告記錄 7 個 XML 測試套件和 50 項測試，skipped、failures、errors 都是 0。這是該日報告的結果；每次驗收的測試數以當次 XML 的 `tests` 數量和 HTML 報告為準。`contextLoads()` 在 `DemoApplicationTests` 執行。自動化天氣測試使用 mock，不驗證 Open-Meteo 的可用性。

2026-12-25 另以 Chrome 啟動 `dev,mock,local` 做瀏覽器實測。加入一筆建議後重整仍可讀取。HTTP PUT 回 200，DELETE 回 204，刪除後 GET 回 404。真實天氣回傳七項資料，Swagger UI 回 200。這次沒有執行真實模型。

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

在首頁送出任務後，等候 `RUN_FINISHED`、選取建議並確認，再重新載入檢查真實 HTTP 與 PostgreSQL 往返。`deliversStartedEventBeforeTheWorkCanFinish` 用 JDK `HttpClient` 串流讀取，把 weather mock 暫停在 `CompletableFuture`。收到 `RUN_STARTED` 後才完成 future，接著斷言 `ACTIVITY_SNAPSHOT` 和 `RUN_FINISHED`。測試使用 mocked weather service，不外連 Open-Meteo。

`AssistantTests` 注入由 `@MockitoBean` 替換的 `ChatModelFactory` 和 `WeatherService`。測試讓工廠回傳 mock `ChatModel`，由 `stream(Prompt)` 提供含多個 delta 的 `Flux<ChatResponse>`。另一案例在部分輸出後產生 stream error，檢查 `RUN_ERROR` 並保留已送達的 delta。請求仍經過真實 `ChatClient`、AG-UI SSE、A2UI snapshot 組裝、Stream-Source 和 Spring MVC，只替換模型與天氣邊界。測試設定見[研究筆記](crud-research.md#測試中保留真資料服務並替換模型)。

這個做法對應 Spring AI 2.1.1 上游的 [`DefaultChatClientTests` fixture](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L87-L91) 與[串流測試](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L1480-L1496)。上游使用 Mockito mock `ChatModel`，stub `stream(Prompt)` 為有限 `Flux<ChatResponse>`，再讓真實 `ChatClient` 消費它。本專案再以 Spring Framework [`@MockitoBean`](https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-mockitobean.html) 將 mock 放進整合測試 context。

Testcontainers 保留 PostgreSQL 和 Redis，`contextLoads()` 只確認應用程式能載入。`WeatherServiceTests`、`MockAssistantTests` 和 `ChatModelFactoryTests` 都無須啟動 Spring 上下文。其餘測試設定和資料清理細節見[研究筆記](crud-research.md#測試中保留真資料服務並替換模型)。

時序測試 `deliversStartedEventBeforeTheWorkCanFinish` 確認 `RUN_STARTED` 會先於尚未完成的 weather 工作送達。Spring MVC response flush 和 A/B 結果見[研究筆記](crud-research.md#javadoc-與-sse-flush-實測)。

天氣查詢僅允許臺北、臺中、高雄，按下「查詢天氣」才使用 Open-Meteo。回傳的是目前天氣模型值，時間解析度為 15 分鐘。前端保留 `Text.text` 的 `@path`，透過 `getRendererDataModel("1.0")` 讀取值，再更新 `Text` 元件文字，以配合目前 renderer。免費 API 只適用非商業用途，見[文件](https://open-meteo.com/en/docs)和[條款](https://open-meteo.com/en/terms)。

OpenAI 的[智慧介面文章](https://openai.com/zh-Hant/index/gpt-6-for-everyone/)介紹以互動 UI 組合回答的產品概念。A2UI 是 schema-driven generative UI 協定，描述 component tree 和資料，再由 renderer 依 catalog 呈現。本頁以 A2UI operations 描述 surface，由 `@a2ui/web_core` 的 `MessageProcessor` 處理，再交給 `@a2ui/lit` 以 [Lit](https://lit.dev/docs/) 呈現。HTMX 則用伺服器產生的 HTML 片段更新 DOM，適合以片段為主的頁面。

## 每次任務選一家 AI 供應商

首頁送出一次任務時，後端只建立選定的模型。下一次可更換供應商、模型或金鑰。失敗時回報錯誤，任務內容不會改送另一家。

| 操作 | HTTP 契約 | 對外連線 |
| --- | --- | --- |
| 讀取選單 | `GET /api/agent/models` 回傳 `mock`、`ollamaUrl`、`models` | 無。模擬環境回傳空選單。 |
| 按「查詢模型」 | `GET /api/agent/ollama/models?url=…` 回傳模型名稱陣列 | 僅查指定 Ollama 的 `GET /api/tags` |
| 按「拆解任務」 | `POST /api/agent` 傳送 AG-UI 請求，接收 SSE | 選定的一家供應商，模擬環境無外部請求 |
| 按「查詢天氣」 | `POST /api/agent` 傳送 `forwardedProps.mode=weather` 與城市 | 僅 Open-Meteo |

一般任務的 `forwardedProps` 範例如下。雲端任務改用對應的 `provider` 和 `model`，省略 `ollamaUrl`，金鑰另用 `X-API-Key` 標頭傳入。非預期的模型、混用雲端與 Ollama 位址、缺少雲端金鑰會在串流開始前回傳 400。天氣與模擬請求不接受模型設定或金鑰。

```json
{
  "mode": "task",
  "provider": "ollama",
  "model": "TwinkleAI/gemma-3-4B-T1-it:latest",
  "ollamaUrl": "http://localhost:11434"
}
```

### 共用哪一段程式

本專案解析的 [Spring Boot 4.2.1](https://github.com/spring-projects/spring-boot/releases/tag/v4.2.1) 和 [Spring AI 2.1.1](https://github.com/spring-projects/spring-ai/releases/tag/v2.1.1) 都是查核當日的穩定版。依 [Spring AI 多模型範例](https://docs.spring.io/spring-ai/reference/chatclient/multiple-models.html)，本專案把選定的 `ChatModel` 傳給同一個方法，讓四家沿用同一份提示、串流處理和 A2UI 卡片邏輯。下例只示範模型和用戶端的關係。

```java
Flux<String> taskDeltas(ChatModel model, String task) {
    return ChatClient.create(model).prompt()
            .system("請以繁體中文列出三個具體行動，每行一項。")
            .user(task).stream().content();
}
```

[`ChatClient`](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/main/java/org/springframework/ai/chat/client/ChatClient.java#L61-L82) 在建立時接收 `ChatModel`。[`mutate()`](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/main/java/org/springframework/ai/chat/client/DefaultChatClient.java#L987-L995) 沿用原模型。相同供應商、端點與憑證下，可以用 `prompt().options(…)` 傳入選項 builder 切換支援的模型 ID。換供應商或 Key 時，要先取得綁定正確連線的模型。若需沿用 Boot 的觀測設定和自訂器，依官方範例傳入觀測元件，並透過 `ChatClientBuilderConfigurer` 設定 builder。`ChatClient.create(model)` 不會自動套用這些設定。

### 模型清單與連線

[官方供應商表](https://docs.spring.io/spring-ai/reference/integrations/models/index.html)確認四家都支援聊天。雲端選單從套件常數挑出少數供測試的文字模型。套件收錄的名稱無法保證帳號有權使用、模型仍在服務，或支援所選端點。

| 供應商與手動設定 | 模型 ID 來源 | 首頁提供的選項 |
| --- | --- | --- |
| [OpenAI](https://docs.spring.io/spring-ai/reference/integrations/models/openai/chat.html#_manual_configuration) | `com.openai.models.ChatModel` 的常數與 `.asString()` | Java SDK 4.101.0 的 `gpt-5.4-mini`、`gpt-5.4`。可另查[帳號可用模型](https://developers.openai.com/api/reference/resources/models/methods/list)。 |
| [Anthropic](https://docs.spring.io/spring-ai/reference/integrations/models/anthropic/chat.html#_manual_configuration) | `com.anthropic.models.messages.Model` 的常數與 `.asString()` | Java SDK 3.18.0 的 `claude-haiku-5-5`、`claude-sonnet-5-5`、`claude-opus-5-5`。[模型目錄](https://platform.claude.com/docs/en/api/models/list)可能保留退役項目。 |
| [Google GenAI](https://docs.spring.io/spring-ai/reference/integrations/models/google-genai/chat.html#_manual_configuration) | `GoogleGenAiChatModel.ChatModel` 的 `.getValue()` | 使用 Google GenAI SDK 2.7.0，選單提供 `gemini-3.5-flash-lite`、`gemini-3.6-flash`。列舉含已棄用與影像項目，需依[生成能力](https://ai.google.dev/api/models)篩選。 |
| [Ollama](https://docs.spring.io/spring-ai/reference/integrations/models/ollama/chat.html#_manual_configuration) | [`OllamaApi.listModels()`](https://github.com/spring-projects/spring-ai/blob/v2.1.1/models/spring-ai-ollama/src/main/java/org/springframework/ai/ollama/api/OllamaApi.java#L190-L195) 呼叫 [`GET /api/tags`](https://docs.ollama.com/api/tags) | YAML 的預設模型、`gemma3`、`qwen3:4b`、`llama3.2:3b`、伺服器回報的名稱和「自行輸入」。 |

[build.gradle](../build.gradle) 沿用 Spring AI BOM 2.1.1，直接宣告 `spring-ai-client-chat` 和四個模型模組。移除 Spring AI 的模型 starter 和 Compose 整合模組，保留 Spring Boot 的 MVC、JDBC、Redis、測試與 Compose 支援。這樣應用程式啟動時不需要金鑰，也不會預先建立四個用戶端。

[ChatModelFactory.open](../src/main/java/com/example/demo/assistant/ChatModelFactory.java) 取得選項後，只進入相符的供應商分支。`AssistantController` 以 `try-with-resources` 包住讀取串流的迴圈，完整讀完或中途拋出例外都會釋放該次 SDK 連線。Ollama 查詢與推論共用無金鑰的 JDK `HttpClient`，由 Spring 在結束時關閉。

### 核對 Ollama 伺服器的模型

用 `dev,local` 啟動後，在第二個終端機依序檢查選項、伺服器原始回應及應用程式整理的模型名稱。

```sh
curl -fsS http://localhost:8080/api/agent/models
curl -fsS http://localhost:11434/api/tags
curl -fsS --get http://localhost:8080/api/agent/ollama/models \
  --data-urlencode 'url=http://localhost:11434'
```

按「查詢模型」時，瀏覽器把目前的 Ollama URL 傳給同源的 Spring MVC 端點。後端透過 `OllamaApi.listModels()` 讀取 `models[].name`。前端把回傳值列在最前面，保留原始標籤，合併時忽略大小寫並將[省略標籤](https://github.com/ollama/ollama/blob/main/types/model/name.go)視為 `:latest`。伺服器上沒有的預設或先前選取模型會轉為灰字，附上「未安裝」並暫停送出。最後一項「自行輸入」可使用新的模型名稱。[支援自訂 select 的瀏覽器](https://developer.chrome.com/blog/a-customizable-select) 會套用選項顏色，其餘瀏覽器仍可讀到文字。

- 查詢回傳 `200 []` 代表目前沒有模型。無法連線或解析時回傳 `502 ProblemDetail`，不會把所有選項誤標為未安裝。改動位址後需重新查詢。
- [本機 Ollama](https://docs.ollama.com/api/authentication) 不需要 Key。網址中的 `localhost` 指執行 Spring Boot 的主機。[Compose](../compose.yaml) 將容器的 11434 [發布到本機回送位址](https://docs.docker.com/engine/network/port-publishing/)，主機埠可由 `OLLAMA_PORT` 調整。
- 為降低[伺服器端請求偽造](https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html)風險，查詢和推論都核對完整位址，並停用 HTTP 重新導向。預設允許 `spring.ai.ollama.base-url` 和 `http://localhost:11434`。額外可信任端點請依 [README](../README.md#啟動設定) 設在 `demo.ollama.allowed-urls`。不允許的位址回傳 400。

### Spring AI 的 OllamaModel 有哪些 ID

2026-12-25 以專案解析的 [`OllamaModel` 2.1.1](https://github.com/spring-projects/spring-ai/blob/v2.1.1/models/spring-ai-ollama/src/main/java/org/springframework/ai/ollama/api/OllamaModel.java) 執行 `OllamaModel.values()` 並逐項讀取 `id()`，共有 36 個。這是套件的列舉，包含不同用途的模型。實際安裝情況要看 `/api/tags`，能否文字聊天則取決於模型能力。專案預設的 `TwinkleAI/gemma-3-4B-T1-it` 由 YAML 提供。

| 分組 | ID |
| --- | --- |
| Qwen 與 QwQ | `qwen2.5:3b`、`qwen2.5`、`qwen2.5vl`、`qwen3:7b`、`qwen3:4b`、`qwen3:4b-thinking`、`qwen3:1.7b`、`qwen3:0.6b`、`qwq` |
| Llama | `llama2`、`llama3`、`llama3.1`、`llama3.2`、`llama3.2-vision`、`llama3.2-vision:90b`、`llama3.2:1b`、`llama3.2:3b`、`llama2-uncensored` |
| Gemma、Mistral 與其他模型 | `mistral`、`mistral-nemo`、`moondream`、`dolphin-phi`、`phi`、`phi3`、`neural-chat`、`starling-lm`、`codellama`、`orca-mini`、`llava`、`gemma`、`gemma3` |
| 嵌入模型 | `nomic-embed-text`、`mxbai-embed-large`、`qwen3-embedding:8b` |
| D1 Omni | `d1-omni:600m`、`d1-omni:2b` |

### 單次金鑰與錯誤日誌

[OpenAI](https://help.openai.com/en/articles/5112595-best-practices-for-api-key-safety) 和 [Google](https://ai.google.dev/gemini-api/docs/api-key) 建議由伺服器保管正式金鑰。這是可信任本機的教學範例，使用者在瀏覽器輸入自己的金鑰，瀏覽器與後端當下都能接觸它。每家各有獨立密碼欄位，送出或切換供應商時清空。程式不寫入瀏覽器儲存區、資料庫或設定檔。請勿在共享主機或公開網站沿用此做法。

金鑰只隨同源 [HttpAgent 標頭](https://docs.ag-ui.com/sdk/js/client/http-agent) 傳送。雲端服務目的地由後端固定。金鑰不放進 `forwardedProps`，以免 [AG-UI 回傳原始輸入](https://docs.ag-ui.com/spec/1.0/basic/run-input) 時一併傳出。測試也確認任務切換與天氣查詢不會沿用金鑰。

Spring AI 2.1.1 的 [MessageAggregator](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-model/src/main/java/org/springframework/ai/chat/model/MessageAggregator.java#L262) 與 [AnthropicChatModel](https://github.com/spring-projects/spring-ai/blob/v2.1.1/models/spring-ai-anthropic/src/main/java/org/springframework/ai/anthropic/AnthropicChatModel.java#L412) 會把原始例外寫入日誌。供應商可能在例外中帶回金鑰。[application.yaml](../src/main/resources/application.yaml) 只關閉這兩個類別的日誌，由 controller 統一記錄來源、事件與例外類型。代價是看不到這兩個類別的其他診斷訊息。升級時可用 [OutputCaptureExtension](https://docs.spring.io/spring-boot/api/java/org/springframework/boot/test/system/OutputCaptureExtension.html) 和假金鑰重測。詳見 [Spring Boot 日誌層級](https://docs.spring.io/spring-boot/reference/features/logging.html#features.logging.log-levels)與 [OWASP 日誌建議](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html)。

### 怎麼驗證單次選擇

2026-12-24 在 `9887adb` 的獨立副本使用 JDK 25.0.1、Gradle Wrapper 9.9.4，依[依賴查核指令](crud-research.md#檢視實際解析依賴)檢查兩個 classpath。另在暫存目錄以 `javac -proc:none Probe.java` 和 `java Probe <本機模擬端點>` 執行一次性對照實驗。使用真實 Spring AI 模組、假金鑰及本機 HTTP 回應，檢查請求路徑、模型 ID、金鑰代號和兩段文字回覆。實驗程式未加入專案。

| 對照方式 | 實測結果 |
| --- | --- |
| 給綁定 OpenAI 的 client 傳入 Anthropic 選項，再單獨驗證 `mutate()` | 兩次都把 Claude ID 送到原本的 `/v1/chat/completions`，仍帶原本的 Key。傳入 `AnthropicChatModel` 建立 client 後才送到 `/v1/messages` 並使用正確 Key。 |
| 分別在 OpenAI 和 Anthropic 的請求選項只換模型 ID，或只換 Key | 兩者的 ID 都能切換。只換 Key 時，兩者都沿用建構時的 Key。 |
| 共用接收 `ChatModel` 的串流方法，依序選 OpenAI → Anthropic → Google GenAI → Ollama → OpenAI | 5 次任務共 5 次推論，全部取得兩段文字。Ollama 未帶 Key，切回 OpenAI 使用新 Key。 |
| 將 Ollama starter 換成手動模組並明列 `spring-ai-client-chat` | 四家都能串流，但 classpath 缺少 `OllamaConnectionDetails`，因此改由 YAML 和 Compose 共用 `OLLAMA_PORT`。 |
| 原專案與只增列三家雲端手動模組的乾淨副本分別執行 `./gradlew --no-daemon clean test` | 分別耗時 21 秒和 46 秒。兩次皆為 34 項通過、0 跳過、0 失敗、0 錯誤，含 `contextLoads()`。各使用一個 Spring 上下文和一組 PostgreSQL、Redis，未啟動 Ollama。 |

首次執行遇到 `Could not find a valid Docker environment`。本機使用 OrbStack 且缺少 `/var/run/docker.sock`，在測試程序設定 `DOCKER_HOST="$(docker context inspect --format '{{.Endpoints.docker.Host}}')"` 與 `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock` 後通過，未修改專案設定。參考 [Testcontainers Docker 設定](https://java.testcontainers.org/features/configuration/)。

### 2026-12-25 整合驗證

在專案根目錄執行 [README 的兩種啟動指令](../README.md#快速啟動)，切換前先停止原本的 `bootRun`。使用 Chrome、上方 curl 範例與 `docker compose --profile ollama ps --status running --services` 核對結果。

| 檢查 | 本次觀察 |
| --- | --- |
| `dev,local` | PostgreSQL、Redis、Ollama 都有啟動。打開首頁與修改 URL 都不查模型，按下查詢才收到 `GET /api/tags`。 |
| 清單 | `localhost` 和 `127.0.0.1` 回報相同兩個名稱。`TwinkleAI/gemma-3-4B-T1-it:latest` 和 `qwen2.5:0.5b` 顯示黑字，三個未安裝的範例顯示灰字。以瀏覽器模擬空清單、離線與原選項消失，分別確認提示和可否送出。 |
| 本機推論 | 預設 T1 及透過「自行輸入」選擇的 Qwen 各產生三張卡片，皆回傳 `RUN_FINISHED` 與 `virtualThread=true`。本輪 T1 從點擊到完成約 68 秒，包含模型載入。Qwen 的 Ollama 服務記錄單次請求 4.53 秒。計時範圍和輸入不同，不宜直接比較。 |
| 寫入資料 | 點擊建議後收到 201，重新載入可讀取該筆，刪除後收到 204，再讀為 404。另以 HTTP 執行完整 CRUD，每一步用 `psql` 檢查 PostgreSQL 列值。已清除測試資料。 |
| `dev,mock,local` | 僅 PostgreSQL 和 Redis，`redis-cli ping` 回覆 `PONG`。頁面沒有模型控制項，任務可取得三張模擬卡片。直接要求查詢模型回傳 400。 |
| 瀏覽器與 API | 在 320 至 1,440 像素之間測了九種寬度，頁面沒有橫向溢出。Swagger UI 和 `/v3/api-docs` 有五個 Todo 操作與三個助理操作。 |

雲端另做兩項本機實驗，未使用真實金鑰或呼叫雲端服務。

1. Chrome 攔截任務請求，逐次切換供應商並送出假金鑰。金鑰只出現在選定供應商的標頭，請求本文、網址、瀏覽器儲存區與事件均未包含假金鑰。切換後不會帶到天氣或 Ollama。
2. 在專案外複製 `ChatModelFactory`，只把三個雲端服務位址指向本機 HTTP 測試伺服器。用實際 SDK 與 `AssistantController` 逐一執行 7 個雲端模型 ID，各自只送一個請求。成功時均收到兩段文字、卡片與完成事件。改回含假金鑰的 401 錯誤後，三家都收到 `RUN_ERROR`。依序關閉 `MessageAggregator` 和 `AnthropicChatModel` 的日誌，含測試金鑰的輸出由 46 行降為 3 行，再降為 0 行。自動測試另以 `CapturedOutput` 驗證應用程式的錯誤回應和日誌。

未驗證真實雲端帳號權限、推論品質、計費與中斷連線後供應商停止運算的時點。自訂的代理伺服器、HTTP 除錯記錄與瀏覽器擴充套件也不在遮蔽測試範圍內。

## 上游議題追蹤與重新評估

截至 2026-12-25，已查 Spring AI repo 的 Issues、PR、Discussions 內文和留言。未找到直接討論 A2UI 的項目。GitHub 搜尋可能受索引和查詢語法限制。

| 來源 | 查核重點 |
| --- | --- |
| [A2UI Discussion #468](https://github.com/a2ui-project/a2ui/discussions/468) | Spring Boot 搭配 Angular，使用 A2UI v0.8。與本案 v1.0 Lit renderer 不同，也不是 Spring AI 官方承諾。 |
| [Spring AI Discussions 搜尋](https://github.com/spring-projects/spring-ai/discussions?discussions_q=A2UI) · [Issues 與 PR 搜尋](https://github.com/spring-projects/spring-ai/issues?q=A2UI) | 追蹤 Spring AI repo 是否新增 A2UI 討論或程式變更。 |
| [Discussion #5761](https://github.com/spring-projects/spring-ai/discussions/5761) | 2026-04-06 的提問是 AG-UI 支援。頁面標示 `Unanswered`，後續留言指向 AG-UI Java/Spring 社群整合，不是 A2UI 支援。 |
| [Spring AI Community 公告](https://spring.io/blog/2025/10/07/spring-ai-community-announcement/) | 2025-10-07 把 Spring AG-UI 列為孵化中的社群專案，沒有承諾 A2UI 納入 Spring AI 核心。 |

Spring AI repo 有明確 A2UI Issue、PR 或文件，或社群整合發布可核對的 A2UI 支援時，再重評。也要確認 validator 依賴可共存、跨 catalog 的 `SuggestionStep` 能通過驗證，並核對 snapshot 承載方式。現有來源不構成 Spring AI 官方承諾。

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
