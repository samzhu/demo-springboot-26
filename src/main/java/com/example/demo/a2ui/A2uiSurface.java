package com.example.demo.a2ui;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 將不可變元件樹編碼為 A2UI v1.0 agent-to-renderer 訊息。
 * 元件識別值使用本例採用的 ASCII 子集 {@code [A-Za-z_][A-Za-z0-9_]*}，比規格的 UAX #31 範圍更窄。
 *
 * @param id surface 識別值
 * @param root 根元件
 */
public record A2uiSurface(String id, Component root) {

	/** A2UI 基本元件 catalog 的 v1.0 識別值。 */
	public static final String BASIC_CATALOG = "https://a2ui.org/specification/v1_0/catalogs/basic/catalog.json";
	private static final String VERSION = "1.0";

	/**
	 * 建立 surface 並驗證整棵元件樹。
	 *
	 * @param id surface 識別值
	 * @param root 根元件，識別值必須是 root
	 */
	public A2uiSurface {
		requireId(id);
		Objects.requireNonNull(root, "root 不可為 null");
		if (!root.id().equals("root")) throw new IllegalArgumentException("根元件識別值必須是 root");
		var ids = new HashSet<String>();
		collect(root, ids);
	}

	/**
	 * 建立使用 A2UI basic v1 catalog 的 surface。
	 *
	 * @param id surface 識別值
	 * @param root 根元件
	 * @return 已驗證的 A2UI surface
	 */
	public static A2uiSurface create(String id, Component root) {
		return new A2uiSurface(id, root);
	}

	/**
	 * 將樹展開成 createSurface 與 updateComponents 兩個 wire message。
	 *
	 * @return 依序排列且不可變的 A2UI v1.0 訊息
	 */
	public List<Map<String, Object>> messages() {
		return messages(false, Map.of());
	}

	/**
	 * 建立 surface 與元件訊息，並可初始化資料模型及啟用回傳。
	 *
	 * @param sendDataModel 是否在 renderer 的後續請求中附帶此 surface 資料模型
	 * @param dataModel surface 初始資料模型
	 * @return 依序排列的 createSurface 與 updateComponents 訊息
	 */
	public List<Map<String, Object>> messages(boolean sendDataModel, Map<String, Object> dataModel) {
		var createSurface = new LinkedHashMap<String, Object>();
		createSurface.put("surfaceId", id);
		createSurface.put("catalogId", BASIC_CATALOG);
		if (sendDataModel) createSurface.put("sendDataModel", true);
		if (!dataModel.isEmpty()) createSurface.put("dataModel", Map.copyOf(dataModel));
		return List.of(Map.of("version", VERSION, "createSurface", Map.copyOf(createSurface)), updateComponents());
	}

	/**
	 * 建立以目前元件樹完整更新此 surface 的 A2UI v1.0 訊息。
	 *
	 * @return 包含此 surface 所有元件的更新訊息
	 */
	public Map<String, Object> updateComponents() {
		return Map.of("version", VERSION,
				"updateComponents", Map.of("surfaceId", id, "components", flatten(root)));
	}

	/**
	 * 建立更新 surface data model 的 A2UI v1.0 訊息。
	 *
	 * @param surfaceId surface 識別值
	 * @param path 以斜線開頭的 JSON Pointer
	 * @param value 由字串欄位組成的資料模型物件
	 * @return 可直接放入 agent-to-renderer 訊息陣列的資料更新
	 */
	public static Map<String, Object> updateDataModel(String surfaceId, String path, Map<String, String> value) {
		requireId(surfaceId);
		if (path == null || !path.startsWith("/")) {
			throw new IllegalArgumentException("資料模型路徑必須是絕對 JSON Pointer");
		}
		return Map.of("version", VERSION, "updateDataModel", Map.of(
				"surfaceId", surfaceId, "path", path, "value", Map.copyOf(value)));
	}

	/**
	 * 驗證識別值符合本例的 ASCII 子集。
	 *
	 * @param id 待驗證的識別值
	 */
	static void requireId(String id) {
		if (id == null || !id.matches("[A-Za-z_][A-Za-z0-9_]*")) {
			throw new IllegalArgumentException("識別值必須符合 ASCII 格式 [A-Za-z_][A-Za-z0-9_]*");
		}
	}

	private static void collect(Component component, Set<String> ids) {
		if (!ids.add(component.id())) throw new IllegalArgumentException("元件識別值重複: " + component.id());
		if (component instanceof Column column) column.children().forEach(child -> collect(child, ids));
	}

	private static List<Map<String, Object>> flatten(Component component) {
		return Stream.concat(Stream.of(toWire(component)), children(component).stream().flatMap(child -> flatten(child).stream()))
				.toList();
	}

	private static List<Component> children(Component component) {
		return switch (component) {
			case Column column -> column.children();
			case Text ignored -> List.of();
			case CatalogLeaf ignored -> List.of();
		};
	}

	private static Map<String, Object> toWire(Component component) {
		return switch (component) {
			case Column column -> Map.of("id", column.id(), "component", "Column",
					"children", column.children().stream().map(Component::id).toList());
			case Text text -> Map.of("id", text.id(), "component", "Text", "text", text.value().wireValue());
			case CatalogLeaf leaf -> catalogWire(leaf);
		};
	}

	private static Map<String, Object> catalogWire(CatalogLeaf leaf) {
		var wire = new LinkedHashMap<String, Object>();
		wire.put("id", leaf.id());
		wire.put("component", leaf.component());
		wire.put("@catalogId", leaf.catalogId());
		wire.putAll(leaf.properties());
		return Map.copyOf(wire);
	}
}
