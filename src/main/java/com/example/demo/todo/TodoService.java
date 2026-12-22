package com.example.demo.todo;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 串接 API 與 JDBC repository。更新及刪除各自以單一 service 方法作為交易邊界。 */
@Service
public class TodoService {

	private final TodoRepository repository;

	/**
	 * 注入待辦 repository。
	 *
	 * @param repository Spring Data JDBC 資料存取介面
	 */
	public TodoService(TodoRepository repository) {
		this.repository = repository;
	}

	/**
	 * 新增待辦事項。資料庫產生的 identity 會映回回傳物件。
	 *
	 * @param input 已驗證的 HTTP 輸入
	 * @return 含資料庫識別值的新增結果
	 */
	public Todo create(TodoInput input) {
		return repository.save(new Todo(null, input.title(), input.completed()));
	}

	/**
	 * 讀取所有待辦事項，回傳順序由 repository 決定。
	 *
	 * @return 所有待辦事項
	 */
	public List<Todo> findAll() {
		return repository.findAll();
	}

	/**
	 * 依識別值查詢待辦事項。
	 *
	 * @param id 資料庫識別值
	 * @return 找到時包含資料，否則為空
	 */
	public Optional<Todo> findById(long id) {
		return repository.findById(id);
	}

	/**
	 * 完整更新一筆資料。SQL 的 {@code RETURNING} 同時提供更新後的欄位映射，不需標註 {@code @Modifying}。
	 *
	 * @param id 要更新的資料庫識別值
	 * @param input 新標題與完成狀態
	 * @return 找到並更新時包含結果，否則為空
	 */
	@Transactional
	public Optional<Todo> replace(long id, TodoInput input) {
		return repository.replace(id, input.title(), input.completed());
	}

	/**
	 * 刪除指定資料。{@code @Modifying} 讓 repository 回報受影響資料列數，布林值表示筆數是否大於零。
	 *
	 * @param id 要刪除的資料庫識別值
	 * @return 有刪除資料時為 {@code true}
	 */
	@Transactional
	public boolean delete(long id) {
		return repository.remove(id);
	}
}
