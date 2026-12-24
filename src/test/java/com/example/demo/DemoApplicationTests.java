package com.example.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.demo.assistant.ChatModelFactory;
import com.example.demo.assistant.WeatherService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 驗證應用程式啟動與 Redis 連線。三個整合測試類別使用相同的 Web 與模擬服務設定，讓 Spring 重用上下文與容器。 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@MockitoBean(types = {ChatModelFactory.class, WeatherService.class}, enforceOverride = true)
class DemoApplicationTests {

	@Autowired
	RedisConnectionFactory redisConnections;

	/** 此測試只確認應用程式啟動，不代表資料讀寫或模型推論已驗證。 */
	@Test
	void contextLoads() {
	}

	/** PING/PONG 往返可確認連線已到達 Redis，而不只是成功建立 Spring bean。 */
	@Test
	void redisRespondsToPing() {
		try (var connection = redisConnections.getConnection()) {
			assertThat(connection.ping()).isEqualTo("PONG");
		}
	}

}
