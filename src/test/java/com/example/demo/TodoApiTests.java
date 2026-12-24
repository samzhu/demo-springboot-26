package com.example.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.example.demo.assistant.ChatModelFactory;
import com.example.demo.assistant.WeatherService;
import com.example.demo.todo.Todo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/** 透過 HTTP 測試 CRUD、驗證與 OpenAPI，資料實際存取 Testcontainers PostgreSQL。 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@MockitoBean(types = {ChatModelFactory.class, WeatherService.class}, enforceOverride = true)
class TodoApiTests {

	private final RestTestClient client;
	private final JdbcClient jdbc;

	/**
	 * 注入 HTTP client 與 JDBC client，分別觀察 API 契約和資料庫狀態。
	 *
	 * @param client 發送 HTTP 請求的測試用戶端
	 * @param jdbc 查詢及清理測試資料的 JDBC client
	 */
	@Autowired
	TodoApiTests(RestTestClient client, JdbcClient jdbc) {
		this.client = client;
		this.jdbc = jdbc;
	}

	/** HTTP 寫入不隨測試交易回滾，結束後清空資料以隔離共用資料庫中的測試。 */
	@AfterEach
	void clearTodos() {
		jdbc.sql("delete from todos").update();
	}

	@Test
	void createsReadsReplacesAndDeletesTodo() {
		var created = client.post().uri("/api/todos")
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("title", "Write tests"))
				.exchange()
				.expectStatus().isCreated()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody(Todo.class).returnResult();
		Todo todo = created.getResponseBody();
		assertThat(todo.id()).isPositive();
		assertThat(todo).isEqualTo(new Todo(todo.id(), "Write tests", false));
		URI location = created.getResponseHeaders().getLocation();
		assertThat(location).isEqualTo(URI.create("/api/todos/" + todo.id()));
		client.get().uri(location).exchange()
				.expectStatus().isOk()
				.expectBody(Todo.class).isEqualTo(todo);

		client.put().uri("/api/todos/{id}", todo.id())
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("title", "New title", "completed", true))
				.exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody(Todo.class).isEqualTo(new Todo(todo.id(), "New title", true));
		client.get().uri("/api/todos/{id}", todo.id()).exchange()
				.expectStatus().isOk()
				.expectBody(Todo.class).isEqualTo(new Todo(todo.id(), "New title", true));

		client.delete().uri("/api/todos/{id}", todo.id()).exchange()
				.expectStatus().isNoContent()
				.expectBody().isEmpty();
		assertProblem(client.get().uri("/api/todos/{id}", todo.id()).exchange(), 404);
	}

	@Test
	void listsCreatedTodosAndReturnsAnEmptyArrayWhenNoneExist() {
		client.get().uri("/api/todos").exchange()
				.expectStatus().isOk()
				.expectBody().json("[]");
		Todo first = createTodo("First", false);
		Todo second = createTodo("Completed", true);

		Todo[] listed = client.get().uri("/api/todos").exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody(Todo[].class).returnResult().getResponseBody();
		assertThat(listed).containsExactlyInAnyOrder(first, second);
		assertThat(second.completed()).isTrue();
	}

	@Test
	void missingItemOperationsReturnProblemDetails() {
		long missingId = 987654321L;
		assertProblem(client.get().uri("/api/todos/{id}", missingId).exchange(), 404);
		assertProblem(client.put().uri("/api/todos/{id}", missingId)
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("title", "Missing")).exchange(), 404);
		assertProblem(client.delete().uri("/api/todos/{id}", missingId).exchange(), 404);
	}

	@ParameterizedTest
	@MethodSource("invalidPostBodies")
	void rejectsInvalidPostBodies(String body) {
		assertProblem(client.post().uri("/api/todos").contentType(MediaType.APPLICATION_JSON)
				.body(body).exchange(), 400);
	}

	/**
	 * 提供缺欄位、無效標題與錯誤 JSON，涵蓋不同的 400 輸入路徑。
	 */
	static Stream<String> invalidPostBodies() {
		return Stream.of(
				"{}",
				"{\"title\":null}",
				"{\"title\":\"\"}",
				"{\"title\":\"   \"}",
				"{\"title\":\"" + "x".repeat(201) + "\"}",
				"{not-json");
	}

	@Test
	void invalidReplaceLeavesSavedTodoUntouched() {
		Todo original = createTodo("Keep this", false);
		assertProblem(client.put().uri("/api/todos/{id}", original.id())
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("title", "x".repeat(201))).exchange(), 400);
		client.get().uri("/api/todos/{id}", original.id()).exchange()
				.expectStatus().isOk().expectBody(Todo.class).isEqualTo(original);
	}

	@Test
	void acceptsMaximumTitleAndDefaultsOmittedOrNullCompletionToFalse() {
		Todo boundary = createTodo("x".repeat(200), false);
		assertThat(boundary.title()).hasSize(200);
		client.post().uri("/api/todos").contentType(MediaType.APPLICATION_JSON)
				.body("{\"title\":\"Null completion\",\"completed\":null}")
				.exchange().expectStatus().isCreated()
				.expectBody().jsonPath("$.completed").isEqualTo(false);

		Todo completed = createTodo("Reset completion", true);
		client.put().uri("/api/todos/{id}", completed.id())
				.contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("title", "Reset completion"))
				.exchange().expectStatus().isOk()
				.expectBody().jsonPath("$.completed").isEqualTo(false);
	}

	@Test
	void openApiDocumentsSuccessResponsesAndRequestConstraints() {
		var api = client.get().uri("/v3/api-docs").exchange()
				.expectStatus().isOk()
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
				.expectBody();
		api.jsonPath("$.paths['/api/todos'].post.responses['201']").exists();
		api.jsonPath("$.paths['/api/todos'].post.responses['201'].headers.Location").exists();
		api.jsonPath("$.paths['/api/todos'].get.responses['200']").exists();
		api.jsonPath("$.paths['/api/todos/{id}'].get.responses['200']").exists();
		api.jsonPath("$.paths['/api/todos/{id}'].put.responses['200']").exists();
		api.jsonPath("$.paths['/api/todos/{id}'].delete.responses['204']").exists();
		api.jsonPath("$.paths['/api/todos/{id}'].delete.responses['204'].content").doesNotExist();
		api.jsonPath("$.components.schemas.TodoInput.properties.title.maxLength").isEqualTo(200);
		api.jsonPath("$.components.schemas.TodoInput.properties.title.minLength").isEqualTo(1);
		api.jsonPath("$.components.schemas.TodoInput.required").isEqualTo(List.of("title"));
	}

	/**
	 * 透過公開 API 建立測試資料，確保資料也走過 JSON 與驗證流程。
	 *
	 * @param title 待辦標題
	 * @param completed 完成狀態
	 * @return 伺服器建立並回傳的待辦
	 */
	private Todo createTodo(String title, boolean completed) {
		return client.post().uri("/api/todos").contentType(MediaType.APPLICATION_JSON)
				.body(Map.of("title", title, "completed", completed))
				.exchange().expectStatus().isCreated().expectBody(Todo.class)
				.returnResult().getResponseBody();
	}

	/**
	 * 檢查錯誤回應遵循 ProblemDetail 格式，並帶有可讀的標題與細節。
	 *
	 * @param response 尚未驗證狀態的 HTTP 回應
	 * @param status 預期的 HTTP 狀態碼
	 */
	private void assertProblem(RestTestClient.ResponseSpec response, int status) {
		var problem = response.expectStatus().isEqualTo(status)
				.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
				.expectBody();
		problem.jsonPath("$.status").isEqualTo(status);
		problem.jsonPath("$.title").isNotEmpty();
		problem.jsonPath("$.detail").isNotEmpty();
	}
}
