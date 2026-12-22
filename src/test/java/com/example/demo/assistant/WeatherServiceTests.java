package com.example.demo.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** 用攔截式 HTTP mock 驗證 Open-Meteo 回應欄位如何轉成臺灣用語。 */
class WeatherServiceTests {

	@Test
	void currentMapsOpenMeteoResponseToTaiwaneseWeather() {
		RestClient.Builder builder = RestClient.builder().baseUrl("https://api.open-meteo.com/v1/forecast");
		// 綁定 mock server 後，呼叫仍走 RestClient 的 HTTP 序列化路徑，但不連外網。
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		server.expect(requestTo("https://api.open-meteo.com/v1/forecast?latitude=25.033&longitude=121.5654"
				+ "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m"
				+ "&temperature_unit=celsius&wind_speed_unit=kmh&timezone=Asia/Taipei"))
				.andRespond(withSuccess("""
						{"current":{"time":"2026-12-22T22:15","temperature_2m":17.9,
						"relative_humidity_2m":84,"weather_code":0,"wind_speed_10m":10.0}}
						""", MediaType.APPLICATION_JSON));

		WeatherService service = new WeatherService(builder);

		assertThat(service.current("台北"))
				.isEqualTo(new WeatherService.Current("臺北", "2026-12-22T22:15", "晴朗", 17.9, 84, 10.0));
		server.verify();
	}
}
