package com.example.demo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Spring Boot 應用程式入口。此註解會啟用元件掃描與自動設定。 */
@SpringBootApplication
public class DemoApplication {

	/** 供 Spring 建立設定類別的實例。應用程式從 {@link #main(String[])} 啟動。 */
	public DemoApplication() {
	}

	/**
	 * 啟動 Spring 容器並交由 Boot 載入應用程式設定。
	 *
	 * @param args 命令列參數，供 Spring Boot 設定啟動行為
	 */
	public static void main(String[] args) {
		SpringApplication.run(DemoApplication.class, args);
	}

}
