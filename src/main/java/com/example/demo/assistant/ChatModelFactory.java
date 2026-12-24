package com.example.demo.assistant;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.anthropic.models.messages.Model;
import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import jakarta.annotation.PreDestroy;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.http.okhttp.SpringAiOpenAiHttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.client.reactive.JdkClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * 每次任務只建立選定的模型。雲端金鑰僅交給本次使用的 SDK，不放入共用欄位或 Spring 設定。
 */
@Component
@EnableConfigurationProperties(OllamaSettings.class)
public class ChatModelFactory {

	/** 選單只列出支援文字聊天的範例 ID。帳號能否使用，仍由各供應商決定。 */
	static final Map<String, List<String>> CLOUD_MODELS = Map.of(
			"openai", List.of(com.openai.models.ChatModel.GPT_5_4_MINI.asString(),
					com.openai.models.ChatModel.GPT_5_4.asString()),
			"anthropic", List.of(Model.CLAUDE_HAIKU_5_5.asString(), Model.CLAUDE_SONNET_5_5.asString(),
					Model.CLAUDE_OPUS_5_5.asString()),
			"google-genai", List.of(GoogleGenAiChatModel.ChatModel.GEMINI_3_5_FLASH_LITE.getValue(),
					GoogleGenAiChatModel.ChatModel.GEMINI_3_6_FLASH.getValue()));

	private final OllamaSettings settings;
	// 查詢清單與推論共用不跟隨重新導向的 HTTP 連線，避免被轉送到未核准的位址。
	private final HttpClient localHttp = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
			.followRedirects(HttpClient.Redirect.NEVER).build();

	/**
	 * 保留共用的本機推論設定，等任務送達再建立模型。
	 *
	 * @param settings 從設定檔與環境變數綁定的 Ollama 選項
	 */
	ChatModelFactory(OllamaSettings settings) {
		this.settings = settings;
	}

	/**
	 * 只在使用者要求時讀取已安裝的模型，不下載模型或啟動推論。
	 *
	 * @param url 已通過後端檢查的 Ollama 服務位址
	 * @return 依名稱排序的模型清單，保留原始標籤
	 */
	public List<String> installedModels(String url) {
		return ollama(url).listModels().models().stream().map(OllamaApi.Model::name).sorted().toList();
	}

	private OllamaApi ollama(String url) {
		var factory = new JdkClientHttpRequestFactory(localHttp);
		factory.setReadTimeout(Duration.ofSeconds(5));
		return OllamaApi.builder().baseUrl(url)
				.restClientBuilder(RestClient.builder().requestFactory(factory))
				.webClientBuilder(WebClient.builder().clientConnector(new JdkClientHttpConnector(localHttp)))
				.build();
	}

	/**
	 * 將經驗證的選擇轉成 Spring AI 模型。雲端服務的目的地由後端固定。
	 *
	 * @param provider 供應商識別值
	 * @param model 本次使用的模型 ID
	 * @param ollamaUrl 僅 Ollama 需要的連線位址
	 * @param apiKey 僅雲端供應商需要的單次金鑰
	 * @return 串流結束或中斷時必須關閉的模型連線
	 */
	public Session open(String provider, String model, String ollamaUrl, String apiKey) {
		return switch (provider) {
			case "ollama" -> new Session(OllamaChatModel.builder().ollamaApi(ollama(ollamaUrl))
					.options(settings.chat().options(model)).build(), () -> {});
			case "openai" -> {
				// 將同步與串流用戶端連到同一個傳輸層，結束時一併釋放。
				var client = new OpenAIClientImpl(ClientOptions.builder().apiKey(apiKey)
						.baseUrl("https://api.openai.com/v1").maxRetries(0)
						.httpClient(SpringAiOpenAiHttpClient.builder().build()).build());
				yield new Session(OpenAiChatModel.builder().openAiClient(client).openAiClientAsync(client.async())
						.options(OpenAiChatOptions.builder().model(model).build()).build(), client::close);
			}
			case "anthropic" -> {
				var chat = AnthropicChatModel.builder().options(AnthropicChatOptions.builder()
						.baseUrl("https://api.anthropic.com").apiKey(apiKey).model(model).maxRetries(0).build()).build();
				yield new Session(chat, () -> {
					chat.getAnthropicClient().close();
					chat.getAnthropicClientAsync().close();
				});
			}
			case "google-genai" -> {
				var client = Client.builder().apiKey(apiKey).enterprise(false)
						.httpOptions(HttpOptions.builder().baseUrl("https://generativelanguage.googleapis.com").build()).build();
				yield new Session(GoogleGenAiChatModel.builder().genAiClient(client)
						.options(GoogleGenAiChatOptions.builder().model(model).build()).build(), client::close);
			}
			default -> throw new IllegalArgumentException("不支援的模型供應商");
		};
	}

	/**
	 * 讓 MVC 的串流讀取迴圈以 try-with-resources 管理單次模型連線。
	 *
	 * @param model 交給共用 ChatClient 呼叫流程的模型
	 * @param release 釋放本次任務建立的 SDK 資源
	 */
	public record Session(ChatModel model, Runnable release) implements AutoCloseable {
		@Override
		public void close() {
			release.run();
		}
	}

	/** 等到 Spring 關閉應用程式時才釋放共用的 Ollama HTTP 連線。 */
	@PreDestroy
	void close() {
		localHttp.close();
	}
}
