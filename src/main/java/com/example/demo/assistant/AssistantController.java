package com.example.demo.assistant;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import reactor.adapter.JdkFlowAdapter;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 接收單輪助理請求，並把結果轉成 AG-UI SSE 事件與 A2UI 畫面描述。
 * 請求先通過驗證，串流再依序送出 {@code RUN_STARTED}、文字片段 {@code TEXT_MESSAGE_CONTENT}、
 * 畫面描述 {@code ACTIVITY_SNAPSHOT}，最後以 {@code RUN_FINISHED} 收尾。{@code threadId} 表示對話延續識別值，與 Java 執行緒無關。
 * 天氣模式只送畫面描述，建議要等使用者點擊才會存成 Todo。驗證失敗會在 SSE 回應開始前回傳 HTTP 400，串流開始後若連線仍可寫入則以 {@code RUN_ERROR} 通知錯誤，因為 HTTP 狀態碼已不能變更。
 */
@RestController
public class AssistantController {

	private static final Logger log = LoggerFactory.getLogger(AssistantController.class);

	private static final String BASIC_CATALOG = "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json";
	private static final String TODO_CATALOG = "urn:dayfold:todo:v1";
	private static final List<String> SAMPLE_STEPS = List.of(
			"整理本週完成事項與數據",
			"確認下週目標和需要討論的問題",
			"製作簡報並檢查時間與附件");
	private static final int MAX_OUTPUT = 600;

	private final ObjectMapper json;
	private final ObjectProvider<ChatClient.Builder> chatClients;
	private final WeatherService weather;

	/**
	 * 注入 JSON 編碼器、延遲取得的模型用戶端，以及天氣查詢服務。
	 *
	 * @param json 用來將事件物件編碼成 JSON
	 * @param chatClients 模型設定。sample 與 weather 模式不需要建立模型
	 * @param weather 取得目前天氣的服務
	 */
	public AssistantController(ObjectMapper json, ObjectProvider<ChatClient.Builder> chatClients,
			WeatherService weather) {
		this.json = json;
		this.chatClients = chatClients;
		this.weather = weather;
	}

