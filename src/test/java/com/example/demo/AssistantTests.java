package com.example.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.example.demo.assistant.WeatherService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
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
class AssistantTests {

	@Autowired
	RestTestClient client;

	@Autowired
	ObjectMapper json;

	@MockitoBean
	WeatherService weather;

	@MockitoBean(enforceOverride = true)
	ChatModel chatModel;

	@LocalServerPort
	int port;

	/** 提供模型選項，讓各測試只需設定自己要觀察的串流回應。 */
	@BeforeEach
	void configureMockChatModelDefaults() {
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

	/** 固定範例以多個 delta 傳字，再用 snapshot 描述卡片，整段不寫入 Todo。 */
	@Test
	void sampleStreamsAgUiAndA2uiOnVirtualThreadWithoutWritingTodos() throws Exception {
		List<JsonNode> events = events(post("sample", "準備週會簡報"));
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
	 * mock 模型分段輸出，驗證後端會重組 A2UI 標題，HTTP 測試不代表瀏覽器行為。
	 */
	@Test
	void ollamaReassemblesStreamedSuggestionsWithoutSavingThem() throws Exception {
		List<String> deltas = List.of("1. 整理週", "會重點\n- 確認負責人與期限\n3) 寄", "出會議紀錄");
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.fromIterable(deltas).map(AssistantTests::chatResponse));

		List<JsonNode> events = events(post("ollama", "準備週會簡報"));
		verify(chatModel).stream(any(Prompt.class));
		assertThat(events).extracting(event -> event.path("type").asString())
				.containsExactly("RUN_STARTED", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT",
						"TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END",
						"ACTIVITY_SNAPSHOT", "RUN_FINISHED");
		assertThat(events.subList(2, 5)).extracting(event -> event.path("delta").asString())
				.containsExactlyElementsOf(deltas);
		List<JsonNode> components = events.get(6).path("content").path("a2ui_operations")
				.get(1).path("updateComponents").path("components").valueStream().skip(1).toList();
		assertThat(components).extracting(component -> component.path("title").asString())
				.containsExactly("整理週會重點", "確認負責人與期限", "寄出會議紀錄");
		assertThat(events.getLast().path("result").path("virtualThread").asBoolean()).isTrue();
		client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");
	}

	/** 串流中斷時送出 RUN_ERROR，並確認供應商錯誤細節不會出現在回應。 */
	@Test
	void ollamaFailureEndsRunWithoutExposingProviderDetails() {
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.concat(Flux.just(chatResponse("部分回覆")),
						Flux.error(new IllegalStateException("provider secret detail"))));

		String response = post("ollama", "準備週會簡報");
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

	@Test
	void rejectsUnsupportedRequestBeforeStreaming() {
		client.post().uri("/api/agent").contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.TEXT_EVENT_STREAM)
				.body(Map.of("threadId", "t", "runId", "r", "protocolVersion", "1.0",
						"messages", java.util.List.of(Map.of("id", "m", "role", "user", "content", "任務")),
						"forwardedProps", Map.of("mode", "other")))
				.exchange().expectStatus().isBadRequest();
	}

	@Test
	void rejectsInvalidMessageBeforeStreaming() {
		client.post().uri("/api/agent").contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.TEXT_EVENT_STREAM)
				.body(Map.of("threadId", "t", "runId", "r", "protocolVersion", "1.0",
						"messages", java.util.List.of(Map.of("id", "", "role", "user", "content", "任務")),
						"forwardedProps", Map.of("mode", "sample")))
				.exchange().expectStatus().isBadRequest();
	}

	@Test
	void rejectsNullMessageBeforeStreaming() {
		client.post().uri("/api/agent").contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.TEXT_EVENT_STREAM)
				.body(Map.of("threadId", "t", "runId", "r", "protocolVersion", "1.0",
						"messages", Collections.singletonList(null),
						"forwardedProps", Map.of("mode", "sample")))
				.exchange().expectStatus().isBadRequest();
	}

	/** 送出符合 AG-UI 的 HTTP request，並回傳原始 SSE，保留事件線上格式供斷言。
	 * @param mode 本次助理模式
	 * @param prompt 使用者訊息內容
	 * @return HTTP 回應中的 SSE 文字
	 */
	private String post(String mode, String prompt) {
		return client.post().uri("/api/agent").contentType(MediaType.APPLICATION_JSON)
				.accept(MediaType.TEXT_EVENT_STREAM)
				.body(Map.of("threadId", "thread-test", "runId", "run-test", "protocolVersion", "1.0",
						"messages", java.util.List.of(Map.of("id", "message-test", "role", "user", "content", prompt)),
						"forwardedProps", Map.of("mode", mode)))
				.exchange().expectStatus().isOk().expectHeader()
				.contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM)
				.expectBody(String.class).returnResult().getResponseBody();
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
