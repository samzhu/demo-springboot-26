package com.example.demo.assistant;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

import com.example.demo.a2ui.A2uiSurface;
import com.example.demo.a2ui.CatalogLeaf;
import com.example.demo.a2ui.Column;
import com.example.demo.a2ui.Component;
import com.example.demo.a2ui.Text;
import io.spring.streamsource.Source;
import io.spring.streamsource.flow.FlowSourceAdapter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.ollama.api.OllamaModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

/**
 * 接收單輪助理請求，並把結果轉成 AG-UI SSE 事件與 A2UI 畫面描述。
 * 請求先通過驗證，串流再依序送出 {@code RUN_STARTED}、文字片段 {@code TEXT_MESSAGE_CONTENT}、
 * 畫面描述 {@code ACTIVITY_SNAPSHOT}，最後以 {@code RUN_FINISHED} 收尾。{@code threadId} 表示對話延續識別值，與 Java 執行緒無關。
 * 天氣查詢只送畫面描述，建議要等使用者點擊才會存成 Todo。驗證失敗會在 SSE 回應開始前回傳 HTTP 400，串流開始後若連線仍可寫入則以 {@code RUN_ERROR} 通知錯誤，因為 HTTP 狀態碼已不能變更。
 */
@RestController
public class AssistantController {

	private static final Logger log = LoggerFactory.getLogger(AssistantController.class);
	private static final String TODO_CATALOG = "urn:dayfold:todo:v1";

	// 文字緩衝區也要容納編號和換行。這裡計算 UTF-16 單元，模型的 token 上限另由 YAML 設定。
	private static final int MAX_OUTPUT = 2_048;

	private final ObjectMapper json;
	private final ChatModelFactory models;
	private final WeatherService weather;
	private final OllamaSettings ollama;
	private final List<String> allowedUrls;
	private final boolean mock;

	/**
	 * 啟動時確認是否使用模擬模式，真實模型由每次任務各自選擇。
	 *
	 * @param json 序列化 SSE 事件的 JSON 轉換器
	 * @param models 建立本次任務所需的模型或讀取 Ollama 清單
	 * @param weather 取得城市天氣的服務
	 * @param ollama 預設的本機位址與模型
	 * @param allowedUrls 開發者額外允許的 Ollama 完整位址
	 * @param environment 提供啟用中的 Spring profiles
	 */
	AssistantController(ObjectMapper json, ChatModelFactory models, WeatherService weather,
			OllamaSettings ollama, @Value("${demo.ollama.allowed-urls:}") List<String> allowedUrls,
			Environment environment) {
		this.json = json;
		this.models = models;
		this.weather = weather;
		this.ollama = ollama;
		this.allowedUrls = allowedUrls;
		this.mock = environment.matchesProfiles("mock");
	}

	/**
	 * 只讀取本機設定與套件提供的選項。載入首頁時不連線到模型服務。
	 *
	 * @return 目前環境可顯示的模型選單
	 */
	@GetMapping("/api/agent/models")
	@Operation(summary = "取得任務助理的模型選項", tags = "AG-UI 助理")
	ModelMenu modelMenu() {
		if (mock) return new ModelMenu(true, null, Map.of());
		var choices = new LinkedHashMap<String, List<String>>();
		// 僅列出幾個適合示範的文字模型，實際安裝狀態由使用者查詢。
		choices.put("ollama", List.of(ollama.chat().model(), OllamaModel.GEMMA3.id(),
				OllamaModel.QWEN3_4B.id(), OllamaModel.LLAMA3_2_3B.id()));
		choices.putAll(ChatModelFactory.CLOUD_MODELS);
		return new ModelMenu(false, ollama.baseUrl(), choices);
	}

