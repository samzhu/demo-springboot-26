package com.example.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.example.demo.assistant.ChatModelFactory;
import com.example.demo.assistant.WeatherService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 透過真實 HTTP/SSE 請求驗證助理協定，並以 mock 隔離天氣與模型服務。
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@MockitoBean(types = {ChatModelFactory.class, WeatherService.class}, enforceOverride = true)
class AssistantTests {

	@Autowired
	RestTestClient client;

	@Autowired
	ObjectMapper json;

	@Autowired
	WeatherService weather;

	@Autowired
	ChatModelFactory models;

	@Value("${spring.ai.ollama.base-url}")
	String ollamaUrl;

	@Value("${spring.ai.ollama.chat.model}")
	String defaultModel;

	private final ChatModel chatModel = mock();

	@LocalServerPort
	int port;

	/** 提供模型選項，讓各測試只需設定自己要觀察的串流回應。 */
	@BeforeEach
	void configureMockChatModelDefaults() {
		when(models.open(any(), any(), any(), any())).thenReturn(new ChatModelFactory.Session(chatModel, () -> {}));
		when(chatModel.getOptions()).thenReturn(ChatOptions.builder().build());
	}

	/** 暫停天氣回應，觀察工作尚未完成時 RUN_STARTED 已先送達用戶端。 */
	@Test
	void deliversStartedEventBeforeTheWorkCanFinish() throws Exception {
		CompletableFuture<WeatherService.Current> releaseWeather = new CompletableFuture<>();
		when(weather.current("臺北")).thenAnswer(invocation -> releaseWeather.get(5, TimeUnit.SECONDS));

		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/agent"))
				.timeout(Duration.ofSeconds(8))
				.header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
				.header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE)
				.POST(HttpRequest.BodyPublishers.ofString("""
						{"threadId":"thread-test","runId":"run-test","protocolVersion":"1.0",
						"messages":[{"id":"message-test","role":"user","content":"臺北"}],
						"forwardedProps":{"mode":"weather"}}
						"""))
				.build();
		try (HttpClient http = HttpClient.newHttpClient()) {
			var response = http.send(request, HttpResponse.BodyHandlers.ofLines());
			assertThat(response.statusCode()).isEqualTo(200);
			try (var lines = response.body()) {
				var events = lines.filter(line -> line.startsWith("data: "))
						.map(line -> json.readTree(line.substring(6)).path("type").asString()).iterator();
				assertThat(events.next()).isEqualTo("RUN_STARTED");
				releaseWeather.complete(new WeatherService.Current(
						"臺北", "2026-12-22T10:00", "多雲", 22.5, 70, 8.2));
				assertThat(events).toIterable().containsExactly("ACTIVITY_SNAPSHOT", "RUN_FINISHED");
			}
		}
	}

	/** 省略 forwardedProps 時直接拆解任務，透過模型串流產生建議，整段不寫入 Todo。 */
	@Test
	void defaultTaskStreamsAgUiAndA2uiOnVirtualThreadWithoutWritingTodos() throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
				chatResponse("整理本週完成事項與數據\n"), chatResponse("確認下週目標\n"), chatResponse("製作簡報")));

		List<JsonNode> events = events(post(null, "準備週會簡報"));
		verify(chatModel).stream(any(Prompt.class));
		assertThat(events.getLast().at("/result/mode").asString()).isEqualTo("ollama");
		assertThat(events).extracting(event -> event.path("type").asString())
				.containsExactly("RUN_STARTED", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT",
						"TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END",
						"ACTIVITY_SNAPSHOT", "RUN_FINISHED");
		assertThat(events.getFirst().path("threadId").asString()).isEqualTo("thread-test");
		assertThat(events.getFirst().path("runId").asString()).isEqualTo("run-test");
		assertThat(events.getFirst().path("protocolVersion").asString()).isEqualTo("1.0");
		String messageId = events.get(1).path("messageId").asString();
		assertThat(events.subList(2, 5)).allSatisfy(event -> {
			assertThat(event.path("messageId").asString()).isEqualTo(messageId);
			assertThat(event.path("delta").asString()).isNotEmpty();
		});
		assertThat(events.get(5).path("messageId").asString()).isEqualTo(messageId);
		JsonNode snapshot = events.get(6);
		assertThat(snapshot.path("activityType").asString()).isEqualTo("a2ui-surface");
		assertThat(snapshot.path("replace").asBoolean()).isTrue();
		JsonNode operations = snapshot.path("content").path("a2ui_operations");
		assertThat(operations.size()).isEqualTo(2);
		assertThat(operations.get(0).path("createSurface").path("catalogId").asString())
				.isEqualTo("https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json");
		JsonNode step = operations.get(1).path("updateComponents").path("components").get(1);
		assertThat(operations.get(1).path("updateComponents").path("components").get(0)
				.path("children").get(0).asString()).isEqualTo("step1");
		assertThat(step.path("id").asString()).matches("[A-Za-z][A-Za-z0-9_]*");
		assertThat(step.path("id").asString()).isEqualTo("step1");
		assertThat(step.path("component").asString()).isEqualTo("SuggestionStep");
		assertThat(step.path("@catalogId").asString()).isEqualTo("urn:dayfold:todo:v1");
		assertThat(step.path("title").asString()).isEqualTo("整理本週完成事項與數據");
		assertThat(events.getLast().path("result").path("virtualThread").asBoolean()).isTrue();
		client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");
	}

	/**
	 * 模型可能先回覆前言。文字事件應保留原文，A2UI 卡片則只顯示完整的清單項目。
	 */
	@Test
	void ollamaReassemblesStreamedSuggestionsWithoutSavingThem() throws Exception {
		List<String> deltas = List.of("好的，以下是三個具體行動：\n\n1. 整理週",
				"會重點\n- 確認負責人與期限\n3) 寄", "出會議紀錄");
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.fromIterable(deltas).map(AssistantTests::chatResponse));

		List<JsonNode> events = events(post("task", "準備週會簡報"));
		assertThat(events.subList(2, 5)).extracting(event -> event.path("delta").asString())
				.containsExactlyElementsOf(deltas);
		List<JsonNode> components = events.get(6).path("content").path("a2ui_operations")
				.get(1).path("updateComponents").path("components").valueStream().skip(1).toList();
		assertThat(components).extracting(component -> component.path("title").asString())
				.containsExactly("整理週會重點", "確認負責人與期限", "寄出會議紀錄");
		assertThat(events.getLast().path("result").path("virtualThread").asBoolean()).isTrue();
		client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");
	}

	/** 輸入上限和 Todo 標題上限分開，確認長任務會完整傳給模型。 */
	@Test
	void passesTheEntireLongTaskToTheModel() {
		String task = "整理旅程\n".repeat(399) + "確認回程票";
		assertThat(task).hasSize(2_000);
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(chatResponse("查詢回程車次")));

		assertThat(post(null, task)).contains("查詢回程車次", "RUN_FINISHED");
		verify(chatModel).stream(argThat((Prompt prompt) -> task.equals(prompt.getUserMessage().getText())));
	}

	/** 超過上限時應在開啟 SSE 之前拒絕請求。 */
	@Test
	void rejectsOversizedTaskBeforeStreaming() {
		client.post().uri("/api/agent").contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.TEXT_EVENT_STREAM)
				.body(Map.of("threadId", "t", "runId", "r", "protocolVersion", "1.0",
						"messages", List.of(Map.of("id", "m", "role", "user", "content", "字".repeat(2_001)))))
				.exchange().expectStatus().isBadRequest()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody().jsonPath("$.status").isEqualTo(400);
	}

	/** 清單編號和換行也佔用回覆空間，三條合法標題都應保留。 */
	@Test
	void keepsThreeFullLengthTitlesWithListFormatting() throws Exception {
		String first = "甲".repeat(200);
		String second = "乙".repeat(200);
		String third = "丙".repeat(200);
		String reply = "1. " + first + "\n2. " + second + "\n3. " + third;
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(chatResponse(reply)));

		var events = events(post(null, "整理三項工作"));
		assertThat(events.getLast().path("type").asString()).isEqualTo("RUN_FINISHED");
		var components = events.get(events.size() - 2).at("/content/a2ui_operations/1/updateComponents/components");
		assertThat(components.valueStream().skip(1).map(item -> item.path("title").asString()).toList())
				.containsExactly(first, second, third);
	}

	/** 模型已啟動但回應過慢時，使用者應收到逾時提示。 */
	@Test
	void reportsModelTimeoutWithoutExposingProviderDetails() {
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.error(new TimeoutException("provider details")));

		assertThat(post(null, "安排台南旅行")).contains("RUN_ERROR", "逾時")
				.doesNotContain("provider details", "下載", "RUN_FINISHED");
	}

	/** 串流中斷時送出 RUN_ERROR，並確認供應商錯誤細節不會出現在回應。 */
	@Test
	void ollamaFailureEndsRunWithoutExposingProviderDetails() {
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.concat(Flux.just(chatResponse("部分回覆")),
						Flux.error(new IllegalStateException("provider secret detail"))));

		String response = post("task", "準備週會簡報");
		verify(chatModel).stream(any(Prompt.class));
		assertThat(response).contains("RUN_STARTED", "TEXT_MESSAGE_START", "部分回覆", "RUN_ERROR")
				.doesNotContain("RUN_FINISHED", "ACTIVITY_SNAPSHOT", "provider secret detail");
	}

	/** 天氣卡片只呈現查詢結果，此處 mock 服務，避免測試連到外部 API。 */
	@Test
	void weatherUsesReadOnlyA2uiAndReportsProviderFields() throws Exception {
		when(weather.current("臺北")).thenReturn(new WeatherService.Current(
				"臺北", "2026-12-22T10:00", "多雲", 22.5, 70, 8.2));
		List<JsonNode> events = events(post("weather", "臺北"));
		assertThat(events).extracting(event -> event.path("type").asString())
				.containsExactly("RUN_STARTED", "ACTIVITY_SNAPSHOT", "RUN_FINISHED");
		assertThat(events.getFirst().path("threadId").asString()).isEqualTo("thread-test");
		assertThat(events.getLast().path("runId").asString()).isEqualTo("run-test");
		assertThat(events.getLast().at("/result/mode").asString()).isEqualTo("weather");
		assertThat(events.get(1).path("content").path("a2ui_operations").size()).isEqualTo(2);
		assertThat(events.get(1).toString()).contains("臺北天氣", "多雲", "22.5 °C", "70%",
				"8.2 km/h", "資料時間", "Open-Meteo");
		assertThat(events.get(1).path("content").path("a2ui_operations").get(1)
				.path("updateComponents").path("components").get(0).path("children").get(0).asString())
				.isEqualTo("weather0");
		assertThat(events.getLast().path("result").path("virtualThread").asBoolean()).isTrue();
	}

	/** 外部資料失敗必須回報 RUN_ERROR，不能以成功事件掩蓋失敗。 */
	@Test
	void weatherFailureReturnsRunErrorInsteadOfFakeSuccess() {
		when(weather.current("高雄")).thenThrow(new IllegalStateException("provider unavailable"));
		String response = post("weather", "高雄");
		assertThat(response).contains("RUN_STARTED", "RUN_ERROR").doesNotContain("RUN_FINISHED", "ACTIVITY_SNAPSHOT");
	}

	/** 選單使用套件內的 ID，開啟頁面不需要供應商金鑰，也不會發出模型請求。 */
	@Test
	void listsChoicesWithoutCallingProviders() {
		client.get().uri("/api/agent/models").exchange().expectStatus().isOk()
				.expectBody().jsonPath("$.mock").isEqualTo(false)
				.jsonPath("$.ollamaUrl").isEqualTo(ollamaUrl)
				.jsonPath("$.models.ollama[0]").isEqualTo(defaultModel)
				.jsonPath("$.models.openai[0]").isEqualTo("gpt-5.4-mini")
				.jsonPath("$.models.anthropic[0]").isEqualTo("claude-haiku-5-5")
				.jsonPath("$.models['google-genai'][0]").isEqualTo("gemini-3.5-flash-lite");
		verifyNoInteractions(models);
	}

	/** 只有查詢按鈕使用這個端點。刷新時直接回傳伺服器清單，不混入預設選項。 */
	@Test
	void looksUpInstalledModelsAtTheEnteredAddress() {
		String url = "http://localhost:11434";
		when(models.installedModels(url)).thenReturn(List.of("custom:3b", "local:latest")).thenReturn(List.of());
		client.get().uri("/api/agent/ollama/models?url={url}", url).exchange().expectStatus().isOk()
				.expectBody(String[].class).isEqualTo(new String[]{"custom:3b", "local:latest"});
		client.get().uri("/api/agent/ollama/models?url={url}", url).exchange().expectStatus().isOk()
				.expectBody().json("[]");
	}

	/** 服務離線與伺服器沒有安裝模型是兩種不同的狀態。 */
	@Test
	void reportsLookupFailureWithoutExposingTheServerResponse() {
		when(models.installedModels(ollamaUrl)).thenThrow(new IllegalStateException("private upstream detail"));
		var body = client.get().uri("/api/agent/ollama/models?url={url}", ollamaUrl).exchange()
				.expectStatus().isEqualTo(502).expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody(String.class).returnResult().getResponseBody();
		assertThat(body).contains("無法讀取模型清單").doesNotContain("private upstream detail");
	}

	/** 一次送出一個任務，切換供應商後不會沿用上一個金鑰或端點。 */
	@Test
	void sendsOneRequestToEachSelectedProvider() {
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(chatResponse("查詢車次")));
		var choices = List.of(
				Map.of("provider", "openai", "model", "gpt-5.4-mini"),
				Map.of("provider", "anthropic", "model", "claude-haiku-5-5"),
				Map.of("provider", "google-genai", "model", "gemini-3.5-flash-lite"),
				Map.of("provider", "ollama", "model", "gemma3", "ollamaUrl", "http://localhost:11434"),
				Map.of("provider", "openai", "model", "gpt-5.4"));
		for (int i = 0; i < choices.size(); i++) {
			var choice = choices.get(i);
			String key = choice.containsKey("ollamaUrl") ? null : "test-only-secret-" + i;
			var result = postTask(choice, "安排旅行", key).expectStatus().isOk()
					.expectBody(String.class).returnResult().getResponseBody();
			assertThat(result).contains("RUN_FINISHED", "查詢車次", choice.get("provider"))
					.doesNotContain("test-only-secret-", "RUN_ERROR");
			verify(models).open(choice.get("provider"), choice.get("model"), choice.get("ollamaUrl"), key);
			verifyNoMoreInteractions(models);
		}
	}

	@Test
	void rejectsIncompleteOrMixedSettingsBeforeStreaming() {
		var cloud = Map.of("provider", "openai", "model", "gpt-5.4-mini");
		postTask(cloud, "任務", null).expectStatus().isBadRequest();
		postTask(Map.of("provider", "anthropic", "model", "gpt-5.4-mini"), "任務", "secret")
				.expectStatus().isBadRequest();
		postTask(Map.of("provider", "openai", "model", "gpt-5.4-mini", "ollamaUrl", "http://localhost:11434"),
				"任務", "secret").expectStatus().isBadRequest();
		postTask(Map.of("provider", "ollama"), "任務", "secret").expectStatus().isBadRequest();
		postTask(Map.of("mode", "weather"), "臺北", "secret").expectStatus().isBadRequest();
		verifyNoInteractions(models, weather);
	}

	@ParameterizedTest
	@ValueSource(strings = {"http://example.org:11434", "http://127.0.0.1:11434/other", "http://127.0.0.1:11434@example.org"})
	void rejectsUnapprovedOllamaUrlsForBothOperations(String url) {
		postTask(Map.of("provider", "ollama", "ollamaUrl", url), "任務", null)
				.expectStatus().isBadRequest().expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
		client.get().uri("/api/agent/ollama/models?url={url}", url).exchange().expectStatus().isBadRequest();
		verifyNoInteractions(models);
	}

	/** 即使上游的例外包含金鑰，也只能記錄錯誤類型。 */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void cloudFailureDoesNotExposeTheKeyOrRetryAnotherProvider(CapturedOutput output) {
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.error(new IllegalStateException("test-only-secret")));
		var response = postTask(Map.of("provider", "openai", "model", "gpt-5.4-mini"), "任務", "test-only-secret")
				.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		assertThat(response).contains("RUN_ERROR", "API Key").doesNotContain("test-only-secret", "RUN_FINISHED");
		assertThat(output.getAll()).contains("RUN_ERROR").doesNotContain("test-only-secret");
		verify(models).open("openai", "gpt-5.4-mini", null, "test-only-secret");
		verifyNoMoreInteractions(models);
	}

	/** 操作與供應商是獨立欄位，不能透過 mode 切換供應商或開啟模擬。 */
	@ParameterizedTest
	@ValueSource(strings = {"other", "mock", "ollama", "sample"})
	void rejectsUnsupportedRequestBeforeStreaming(String mode) {
		client.post().uri("/api/agent").contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.TEXT_EVENT_STREAM)
				.body(Map.of("threadId", "t", "runId", "r", "protocolVersion", "1.0",
						"messages", java.util.List.of(Map.of("id", "m", "role", "user", "content", "任務")),
						"forwardedProps", Map.of("mode", mode)))
				.exchange().expectStatus().isBadRequest()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody().jsonPath("$.status").isEqualTo(400);
	}

	@Test
	void rejectsInvalidMessageBeforeStreaming() {
		client.post().uri("/api/agent").contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.TEXT_EVENT_STREAM)
				.body(Map.of("threadId", "t", "runId", "r", "protocolVersion", "1.0",
						"messages", java.util.List.of(Map.of("id", "", "role", "user", "content", "任務")),
						"forwardedProps", Map.of("mode", "task")))
				.exchange().expectStatus().isBadRequest();
	}

	@Test
	void rejectsNullMessageBeforeStreaming() {
		client.post().uri("/api/agent").contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.TEXT_EVENT_STREAM)
				.body(Map.of("threadId", "t", "runId", "r", "protocolVersion", "1.0",
						"messages", Collections.singletonList(null),
						"forwardedProps", Map.of("mode", "task")))
				.exchange().expectStatus().isBadRequest();
	}

	/** 送出符合 AG-UI 的 HTTP request，並回傳原始 SSE，保留事件線上格式供斷言。
	 * @param mode 助理操作，傳入 null 時省略 forwardedProps
	 * @param prompt 使用者訊息內容
	 * @return HTTP 回應中的 SSE 文字
	 */
	private String post(String mode, String prompt) {
		return postTask(mode == null ? Map.of() : Map.of("mode", mode), prompt, null)
				.expectStatus().isOk().expectHeader().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM)
				.expectBody(String.class).returnResult().getResponseBody();
	}

	private RestTestClient.ResponseSpec postTask(Map<String, String> props, String prompt, String apiKey) {
		Map<String, Object> input = new LinkedHashMap<>();
		input.put("threadId", "thread-test");
		input.put("runId", "run-test");
		input.put("protocolVersion", "1.0");
		input.put("messages", List.of(Map.of("id", "message-test", "role", "user", "content", prompt)));
		if (!props.isEmpty()) input.put("forwardedProps", props);
		var request = client.post().uri("/api/agent").contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.TEXT_EVENT_STREAM);
		if (apiKey != null) request.header("X-API-Key", apiKey);
		return request.body(input).exchange();
	}

	/**
	 * 從 SSE 的 data 行解出 JSON event，並忽略協定中的其他行。
	 * @param response 原始 SSE 回應本文
	 * @return 依傳輸順序排列的事件
	 * @throws Exception JSON 事件內容無法解析時
	 */
	private List<JsonNode> events(String response) throws Exception {
		return response.lines().filter(line -> line.startsWith("data: "))
				.map(line -> json.readTree(line.substring(6))).toList();
	}

	/** 將一段文字包裝成 Spring AI 回應，供 stream mock 逐段發出。
	 * @param delta 模型這次新增的文字片段
	 * @return 對應的 Spring AI chat response
	 */
	private static ChatResponse chatResponse(String delta) {
		return new ChatResponse(List.of(new Generation(new AssistantMessage(delta))));
	}
}
