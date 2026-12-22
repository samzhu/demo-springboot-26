package com.example.demo.assistant;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.stereotype.Service;

/**
 * 將支援城市轉成 Open-Meteo 查詢，並檢查回應後提供穩定的天氣資料。
 */
@Service
public class WeatherService {

	private static final Logger log = LoggerFactory.getLogger(WeatherService.class);

	private static final String API_URL = "https://api.open-meteo.com/v1/forecast";
	private static final Map<String, Location> CITIES = Map.of(
			"臺北", new Location("臺北", 25.0330, 121.5654),
			"臺中", new Location("臺中", 24.1477, 120.6736),
			"高雄", new Location("高雄", 22.6273, 120.3014));

	private final RestClient client;

	/**
	 * 使用具備連線與讀取逾時的預設 HTTP 用戶端。
	 */
	public WeatherService() {
		this(defaultBuilder());
	}

	/**
	 * 以指定 builder 建立服務，供測試替換 HTTP 用戶端設定。
	 *
	 * @param builder Spring RestClient builder
	 */
	WeatherService(RestClient.Builder builder) {
		this.client = builder.baseUrl(API_URL).build();
	}

	private static RestClient.Builder defaultBuilder() {
		// 連線逾時與讀取逾時分開設定，避免外部服務無回應時長時間佔用請求執行緒。
		var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(3)).build());
		factory.setReadTimeout(Duration.ofSeconds(5));
		return RestClient.builder().requestFactory(factory);
	}

	/**
	 * 查詢單一支援城市的目前天氣，並驗證外部回應的必要欄位。
	 *
	 * @param city 臺北、臺中或高雄（台字也會正規化）
	 * @return 經檢查並轉換成應用程式欄位的目前天氣
	 * @throws IllegalArgumentException 城市不在支援清單
	 * @throws IllegalStateException 回應缺欄位或數值不合理
	 */
	public Current current(String city) {
		Location location = CITIES.get(canonicalCity(city));
		if (location == null) {
			throw new IllegalArgumentException("不支援的城市");
		}

		// 只送出白名單城市座標與明確單位。API 回應再由下方 DTO 對應並驗證。
		WeatherResponse response = client.get()
				.uri(uri -> uri.queryParam("latitude", location.latitude())
						.queryParam("longitude", location.longitude())
						.queryParam("current", "temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m")
						.queryParam("temperature_unit", "celsius")
						.queryParam("wind_speed_unit", "kmh")
						.queryParam("timezone", "Asia/Taipei").build())
				.retrieve().body(WeatherResponse.class);
		if (response == null || response.current() == null) {
			throw new IllegalStateException("Open-Meteo 未回傳目前天氣資料");
		}

		WeatherData data = response.current();
		if (data.time() == null || data.temperature() == null || !Double.isFinite(data.temperature())
				|| data.humidity() == null || data.humidity() < 0 || data.humidity() > 100
				|| data.weatherCode() == null || data.windSpeed() == null
				|| !Double.isFinite(data.windSpeed()) || data.windSpeed() < 0) {
			throw new IllegalStateException("Open-Meteo 目前天氣資料不完整或數值無效");
		}
		Current mapped = new Current(location.name(), data.time(), condition(data.weatherCode()),
				data.temperature(), data.humidity(), data.windSpeed());
		log.debug("已完成 {} 天氣資料欄位轉換", mapped.city());
		return mapped;
	}

	/**
	 * 檢查城市是否在固定清單，供 HTTP 串流開始前先驗證輸入。
	 *
	 * @param city 使用者選取的城市
	 * @return 支援時為 true
	 */
	public static boolean supportsCity(String city) {
		return city != null && CITIES.containsKey(canonicalCity(city));
	}

	private static String canonicalCity(String city) {
		// 接受常見的「台」字寫法，但內部與回傳值統一使用「臺」。
		return city.replace('台', '臺');
	}

	private static String condition(int code) {
		// Open-Meteo 使用 WMO 天氣代碼。此處轉成前端可直接顯示的繁中描述。
		return switch (code) {
			case 0 -> "晴朗";
			case 1 -> "大致晴朗";
			case 2 -> "多雲";
			case 3 -> "陰天";
			case 45, 48 -> "有霧";
			case 51, 53, 55, 56, 57 -> "毛毛雨";
			case 61, 63, 65, 66, 67 -> "下雨";
			case 71, 73, 75, 77 -> "降雪";
			case 80, 81, 82 -> "陣雨";
			case 85, 86 -> "陣雪";
			case 95, 96, 99 -> "雷雨";
			default -> "天氣狀況未分類";
		};
	}

	/**
	 * 對外呈現的目前天氣欄位，與 Open-Meteo 原始 JSON 結構解耦。
	 *
	 * @param city 正規化後的城市名稱
	 * @param time API 回傳的當地時間
	 * @param condition 繁體中文天氣描述
	 * @param temperature 攝氏溫度
	 * @param humidity 相對濕度百分比
	 * @param windSpeed 每小時公里數的風速
	 */
	public record Current(String city, String time, String condition, double temperature, int humidity,
			double windSpeed) {
	}

	/**
	 * 查詢用的白名單座標，避免把任意輸入直接當作外部查詢參數。
	 *
	 * @param name 顯示城市名稱
	 * @param latitude 緯度
	 * @param longitude 經度
	 */
	private record Location(String name, double latitude, double longitude) {
	}

	/**
	 * Open-Meteo 回應的最外層目前天氣物件。
	 *
	 * @param current API 的 current 欄位
	 */
	private record WeatherResponse(WeatherData current) {
	}

	/**
	 * 對應 API 的原始欄位名稱。包裝型別可辨別缺值與合法的零值。
	 *
	 * @param time 氣象資料時間
	 * @param temperature temperature_2m 攝氏溫度
	 * @param humidity relative_humidity_2m 濕度百分比
	 * @param weatherCode weather_code WMO 代碼
	 * @param windSpeed 風速，單位為公里／小時
	 */
	private record WeatherData(String time,
			@JsonProperty("temperature_2m") Double temperature,
			@JsonProperty("relative_humidity_2m") Integer humidity,
			@JsonProperty("weather_code") Integer weatherCode,
			@JsonProperty("wind_speed_10m") Double windSpeed) {
	}
}
