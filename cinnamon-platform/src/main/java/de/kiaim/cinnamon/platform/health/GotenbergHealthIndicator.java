package de.kiaim.cinnamon.platform.health;

import de.kiaim.cinnamon.platform.model.configuration.CinnamonConfiguration;
import de.kiaim.cinnamon.platform.model.configuration.ReportRendererConfiguration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.json.JsonMapper;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Health indicator for the Gotenberg instance used for rendering the report on the server side.
 * Queries Gotenberg's {@code /health} endpoint, which reports the status of its modules (e.g. Chromium).
 * If server side rendering is not configured, the status is {@link Status#UNKNOWN},
 * so it does not affect the aggregated health of the platform.
 *
 * @author Daniel Preciado-Marquez
 */
@Component
public class GotenbergHealthIndicator implements HealthIndicator {

	/**
	 * Gotenberg's health route.
	 */
	private static final String HEALTH_ROUTE = "/health";

	private final CinnamonConfiguration cinnamonConfiguration;
	private final JsonMapper jsonMapper;

	public GotenbergHealthIndicator(final CinnamonConfiguration cinnamonConfiguration, final JsonMapper jsonMapper) {
		this.cinnamonConfiguration = cinnamonConfiguration;
		this.jsonMapper = jsonMapper;
	}

	@Override
	public Health health() {
		final ReportRendererConfiguration config = cinnamonConfiguration.getReportRenderer();
		if (!config.isEnabled()) {
			return Health.unknown().withDetail("enabled", false).build();
		}

		final String url = Objects.requireNonNull(config.getUrl());
		Health.Builder builder;

		try {
			final HealthResponse response = WebClient.create(url)
			                                         .get()
			                                         .uri(HEALTH_ROUTE)
			                                         .exchangeToMono(r -> r.bodyToMono(String.class)
			                                                               .defaultIfEmpty("")
			                                                               .map(body -> new HealthResponse(
					                                                               r.statusCode().is2xxSuccessful(),
					                                                               body)))
			                                         .timeout(config.getHealthTimeout())
			                                         .block();
			builder = fromResponse(Objects.requireNonNull(response));
		} catch (final Exception e) {
			builder = Health.down(e);
		}

		return builder.withDetail("enabled", true)
		              .withDetail("url", url)
		              .build();
	}

	/**
	 * Converts the response of Gotenberg's health endpoint.
	 * Gotenberg responds with {@code 200 {"status":"up",...}} or {@code 503 {"status":"down",...}}.
	 *
	 * @param response The response.
	 * @return Builder with status and details.
	 */
	private Health.Builder fromResponse(final HealthResponse response) {
		final Map<?, ?> body = parseBody(response.body());

		final Health.Builder builder;
		if (body != null && body.get("status") instanceof String status) {
			builder = Health.status(status.toUpperCase(Locale.ROOT));
		} else {
			builder = response.successful() ? Health.up() : Health.down();
		}

		if (body != null && body.get("details") instanceof Map<?, ?> details) {
			for (final Map.Entry<?, ?> entry : details.entrySet()) {
				builder.withDetail(String.valueOf(entry.getKey()), entry.getValue());
			}
		}

		return builder;
	}

	@Nullable
	private Map<?, ?> parseBody(final String body) {
		try {
			return jsonMapper.readValue(body, Map.class);
		} catch (final Exception e) {
			return null;
		}
	}

	private record HealthResponse(boolean successful, String body) {
	}
}