	/**
	 * 驗證並排程一次串流回應。天氣城市會在開始串流前先檢查。
	 *
	 * @param input 經 Bean Validation 驗證的 AG-UI 請求
	 * @return 使用 SSE 傳送事件的 HTTP 200 回應
	 * @throws ResponseStatusException 城市不在支援清單時回傳 HTTP 400
	 */
	@PostMapping(path = "/api/agent", consumes = MediaType.APPLICATION_JSON_VALUE,
			produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	@Operation(summary = "執行 AG-UI 助理（預設使用內建範例）", tags = "AG-UI 助理")
	@ApiResponse(responseCode = "200", description = "以 SSE 傳送 AG-UI 事件。成功時以 RUN_FINISHED 結束，串流期間發生錯誤時以 RUN_ERROR 結束。",
			content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE,
					schema = @Schema(type = "string", description = "SSE data 事件串流")))
	@ApiResponse(responseCode = "400", description = "請求內容未通過驗證",
			content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
					schema = @Schema(implementation = ProblemDetail.class)))
	public ResponseEntity<StreamingResponseBody> run(@Valid @RequestBody AgentRequest input) {
		String mode = input.mode();
		String prompt = input.prompt();
		if (mode.equals("weather") && !WeatherService.supportsCity(prompt)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "City must be 臺北、臺中或高雄");
		}
		return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
				.body(output -> stream(output, input));
	}

	/**
	 * 依序輸出本次執行事件，並把串流錯誤轉成安全的 RUN_ERROR 訊息。
	 *
	 * @param output HTTP 回應的串流本文
	 * @param request 已驗證的單輪請求
	 * @throws IOException 用戶端中斷或回應串流無法寫入
	 */
	private void stream(OutputStream output, AgentRequest request) throws IOException {
		// Spring MVC 非同步回應在本專案設定下使用虛擬執行緒，RUN_FINISHED 會回報實際執行旗標。
		log.info("助理開始執行 RUN_STARTED，模式={}", request.mode());
		write(output, Map.of("type", "RUN_STARTED", "threadId", request.threadId(),
				"runId", request.runId(), "protocolVersion", "1.0"));
		try {
			if (request.mode().equals("weather")) {
				write(output, activity(weatherOperations(weather.current(request.prompt()))));
			} else {
				streamTasks(output, request);
			}
			write(output, Map.of("type", "RUN_FINISHED", "threadId", request.threadId(),
				"runId", request.runId(), "result", Map.of("mode", request.mode(),
						"virtualThread", Thread.currentThread().isVirtual())));
			log.info("助理執行完成 RUN_FINISHED，模式={}，使用虛擬執行緒={}", request.mode(), Thread.currentThread().isVirtual());
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			log.warn("助理執行中斷，模式={}，事件=RUN_ERROR，原因類型={}", request.mode(), interrupted.getClass().getSimpleName());
			write(output, Map.of("type", "RUN_ERROR", "message", "執行已中斷"));
		} catch (IOException disconnected) {
			log.warn("助理串流寫入中斷，模式={}，事件=輸出串流，原因類型={}", request.mode(), disconnected.getClass().getSimpleName());
			throw disconnected;
		} catch (Exception failure) {
			log.warn("助理執行失敗，模式={}，事件=RUN_ERROR，原因類型={}", request.mode(), failure.getClass().getSimpleName());
			write(output, Map.of("type", "RUN_ERROR", "message", "無法完成這次請求"));
		}
	}

	private void streamTasks(OutputStream output, AgentRequest request) throws IOException, InterruptedException {
		// 先送出文字事件。內容完成並解析出可用步驟後，才提交可點選的畫面描述。
		String messageId = UUID.randomUUID().toString();
		write(output, Map.of("type", "TEXT_MESSAGE_START", "messageId", messageId, "role", "assistant"));
		Flux<String> deltas = request.mode().equals("sample")
				? Flux.fromIterable(SAMPLE_STEPS).map(step -> step + "\n")
				: taskDeltas(request.prompt());
		StringBuilder text = new StringBuilder();
		// Flux 先轉成 JDK Flow，再由 Source 把文字交給 MVC 迴圈。receiveNext 等待下一筆，關閉 Source 會釋放上游訂閱。
		try (Source<String> source = FlowSourceAdapter.toSource(
				JdkFlowAdapter.publisherToFlowPublisher(deltas), 1)) {
			while (source.receiveNext()) {
				String delta = source.next();
				if (delta.isEmpty()) continue;
				int remaining = MAX_OUTPUT - text.length();
				if (remaining <= 0) break;
				if (delta.length() > remaining) break;
				text.append(delta);
				write(output, Map.of("type", "TEXT_MESSAGE_CONTENT", "messageId", messageId, "delta", delta));
				if (text.length() >= MAX_OUTPUT) break;
			}
		}
		List<String> steps = parseSteps(text.toString());
		if (steps.isEmpty()) throw new IllegalStateException("沒有可用的建議步驟");
		write(output, Map.of("type", "TEXT_MESSAGE_END", "messageId", messageId));
		log.debug("已建立 {} 項建議", steps.size());
		write(output, activity(taskOperations(steps)));
	}

	/**
	 * 建立 sample 或 Ollama 任務文字串流。Ollama builder 只在此模式需要時取得。
	 *
	 * @param task 已驗證的任務內容
	 * @return 依序產生文字片段的 Reactor Flux
	 */
	private Flux<String> taskDeltas(String task) {
		// Provider 延遲到 ollama 模式才取得，讓其他模式不依賴模型服務啟動。
		ChatClient.Builder builder = chatClients.getIfAvailable();
		if (builder == null) throw new IllegalStateException("Ollama 尚未設定");
		// 30 秒是相鄰文字片段的閒置上限，讓無回應的模型串流能及時失敗。
		return builder.build().prompt()
				.system("請以繁體中文列出三個具體行動，每行一項，約 15 字。只回覆清單。\n"
						+ "範例：\n1. 整理會議重點\n2. 確認負責人與期限\n3. 寄出會議紀錄")
				.user(task).stream().content().timeout(Duration.ofSeconds(30));
	}

	/**
	 * 將文字片段合併後整理成最多三項可顯示建議。
	 *
	 * @param output 已受總長度限制的文字
	 * @return 去除清單符號且符合長度限制的步驟
	 */
	private static List<String> parseSteps(String output) {
		// 最多取三行，每行限制 200 字元。串流總量另由 MAX_OUTPUT 限制為 600 字元。
		return output.lines().map(String::strip)
				.map(line -> line.replaceFirst("^(?:[-*•]\\s*|\\d+[.)、]\\s*)", ""))
				.filter(line -> !line.isBlank())
				.filter(line -> line.length() <= 200)
				.limit(3).toList();
	}

	private List<Map<String, Object>> taskOperations(List<String> steps) {
		List<Map<String, Object>> components = new ArrayList<>();
		List<String> children = new ArrayList<>();
		for (int i = 0; i < steps.size(); i++) {
			String id = "step" + (i + 1);
			children.add(id);
			components.add(Map.of("id", id, "component", "SuggestionStep",
					"@catalogId", TODO_CATALOG, "title", steps.get(i)));
		}
		return surfaceOperations(children, components);
	}

	private List<Map<String, Object>> weatherOperations(WeatherService.Current current) {
		List<Map<String, Object>> components = new ArrayList<>();
		List<String> children = new ArrayList<>();
		List<String> facts = List.of(current.city() + "天氣", current.condition(),
				"氣溫 " + current.temperature() + " °C", "濕度 " + current.humidity() + "%",
				"風速 " + current.windSpeed() + " km/h", "資料時間 " + current.time(), "資料來源 Open-Meteo");
		for (int i = 0; i < facts.size(); i++) {
			String id = "weather" + i;
			children.add(id);
			components.add(Map.of("id", id, "component", "Text", "text", facts.get(i)));
		}
		return surfaceOperations(children, components);
	}

	/**
	 * 建立 A2UI surface 並更新元件樹。children 列出 root 要依序呈現的元件 ID，讓 renderer 能找到各子元件。
	 *
	 * @param children 根元件依序呈現的子元件 ID
	 * @param components 要送到 renderer 的元件描述
	 * @return 依序包含 createSurface 與 updateComponents 的操作
	 */
	private static List<Map<String, Object>> surfaceOperations(List<String> children,
			List<Map<String, Object>> components) {
		components.addFirst(Map.of("id", "root", "component", "Column", "children", children));
		return List.of(createSurface(), Map.of("version", "1.0", "updateComponents",
				Map.of("surfaceId", "assistant", "components", components)));
	}

	private static Map<String, Object> createSurface() {
		return Map.of("version", "1.0", "createSurface", Map.of("surfaceId", "assistant", "catalogId", BASIC_CATALOG));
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
	 * AG-UI 單輪執行輸入。本例要求一則 user 訊息，並支援可選的轉送模式。
	 *
	 * @param threadId 對話執行緒識別值
	 * @param runId 本次執行識別值
	 * @param protocolVersion 用戶端宣告的 AG-UI 協定版本
	 * @param messages 唯一一則使用者訊息
	 * @param forwardedProps 用戶端轉送的可選模式設定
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
		 * @return 使用者提供的任務文字
		 */
		public String prompt() {
			return messages.getFirst().content();
		}

		/**
		 * 將未指定模式設定為固定範例模式。
		 *
		 * @return sample、ollama 或 weather
		 */
		public String mode() {
			return forwardedProps == null || forwardedProps.mode() == null || forwardedProps.mode().isEmpty()
					? "sample" : forwardedProps.mode();
		}
	}

	/**
	 * AG-UI 訊息欄位。建立時去除內容前後空白。
	 *
	 * @param id 訊息識別值
	 * @param role 此範例限定為 user
	 * @param content 使用者訊息文字
	 */
	public record Message(
			@NotBlank @Size(max = 100) String id,
			@NotBlank @Pattern(regexp = "user") String role,
			@NotBlank @Size(max = 200) String content) {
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
	 * AG-UI forwardedProps 中本範例使用的執行模式。
	 *
	 * @param mode 可選的 sample、ollama 或 weather
	 */
	public record ForwardedProps(@Pattern(regexp = "|sample|ollama|weather") String mode) { }
}
