package com.example.demo.a2ui;

import java.util.Map;
import java.util.Objects;

/**
 * 由應用程式 catalog 定義的自訂葉節點。識別值與屬性名稱使用本例的 ASCII 子集 {@code [A-Za-z_][A-Za-z0-9_]*}。
 *
 * @param id 元件識別值
 * @param component catalog 中的元件名稱
 * @param catalogId 自訂 catalog 識別值
 * @param properties 自訂元件欄位
 */
public record CatalogLeaf(String id, String component, String catalogId, Map<String, String> properties)
		implements Component {

	/**
	 * 建立自訂 catalog 葉節點。
	 *
	 * @param id 元件識別值
	 * @param component catalog 中的元件名稱
	 * @param catalogId 自訂 catalog 識別值
	 * @param properties 自訂元件欄位
	 */
	public CatalogLeaf {
		A2uiSurface.requireId(id);
		A2uiSurface.requireId(component);
		if (component.equals("Surface")) throw new IllegalArgumentException("Surface 是 A2UI 保留元件名稱");
		if (Objects.requireNonNull(catalogId, "catalogId 不可為 null").isBlank()) {
			throw new IllegalArgumentException("catalogId 不可為空白");
		}
		if (catalogId.equals(A2uiSurface.BASIC_CATALOG)) {
			throw new IllegalArgumentException("自訂 catalog 不可假冒 A2UI Basic Catalog");
		}
		var copy = Map.copyOf(Objects.requireNonNull(properties, "properties 不可為 null"));
		copy.forEach((key, value) -> {
			if (key.startsWith("@")) throw new IllegalArgumentException("自訂欄位不可使用 @ 名稱: " + key);
			A2uiSurface.requireId(key);
			if (key.equals("id") || key.equals("component") || key.equals("catalogId")) {
				throw new IllegalArgumentException("自訂欄位不可覆蓋保留欄位: " + key);
			}
			Objects.requireNonNull(value, "自訂欄位值不可為 null");
		});
		properties = copy;
	}
}
