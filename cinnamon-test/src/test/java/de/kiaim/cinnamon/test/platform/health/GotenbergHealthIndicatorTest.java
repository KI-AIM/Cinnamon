package de.kiaim.cinnamon.test.platform.health;

import de.kiaim.cinnamon.platform.health.GotenbergHealthIndicator;
import de.kiaim.cinnamon.platform.model.configuration.CinnamonConfiguration;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

public class GotenbergHealthIndicatorTest {

	private MockWebServer mockGotenberg;
	private CinnamonConfiguration cinnamonConfiguration;
	private GotenbergHealthIndicator indicator;

	@BeforeEach
	public void setUp() throws IOException {
		mockGotenberg = new MockWebServer();
		mockGotenberg.start();

		cinnamonConfiguration = new CinnamonConfiguration();
		cinnamonConfiguration.getReportRenderer().setUrl(mockGotenberg.url("/").toString());
		cinnamonConfiguration.getReportRenderer().setPlatformUrl("http://cinnamon-platform:8080");
		cinnamonConfiguration.getReportRenderer().setHealthTimeout(Duration.ofSeconds(2));

		indicator = new GotenbergHealthIndicator(cinnamonConfiguration, JsonMapper.builder().build());
	}

	@AfterEach
	public void tearDown() {
		mockGotenberg.close();
	}

	@Test
	public void testHealthUp() throws InterruptedException {
		mockGotenberg.enqueue(jsonResponse(200, """
				{"status":"up","details":{"chromium":{"status":"up","timestamp":"2026-11-30T10:00:00Z"}}}"""));

		var health = indicator.health();
		assertEquals("UP", health.getStatus().getCode());
		assertInstanceOf(Map.class, health.getDetails().get("chromium"));
		assertEquals("/health", mockGotenberg.takeRequest().getUrl().encodedPath());
	}

	@Test
	public void testHealthDown() {
		mockGotenberg.enqueue(jsonResponse(503, """
				{"status":"down","details":{"chromium":{"status":"down","error":"browser crashed"}}}"""));

		var health = indicator.health();
		assertEquals("DOWN", health.getStatus().getCode());
		assertInstanceOf(Map.class, health.getDetails().get("chromium"));
	}

	@Test
	public void testHealthDownNotFound() {
		mockGotenberg.enqueue(new MockResponse.Builder()
				                      .addHeader("Content-Type", MediaType.TEXT_PLAIN_VALUE)
				                      .code(404)
				                      .body("NOT FOUND")
				                      .build());

		var health = indicator.health();
		assertEquals("DOWN", health.getStatus().getCode());
	}

	@Test
	public void testHealthDownNoConnection() {
		mockGotenberg.close();

		var health = indicator.health();
		assertEquals("DOWN", health.getStatus().getCode());
	}

	@Test
	public void testHealthUnknownIfDisabled() {
		cinnamonConfiguration.getReportRenderer().setUrl("");

		var health = indicator.health();
		assertEquals("UNKNOWN", health.getStatus().getCode());
		assertEquals(false, health.getDetails().get("enabled"));
		assertEquals(0, mockGotenberg.getRequestCount());
	}

	private static MockResponse jsonResponse(final int code, final String body) {
		return new MockResponse.Builder()
				.addHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
				.code(code)
				.body(body)
				.build();
	}
}
