package com.example.demo;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** 以 Testcontainers 提供測試依賴，讓 Spring 透過 ServiceConnection 自動接線。 */
@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

	/** 真正的 PostgreSQL 讓 JDBC 測試涵蓋資料庫行為，而非只驗證 mock。 */
	@Bean
	@ServiceConnection
	PostgreSQLContainer postgresContainer() {
		return new PostgreSQLContainer(DockerImageName.parse("postgres:latest"));
	}

	/** Redis 使用通用容器，明確以 redis 服務名稱提供連線設定。 */
	@Bean
	@ServiceConnection(name = "redis")
	GenericContainer<?> redisContainer() {
		return new GenericContainer<>(DockerImageName.parse("redis:latest")).withExposedPorts(6379);
	}

}
