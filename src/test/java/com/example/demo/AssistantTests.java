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

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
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
import reactor.core.publisher.Sinks;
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

	private static final Schema A2UI_SCHEMA = loadA2uiSchema();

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

	/** 暫停天氣回應，觀察工作尚未完成時 RUN_STARTED 和 fetchWeather 已送達用戶端。 */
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
						.map(line -> json.readTree(line.substring(6))).iterator();
				assertThat(events.next().path("type").asString()).isEqualTo("RUN_STARTED");
				JsonNode stepStarted = events.next();
				assertThat(stepStarted.path("type").asString()).isEqualTo("STEP_STARTED");
				assertThat(stepStarted.path("stepName").asString()).isEqualTo("fetchWeather");
				releaseWeather.complete(new WeatherService.Current(
						"臺北", "2026-12-22T10:00", "多雲", 22.5, 70, 8.2));
				assertThat(events).toIterable().extracting(event -> event.path("type").asString())
						.containsExactly("STEP_FINISHED", "ACTIVITY_SNAPSHOT", "RUN_FINISHED");
			}
		}
	}

	/** 省略 forwardedProps 時直接拆解任務，透過模型串流產生建議，整段不寫入 Todo。 */
	@Test
	void defaultTaskStreamsAgUiAndA2uiOnVirtualThreadWithoutWritingTodos() throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
				chatResponse("1. 整理本週完成事項與數據\n"), chatResponse("2. 確認下週目標\n"),
				chatResponse("3. 製作簡報")));

		List<JsonNode> events = events(post(null, "準備週會簡報"));
		verify(chatModel).stream(any(Prompt.class));
		assertThat(events.getLast().at("/result/mode").asString()).isEqualTo("ollama");
		assertThat(events).extracting(event -> event.path("type").asString())
				.containsExactly("RUN_STARTED", "STEP_STARTED", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT",
						"ACTIVITY_SNAPSHOT", "TEXT_MESSAGE_CONTENT", "ACTIVITY_SNAPSHOT",
						"TEXT_MESSAGE_CONTENT", "ACTIVITY_SNAPSHOT", "TEXT_MESSAGE_END",
						"STEP_FINISHED", "RUN_FINISHED");
		assertThat(events.getFirst().path("threadId").asString()).isEqualTo("thread-test");
		assertThat(events.getFirst().path("runId").asString()).isEqualTo("run-test");
		assertThat(events.getFirst().path("protocolVersion").asString()).isEqualTo("1.0");
		assertThat(events.get(1).path("stepName").asString()).isEqualTo("generateTasks");
		assertThat(events.get(10).path("type").asString()).isEqualTo("STEP_FINISHED");
		assertThat(events.get(10).path("stepName").asString()).isEqualTo("generateTasks");
		String messageId = events.get(2).path("messageId").asString();
		assertThat(textContents(events)).hasSize(3).allSatisfy(event -> {
			assertThat(event.path("messageId").asString()).isEqualTo(messageId);
			assertThat(event.path("delta").asString()).isNotEmpty();
		});
		assertThat(events.get(9).path("messageId").asString()).isEqualTo(messageId);
		List<JsonNode> snapshots = activitySnapshots(events);
		assertThat(snapshots).hasSize(3);
		JsonNode snapshot = snapshots.getFirst();
		assertThat(snapshot.path("activityType").asString()).isEqualTo("a2ui-surface");
		assertThat(snapshot.path("replace").asBoolean()).isTrue();
		JsonNode operations = snapshot.path("content").path("a2ui_operations");
		assertValidA2uiOperations(operations);
		assertThat(operations.size()).isEqualTo(2);
		assertThat(operations.get(0).path("createSurface").path("catalogId").asString())
				.isEqualTo("https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json");
		assertThat(operations.get(0).path("createSurface").path("sendDataModel").asBoolean()).isTrue();
		assertThat(operations.get(0).path("createSurface").at("/dataModel/selected/step1").asBoolean()).isFalse();
		JsonNode step = operations.get(1).path("updateComponents").path("components").get(1);
		assertThat(operations.get(1).path("updateComponents").path("components").get(0)
				.path("children").get(0).asString()).isEqualTo("step1");
		assertThat(step.path("id").asString()).matches("[A-Za-z][A-Za-z0-9_]*");
		assertThat(step.path("id").asString()).isEqualTo("step1");
		assertThat(step.path("component").asString()).isEqualTo("SuggestionStep");
		assertThat(step.path("@catalogId").asString()).isEqualTo("urn:dayfold:todo:v1");
		assertThat(step.path("title").asString()).isEqualTo("整理本週完成事項與數據");
		assertThat(snapshots.stream().map(item -> item.path("messageId").asString()).distinct()).hasSize(3);
		for (int i = 0; i < snapshots.size(); i++) {
			JsonNode activityOperations = snapshots.get(i).path("content").path("a2ui_operations");
			assertThat(activityOperations).hasSize(i == 0 ? 2 : 1);
			JsonNode updateComponents = activityOperations.get(activityOperations.size() - 1)
					.path("updateComponents").path("components");
			assertThat(updateComponents).hasSize(i + 2);
			assertThat(updateComponents.valueStream().skip(1).map(item -> item.path("id").asString()).toList())
					.containsExactlyElementsOf(List.of("step1", "step2", "step3").subList(0, i + 1));
		}
		assertThat(events.getLast().path("result").path("virtualThread").asBoolean()).isTrue();
		client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");
	}

	/** 首項完整建議在模型結束前抵達，半行不會提早成為元件，且串流全程不寫入 Todo。 */
	@Test
	void deliversFirstSuggestionBeforeModelCompletionAndWaitsForWholeLines() throws Exception {
		Sinks.Many<ChatResponse> modelOutput = Sinks.many().unicast().onBackpressureBuffer();
		when(chatModel.stream(any(Prompt.class))).thenReturn(modelOutput.asFlux());
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/agent"))
				.timeout(Duration.ofSeconds(12))
				.header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
				.header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE)
				.POST(HttpRequest.BodyPublishers.ofString("""
						{"threadId":"thread-test","runId":"run-test","protocolVersion":"1.0",
						"messages":[{"id":"message-test","role":"user","content":"安排旅行"}]}
						"""))
				.build();
		try (HttpClient http = HttpClient.newHttpClient()) {
			var response = http.send(request, HttpResponse.BodyHandlers.ofLines());
			try (var lines = response.body()) {
				var events = lines.filter(line -> line.startsWith("data: "))
						.map(line -> json.readTree(line.substring(6))).iterator();
				assertThat(events.next().path("type").asString()).isEqualTo("RUN_STARTED");
				assertThat(events.next().path("type").asString()).isEqualTo("STEP_STARTED");
				assertThat(events.next().path("type").asString()).isEqualTo("TEXT_MESSAGE_START");
				modelOutput.tryEmitNext(chatResponse("1. 查詢車次\n2. "));
				assertThat(events.next().path("type").asString()).isEqualTo("TEXT_MESSAGE_CONTENT");
				JsonNode firstActivity = events.next();
				assertThat(firstActivity.path("type").asString()).isEqualTo("ACTIVITY_SNAPSHOT");
				assertThat(firstActivity.at("/content/a2ui_operations/0/createSurface/sendDataModel").asBoolean()).isTrue();
				assertThat(firstActivity.at("/content/a2ui_operations/1/updateComponents/components").size()).isEqualTo(2);
				client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");

				modelOutput.tryEmitNext(chatResponse("途中"));
				assertThat(events.next().path("type").asString()).isEqualTo("TEXT_MESSAGE_CONTENT");
				modelOutput.tryEmitNext(chatResponse("\n"));
				assertThat(events.next().path("type").asString()).isEqualTo("TEXT_MESSAGE_CONTENT");
				JsonNode secondActivity = events.next();
				assertThat(secondActivity.path("type").asString()).isEqualTo("ACTIVITY_SNAPSHOT");
				assertThat(secondActivity.path("messageId").asString())
						.isNotEqualTo(firstActivity.path("messageId").asString());
				JsonNode secondOperations = secondActivity.path("content").path("a2ui_operations");
				assertThat(secondOperations).hasSize(1);
				assertThat(secondOperations.get(0).has("updateComponents")).isTrue();
				JsonNode cumulative = secondOperations.get(0).at("/updateComponents/components");
				assertThat(cumulative.valueStream().skip(1).map(item -> item.path("id").asString()).toList())
						.containsExactly("step1", "step2");
				assertThat(cumulative.get(2).path("title").asString()).isEqualTo("途中");
				client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");

				modelOutput.tryEmitComplete();
				List<String> completion = new java.util.ArrayList<>();
				while (events.hasNext()) completion.add(events.next().path("type").asString());
				assertThat(completion).containsExactly("TEXT_MESSAGE_END", "STEP_FINISHED", "RUN_FINISHED");
				client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");
			}
		}
	}

	/** 暫停模型建立，證明 generateTasks 在上游工作前已經 flush 到真實 HTTP 用戶端。 */
	@Test
	void deliversTaskStepBeforeOpeningTheModel() throws Exception {
		CompletableFuture<ChatModelFactory.Session> releaseModel = new CompletableFuture<>();
		when(models.open(any(), any(), any(), any())).thenAnswer(invocation -> releaseModel.get(5, TimeUnit.SECONDS));
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(chatResponse("整理會議紀錄")));

		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/agent"))
				.timeout(Duration.ofSeconds(8))
				.header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
				.header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE)
				.POST(HttpRequest.BodyPublishers.ofString("""
						{"threadId":"thread-test","runId":"run-test","protocolVersion":"1.0",
						"messages":[{"id":"message-test","role":"user","content":"準備週會"}]}
						"""))
				.build();
		try (HttpClient http = HttpClient.newHttpClient()) {
			var response = http.send(request, HttpResponse.BodyHandlers.ofLines());
			assertThat(response.statusCode()).isEqualTo(200);
			try (var lines = response.body()) {
				var events = lines.filter(line -> line.startsWith("data: "))
						.map(line -> json.readTree(line.substring(6))).iterator();
				assertThat(events.next().path("type").asString()).isEqualTo("RUN_STARTED");
				JsonNode stepStarted = events.next();
				assertThat(stepStarted.path("type").asString()).isEqualTo("STEP_STARTED");
				assertThat(stepStarted.path("stepName").asString()).isEqualTo("generateTasks");
				releaseModel.complete(new ChatModelFactory.Session(chatModel, () -> {}));
				assertThat(events).toIterable().extracting(event -> event.path("type").asString())
						.contains("STEP_FINISHED", "ACTIVITY_SNAPSHOT", "RUN_FINISHED")
						.doesNotContain("RUN_ERROR");
			}
		}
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
		assertThat(textContents(events)).extracting(event -> event.path("delta").asString())
				.containsExactlyElementsOf(deltas);
		List<JsonNode> snapshots = activitySnapshots(events);
		assertThat(snapshots).hasSize(3);
		assertThat(snapshots.stream().map(event -> event.path("messageId").asString()).distinct()).hasSize(3);
		List<JsonNode> components = snapshots.getLast().path("content").path("a2ui_operations")
				.get(0).path("updateComponents").path("components").valueStream().skip(1).toList();
		assertThat(components).extracting(component -> component.path("title").asString())
				.containsExactly("整理週會重點", "確認負責人與期限", "寄出會議紀錄");
		assertThat(events.getLast().path("result").path("virtualThread").asBoolean()).isTrue();
		client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");
	}

	/** 編號可跨模型片段組合，未換行的末項會略過前言並交付標題。 */
	@Test
	void parsesSplitPrefixAndUnterminatedFirstMarkedTail() throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
				chatResponse("以下建議：\n1"), chatResponse(". 查詢車次")));

		List<JsonNode> events = events(post("task", "安排旅行"));
		assertThat(events.getLast().path("type").asString()).isEqualTo("RUN_FINISHED");
		assertThat(activitySnapshots(events)).hasSize(1);
		assertThat(activitySnapshots(events).getFirst()
				.at("/content/a2ui_operations/1/updateComponents/components/1/title").asString())
				.isEqualTo("查詢車次");
		client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");
	}

	/** 過長的編號標題略過後，後續合法標題仍可交付。 */
	@Test
	void skipsOverlongMarkedTitleAndKeepsFollowingSuggestion() throws Exception {
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(chatResponse(
				"1. " + "甲".repeat(201) + "\n2. 查詢車次")));

		List<JsonNode> events = events(post("task", "安排旅行"));
		assertThat(events.getLast().path("type").asString()).isEqualTo("RUN_FINISHED");
		assertThat(activitySnapshots(events)).hasSize(1);
		var components = activitySnapshots(events).getFirst()
				.at("/content/a2ui_operations/1/updateComponents/components");
		assertThat(components).hasSize(2);
		assertThat(components.get(1).path("title").asString()).isEqualTo("查詢車次");
	}

	/** 輸出恰好達上限仍可正常結束。 */
	@Test
	void acceptsOutputExactlyAtLimit() throws Exception {
		String reply = "1. 查詢車次\n" + "x".repeat(2_048 - "1. 查詢車次\n".length());
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(chatResponse(reply)));

		List<JsonNode> events = events(post("task", "安排旅行"));
		assertThat(events.getLast().path("type").asString()).isEqualTo("RUN_FINISHED");
		assertThat(textContents(events)).extracting(event -> event.path("delta").asString())
				.containsExactly(reply);
		assertThat(activitySnapshots(events)).hasSize(1);
	}

	/** 輸入上限和 Todo 標題上限分開，確認長任務會完整傳給模型。 */
	@Test
	void passesTheEntireLongTaskToTheModel() throws Exception {
		String task = "整理旅程\n".repeat(399) + "確認回程票";
		assertThat(task).hasSize(2_000);
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(chatResponse("查詢回程車次")));

		List<JsonNode> events = events(post(null, task));
		assertThat(events.getLast().path("type").asString()).isEqualTo("RUN_FINISHED");
		assertThat(activitySnapshots(events)).hasSize(1);
		assertThat(activitySnapshots(events).getFirst().at("/content/a2ui_operations/1/updateComponents/components/1/title")
				.asString()).isEqualTo("查詢回程車次");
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
		var components = activitySnapshots(events).getLast().at("/content/a2ui_operations/0/updateComponents/components");
		assertThat(components.valueStream().skip(1).map(item -> item.path("title").asString()).toList())
				.containsExactly(first, second, third);
	}

	/** 模型已啟動但回應過慢時，使用者應收到逾時提示。 */
	@Test
	void reportsModelTimeoutWithoutExposingProviderDetails() {
		when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.error(new TimeoutException("provider details")));

		assertThat(post(null, "安排台南旅行")).contains("STEP_STARTED", "RUN_ERROR", "逾時")
				.doesNotContain("STEP_FINISHED", "provider details", "下載", "RUN_FINISHED", "ACTIVITY_SNAPSHOT");
	}

	/** 串流中斷時送出 RUN_ERROR，並確認供應商錯誤細節不會出現在回應。 */
	@Test
	void ollamaFailureEndsRunWithoutExposingProviderDetails() {
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.concat(Flux.just(chatResponse("1. 已完整交付\n")),
						Flux.error(new IllegalStateException("provider secret detail"))));

		String response = post("task", "準備週會簡報");
		verify(chatModel).stream(any(Prompt.class));
		assertThat(response).contains("RUN_STARTED", "STEP_STARTED", "TEXT_MESSAGE_START", "ACTIVITY_SNAPSHOT", "RUN_ERROR")
				.doesNotContain("STEP_FINISHED", "RUN_FINISHED", "provider secret detail");
		client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");
	}

	/** 到達文字上限的未完成行不能成為可操作建議。 */
	@Test
	void doesNotDeliverLineTruncatedAtOutputLimit() throws Exception {
		when(chatModel.stream(any(Prompt.class)))
				.thenReturn(Flux.just(chatResponse("1. 第一項\n"), chatResponse("2. " + "甲".repeat(2_045))));

		String response = post("task", "安排旅行");
		assertThat(response).contains("ACTIVITY_SNAPSHOT", "RUN_ERROR")
				.doesNotContain("TEXT_MESSAGE_END", "STEP_FINISHED", "RUN_FINISHED", "甲");
		assertThat(activitySnapshots(events(response))).hasSize(1);
		client.get().uri("/api/todos").exchange().expectStatus().isOk().expectBody().json("[]");
	}

	/** 天氣卡片只呈現查詢結果，此處 mock 服務，避免測試連到外部 API。 */
	@Test
	void weatherUsesReadOnlyA2uiAndReportsProviderFields() throws Exception {
		when(weather.current("臺北")).thenReturn(new WeatherService.Current(
				"臺北", "2026-12-22T10:00", "多雲", 22.5, 70, 8.2));
		List<JsonNode> events = events(post("weather", "臺北"));
		assertThat(events).extracting(event -> event.path("type").asString())
				.containsExactly("RUN_STARTED", "STEP_STARTED", "STEP_FINISHED", "ACTIVITY_SNAPSHOT", "RUN_FINISHED");
		assertThat(events.get(1).path("stepName").asString()).isEqualTo("fetchWeather");
		assertThat(events.get(2).path("stepName").asString()).isEqualTo("fetchWeather");
		assertThat(events.getFirst().path("threadId").asString()).isEqualTo("thread-test");
		assertThat(events.getLast().path("runId").asString()).isEqualTo("run-test");
		assertThat(events.getLast().at("/result/mode").asString()).isEqualTo("weather");
		JsonNode firstOperations = events.get(3).path("content").path("a2ui_operations");
		assertThat(firstOperations.size()).isEqualTo(3);
		assertValidA2uiOperations(firstOperations);
		assertThat(firstOperations.get(0).at("/createSurface/surfaceId").asString()).isEqualTo("weather");
		JsonNode components = firstOperations.get(1).at("/updateComponents/components");
		assertThat(components).hasSize(8);
		assertThat(components.get(0).path("children").size()).isEqualTo(7);
		assertThat(components.valueStream().skip(1).toList())
				.allSatisfy(component -> assertThat(component.path("text").path("@path").asString())
						.startsWith("/weather/"));
		assertThat(components).extracting(component -> component.path("text").path("@path").asString())
				.containsExactly("", "/weather/city", "/weather/condition", "/weather/temperature",
						"/weather/humidity", "/weather/windSpeed", "/weather/time", "/weather/source");
		JsonNode initialData = firstOperations.get(2).path("updateDataModel");
		assertThat(initialData.path("surfaceId").asString()).isEqualTo("weather");
		assertThat(initialData.path("path").asString()).isEqualTo("/weather");
		assertThat(initialData.path("value").path("city").asString()).isEqualTo("臺北");
		assertThat(initialData.path("value").path("condition").asString()).isEqualTo("多雲");
		assertThat(initialData.path("value").path("temperature").asString()).isEqualTo("氣溫 22.5 °C");
		assertThat(initialData.path("value").path("humidity").asString()).isEqualTo("濕度 70%");
		assertThat(initialData.path("value").path("windSpeed").asString()).isEqualTo("風速 8.2 km/h");
		assertThat(initialData.path("value").path("time").asString()).isEqualTo("資料時間 2026-12-22T10:00");
		assertThat(initialData.path("value").path("source").asString()).isEqualTo("資料來源 Open-Meteo");

		when(weather.current("臺中")).thenReturn(new WeatherService.Current(
				"臺中", "2026-12-22T10:15", "晴朗", 25.0, 55, 3.1));
		List<JsonNode> updates = events(postTask(Map.of("mode", "weather", "weatherSurfaceReady", true),
				"臺中", null).expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody());
		JsonNode updateOperations = updates.get(3).path("content").path("a2ui_operations");
		assertThat(updateOperations).hasSize(1);
		assertValidA2uiOperations(updateOperations);
		assertThat(updateOperations.get(0).at("/updateDataModel/surfaceId").asString()).isEqualTo("weather");
		assertThat(updateOperations.get(0).at("/updateDataModel/path").asString()).isEqualTo("/weather");
		assertThat(updateOperations.get(0).at("/updateDataModel/value/city").asString()).isEqualTo("臺中");
		assertThat(updateOperations.get(0).at("/updateDataModel/value/temperature").asString())
				.isEqualTo("氣溫 25.0 °C");
		assertThat(events.getLast().path("result").path("virtualThread").asBoolean()).isTrue();
	}

	/** 外部資料失敗必須回報 RUN_ERROR，不能以成功事件掩蓋失敗。 */
	@Test
	void weatherFailureReturnsRunErrorInsteadOfFakeSuccess() {
		when(weather.current("高雄")).thenThrow(new IllegalStateException("provider unavailable"));
		String response = postTask(Map.of("mode", "weather", "weatherSurfaceReady", true), "高雄", null)
				.expectStatus().isOk().expectBody(String.class).returnResult().getResponseBody();
		assertThat(response).contains("RUN_STARTED", "STEP_STARTED", "RUN_ERROR")
				.doesNotContain("STEP_FINISHED", "RUN_FINISHED", "ACTIVITY_SNAPSHOT");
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
		postTask(Map.of("mode", "task", "weatherSurfaceReady", true), "任務", null)
				.expectStatus().isBadRequest();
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

	private RestTestClient.ResponseSpec postTask(Map<String, ?> props, String prompt, String apiKey) {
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

	private List<JsonNode> activitySnapshots(List<JsonNode> events) {
		return events.stream().filter(event -> event.path("type").asString().equals("ACTIVITY_SNAPSHOT")).toList();
	}

	private List<JsonNode> textContents(List<JsonNode> events) {
		return events.stream().filter(event -> event.path("type").asString().equals("TEXT_MESSAGE_CONTENT")).toList();
	}

	private void assertValidA2uiOperations(JsonNode operations) {
		for (JsonNode operation : operations) {
			assertThat(A2UI_SCHEMA.validate(json.valueToTree(operation))).isEmpty();
		}
		JsonNode components = null;
		for (JsonNode operation : operations) {
			if (operation.has("updateComponents")) components = operation.at("/updateComponents/components");
		}
		if (components == null) return;
		assertThat(components).isNotEmpty();
		for (JsonNode component : components) {
			assertThat(component.path("id").isString()).isTrue();
			assertThat(component.path("component").isString()).isTrue();
			if (component.path("component").asString().equals("Column")) {
				assertThat(component.path("children").isArray()).isTrue();
			} else if (component.path("component").asString().equals("Text")) {
				assertThat(component.path("text").isString()
						|| component.path("text").path("@path").isString()).isTrue();
			} else {
				assertThat(component.path("component").asString()).isEqualTo("SuggestionStep");
				assertThat(component.path("@catalogId").asString()).isEqualTo("urn:dayfold:todo:v1");
				assertThat(component.path("title").isString()).isTrue();
				assertThat(component.path("title").asString()).isNotBlank();
			}
		}
	}

	@Test
	void officialSchemaRejectsMessageWithoutVersion() throws Exception {
		var invalid = json.readTree("""
				{"createSurface":{"surfaceId":"assistant","catalogId":"https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json"}}
				""");
		assertThat(A2UI_SCHEMA.validate(invalid)).isNotEmpty();
	}

	private static Schema loadA2uiSchema() {
		String agentSchema = resource("/a2ui/agent_to_renderer.json");
		// Java regex 不支援 XID Unicode property。測試端改用與本套件 ID 規則相同的較窄 ASCII 子集。
		String commonSchema = resource("/a2ui/common_types.json")
				.replace("\\\\p{XID_Start}", "A-Za-z_")
				.replace("\\\\p{XID_Continue}", "A-Za-z0-9_");
		return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
				builder -> builder.schemas(Map.of(
						"https://a2ui.org/specification/v1_0/agent_to_renderer.json", agentSchema,
						"https://a2ui.org/specification/v1_0/common_types.json", commonSchema)))
				.getSchema(SchemaLocation.of("https://a2ui.org/specification/v1_0/agent_to_renderer.json"));
	}

	private static String resource(String path) {
		try (var stream = AssistantTests.class.getResourceAsStream(path)) {
			if (stream == null) throw new IllegalStateException("找不到測試 schema: " + path);
			return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		} catch (java.io.IOException failure) {
			throw new IllegalStateException("無法讀取測試 schema: " + path, failure);
		}
	}

	/** 將一段文字包裝成 Spring AI 回應，供 stream mock 逐段發出。
	 * @param delta 模型這次新增的文字片段
	 * @return 對應的 Spring AI chat response
	 */
	private static ChatResponse chatResponse(String delta) {
		return new ChatResponse(List.of(new Generation(new AssistantMessage(delta))));
	}
}
