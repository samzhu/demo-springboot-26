package com.example.demo.todo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * HTTP 新增與完整取代共用的輸入。Bean Validation 會在進入 controller 方法前檢查標題。
 *
 * @param title 待辦標題，必須含非空白字元且最多 200 字元
 * @param completed 是否已完成。{@code null} 視為未完成
 */
public record TodoInput(
		@NotBlank @Size(min = 1, max = 200)
		@Schema(description = "標題至少須包含一個非空白字元", example = "Write tests") String title,
		@Schema(defaultValue = "false") Boolean completed) {

	/**
	 * 將未提供或 {@code null} 的完成狀態收斂成 {@code false}。
	 *
	 * @param title 待辦標題，必須含非空白字元且最多 200 字元
	 * @param completed 是否已完成。{@code null} 視為未完成
	 */
	public TodoInput {
		completed = Boolean.TRUE.equals(completed);
	}
}
