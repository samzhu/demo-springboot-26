package com.example.demo;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisConnectionFactory;

/** 驗證 Spring context 能載入，並確認測試連到 Testcontainers 啟動的真實 Redis。 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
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
