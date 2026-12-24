package com.example.demo.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentLinkedQueue;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

/** 在隨機本機連接埠驗證 Spring AI 送出的 HTTP 請求，不啟動 Spring 上下文或 Ollama。 */
class ChatModelFactoryTests {

	@Test
	void listsTagsWithoutPullingOrRunningAModel() throws Exception {
		var requests = new ConcurrentLinkedQueue<String>();
		var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			try (exchange) {
				requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
				byte[] body = """
						{"models":[{"name":"local:latest"},{"name":"custom:3b"}]}
						""".getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().set("Content-Type", "application/json");
				exchange.sendResponseHeaders(200, body.length);
				exchange.getResponseBody().write(body);
			}
		});
		server.start();
		var factory = new ChatModelFactory(mock(OllamaSettings.class));
		try {
			String url = "http://127.0.0.1:" + server.getAddress().getPort();
			assertThat(factory.installedModels(url)).containsExactly("custom:3b", "local:latest");
			assertThat(requests).containsExactly("GET /api/tags");
		} finally {
			factory.close();
			server.stop(0);
		}
	}
}
