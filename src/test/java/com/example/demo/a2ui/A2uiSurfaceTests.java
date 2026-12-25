package com.example.demo.a2ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** 驗證教學型 A2UI 元件樹的建構規則與輸出。 */
class A2uiSurfaceTests {

	@Test
	void flattensNestedTreeIntoOrderedIdReferences() {
		var surface = A2uiSurface.create("assistant", Column.of("root",
				Text.of("heading", "任務建議"), Column.of("group", Text.of("detail", "安排時程"))));

		var components = surface.messages().get(1).get("updateComponents");
		assertThat(components).isInstanceOf(Map.class);
		assertThat(((Map<?, ?>) components).get("components")).isEqualTo(List.of(
				Map.of("id", "root", "component", "Column", "children", List.of("heading", "group")),
				Map.of("id", "heading", "component", "Text", "text", "任務建議"),
				Map.of("id", "group", "component", "Column", "children", List.of("detail")),
				Map.of("id", "detail", "component", "Text", "text", "安排時程")));
	}

	@Test
	void preservesTwoCatalogsOnOneSurface() {
		var basic = Text.of("weather", "臺北天氣");
		var custom = new CatalogLeaf("step1", "SuggestionStep", "urn:dayfold:todo:v1", Map.of("title", "查詢交通"));
		var surface = A2uiSurface.create("assistant", Column.of("root", basic, custom));

		var components = (List<?>) ((Map<?, ?>) surface.messages().get(1)
				.get("updateComponents")).get("components");
		assertThat(((Map<?, ?>) components.get(1)).get("component")).isEqualTo("Text");
		var customComponent = (Map<?, ?>) components.get(2);
		assertThat(customComponent.get("component")).isEqualTo("SuggestionStep");
		assertThat(customComponent.get("@catalogId")).isEqualTo("urn:dayfold:todo:v1");
		assertThat(customComponent.get("title")).isEqualTo("查詢交通");
	}

	@Test
	void bindsTextToDataModelAndBuildsTypedDataUpdate() {
		var surface = A2uiSurface.create("weather", Column.of("root", Text.bound("city", "/weather/city")));
		var component = (Map<?, ?>) ((List<?>) ((Map<?, ?>) surface.messages().get(1)
				.get("updateComponents")).get("components")).get(1);
		assertThat(component.get("text")).isEqualTo(Map.of("@path", "/weather/city"));
		assertThat(A2uiSurface.updateDataModel("weather", "/weather", Map.of("city", "臺北")))
				.isEqualTo(Map.of("version", "1.0", "updateDataModel", Map.of(
						"surfaceId", "weather", "path", "/weather", "value", Map.of("city", "臺北"))));
		assertThatIllegalArgumentException().isThrownBy(() -> Text.bound("city", "weather/city"));
		assertThatIllegalArgumentException().isThrownBy(() ->
				A2uiSurface.updateDataModel("weather", "weather", Map.of("city", "臺北")));
	}

	@Test
	void canInitializeAndReturnSurfaceDataModel() {
		var surface = A2uiSurface.create("assistant", Column.of("root", Text.of("label", "step")));
		var createSurface = (Map<?, ?>) surface.messages(true,
				Map.of("selected", Map.of("step1", false))).getFirst().get("createSurface");
		assertThat(createSurface.get("sendDataModel")).isEqualTo(true);
		assertThat(createSurface.get("dataModel")).isEqualTo(Map.of("selected", Map.of("step1", false)));
	}

	@Test
	void rejectsMissingRootAndInvalidOrDuplicateIds() {
		assertThatIllegalArgumentException().isThrownBy(() -> A2uiSurface.create("assistant", Text.of("other", "x")));
		assertThatIllegalArgumentException().isThrownBy(() -> Text.of("1bad", "x"));
		assertThatIllegalArgumentException().isThrownBy(() -> A2uiSurface.create("bad-id", Text.of("root", "x")));
		assertThatIllegalArgumentException().isThrownBy(() -> A2uiSurface.create("assistant",
				Column.of("root", Text.of("same", "a"), Text.of("same", "b"))));
	}

	@Test
	void rejectsMissingRequiredFieldsAndReservedOverrides() {
		assertThatNullPointerException().isThrownBy(() -> Text.of("root", null));
		assertThatIllegalArgumentException().isThrownBy(() -> new CatalogLeaf("step1", "SuggestionStep",
				"urn:dayfold:todo:v1", Map.of("id", "other")));
		assertThatIllegalArgumentException().isThrownBy(() -> new CatalogLeaf("step1", "SuggestionStep",
				"urn:dayfold:todo:v1", Map.of("@foo", "blocked")));
		assertThatIllegalArgumentException().isThrownBy(() -> new CatalogLeaf("root", "Surface",
				"urn:dayfold:todo:v1", Map.of()));
		assertThatIllegalArgumentException().isThrownBy(() -> new CatalogLeaf("root", "Custom",
				A2uiSurface.BASIC_CATALOG, Map.of()));
		assertThatIllegalArgumentException().isThrownBy(() -> new CatalogLeaf("root", "Custom",
				"urn:custom", Map.of("not-valid", "blocked")));
		assertThat(new CatalogLeaf("step1", "SuggestionStep", "urn:dayfold:todo:v1",
				Map.of("title", "查詢交通", "rank", "one")).properties())
				.containsExactlyInAnyOrderEntriesOf(Map.of("title", "查詢交通", "rank", "one"));
	}
}
