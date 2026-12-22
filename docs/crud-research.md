# Todo CRUD 的技術選擇

2026-12-22 查核。這份筆記說明哪些版本差異會影響[範例](../README.md)，以及程式如何處理這些差異。

## 專案解析版與最新穩定版

版本來自 [Gradle 建置設定](../build.gradle)、[Wrapper](../gradle/wrapper/gradle-wrapper.properties) 和以下指令。下表排除預覽版。官方版本頁與 Maven Central 中繼資料會隨新版本更新。

```sh
./gradlew --no-daemon dependencies --configuration runtimeClasspath
./gradlew --no-daemon dependencies --configuration testRuntimeClasspath
```

| 技術 | 專案使用 | 查核日最新穩定版 | 官方依據 |
| --- | --- | --- | --- |
| Java | 25，驗收用 25.0.1 | Oracle JDK 25 系列為 25.0.5.1，最新功能版為 27.0.1.1 | [Java SE 版本表](https://www.oracle.com/java/technologies/java-se-glance.html)、[Java 25 record 範例](https://docs.oracle.com/en/java/javase/25/language/records.html) |
| Gradle | 9.9.4 | 9.9.4 | [發行說明](https://docs.gradle.org/9.9.4/release-notes.html)、[Java 相容表](https://docs.gradle.org/current/userguide/compatibility.html) |
| Spring Boot 與 Boot Test | 4.2.1 | 4.2.1 | [Spring 專案版本](https://spring.io/projects/)、[發行紀錄](https://github.com/spring-projects/spring-boot/releases) |
| Spring Framework 與 MVC | 7.1.1 | 7.1.1 | [發行紀錄](https://github.com/spring-projects/spring-framework/releases)、[7.1 行為變更](https://github.com/spring-projects/spring-framework/wiki/Spring-Framework-7.1-Release-Notes) |
| Spring Data JDBC | 4.2.1 | 4.2.1 | [JDBC 參考文件](https://docs.spring.io/spring-data/relational/reference/jdbc/)、[發行紀錄](https://github.com/spring-projects/spring-data-relational/releases) |
| Jakarta Validation API | 3.1.1 | 3.1.1 | [規格](https://jakarta.ee/specifications/bean-validation/3.1/)、[發行版本](https://repo.maven.apache.org/maven2/jakarta/validation/jakarta.validation-api/maven-metadata.xml) |
| Hibernate Validator | 9.1.6.Final | 9.2.0.Final | [實作版本表](https://hibernate.org/validator/documentation/) |
| PostgreSQL | `postgres:latest`，驗收時為 19.0 | 19.0 | [支援版本](https://www.postgresql.org/support/versioning/)、[19.0 發行說明](https://www.postgresql.org/docs/release/19.0/) |
| pgJDBC | 42.7.15 | 42.7.15 | [驅動程式版本](https://jdbc.postgresql.org/download/) |
| Jackson Databind | 3.1.9 | 3.3.1 | [發行版本](https://repo.maven.apache.org/maven2/tools/jackson/core/jackson-databind/maven-metadata.xml)、[3.2 缺值處理變更](https://github.com/FasterXML/jackson/wiki/Jackson-Release-3.2) |
| springdoc-openapi | 3.2.1，含 Swagger UI 5.35.1 | 3.3.0 | [發行紀錄](https://github.com/springdoc/springdoc-openapi/releases)、[官方 MVC 範例](https://springdoc.org/getting-started.html) |
| JUnit Jupiter 與 Platform | 6.1.3 | 6.1.3 | [JUnit 6 發行說明](https://docs.junit.org/6.1.3/release-notes.html) |
| AssertJ Core | 3.27.7 | 3.27.7 | [發行紀錄](https://github.com/assertj/assertj/releases) |
| JsonPath | 3.0.0 | 3.0.0 | [發行紀錄](https://github.com/json-path/JsonPath/releases) |
| Testcontainers | 2.0.5 | 2.0.5 | [Java 發行紀錄](https://github.com/testcontainers/testcontainers-java/releases)、[Java 文件](https://java.testcontainers.org/) |

沿用 Java 25 toolchain 與 Wrapper。Boot 管理的 Jackson 和 Hibernate Validator 已提供所需功能。springdoc 3.2.1 能產生這五個操作的文件。這次保留現有版本，避免為單一功能改動整個專案的依賴。

## Spring MVC 如何處理輸入和錯誤

[Boot 4 遷移指南](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide)將自動設定和測試支援分成較小的模組。專案已有 `spring-boot-starter-webmvc` 和 `spring-boot-starter-webmvc-test`。舊的 `spring-boot-starter-web` 已棄用。Jackson 3 的 databind 套件改用 `tools.jackson.databind`。

[TodoInput](../src/main/java/com/example/demo/todo/TodoInput.java) 只接收可寫欄位。POST 和 PUT 共用這個 record。[MVC 的 `@Valid`](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-validation.html) 會檢查 `@RequestBody`。標題以 `@NotBlank` 排除 null、空字串和全空白，再以 `@Size(min = 1, max = 200)` 限制 Java 字串長度。明確設定最小值也讓 springdoc 如實產生 `minLength: 1`。最大值依 UTF-16 單元計算，部分 emoji 會占兩個單元。

Jackson 3.2 才調整了缺少 primitive 建構參數的處理方式，見[發行說明中的 #5734](https://github.com/FasterXML/jackson/wiki/Jackson-Release-3.2)。本專案使用 3.1.9。輸入採用 `Boolean`，在 record 的精簡建構式內使用 `Boolean.TRUE.equals(completed)`，明確讓省略值和 null 都成為 false。

啟用 `spring.mvc.problemdetails.enabled`，讓 [Spring MVC 內建的錯誤處理](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html)回應驗證失敗和 JSON 解析錯誤。Controller 將查無資料轉成 `ResponseStatusException`。兩者都回傳 `application/problem+json`。[Spring Framework 7.1](https://github.com/spring-projects/spring-framework/wiki/Spring-Framework-7.1-Release-Notes) 不再自動把路徑填入 `instance`。[RFC 9457 §3.1.1](https://www.rfc-editor.org/rfc/rfc9457.html#section-3.1.1) 規定省略 `type` 時視為 `about:blank`。測試核對 HTTP 狀態、媒體類型和回應中的 `status`、`title`、`detail`。

## PostgreSQL 如何決定寫入結果

[建表腳本](../src/main/resources/schema.sql)使用 [identity 主鍵](https://www.postgresql.org/docs/19/ddl-identity-columns.html)。Boot 預設只替嵌入式記憶體資料庫執行腳本，因此設定 [`spring.sql.init.mode=always`](https://docs.spring.io/spring-boot/how-to/data-initialization.html)。`CREATE TABLE IF NOT EXISTS` 可重複執行，既有表格的欄位變更仍須另行遷移。

[TodoRepository](../src/main/java/com/example/demo/todo/TodoRepository.java) 繼承 `ListCrudRepository`。新增時傳入空的 `@Id Long`，使用 [`save` 回傳的實體](https://docs.spring.io/spring-data/relational/reference/jdbc/entity-persistence.html)取得資料庫產生的 ID。一般 CRUD 已有[預設交易](https://docs.spring.io/spring-data/relational/reference/jdbc/transactions.html)。[TodoService](../src/main/java/com/example/demo/todo/TodoService.java) 以 `@Transactional` 界定兩種自訂寫入。

- PUT 使用 PostgreSQL [`UPDATE … RETURNING`](https://www.postgresql.org/docs/current/sql-update.html) 直接傳回更新後的資料。查詢會產生結果集，由 `@Query` 映射成 `Optional<Todo>`。沒有符合的列就回傳空結果。這個寫法依賴 PostgreSQL 的 SQL 語法。
- DELETE 使用 [`@Modifying`](https://docs.spring.io/spring-data/relational/reference/jdbc/query-methods.html) 回報是否刪到資料。一般的 [`deleteById`](https://docs.spring.io/spring-data/commons/docs/current/api/org/springframework/data/repository/CrudRepository.html) 會忽略不存在的 ID。直接使用刪除結果能區分 204 與 404，也避免先查再刪。直接修改查詢不觸發實體回呼。

## 用真實 HTTP 驗證

[TodoApiTests](../src/test/java/com/example/demo/TodoApiTests.java) 使用 [`@SpringBootTest(webEnvironment = RANDOM_PORT)`](https://docs.spring.io/spring-boot/reference/testing/spring-boot-applications.html)。Boot 4 的 [`@AutoConfigureRestTestClient`](https://docs.spring.io/spring-boot/4.2/api/java/org/springframework/boot/resttestclient/autoconfigure/AutoConfigureRestTestClient.html) 位於 `org.springframework.boot.resttestclient.autoconfigure`，注入的 `RestTestClient` 位於 `org.springframework.test.web.servlet.client`。

既有 [TestcontainersConfiguration](../src/test/java/com/example/demo/TestcontainersConfiguration.java) 用 [`@ServiceConnection`](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html) 提供容器連線。HTTP 伺服器和測試用戶端分屬不同交易，測試方法回滾無法撤銷伺服器寫入。每個案例都從空的測試資料表開始，並使用實際產生的 ID。

## 執行設定的來源

[設定檔](../README.md#設定與可選模式)分成 Boot 的 YAML profile 與 Spring Framework 的 `spring.properties`。共用 YAML 預設 profiles 是 `dev,local`，Gradle test task 則使用 `test,local`。`dev` 可選匯入外部 secrets 檔，`local` 開啟開發期 Compose 和 PostgreSQL SQL 初始化。完整檔案設定、環境變數、命令列和優先序以 [Spring Boot 外部化設定文件](https://docs.spring.io/spring-boot/reference/features/external-config.html)為準。開發期 Compose 服務的生命週期見[開發期服務文件](https://docs.spring.io/spring-boot/reference/features/dev-services.html)。

`src/main/resources/spring.properties` 裡的 `spring.http.response.flush.enabled=true` 是 Spring Framework 屬性。Spring MVC 的 `StreamingResponseBody` 每寫一個 SSE event 都呼叫 `OutputStream.flush()`。此設定讓 Servlet response wrapper 將 flush 傳到底層回應，支援逐筆交付。Framework 屬性來源與載入方式見 [Spring Framework `spring.properties` 附錄](https://docs.spring.io/spring-framework/reference/appendix.html#spring-properties)。


## 用 Spring Boot 產生可交付 image

這個範例以 Spring Boot Gradle Plugin 的 [`bootBuildImage`](https://docs.spring.io/spring-boot/gradle-plugin/packaging-oci-image.html) task 建立 OCI image。它把應用程式交給 Cloud Native Buildpacks builder 打包，直接將 image 寫入 Docker daemon。建置端要有 Docker Engine API 相容的 daemon，能拉取 buildpacks builder/runtime image。不需要撰寫或維護 Dockerfile，也不需要另裝 `pack`。Gradle task 預設只建本機 image，未指定 publish 時不推送 registry。

本專案將 Gradle task 的 image 名稱固定為 `demo-springboot-26:0.0.1-SNAPSHOT`，Compose app service 用相同 tag 並指定 `pull_policy: never`。因此建置和 `docker compose up` 必須使用同一個 Docker context。根目錄 Compose 的 `app` profile 包含 app，`ai` profile 只控制 Ollama。PostgreSQL 和 Redis 不在 profile 內。Spring Boot `bootJar` 不包含 `developmentOnly` 的開發期 Compose 整合，所以容器內 app 由 Compose 注入 `postgres:5432` 和 `redis:6379`，Compose 也等 PostgreSQL healthcheck 通過後才啟動 app。

image 包含應用程式與 JRE，不包含 PostgreSQL、Redis 或 Ollama。這次以 Docker daemon 原生平台建置，跨架構環境請在目標平台上重建。

根目錄 Compose 沒有設定具名 PostgreSQL volume。PostgreSQL image 宣告匿名資料 volume，`docker compose down` 通常保留匿名 volume，但下次建立容器時不會自動掛回前一個 volume。這個 demo 不是資料備份方案，需要保存資料時先匯出資料或配置具名 volume。`ai` profile 需額外拉取 Ollama image 與模型。一般 app 和完整自動化測試都不需要啟動 Ollama。Compose profile 生命週期見 [Docker 官方文件](https://docs.docker.com/compose/how-tos/profiles/)，image 移轉命令見 [`docker image save`](https://docs.docker.com/reference/cli/docker/image/save/) 和 [`docker image load`](https://docs.docker.com/reference/cli/docker/image/load/)。

## 測試中保留真資料服務並替換模型

Testcontainers 的測試設定啟動 PostgreSQL 和 Redis。`TodoApiTests` 透過真 HTTP server 和 PostgreSQL 驗證 CRUD 與持久化。Redis probe 對真 Redis 發送 PING 並確認 PONG。Spring AI 的 Ollama 自動設定需要模型端點，但測試不應為了驗證串流 framing 和事件轉換而下載模型或等待推論。

測試在 Spring context 使用 `@MockitoBean(enforceOverride = true) ChatModel`，明確要求替換既有 `ChatModel` bean。`getOptions()` 提供 `ChatOptions`，`stream(Prompt)` 回傳 mock `Flux<ChatResponse>`。生產程式仍建立及呼叫真實 Spring AI `ChatClient`，所以測試覆蓋從模型介面後方到 AG-UI/A2UI payload 的整合路徑。分段回應讓文字 delta 的切分和組合可以重現。error publisher 驗證部分輸出後的 `RUN_ERROR`。天氣服務另外 mock，避免 Open-Meteo 網路依賴。

Spring AI 2.1.1 上游 [`DefaultChatClientTests`](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L87-L91) 展示直接 Mockito 建立 `ChatModel` mock，[另一個測試](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L1480-L1496) stub `stream(Prompt)` 為 `Flux<ChatResponse>` 並驗證真 `ChatClient` 回應。Spring Framework [`@MockitoBean`](https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-mockitobean.html) 讓同一種 seam 能套用於 Spring Boot 整合測試。`@MockitoBean`、`Flux` 和 Mockito 已由目前測試依賴帶入，無需額外新增 Spring AI testing dependency。Spring Data Redis 文件說明 `RedisConnection.ping()` 的命令介面，另可參考 [Spring Boot Testcontainers service connections](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html)。