	/**
	 * 讀取指定 Ollama 端點的模型名稱。金鑰與任務內容都不屬於此請求。
	 *
	 * @param url 使用者輸入的完整 Ollama 服務位址
	 * @return 由該服務回報的模型名稱，尚未安裝模型時為空清單
	 * @throws ResponseStatusException 不允許查詢時回傳 400，無法讀取清單時回傳 502
	 */
	@GetMapping("/api/agent/ollama/models")
	@Operation(summary = "查詢 Ollama 已安裝的模型", tags = "AG-UI 助理")
	List<String> installedModels(@RequestParam String url) {
		if (mock) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "模擬模式不連線到 Ollama");
		checkUrl(url);
		try {
			return models.installedModels(url);
		} catch (RuntimeException failure) {
			log.warn("無法取得 Ollama 模型清單，原因類型={}", failure.getClass().getSimpleName());
			throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "無法讀取模型清單，請確認 Ollama 位址與服務狀態");
		}
	}

	// 僅接受後端核准的完整位址，避免以字首比對誤信不同的主機、路徑或查詢參數。
	private void checkUrl(String url) {
		if (url.isBlank() || !(url.equals(ollama.baseUrl()) || url.equals("http://localhost:11434")
				|| allowedUrls.contains(url))) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請使用允許的 Ollama 位址");
		}
	}

	/**
	 * 驗證並排程一次串流回應。將金鑰與 AG-UI 請求本文分開，避免被當作事件內容回傳。
	 *
	 * @param input 經 Bean Validation 驗證的 AG-UI 請求
	 * @param apiKey 僅本次雲端任務使用的金鑰
	 * @return 使用 SSE 傳送事件的 HTTP 200 回應
	 * @throws ResponseStatusException 回應開始前發現欄位不符時回傳 HTTP 400
	 */
	@PostMapping(path = "/api/agent", consumes = MediaType.APPLICATION_JSON_VALUE,
			produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	@Operation(summary = "使用選定的模型拆解任務，或獨立查詢天氣", tags = "AG-UI 助理")
	@ApiResponse(responseCode = "200", description = "以 SSE 傳送 AG-UI 事件。成功時以 RUN_FINISHED 結束，串流期間發生錯誤時以 RUN_ERROR 結束。",
			content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE,
					schema = @Schema(type = "string", description = "SSE data 事件串流")))
	@ApiResponse(responseCode = "400", description = "請求內容未通過驗證",
			content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
					schema = @Schema(implementation = ProblemDetail.class)))
	public ResponseEntity<StreamingResponseBody> run(@Valid @RequestBody AgentRequest input,
			@RequestHeader(name = "X-API-Key", required = false) String apiKey) {
		if (input.forwardedProps() != null && Boolean.TRUE.equals(input.forwardedProps().weatherSurfaceReady())
				&& !input.weatherRequest()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "weatherSurfaceReady 僅適用天氣查詢");
		}
		if (input.weatherRequest() && !WeatherService.supportsCity(input.prompt())) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "僅支援臺北、臺中或高雄");
		}
		Selection selected = select(input, apiKey);
		return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
				.body(output -> stream(output, input, selected, apiKey));
	}

	private Selection select(AgentRequest input, String apiKey) {
		var props = input.forwardedProps();
		String provider = props == null ? null : props.provider();
		String model = props == null ? null : props.model();
		String url = props == null ? null : props.ollamaUrl();
		if (input.weatherRequest() || mock) {
			if (provider != null || model != null || url != null || apiKey != null) {
				throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "天氣與模擬模式不使用模型設定或金鑰");
			}
			return new Selection(input.weatherRequest() ? "weather" : "mock", null, null);
		}
		if (provider == null || provider.equals("ollama")) {
			if (apiKey != null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "本機 Ollama 不接收金鑰");
			if (url == null) url = ollama.baseUrl();
			checkUrl(url);
			return new Selection("ollama", model == null ? ollama.chat().model() : model, url);
		}
		if (url != null || model == null || !ChatModelFactory.CLOUD_MODELS.getOrDefault(provider, List.of()).contains(model)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請選擇供應商支援的模型，雲端服務不接受自訂位址");
		}
		if (apiKey == null || !apiKey.matches("[!-~]+") || apiKey.contains(",")) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "請提供單一有效的 API Key");
		}
		return new Selection(provider, model, null);
	}

	private void stream(OutputStream output, AgentRequest request, Selection selected, String apiKey) throws IOException {
		String source = selected.provider();
		// Spring MVC 非同步回應在本專案設定下使用虛擬執行緒，RUN_FINISHED 會回報實際執行旗標。
		log.info("助理開始執行 RUN_STARTED，來源={}", source);
		write(output, Map.of("type", "RUN_STARTED", "threadId", request.threadId(),
				"runId", request.runId(), "protocolVersion", "1.0"));
		try {
			String stepName = request.weatherRequest() ? "fetchWeather" : mock ? "mockTasks" : "generateTasks";
			write(output, Map.of("type", "STEP_STARTED", "stepName", stepName));
			List<Map<String, Object>> operations;
			if (request.weatherRequest()) {
				boolean surfaceReady = request.forwardedProps() != null
						&& Boolean.TRUE.equals(request.forwardedProps().weatherSurfaceReady());
				operations = weatherOperations(weather.current(request.prompt()), surfaceReady);
			} else if (mock) {
				streamTasks(output, mockDeltas(request.prompt()), true);
				operations = List.of();
			} else {
				// 串流完全讀取後才關閉模型連線，瀏覽器中斷時也能釋放資源。
				try (var session = models.open(source, selected.model(), selected.ollamaUrl(), apiKey)) {
					streamTasks(output, taskDeltas(session.model(), request.prompt()), false);
				}
				operations = List.of();
			}
			write(output, Map.of("type", "STEP_FINISHED", "stepName", stepName));
			if (!operations.isEmpty()) write(output, activity(operations));
			write(output, Map.of("type", "RUN_FINISHED", "threadId", request.threadId(),
				"runId", request.runId(), "result", Map.of("mode", source,
						"virtualThread", Thread.currentThread().isVirtual())));
			log.info("助理執行完成 RUN_FINISHED，來源={}，使用虛擬執行緒={}", source, Thread.currentThread().isVirtual());
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			log.warn("助理執行中斷，來源={}，事件=RUN_ERROR，原因類型={}", source, interrupted.getClass().getSimpleName());
			write(output, Map.of("type", "RUN_ERROR", "message", "執行已中斷"));
		} catch (IOException disconnected) {
			log.warn("助理串流寫入中斷，來源={}，事件=輸出串流，原因類型={}", source, disconnected.getClass().getSimpleName());
			throw disconnected;
		} catch (Exception failure) {
			Throwable cause = NestedExceptionUtils.getMostSpecificCause(failure);
			log.warn("助理執行失敗，來源={}，事件=RUN_ERROR，原因類型={}", source, cause.getClass().getSimpleName());
			String message = "無法完成這次請求，請稍後再試。";
			if (cause instanceof TimeoutException) {
				message = "模型回覆逾時，請縮短任務內容或稍後再試。";
			} else if (source.equals("ollama")) {
				message = "無法產生建議，請確認本機 Ollama 已啟動並已下載指定的模型。";
			} else if (selected.model() != null) {
				message = "無法取得雲端建議，請確認 API Key、模型權限與服務狀態。";
			}
			write(output, Map.of("type", "RUN_ERROR", "message", message));
		}
	}

	private void streamTasks(OutputStream output, Flux<String> deltas, boolean knownPlainLines)
			throws IOException, InterruptedException {
		// 文字維持單一訊息；每筆完整建議以獨立 activity 即時更新可操作的元件樹。
		String messageId = UUID.randomUUID().toString();
		write(output, Map.of("type", "TEXT_MESSAGE_START", "messageId", messageId, "role", "assistant"));
		int outputLength = 0;
		var suggestions = new SuggestionStream(knownPlainLines);
		List<String> steps = new ArrayList<>();
		boolean truncated = false;
		// Flux 先轉成 JDK Flow，再由 Source 把文字交給 MVC 迴圈。receiveNext 等待下一筆，關閉 Source 會釋放上游訂閱。
		try (Source<String> source = FlowSourceAdapter.toSource(
				JdkFlowAdapter.publisherToFlowPublisher(deltas), 1)) {
			while (source.receiveNext()) {
				String delta = source.next();
				if (delta.isEmpty()) continue;
				int remaining = MAX_OUTPUT - outputLength;
				if (delta.length() > remaining) {
					truncated = true;
					break;
				}
				outputLength += delta.length();
				write(output, Map.of("type", "TEXT_MESSAGE_CONTENT", "messageId", messageId, "delta", delta));
				for (String title : suggestions.accept(delta)) {
					steps.add(title);
					write(output, activity(taskOperations(steps, steps.size() == 1)));
				}
			}
		}
		if (truncated) throw new IllegalStateException("模型回覆超過長度上限");
		for (String title : suggestions.finish()) {
			steps.add(title);
			write(output, activity(taskOperations(steps, steps.size() == 1)));
		}
		if (steps.isEmpty()) throw new IllegalStateException("沒有可用的建議步驟");
		write(output, Map.of("type", "TEXT_MESSAGE_END", "messageId", messageId));
		log.debug("已建立 {} 項建議", steps.size());
	}

	/**
	 * 用固定模板模擬三個文字片段，沿用相同的串流、卡片與使用者確認流程。
	 *
	 * @param task 使用者輸入的任務
	 * @return 每個步驟一行的模擬回覆
	 */
	private static Flux<String> mockDeltas(String task) {
		// 換行會被解析成額外步驟。80 個碼點最多佔 160 個 UTF-16 單位，為 200 字元的標題保留模板空間。
		String subject = task.replaceAll("\\R+", " ");
		if (subject.codePointCount(0, subject.length()) > 80) {
			subject = subject.substring(0, subject.offsetByCodePoints(0, 80)) + "…";
		}
		return Flux.just("確認「" + subject + "」的目標與期限\n",
				"整理「" + subject + "」需要的資料\n",
				"完成「" + subject + "」並檢查結果\n");
	}

	/** 四家供應商共用同一份提示與串流流程，每次只綁定使用者選定的模型。 */
	private static Flux<String> taskDeltas(ChatModel model, String task) {
		// 首段文字要等模型載入並讀完輸入，預留 90 秒。開始回覆後，片段間最多等待 30 秒。
		return ChatClient.create(model).prompt()
				.system("請以繁體中文列出三個具體行動，每行一項，約 15 字。只回覆清單。\n"
						+ "範例：\n1. 整理會議重點\n2. 確認負責人與期限\n3. 寄出會議紀錄")
				.user(task).stream().content()
				.timeout(Mono.delay(Duration.ofSeconds(90)), delta -> Mono.delay(Duration.ofSeconds(30)));
	}

	private List<Map<String, Object>> taskOperations(List<String> steps, boolean createSurface) {
		List<Component> children = new ArrayList<>();
		for (int i = 0; i < steps.size(); i++) {
			children.add(suggestionStep("step" + (i + 1), steps.get(i)));
		}
		var surface = A2uiSurface.create("assistant", new Column("root", children));
		if (createSurface) {
			return surface.messages(true, Map.of("selected", Map.of("step1", false)));
		}
		return List.of(surface.updateComponents());
	}

	private static final class SuggestionStream {
		private static final java.util.regex.Pattern PREFIX =
				java.util.regex.Pattern.compile("^(?:[-*•]|\\d+[.)、])\\s*(.*)$");
		private final StringBuilder line = new StringBuilder();
		private final List<String> plainLines = new ArrayList<>();
		private final boolean knownPlainLines;
		private int emitted;
		private boolean marked;

		private SuggestionStream(boolean knownPlainLines) {
			this.knownPlainLines = knownPlainLines;
		}

		private List<String> accept(String delta) {
			List<String> added = new ArrayList<>();
			for (int i = 0; i < delta.length(); i++) {
				char character = delta.charAt(i);
				if (character == '\n') {
					acceptLine(line.toString(), added);
					line.setLength(0);
				} else {
					line.append(character);
				}
			}
			return added;
		}

		private List<String> finish() {
			List<String> added = new ArrayList<>();
			acceptLine(line.toString(), added);
			if (!marked) {
				for (String plain : plainLines) add(plain, added);
			}
			line.setLength(0);
			plainLines.clear();
			return added;
		}

		private void acceptLine(String value, List<String> added) {
			String candidate = value.strip();
			var matcher = PREFIX.matcher(candidate);
			if (matcher.matches()) {
				if (!marked) plainLines.clear();
				marked = true;
				add(matcher.group(1), added);
			} else if (!marked && knownPlainLines) {
				add(candidate, added);
			} else if (!marked) {
				plainLines.add(candidate);
			}
		}

		private void add(String value, List<String> added) {
			String title = value.strip();
			if (emitted < 3 && !title.isBlank() && title.length() <= 200) {
				emitted++;
				added.add(title);
			}
		}
	}

	private static CatalogLeaf suggestionStep(String id, String title) {
		if (title == null || title.isBlank() || title.length() > 200) {
			throw new IllegalArgumentException("建議標題必須是非空白文字且不超過 200 個 UTF-16 單元");
		}
		return new CatalogLeaf(id, "SuggestionStep", TODO_CATALOG, Map.of("title", title));
	}

	private List<Map<String, Object>> weatherOperations(WeatherService.Current current, boolean surfaceReady) {
		Map<String, String> values = Map.of(
				"city", current.city(),
				"condition", current.condition(),
				"temperature", "氣溫 " + current.temperature() + " °C",
				"humidity", "濕度 " + current.humidity() + "%",
				"windSpeed", "風速 " + current.windSpeed() + " km/h",
				"time", "資料時間 " + current.time(),
				"source", "資料來源 Open-Meteo");
		var data = A2uiSurface.updateDataModel("weather", "/weather", values);
		if (surfaceReady) return List.of(data);

		List<Component> children = List.of(Text.bound("weatherCity", "/weather/city"),
				Text.bound("weatherCondition", "/weather/condition"),
				Text.bound("weatherTemperature", "/weather/temperature"),
				Text.bound("weatherHumidity", "/weather/humidity"),
				Text.bound("weatherWindSpeed", "/weather/windSpeed"),
				Text.bound("weatherTime", "/weather/time"),
				Text.bound("weatherSource", "/weather/source"));
		List<Map<String, Object>> operations = new ArrayList<>(
				A2uiSurface.create("weather", new Column("root", children)).messages());
		operations.add(data);
		return List.copyOf(operations);
	}

	/**
	 * 將 A2UI 操作包裝在 AG-UI {@code ACTIVITY_SNAPSHOT} 事件中。
	 *
	 * @param operations A2UI v1.0 操作序列
	 * @return AG-UI 事件物件，其 {@code content.a2ui_operations} 陣列會交給前端 {@code MessageProcessor}
	 */
	private static Map<String, Object> activity(List<Map<String, Object>> operations) {
		log.debug("建立 ACTIVITY_SNAPSHOT，包含 {} 項 A2UI 操作", operations.size());
		// ACTIVITY_SNAPSHOT 是標準 AG-UI 事件。a2ui-surface 與 a2ui_operations 是本例採用的承載約定。
		return Map.of("type", "ACTIVITY_SNAPSHOT", "messageId", UUID.randomUUID().toString(),
				"activityType", "a2ui-surface", "replace", true,
				"content", Map.of("a2ui_operations", operations));
	}

	/**
	 * 以 SSE data frame 寫出單一事件並立即 flush 回應緩衝區。
	 *
	 * @param output HTTP 回應串流
	 * @param event 待編碼的事件物件
	 * @throws IOException JSON 編碼或串流寫入失敗
	 */
	private void write(OutputStream output, Map<String, Object> event) throws IOException {
		// SSE 每筆資料以 data 欄位及空行結束。flush 讓事件能逐筆抵達瀏覽器。
		output.write(("data: " + json.writeValueAsString(event) + "\n\n").getBytes(StandardCharsets.UTF_8));
		output.flush();
	}

	/**
	 * AG-UI 單輪執行輸入。本例要求一則 user 訊息，省略操作時預設拆解任務。
	 *
	 * @param threadId 對話執行緒識別值
	 * @param runId 本次執行識別值
	 * @param protocolVersion 用戶端宣告的 AG-UI 協定版本
	 * @param messages 唯一一則使用者訊息
	 * @param forwardedProps 用戶端可指定使用選定的模型拆解任務，或獨立查詢天氣
	 */
	@Schema(example = """
			{"threadId":"swagger-demo","runId":"run-1","protocolVersion":"1.0","messages":[{"id":"message-1","role":"user","content":"準備週會簡報"}]}
			""")
	public record AgentRequest(
			@NotBlank @Size(max = 100) String threadId,
			@NotBlank @Size(max = 100) String runId,
			@NotBlank @Pattern(regexp = "1\\.0", message = "protocolVersion must be 1.0") String protocolVersion,
			@NotNull @Size(min = 1, max = 1) List<@NotNull @Valid Message> messages,
			@Valid ForwardedProps forwardedProps) {
		/**
		 * 取出唯一訊息的內容作為此輪輸入。
		 *
		 * @return 使用者提供的任務文字或城市名稱
		 */
		public String prompt() {
			return messages.getFirst().content();
		}

		/**
		 * 判斷本次請求是否要查詢天氣。省略操作時拆解任務。
		 *
		 * @return 僅在用戶端指定 {@code weather} 時回傳 {@code true}
		 */
		boolean weatherRequest() {
			return forwardedProps != null && "weather".equals(forwardedProps.mode());
		}
	}

	/**
	 * AG-UI 訊息欄位。建立時去除內容前後空白。
	 *
	 * @param id 訊息識別值
	 * @param role 此範例限定為 user
	 * @param content 去除前後空白後最多 2,000 個 UTF-16 單元的任務或城市名稱
	 */
	public record Message(
			@NotBlank @Size(max = 100) String id,
			@NotBlank @Pattern(regexp = "user") String role,
			@NotBlank @Size(max = 2_000) String content) {
		/**
		 * 去除訊息內容前後空白，讓後續任務處理使用一致文字。
		 *
		 * @param id 訊息識別值
		 * @param role 訊息角色
		 * @param content 原始訊息文字
		 */
		public Message {
			if (content != null) content = content.strip();
		}
	}

	/**
	 * 只公開模型選單與預設 Ollama 位址。
	 *
	 * @param mock 是否使用模擬回覆
	 * @param ollamaUrl 頁面預填的位址，模擬模式下省略
	 * @param models 依供應商分組的範例 ID，模擬模式下為空
	 */
	record ModelMenu(boolean mock, String ollamaUrl, Map<String, List<String>> models) { }

	private record Selection(String provider, String model, String ollamaUrl) { }

	/**
	 * 本例使用 AG-UI 的 forwardedProps 傳遞當次任務選項。
	 *
	 * @param mode 拆解任務或查詢天氣，省略時拆解任務
	 * @param provider 單一供應商，省略時使用本機 Ollama
	 * @param model 雲端模型 ID 或 Ollama 模型名稱
	 * @param ollamaUrl 僅限 Ollama 的完整服務位址
	 * @param weatherSurfaceReady 目前頁面已有成功天氣 surface 時設為 true
	 */
	public record ForwardedProps(
			@Schema(description = "拆解任務或查詢天氣", allowableValues = {"task", "weather"}, defaultValue = "task")
			@Pattern(regexp = "task|weather") String mode,
			@Schema(allowableValues = {"ollama", "anthropic", "openai", "google-genai"})
			@Pattern(regexp = "ollama|anthropic|openai|google-genai") String provider,
			@Pattern(regexp = "[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,199}") String model,
			@Size(max = 256) String ollamaUrl,
			Boolean weatherSurfaceReady) { }
}
