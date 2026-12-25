package com.example.demo.a2ui;

import java.util.List;
import java.util.Objects;

/**
 * 依序呈現子元件的 A2UI Column。
 *
 * @param id 元件識別值
 * @param children 依序呈現的子元件
 */
public record Column(String id, List<Component> children) implements Component {

	/**
	 * 建立不可變的垂直容器。
	 *
	 * @param id 元件識別值
	 * @param children 依序呈現的子元件
	 */
	public Column {
		A2uiSurface.requireId(id);
		children = List.copyOf(Objects.requireNonNull(children, "children 不可為 null"));
	}

	/**
	 * 建立指定識別值與子元件的 Column。
	 *
	 * @param id 元件識別值
	 * @param children 依序呈現的子元件
	 * @return 不可變的 Column
	 */
	public static Column of(String id, Component... children) {
		return new Column(id, List.of(children));
	}
}
