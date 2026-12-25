package com.example.demo.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.example.demo.assistant.AssistantController.AgentRequest;
import com.example.demo.assistant.AssistantController.ForwardedProps;
import com.example.demo.assistant.AssistantController.Message;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 直接讀取模擬模式的 SSE 回應，不另啟 Spring 上下文或容器。 */
class MockAssistantTests {

	private final JsonMapper json = JsonMapper.builder().build();
	private final ChatModelFactory models = mock();
	private final WeatherService weather = mock();
	private final AssistantController assistant;

	MockAssistantTests() {
		var environment = new MockEnvironment();
		environment.setActiveProfiles("dev", "mock", "local");
		assistant = new AssistantController(json, models, weather, mock(OllamaSettings.class), List.of(), environment);
	}

	@Test
	void mockSuggestionsUseTheTaskAndIdentifyTheSimulation() throws Exception {
		var events = run("準備旅行", null);
		assertThat(events).extracting(event -> event.path("type").asString())
				.containsExactly("RUN_STARTED", "STEP_STARTED", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT",
						"ACTIVITY_SNAPSHOT", "TEXT_MESSAGE_CONTENT", "ACTIVITY_SNAPSHOT", "TEXT_MESSAGE_CONTENT",
						"ACTIVITY_SNAPSHOT", "TEXT_MESSAGE_END", "STEP_FINISHED", "RUN_FINISHED");
		assertThat(events.get(1).path("stepName").asString()).isEqualTo("mockTasks");
		assertThat(events.get(10).path("stepName").asString()).isEqualTo("mockTasks");
		assertThat(events.getLast().at("/result/mode").asString()).isEqualTo("mock");
		assertThat(events.get(4).at("/content/a2ui_operations/1/updateComponents/components/1/title").asString())
				.isEqualTo("確認「準備旅行」的目標與期限");
		verifyNoInteractions(models);
	}

	@Test
	void longMultilineTaskStillProducesThreeValidTodoTitles() throws Exception {
		var events = run("出發\n" + "🌱".repeat(98), new ForwardedProps("task", null, null, null, null));
		var components = events.get(8).at("/content/a2ui_operations/0/updateComponents/components");
		assertThat(components.valueStream().skip(1).map(step -> step.path("title").asString()).toList())
				.hasSize(3).allSatisfy(title -> assertThat(title).contains("出發 🌱").doesNotContain("\n", "\uFFFD")
						.hasSizeLessThanOrEqualTo(200));
	}

	/** mock 只替換任務來源，查詢天氣仍會呼叫氣象服務。 */
	@Test
	void mockProfileKeepsWeatherQueriesIndependentOfTheModel() throws Exception {
		when(weather.current("臺中")).thenReturn(new WeatherService.Current(
				"臺中", "2026-12-22T10:00", "多雲", 22.5, 70, 8.2));

		var events = run("臺中", new ForwardedProps("weather", null, null, null, null));
		assertThat(events.getLast().at("/result/mode").asString()).isEqualTo("weather");
		assertThat(events.get(1).path("stepName").asString()).isEqualTo("fetchWeather");
		assertThat(events.get(3).toString()).contains("/weather/city", "臺中", "22.5 °C")
				.doesNotContain("SuggestionStep");
		verifyNoInteractions(models);
	}

	@Test
	void mockDoesNotOfferOrContactProviders() {
		assertThat(assistant.modelMenu().models()).isEmpty();
		assertThat(assistant.modelMenu().mock()).isTrue();
		assertThatThrownBy(() -> assistant.installedModels("http://127.0.0.1:11434"))
				.isInstanceOf(ResponseStatusException.class);
		assertThatThrownBy(() -> run("任務", new ForwardedProps("task", "openai", "gpt-5.4-mini", null, null)))
				.isInstanceOf(ResponseStatusException.class);
		verifyNoInteractions(models);
	}

	private List<JsonNode> run(String content, ForwardedProps props) throws Exception {
		var input = new AgentRequest("thread", "run", "1.0", List.of(new Message("id", "user", content)), props);
		var output = new ByteArrayOutputStream();
		assistant.run(input, null).getBody().writeTo(output);
		return output.toString(StandardCharsets.UTF_8).lines().filter(line -> line.startsWith("data: "))
				.map(line -> json.readTree(line.substring(6))).toList();
	}
}
