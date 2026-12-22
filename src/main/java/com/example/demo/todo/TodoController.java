package com.example.demo.todo;

import java.net.URI;
import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 提供待辦事項 CRUD 路由。MVC 負責驗證輸入，找不到資料時回應 404 ProblemDetail。 */
@RestController
@RequestMapping(path = "/api/todos", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "待辦事項", description = "建立、查詢、完整取代及刪除待辦事項")
public class TodoController {

	private static final Logger log = LoggerFactory.getLogger(TodoController.class);

	private final TodoService service;

	/**
	 * 建立 controller 並注入待辦服務。
	 *
	 * @param service 負責資料存取與交易邊界的待辦服務
	 */
	public TodoController(TodoService service) {
		this.service = service;
	}

	/**
	 * 驗證請求後新增資料，並以 {@code Location} 標頭指向新資源。
	 *
	 * @param input 經 Bean Validation 檢查的待辦欄位
	 * @return 201 回應、資源 URI 與建立後的資料
	 */
	@PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
	@Operation(summary = "新增待辦事項")
	@ApiResponse(responseCode = "201", description = "新增成功",
			headers = @Header(name = "Location", description = "新待辦事項的 URI"),
			content = @Content(schema = @Schema(implementation = Todo.class)))
	@ApiResponse(responseCode = "400", description = "JSON 格式錯誤或標題無效",
			content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
					schema = @Schema(implementation = ProblemDetail.class)))
	public ResponseEntity<Todo> create(@Valid @RequestBody TodoInput input) {
		Todo todo = service.create(input);
		log.info("已新增待辦事項，id={}", todo.id());
		return ResponseEntity.created(URI.create("/api/todos/" + todo.id())).body(todo);
	}

	/**
	 * 列出目前所有待辦事項。
	 *
	 * @return 所有待辦事項。沒有資料時為空清單
	 */
	@GetMapping
	@Operation(summary = "列出待辦事項")
	@ApiResponse(responseCode = "200", description = "待辦事項清單，沒有資料時回傳空陣列",
			content = @Content(array = @ArraySchema(schema = @Schema(implementation = Todo.class))))
	public List<Todo> findAll() {
		List<Todo> todos = service.findAll();
		log.debug("已查詢待辦事項清單，筆數={}", todos.size());
		return todos;
	}

	/**
	 * 依識別值查詢待辦事項。
	 *
	 * @param id 路徑中的資料庫識別值
	 * @return 找到的待辦事項
	 * @throws ResponseStatusException 找不到資料時回應 404 ProblemDetail
	 */
	@GetMapping("/{id}")
	@Operation(summary = "依識別值查詢待辦事項")
	@ApiResponse(responseCode = "200", description = "找到待辦事項",
			content = @Content(schema = @Schema(implementation = Todo.class)))
	@ApiResponse(responseCode = "404", description = "找不到待辦事項",
			content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
					schema = @Schema(implementation = ProblemDetail.class)))
	public Todo findById(@PathVariable long id) {
		Todo todo = service.findById(id).orElseThrow(() -> missing(id));
		log.debug("已找到待辦事項，id={}", id);
		return todo;
	}

	/**
	 * 以提供的欄位完整取代既有資料。
	 *
	 * @param id 要完整取代的待辦識別值
	 * @param input 新的標題與完成狀態
	 * @return 更新後的待辦事項
	 * @throws ResponseStatusException 找不到資料時回應 404 ProblemDetail
	 */
	@PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
	@Operation(summary = "完整取代待辦事項")
	@ApiResponse(responseCode = "200", description = "取代完成並回傳儲存結果",
			content = @Content(schema = @Schema(implementation = Todo.class)))
	@ApiResponse(responseCode = "400", description = "JSON 格式錯誤或標題無效",
			content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
					schema = @Schema(implementation = ProblemDetail.class)))
	@ApiResponse(responseCode = "404", description = "找不到待辦事項",
			content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
					schema = @Schema(implementation = ProblemDetail.class)))
	public Todo replace(@PathVariable long id, @Valid @RequestBody TodoInput input) {
		Todo todo = service.replace(id, input).orElseThrow(() -> missing(id));
		log.info("已取代待辦事項，id={}", id);
		return todo;
	}

	/**
	 * 刪除指定資料，成功回傳 204 且不含本文。
	 *
	 * @param id 要刪除的待辦識別值
	 * @throws ResponseStatusException 找不到資料時回應 404 ProblemDetail
	 */
	@DeleteMapping("/{id}")
	@Operation(summary = "刪除待辦事項")
	@ApiResponse(responseCode = "204", description = "刪除成功且沒有回應本文")
	@ApiResponse(responseCode = "404", description = "找不到待辦事項",
			content = @Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE,
					schema = @Schema(implementation = ProblemDetail.class)))
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@PathVariable long id) {
		if (!service.delete(id)) {
			throw missing(id);
		}
		log.info("已刪除待辦事項，id={}", id);
	}

	private static ResponseStatusException missing(long id) {
		log.debug("找不到待辦事項，id={}", id);
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "Todo not found");
	}
}
