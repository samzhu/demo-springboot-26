package com.example.demo.todo;

import java.util.Optional;

import org.springframework.data.jdbc.repository.query.Modifying;
import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.repository.ListCrudRepository;

/** Spring Data JDBC 資料存取介面。基礎 CRUD 由框架依 {@link Todo} 映射產生。 */
interface TodoRepository extends ListCrudRepository<Todo, Long> {

	/**
	 * 更新符合識別值的資料，並由 PostgreSQL 回傳該列供 Spring Data 映射。此處不標註 {@code @Modifying}，因為回傳值是資料列而非筆數。
	 *
	 * @param id 目標識別值
	 * @param title 新標題
	 * @param completed 新完成狀態
	 * @return 更新到資料時包含資料列，否則為空
	 */
	@Query("update todos set title = :title, completed = :completed where id = :id returning id, title, completed")
	Optional<Todo> replace(long id, String title, boolean completed);

	/**
	 * 刪除符合識別值的資料列。{@code @Modifying} 讓 Spring Data 將受影響資料列數轉成布林結果。
	 *
	 * @param id 目標識別值
	 * @return 刪除筆數大於零時為 {@code true}
	 */
	@Modifying
	@Query("delete from todos where id = :id")
	boolean remove(long id);
}
