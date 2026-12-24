package com.example.demo.assistant;

import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.ollama.api.ThinkOption;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 手動建立模型時，沿用下載腳本與既有 YAML 的設定名稱。
 *
 * @param baseUrl 預填於頁面的本機 Ollama 位址
 * @param chat 預設模型及推論參數
 */
@ConfigurationProperties("spring.ai.ollama")
record OllamaSettings(String baseUrl, Chat chat) {

	/**
	 * 僅對 Ollama 套用本機推論設定。
	 *
	 * @param model 未指定模型時使用的名稱
	 * @param temperature 控制取樣隨機性的溫度
	 * @param numCtx 系統提示、任務和回覆共用的 token 容量
	 * @param numPredict 單次回覆可生成的 token 上限
	 * @param numThread Ollama 用於 CPU 推論的執行緒數
	 * @param think 是否啟用模型的思考模式，未設定時省略此參數
	 */
	record Chat(String model, Double temperature, Integer numCtx, Integer numPredict,
			Integer numThread, Boolean think) {

		/**
		 * 以本次選取的模型搭配共用推論參數，不改變下次的預設選項。
		 *
		 * @param modelId 使用者選擇或輸入的完整模型名稱
		 * @return 本次任務專用的 Ollama 選項
		 */
		OllamaChatOptions options(String modelId) {
			var options = OllamaChatOptions.builder().model(modelId).temperature(temperature)
					.numCtx(numCtx).numPredict(numPredict).numThread(numThread);
			if (think != null) options.thinkOption(new ThinkOption.ThinkBoolean(think));
			return options.build();
		}
	}
}
