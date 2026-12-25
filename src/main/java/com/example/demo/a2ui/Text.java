package com.example.demo.a2ui;

import java.util.Map;
import java.util.Objects;

/**
 * 呈現靜態文字或綁定資料模型的 A2UI Text。
 *
 * @param id 元件識別值
 * @param value 文字常值或資料模型綁定
 */
public record Text(String id, Value value) implements Component {

	/**
	 * 建立文字元件。
	 *
	 * @param id 元件識別值
	 * @param value 文字常值或資料模型綁定
	 */
	public Text {
		A2uiSurface.requireId(id);
		Objects.requireNonNull(value, "value 不可為 null");
	}

	/** A2UI Text 支援的靜態文字或資料模型路徑。 */
	public sealed interface Value permits Literal, Binding {
		/**
		 * 編碼為 A2UI v1.0 wire value。
		 *
		 * @return 文字字串或 {@code @path} binding 物件
		 */
		Object wireValue();
	}

	/**
	 * 靜態文字常值。
	 *
	 * @param text 要呈現的文字
	 */
	public record Literal(String text) implements Value {
		/**
		 * 建立靜態文字常值。
		 *
		 * @param text 要呈現的文字
		 */
		public Literal {
			Objects.requireNonNull(text, "text 不可為 null");
		}

		@Override
		public Object wireValue() {
			return text;
		}
	}

	/**
	 * 指向 surface data model 的 JSON Pointer binding。
	 *
	 * @param path 以斜線開頭的 JSON Pointer
	 */
	public record Binding(String path) implements Value {
		/**
		 * 建立絕對 JSON Pointer binding。
		 *
		 * @param path 以斜線開頭的 JSON Pointer
		 */
		public Binding {
			if (path == null || !path.startsWith("/")) {
				throw new IllegalArgumentException("資料綁定路徑必須是絕對 JSON Pointer");
			}
		}

		@Override
		public Object wireValue() {
			return Map.of("@path", path);
		}
	}

	/**
	 * 建立指定識別值與文字的 Text。
	 *
	 * @param id 元件識別值
	 * @param text 要呈現的文字
	 * @return 文字元件
	 */
	public static Text of(String id, String text) {
		return new Text(id, new Literal(text));
	}

	/**
	 * 建立綁定到 A2UI data model 的 Text。
	 *
	 * @param id 元件識別值
	 * @param path 絕對 JSON Pointer
	 * @return 以 {@code @path} wire binding 呈現的文字元件
	 */
	public static Text bound(String id, String path) {
		return new Text(id, new Binding(path));
	}
}
