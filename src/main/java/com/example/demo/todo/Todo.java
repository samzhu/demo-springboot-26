package com.example.demo.todo;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

/**
 * 對應 PostgreSQL {@code todos} 資料列。{@code id} 由資料庫 identity 欄位產生。
 *
 * @param id 資料庫產生的識別值。新增前為 {@code null}
 * @param title 待辦標題
 * @param completed 是否已完成
 */
@Table("todos")
public record Todo(@Id Long id, String title, Boolean completed) {
}
