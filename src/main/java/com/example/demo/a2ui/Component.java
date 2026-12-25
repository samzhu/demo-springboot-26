package com.example.demo.a2ui;

/** A2UI surface 中可組成樹狀畫面的元件。 */
public sealed interface Component permits Column, Text, CatalogLeaf {

	/**
	 * 回傳此元件在 surface 內唯一的識別值。
	 *
	 * @return ASCII 識別值
	 */
	String id();
}
