# Todo CRUD 的技術選擇

2026-12-22 查核。這份筆記說明哪些版本差異會影響[範例](../README.md)，以及程式如何處理這些差異。

## 專案解析版與最新穩定版

版本來自 [Gradle 建置設定](../build.gradle)、[Wrapper](../gradle/wrapper/gradle-wrapper.properties) 和以下指令。下表排除預覽版。官方版本頁與 Maven Central 中繼資料會隨新版本更新。

### 檢視實際解析依賴

`runtimeClasspath` 用來查應用程式執行依賴，`testRuntimeClasspath` 用來查測試執行依賴。需要確認單一模組時，可用 [Gradle dependencyInsight](https://docs.gradle.org/current/userguide/viewing_debugging_dependencies.html) 查看版本選擇原因。2026-12-23 執行下方兩個指令後，確認 `spring-web` 在 `runtimeClasspath` 解析為 7.1.1，`spring-test` 在 `testRuntimeClasspath` 解析為 7.1.1。

```sh
./gradlew --no-daemon dependencyInsight --dependency org.springframework:spring-web --configuration runtimeClasspath
./gradlew --no-daemon dependencyInsight --dependency org.springframework:spring-test --configuration testRuntimeClasspath
```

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

沿用 Java 25 toolchain 與 Wrapper。Boot 管理的 Jackson 和 Hibernate Validator 已提供所需功能。springdoc 3.2.1 能產生這五個操作的文件。這次保留現有版本，避免為單一功能改動整個專案的依賴。這份版本表記錄 2026-12-22 的狀態，後續查核請更新查核日期與對應官方依據。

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

## 執行設定與開發啟動

2026-12-23 用 Gradle 9.9.4 的 `runtimeClasspath` 和 `dependencyInsight` 核對版本。專案解析的 [Spring Boot 4.2.1](https://github.com/spring-projects/spring-boot/releases/tag/v4.2.1) 與 [Spring AI 2.1.1](https://github.com/spring-projects/spring-ai/releases/tag/v2.1.1) 和查核當日的穩定版一致。本機使用 Docker Compose 5.5.0，官方當日已發布 [5.8.1](https://github.com/docker/compose/releases/tag/v5.8.1)。以下結果以本機版本為準。

`application.yaml` 沒有設定 `spring.profiles.default`。從專案根目錄用 [Gradle `bootRun --args`](https://docs.spring.io/spring-boot/gradle-plugin/running.html) 明確傳入 [Spring profiles](https://docs.spring.io/spring-boot/reference/features/profiles.html)。Gradle 的 `developmentOnly` 依賴提供 Spring Boot 的 Compose 整合。應用程式在主機 JVM 執行，PostgreSQL、Redis 由 Boot 偵測映射的連接埠。

| Spring profiles | Compose 啟動的服務 | 任務建議來源 |
| --- | --- | --- |
| `dev,local` | PostgreSQL、Redis、Ollama | 每次由使用者選擇 Ollama、Anthropic、OpenAI 或 Google GenAI 其中一家 |
| `dev,mock,local` | PostgreSQL、Redis | 依任務輸入套用模擬模板 |
| `test,local` | [測試設定](../config/application-test.yaml) 關閉 Compose，改由 Testcontainers 啟動 PostgreSQL、Redis | 測試透過 `@MockitoBean` 取代 `ChatModelFactory` |

Spring 與 Docker Compose 各自管理 profile。[compose.yaml](../compose.yaml) 只對 Ollama 設定 `profiles: [ollama]`。依 [Docker Compose profiles 規則](https://docs.docker.com/compose/how-tos/profiles/)，未指定 profile 的 PostgreSQL 和 Redis 預設啟用。[開發設定](../config/application-dev.yaml) 的第一段 YAML 用 [`spring.config.activate.on-profile`](https://docs.spring.io/spring-boot/reference/features/external-config.html#features.external-config.files.activation-properties) 配合 `"!mock"`，只在未啟用 `mock` 時設定 [`spring.docker.compose.profiles.active`](https://docs.spring.io/spring-boot/reference/features/dev-services.html) 為 `ollama`。`local` 保留給本機覆寫，專案沒有專屬的 `application-local.yaml`。

第二段 YAML 才匯入選用的 `config/application-secrets.properties`。[Spring Boot 的設定載入順序](https://docs.spring.io/spring-boot/reference/features/external-config.html)會讓後面的文件覆寫前面的同名設定。2026-12-23 使用 Spring Boot 4.2.1 的 [`ConfigDataEnvironmentPostProcessor.applyTo`](https://docs.spring.io/spring-boot/api/java/org/springframework/boot/context/config/ConfigDataEnvironmentPostProcessor.html) 與 Spring AI 2.1.1 實測，若把匯入放在第一段，本機設定的 `num-thread=4` 會被後面的 6 蓋掉。調整順序後，`dev,local` 預設為 6，加入本機覆寫檔後為 4，再設定 `SPRING_AI_OLLAMA_CHAT_NUMTHREAD=3` 則為 3。`test,local` 不會匯入開發用的覆寫檔。

2026-12-25 查核 [Spring AI 2.1.1 模型文件](https://docs.spring.io/spring-ai/reference/integrations/models/index.html)、[升級說明](https://docs.spring.io/spring-ai/reference/upgrading/index.html) 和實際解析結果。手動建立模型後，專案已移除 Spring AI 的模型 starter 和 Compose 整合，沒有需要停用的模型自動設定，因此刪除原本的 `application-mock.yaml`。Spring Boot 本身的 Compose 支援仍負責容器生命週期。

[Compose](../compose.yaml) 只將 Ollama 發布到主機的 `127.0.0.1`。`OLLAMA_PORT` 同時控制主機連接埠和 [application.yaml](../src/main/resources/application.yaml) 的預設 URL，預設為 11434。由 [OllamaSettings](../src/main/java/com/example/demo/assistant/OllamaSettings.java) 用 [`@ConfigurationProperties`](https://docs.spring.io/spring-boot/reference/features/external-config.html#features.external-config.typesafe-configuration-properties) 讀取 `spring.ai.ollama`。只需示範雲端時，`dev,local` 仍啟動 Ollama 容器，卻不需要任何本機模型。

[AssistantController](../src/main/java/com/example/demo/assistant/AssistantController.java) 用 [`Environment.matchesProfiles("mock")`](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/core/env/Environment.html#matchesProfiles(java.lang.String...)) 判斷是否模擬。[AG-UI 1.0 Run Input](https://docs.ag-ui.com/spec/1.0/basic/run-input) 允許由應用程式定義 `forwardedProps`。本例以 `mode` 選擇操作，使用模型時另傳 `provider`、`model` 和適用的 `ollamaUrl`。詳細契約與金鑰處理見[助理整合說明](assistant.md#每次任務選一家-ai-供應商)。

切換啟動設定前用 `Ctrl+C` 停止原本的 `bootRun`。Spring Boot 預設依 `start-and-stop` 管理自己啟動的服務。若啟動前服務已在執行，Boot 會沿用它們，結束時也會保留。已手動啟動的 Ollama 不會因為指定 `mock` 自動停止。詳見 [Spring Boot Docker Compose](https://docs.spring.io/spring-boot/how-to/docker-compose.html) 和[開發期服務](https://docs.spring.io/spring-boot/reference/features/dev-services.html)。

`dev` 和 `test` 都將 `spring.sql.init.mode` 設為 `always`。應用程式啟動時，Spring Boot 會透過資料來源對 PostgreSQL 執行 `classpath:schema.sql`，詳見[資料庫初始化文件](https://docs.spring.io/spring-boot/how-to/data-initialization.html)。本專案用 `CREATE TABLE IF NOT EXISTS`，不會遷移既有表格欄位。

## Ollama 模型與實際檢查

### 為什麼選 Gemma 3 4B T1

2026-12-23 查核。首頁需要把一段繁中任務拆成三項可執行的待辦，模型要能在開發用的 Linux 容器內執行。預設採用 [Twinkle AI 的 `TwinkleAI/gemma-3-4B-T1-it`](https://ollama.com/TwinkleAI/gemma-3-4B-T1-it)。這是社群以 Google Gemma 3 為基礎、針對台灣語境微調的版本。選擇依據是繁中用途、下載大小和下方的實機結果。其他候選只核對發布資料與 Ollama 清單，沒有在這台機器做品質排名。

[作者公布的評測](https://huggingface.co/twinkle-ai/gemma-3-4B-T1-it#evaluation)中，T1 的 TMMLU+ 為 47.44%，Google 原版 Gemma 3 4B IT 為 35.12%。這項選擇題評測不能預測量化版能否正確拆解任務。使用者仍需逐項確認後才寫入 Todo。

| 候選模型 | 約略下載量 | 中文與選用考量 |
| --- | ---: | --- |
| [Twinkle AI Gemma 3 4B T1](https://ollama.com/TwinkleAI/gemma-3-4B-T1-it/tags) | 2.9 GB | 明列台灣繁中，採 Gemma 授權。本次實測為 Q4_K_M，模型 ID `042f470757f8`。 |
| [Google Gemma 4 E4B](https://ollama.com/library/gemma4) | 6.6 GB | [Google 模型卡](https://gemma.ai/models/gemma-4/model-card/)列出多語能力與 Apache 2.0 授權。E4B 指有效參數量。預訓練語言數不能當成台灣繁中成績。 |
| [IBM Granite 4.2 3B](https://ollama.com/library/granite4.2:3b) | 2.2 GB | [IBM 的模型卡](https://huggingface.co/ibm-granite/granite-4.2-3b)列出 2026-08-25 發布，中文在測試語言內，採 Apache 2.0。適合想減少下載量時評估。 |
| [Qwen3.5 4B](https://ollama.com/library/qwen3.5) | 3.3 GB | [模型卡](https://huggingface.co/Qwen/Qwen3.5-4B)列出中文 [C-Eval](https://github.com/hkust-nlp/ceval) 成績，採 Apache 2.0。可依 [README](../README.md#啟動設定) 手動切換。 |
| Meta [Llama 3.2 3B](https://ollama.com/library/llama3.2:3b) 與 [Llama 4 Scout](https://ollama.com/library/llama4) | 2.0 / 67.4 GB | [3.2](https://github.com/meta-llama/llama-models/blob/main/models/llama3_2/MODEL_CARD.md) 和 [4](https://github.com/meta-llama/llama-models/blob/main/models/llama4/MODEL_CARD.md) 各採該版 Llama 社群授權，官方支援語言均未列中文。若要比較台灣微調版，可另看 [Formosa-1](https://huggingface.co/twinkle-ai/Llama-3.2-3B-F1-Instruct)。 |

下載量按查核時的 Ollama registry manifest 加總各層大小，例如 [T1](https://registry.ollama.ai/v2/twinkleai/gemma-3-4b-t1-it/manifests/latest) 與 [Qwen3.5 4B](https://registry.ollama.ai/v2/library/qwen3.5/manifests/4b)。量化、平台、標籤更新及已有快取都會影響實際傳輸量。這些模型的授權條件不同，請分別查閱模型卡。

[Qwen3.5 小型模型](https://github.com/QwenLM/Qwen3.8/commit/7e103aebdbff11c98cc1cd6a2a568988cfd38168) 於 2026-03-02 發布。Ollama 的 `0.8b`、`2b`、`4b`、`9b` 約為 1.3、2.7、3.3、6.6 GB，另有 `27b`、`35b`、`122b`。查核時 `qwen3.5:latest` 指向 9B，請明寫尺寸。[較新的 Qwen3.8](https://ollama.com/library/qwen3.8) 在 Ollama 列的是 27B。

### 為什麼限制開發用的 CPU 執行緒

本次環境為 Apple M1 Max、主機 64 GiB、OrbStack Linux arm64 可見 10 顆 CPU 和 29.4 GiB 記憶體。Ollama 0.40.25 的 [`ollama ps`](https://docs.ollama.com/faq) 顯示 `100% CPU`、`CONTEXT 8192`、`SIZE 3.3 GB`。這是模型載入時的觀察值，整個應用程式與資料服務還要額外空間。

初次用 Ollama 自動選擇的 10 條執行緒執行「安排台南旅行」，模型已輸出文字，MVC 到 120 秒仍未收到卡片。依 [llama.cpp 的效能排查建議](https://github.com/ggml-org/llama.cpp/blob/master/docs/development/token_generation_performance_tips.md) 對照較低的執行緒數。固定相同提示、`num_ctx=8192` 和 `temperature=0`，僅為比較速度將生成量限制為 10 tokens。以下是 [Ollama API 的 `eval_duration`](https://docs.ollama.com/api/usage)，排除模型載入與提示處理。

| CPU 執行緒數 | 2 | 4 | 6 | 8 | 自動選擇 10 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 生成 10 tokens 的秒數 | 0.570 | 0.383 | 0.284 | 0.262 | 33.810 |

這是單機短測。6 與 8 在這次測量很接近，取 6 讓其他開發服務有更多 CPU 可用。只在 [`dev` 且未啟用 `mock`](../config/application-dev.yaml) 設 [`spring.ai.ollama.chat.num-thread`](https://docs.spring.io/spring-ai/reference/integrations/models/ollama/chat.html)。其他機器請用同一題比較，必要時透過 [Spring Boot 環境變數](https://docs.spring.io/spring-boot/reference/features/external-config.html) `SPRING_AI_OLLAMA_CHAT_NUMTHREAD` 覆寫。這個數值控制 Ollama 推論，和 Spring MVC 的虛擬執行緒無關。

### 上下文與輸入限制

[Ollama 的 `num_ctx` 和 `num_predict`](https://docs.ollama.com/modelfile) 分別控制上下文與單次生成量。`ollama show` 顯示 T1 支援 131,072 tokens 的上下文。[較大的上下文會增加記憶體需求](https://docs.ollama.com/context-length)，這個單輪任務只配置 8,192。送入 2,000 個 UTF-16 單元的家庭旅遊需求時，Ollama 實際計入 1,650 個提示 tokens。以 [T1 詞表](https://huggingface.co/twinkle-ai/gemma-3-4B-T1-it/tree/63b2bb819a7885b476c2ff98a418de8400661f9d) 另測 U+9FFF 重複 2,000 次，光是輸入就有 6,000 tokens。這兩個例子說明為何不能直接以字數推算 token 數。

三行各 200 個單元的標題加上編號與換行可達 611 個單元。用上述旅遊文字組成的樣本約 482 tokens，超過舊設定 96。現將生成上限調到 1,024 tokens，Java 緩衝區另設 2,048 個 UTF-16 單元。這是示範用的預算，罕見字可能用掉更多 tokens。各層驗證與逾時見[助理整合說明](assistant.md#模型輸入與回覆上限)。

### 取樣與卡片

在相同的系統提示下，用 6 條執行緒、8,192 的上下文和 1,024 的生成上限，只改 [`temperature`](https://docs.ollama.com/modelfile)。0.8 時兩次「安排台南旅行」的內容不同，其他次測試也曾出現「確認匯率」。改成 0 後，這一輪兩次都列出規劃景點、訂住宿與交通、準備伴手禮。教學示範採用 0 來減少隨機性，跨版本、硬體及輸入仍可能得到不同答案。

真實模型曾在三個編號項目前加上開場白，原本的解析方式把前言當成待辦，漏掉最後一項。[回歸測試](../src/test/java/com/example/demo/AssistantTests.java)確認文字事件保留原文，卡片只取清單。沒有清單符號時仍接受逐行建議。

### 手動重現與檢查

下載腳本會在 Ollama 尚未執行時用同一 Compose 專案啟動它，等服務就緒後檢查模型。只有模型不存在時才執行 `ollama pull`。腳本停止自己啟動的 Ollama，不停止原本已執行的 Ollama。`compose.yaml` 把 `/root/.ollama` 掛到 `ollama-models` 具名資料卷，因此一般重啟會沿用模型。`docker compose down -v` 會刪除資料卷。[Ollama 官方 Docker 範例](https://docs.ollama.com/docker)也使用具名資料卷保存模型。模型只在使用者執行下載腳本時拉取，`bootRun` 不會自行下載。模型下載不會預熱推論記憶體，首次推論仍需載入模型。自訂模型可由腳本參數或 `SPRING_AI_OLLAMA_CHAT_MODEL` 指定。要一併改變首頁預選值，讓 `bootRun` 使用同一環境變數，也可以在啟動後查詢並選取模型。

可在專案根目錄對照 Compose 宣告和實際狀態。前兩行檢查 Compose 設定。依 [README](../README.md#快速啟動) 執行 `dev,local` 後，在另一個終端機確認實際執行的容器、模型、串流回覆及處理器。

```sh
docker compose config --services
docker compose --profile ollama config --services
docker compose --profile ollama ps --status running --services
docker compose exec -T ollama ollama show TwinkleAI/gemma-3-4B-T1-it
curl -N http://localhost:8080/api/agent \
  -H 'Content-Type: application/json' -H 'Accept: text/event-stream' \
  -d '{"threadId":"demo","runId":"demo-run","protocolVersion":"1.0","messages":[{"id":"m1","role":"user","content":"安排台南旅行"}]}'
docker compose exec -T ollama ollama ps
```

想重現第一次載入時的等待時間，可以在兩次請求之間執行 `docker compose exec -T ollama ollama stop TwinkleAI/gemma-3-4B-T1-it`。[這條指令](https://docs.ollama.com/cli)會卸載記憶體中的模型，保留下載檔。再送出一筆長任務，分別觀察 `RUN_STARTED`、首個 `TEXT_MESSAGE_CONTENT` 和 `RUN_FINISHED` 的時間。

### 2026-12-23 本機驗證

以 `dev,local` 啟動，使用上面的單輪 HTTP 請求格式。先傳入重複的台南家庭旅行需求，將全文補到 2,000 個 UTF-16 單元，最後一行要求把「確認回程高鐵票」列在第一項。再依序送四筆短任務。下表是最後一輪實測，時間從送出 HTTP 請求算起，會受硬體、負載及快取影響。

| 輸入 | 首段文字 | 完成 |
| --- | ---: | ---: |
| 家庭旅行長文，第一次載入模型 | 22.57 秒 | 24.71 秒 |
| 安排台南旅行 | 0.85 秒 | 2.78 秒 |
| 準備部門週會簡報 | 1.01 秒 | 2.10 秒 |
| 檢查 Todo 新增、編輯與刪除 | 0.98 秒 | 2.13 秒 |
| 規劃長輩同行的無障礙交通 | 1.04 秒 | 3.33 秒 |

- 五次都收到三項建議、`ACTIVITY_SNAPSHOT` 和 `RUN_FINISHED`，結果標示 `mode=ollama`、`virtualThread=true`。長文的第一張卡片符合文末要求。2,001 個單元回 HTTP 400 和 `application/problem+json`。
- 原本第一段也只等 30 秒。一次卸載模型後傳入長文，30.07 秒時收到 `RUN_ERROR`，Ollama 日誌顯示讀取提示本身就花了 33 秒。改用 [`Flux.timeout` 的首段與後續計時](https://projectreactor.io/docs/core/release/api/reactor/core/publisher/Flux.html)，另一輪首段在 33.32 秒抵達，43.90 秒正常完成。首段上限 90 秒，為整體 120 秒的請求保留 30 秒生成時間。
- Chrome 驗證了多行輸入、超長提示、換行與送出。模型有時會省略細節，例如要求優先確認回程票，回覆只提到訂票與確認座位。按下「加入待辦」才新增資料。重新載入、HTTP 查詢及 PostgreSQL 都能讀到該筆，更新、刪除後也核對了資料庫。測試資料已清除。Swagger UI 顯示五個 Todo 操作與助理端點。
- 使用 `dev,mock,local` 時只有 PostgreSQL 和 Redis 在執行。相同的短題和長文都收到八個 AG-UI 事件、三張卡片與 `mode=mock`。Redis 回覆 `PONG`。
- `./gradlew --no-daemon clean test` 本機驗收耗時 34 秒，XML 和 Chrome 測試報告均為 34 項通過，包含 `contextLoads()`。失敗、錯誤及跳過均為 0。僅啟動一個 Spring 上下文及各一個 PostgreSQL、Redis 容器，模型由 `@MockitoBean` 替換。真實模型測量與自動化測試分開進行。

### 先前以 qwen2.5:0.5b 驗證的開發流程

- 首次執行模型腳本下載 `qwen2.5:0.5b`，腳本停止自己啟動的 Ollama。再執行時辨識既有模型並略過下載，既有 Ollama 保持執行。
- 兩組 profiles 都用上面的請求。以 `dev,local` 啟動後，Ollama 的 `POST /api/chat` 回傳 200，收到三張卡片和 `result.mode=ollama`。正常停止後以 `dev,mock,local` 重啟，只有 PostgreSQL 和 Redis 在執行，收到三張模擬卡片和 `result.mode=mock`。兩次回應的 `virtualThread` 都是 `true`，產生建議後資料庫仍是空的。
- 兩種環境載入首頁都直接顯示輸入框。手動傳入 `forwardedProps.mode` 為 `ollama`、`mock` 或 `sample` 均回傳 HTTP 400 和 `application/problem+json`。OpenAPI 只列出 `task` 和 `weather`，當時已移除舊的選項查詢，後續加入的供應商選單見[助理文件](assistant.md#每次任務選一家-ai-供應商)。
- Chrome 以 `dev,mock,local` 驗證「安排台南旅行」，頁面顯示模擬標示與八個 AG-UI 事件。點選第一張卡片才新增一筆 Todo，重新載入和 `psql` 都能查到。天氣分頁取得 Open-Meteo 的臺北資料。
- 先前另用全新的 Compose 專案驗證模擬模式，將 `SPRING_AI_OLLAMA_BASE_URL` 指到本機測試監聽埠。啟動、健康檢查、任務、天氣及嘗試指定未啟用的 `ollama` 期間，該埠收到 0 次連線。
- 兩種開發模式都曾遇到 Open-Meteo 連線逾時，回傳 `RUN_ERROR`。保留原有連線時限重試後，兩者均取得臺北天氣並回傳 `RUN_FINISHED`。外部服務的可用性不在自動化測試保證範圍內。

### Javadoc 與 SSE flush 實測

2026-12-25 加入手動模型選擇後，`./gradlew --no-daemon clean test javadoc` 雖然成功，Javadoc 仍列出 17 個缺漏。補上 `OllamaSettings.Chat` 的 6 個參數與 1 個方法說明、`AssistantController` 的 7 項欄位和方法說明，以及 `ChatModelFactory` 的 3 項說明後，以 `./gradlew --no-daemon javadoc --rerun-tasks` 強制重建。JDK 25.0.1 回報 0 個 Javadoc 警告。核對 `build/docs/javadoc/com/example/demo/assistant/` 中的 HTML 可讀到繁體中文。保留 `PACKAGE` 層級與檢查，不加編碼或隱藏警告的選項。

`spring.http.response.flush.enabled=true` 是 Spring Framework 全域屬性，從 classpath `spring.properties` 載入，和 Boot YAML profile 分開管理。`AssistantController` 的 `StreamingResponseBody` 每筆 SSE frame 後呼叫 `OutputStream.flush()`。Spring Framework 7.1.1 的 handler 在 `writeTo()` 返回後才 flush response，期間的 body stream flush 預設無效。天氣測試要等 future 完成才返回，因此需讓 `RUN_STARTED` 在 callback 結束前送達。設定啟用後，body stream flush 才能及時傳到底層 response。參考 [`ServletServerHttpResponse`](https://docs.spring.io/spring-framework/docs/7.1.1/javadoc-api/org/springframework/http/server/ServletServerHttpResponse.html)、[StreamingResponseBody handler 原始碼](https://github.com/spring-projects/spring-framework/blob/v7.1.1/spring-webmvc/src/main/java/org/springframework/web/servlet/mvc/method/annotation/StreamingResponseBodyReturnValueHandler.java)和 [`spring.properties` 附錄](https://docs.spring.io/spring-framework/reference/appendix.html#spring-properties)。

關閉與啟用設定後，分別執行一次 `deliversStartedEventBeforeTheWorkCanFinish`。關閉時測試失敗，weather mock 等待 5 秒後 timeout 並收到 `RUN_ERROR`。啟用後 `RUN_STARTED`、`ACTIVITY_SNAPSHOT`、`RUN_FINISHED` 正常依序送達。結果限於本機 embedded Tomcat 和受控測試。

JDK 25 下移除 Javadoc `options.encoding` 後，繁體中文仍正常顯示，輸出只改變 charset 標籤大小寫。JDK 25 預設 charset 為 UTF-8，見 [Charset API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/nio/charset/Charset.html)和 [Javadoc 編碼選項](https://docs.oracle.com/en/java/javase/25/docs/specs/man/javadoc.html)。Gradle `PACKAGE` member level 會產生 package-private `TodoRepository` 文件，移除整個設定區塊後該頁消失，見 [Gradle `JavadocMemberLevel`](https://docs.gradle.org/current/javadoc/org/gradle/external/javadoc/JavadocMemberLevel.html)。


## 用 Spring Boot 產生可交付 image

這是可選的 OCI image 建置工作。Spring Boot Gradle Plugin 透過 Cloud Native Buildpacks 建立 image，不需要專案 Dockerfile 或另外安裝 `pack`。Java 外掛套用後，Gradle 提供 `bootBuildImage` task。開發啟動仍用 `bootRun` 在主機 JVM 執行。映像建置不代表部署或發布。官方設定見[Spring Boot Gradle Plugin OCI image 文件](https://docs.spring.io/spring-boot/gradle-plugin/packaging-oci-image.html)。

`developmentOnly` 依賴只供開發期使用。外部 `config/*.yaml` 不會包進應用程式。任何部署環境都需自行提供資料服務連線與 schema 初始化設定。本專案沒有定義部署流程。

## 測試中保留真資料服務並替換模型

### 2026-12-27 驗收

在專案根目錄及包含三張場景 SVG 的獨立副本執行 `./gradlew --no-daemon clean test`。兩次都顯示 `BUILD SUCCESSFUL`。Chrome 開啟 HTML 報告並與 XML 核對，兩次均為 7 組、58 項通過，包含 `contextLoads()`，跳過、失敗、錯誤皆為 0。

獨立副本不含原專案的 `build/`、`.gradle/` 或個人覆寫檔，沿用主機的 Gradle 依賴快取與 Docker 映像。JDK 25.0.1、Gradle 9.9.4、Docker 29.8.2，測試建置耗時 16 秒。另執行 `./gradlew --no-daemon javadoc dependencyInsight --dependency org.springframework:spring-web --configuration runtimeClasspath`，Javadoc 無警告，Spring Web 解析為 7.1.1。

本機 OrbStack 透過 `DOCKER_HOST=unix://$HOME/.orbstack/run/docker.sock` 指定連線。若 `docker info` 正常但 Testcontainers 找不到 Docker，請先核對目前的 Docker context 和 [Testcontainers 設定](https://java.testcontainers.org/features/configuration/)。專案沒有寫死本機路徑。

### 2026-12-25 驗收

於專案根目錄按 [AGENTS.md](../AGENTS.md#verification) 執行 `java -version`、`javac -version`、`docker info` 和 `./gradlew --no-daemon clean test`。JDK 與 javac 皆為 25.0.1，Gradle Wrapper 9.9.4，Docker Server 29.8.2。這台主機使用 OrbStack，依[本機 Docker 設定](assistant.md#怎麼驗證單次選擇)指定 socket。另將原始碼與 Wrapper 複製到乾淨目錄，排除 `build/`、`.gradle/` 和個人覆寫檔，開啟 Spring 快取統計重跑。沿用主機的 Gradle 依賴快取和 Docker 映像。

| 驗證 | 結果 |
| --- | --- |
| 專案根目錄 | `BUILD SUCCESSFUL`，39 秒 |
| 乾淨副本 | `BUILD SUCCESSFUL`，41 秒，`size = 1`、`missCount = 1` |
| Chrome 開啟 HTML 與核對 XML | 兩次各 45 項通過，`contextLoads()` 各執行一次。跳過、錯誤、失敗均為 0。 |
| 類別與數量 | `AssistantTests` 25、`DemoApplicationTests` 2、`TodoApiTests` 12、`ChatModelFactoryTests` 1、`MockAssistantTests` 4、`WeatherServiceTests` 1 |
| 服務 | 每次各一個 PostgreSQL、Redis 容器，沒有 Ollama 或雲端推論。真實 Ollama、瀏覽器與雲端 SDK 的本機模擬結果見[助理驗證](assistant.md#2026-12-25-整合驗證)。 |

### 共用測試上下文的方法

`DemoApplicationTests`、`AssistantTests` 和 `TodoApiTests` 各自直接宣告相同四項設定 `@SpringBootTest(webEnvironment = RANDOM_PORT)`、`@AutoConfigureRestTestClient`、`@Import(TestcontainersConfiguration.class)` 和 `@MockitoBean(types = {ChatModelFactory.class, WeatherService.class}, enforceOverride = true)`。`@MockitoBean` 是 class-level context 設定的一部分，直接重複宣告可維持相同 cache key。三類都載入相同 context 時無須為重用註解建立自訂測試註解或基底類別。`AssistantTests` 以 `@Autowired` 注入 mock，只在各案例設定 stub，`@MockitoBean` 預設在每個測試後重置。

`TodoApiTests` 透過真 HTTP server 和 PostgreSQL 驗證 CRUD 與持久化，並在 `@AfterEach` 刪除資料，因 HTTP server 和測試方法使用不同交易。`DemoApplicationTests` 對真 Redis 發送 PING 並確認 PONG。`WeatherServiceTests` 是獨立單元測試，不載入 Spring context。

Spring TestContext 會在同一測試程序內快取相同設定的 context。三個整合類別需保持 profiles、properties、imports 和 bean overrides 一致，避免產生不同 cache key。Testcontainers bean 隨 context 啟停，無法據此保證不同測試程序會沿用同一批容器。以下是觀察快取統計的可重現方式，DEBUG 輸出可在測試 XML 的 `system-out` 查看。未找到輸出代表尚未驗證，不能當成成功。

```sh
LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_TEST_CONTEXT_CACHE=DEBUG ./gradlew --no-daemon clean test
grep 'Spring test ApplicationContext cache statistics' build/test-results/test/TEST-*.xml | grep -oE 'size = [0-9]+|missCount = [0-9]+' | sort -u
```

2026-12-23 對照結果顯示，調整前後測試都通過。統一設定後，Spring 上下文從 3 個減為 1 個，XML 顯示 `missCount = 1` 和 `size = 1`。PostgreSQL 與 Redis 也從各啟動 3 次減為各 1 次。後續請以當次測試報告核對測試總數。

共用資料庫後也要檢查執行順序。這次讓 Todo 測試先於助理測試執行，確認 `@AfterEach` 清理後，助理測試仍能讀到空清單。

參考 [Spring context cache](https://docs.spring.io/spring-framework/reference/testing/testcontext-framework/ctx-management/caching.html)、[`@MockitoBean` 重置預設](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/test/context/bean/override/mockito/MockitoBean.html)和 [Testcontainers lifecycle](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html)。

手動配置後，`ChatModel` 只存在於單次任務。整合測試替換 Spring 管理的 `ChatModelFactory`，由它回傳測試專用的 mock `ChatModel`。驗證模型清單的 [ChatModelFactoryTests](../src/test/java/com/example/demo/assistant/ChatModelFactoryTests.java) 另外用 JDK 25 [HttpServer](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.httpserver/com/sun/net/httpserver/HttpServer.html) 監聽本機隨機連接埠，確認只收到一次 `GET /api/tags`，無須再啟動 Spring 或 Ollama。

`enforceOverride = true` 要求 Spring 找到並替換既有的 bean，避免在設定有誤時悄悄新增 mock。`getOptions()` 提供 `ChatOptions`，`stream(Prompt)` 回傳 mock `Flux<ChatResponse>`。生產程式仍建立及呼叫真實 Spring AI `ChatClient`，所以測試覆蓋從模型介面後方到 AG-UI/A2UI payload 的整合路徑。分段回應讓文字 delta 的切分和組合可以重現。error publisher 驗證部分輸出後的 `RUN_ERROR`。天氣服務另外 mock，避免 Open-Meteo 網路依賴。

Spring AI 2.1.1 上游 [`DefaultChatClientTests`](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L87-L91) 展示直接 Mockito 建立 `ChatModel` mock，[另一個測試](https://github.com/spring-projects/spring-ai/blob/v2.1.1/spring-ai-client-chat/src/test/java/org/springframework/ai/chat/client/DefaultChatClientTests.java#L1480-L1496) stub `stream(Prompt)` 為 `Flux<ChatResponse>` 並驗證真 `ChatClient` 回應。Spring Framework [`@MockitoBean`](https://docs.spring.io/spring-framework/reference/testing/annotations/integration-spring/annotation-mockitobean.html) 讓測試能替換 Spring 管理的元件。`@MockitoBean`、`Flux` 和 Mockito 已由目前測試依賴帶入，無需額外新增 Spring AI testing dependency。Spring Data Redis 文件說明 `RedisConnection.ping()` 的命令介面，另可參考 [Spring Boot Testcontainers service connections](https://docs.spring.io/spring-boot/reference/testing/testcontainers.html)。
