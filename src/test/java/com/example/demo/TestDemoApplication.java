package com.example.demo;

import org.springframework.boot.SpringApplication;

/** 開發期替代入口：啟動應用程式時一併匯入 Testcontainers 設定。 */
public class TestDemoApplication {

	public static void main(String[] args) {
		SpringApplication.from(DemoApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
