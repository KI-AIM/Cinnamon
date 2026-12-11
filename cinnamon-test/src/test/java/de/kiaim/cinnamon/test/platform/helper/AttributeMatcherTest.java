package de.kiaim.cinnamon.test.platform.helper;

import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchOutcome;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchingStrategy;
import de.kiaim.cinnamon.model.enumeration.DataScale;
import de.kiaim.cinnamon.model.enumeration.DataType;
import de.kiaim.cinnamon.platform.exception.ApiException;
import de.kiaim.cinnamon.platform.helper.AttributeMatcher;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class AttributeMatcherTest {

	@Test
	public void matchByNameDoesNotModifyInput() throws ApiException {
		final ColumnConfiguration b = attribute(7, "b");
		final ColumnConfiguration a = attribute(7, "a");

		final var result = AttributeMatcher.match(List.of(b, a), AttributeMatchingStrategy.NAME, List.of("a", "b"),
		                                          null);

		assertEquals(List.of("a", "b"), result.matched().stream().map(ColumnConfiguration::getName).toList());
		assertEquals(List.of(0, 1), result.matched().stream().map(ColumnConfiguration::getIndex).toList());
		assertTrue(result.configOnly().isEmpty());
		assertEquals(7, a.getIndex(), "The input must not be modified!");
		assertEquals(7, b.getIndex(), "The input must not be modified!");
	}

	@Test
	public void matchByIndexUsesHeaderNames() throws ApiException {
		final var result = AttributeMatcher.match(List.of(attribute(0, "x"), attribute(1, "y")),
		                                          AttributeMatchingStrategy.INDEX, List.of("a", ""), null);

		assertEquals(List.of("a", "y"), result.matched().stream().map(ColumnConfiguration::getName).toList());
	}

	@Test
	public void firstMatchWins() throws ApiException {
		final ColumnConfiguration first = attribute(0, "a");
		final ColumnConfiguration second = attribute(0, "b");

		final var result = AttributeMatcher.match(List.of(first, second), AttributeMatchingStrategy.INDEX,
		                                          List.of("", ""), null);

		assertEquals(List.of("a"), result.matched().stream().map(ColumnConfiguration::getName).toList());
		assertEquals(List.of("b"), result.configOnly().stream().map(ColumnConfiguration::getName).toList());
		assertEquals(1, result.results().stream()
		                      .filter(r -> r.getOutcome() == AttributeMatchOutcome.DATA_ONLY).count());
	}

	@Test
	public void nameFallsBackToIndexWithoutHeader() throws ApiException {
		final var result = AttributeMatcher.match(List.of(attribute(1, "b")), AttributeMatchingStrategy.NAME,
		                                          List.of("", ""), null);

		assertEquals(List.of(1), result.matched().stream().map(ColumnConfiguration::getIndex).toList());
	}

	@Test
	public void estimationOnlyCalledForDataOnlyAttributes() throws ApiException {
		final var result = AttributeMatcher.match(List.of(attribute(0, "a")), AttributeMatchingStrategy.NAME,
		                                          List.of("a"), () -> fail("Estimation must not be called!"));
		assertEquals(1, result.matched().size());

		final DataConfiguration estimation = new DataConfiguration();
		estimation.setConfigurations(new ArrayList<>(List.of(attribute(0, "estimated_a"), attribute(1, "b"))));
		final var estimated = AttributeMatcher.match(List.of(attribute(0, "a")), AttributeMatchingStrategy.NAME,
		                                             List.of("a", "b"), () -> estimation);
		assertEquals(List.of("a", "b"), estimated.matched().stream().map(ColumnConfiguration::getName).toList());
	}

	private ColumnConfiguration attribute(final int index, final String name) {
		return new ColumnConfiguration(index, name, DataType.STRING, DataScale.NOMINAL, new ArrayList<>());
	}
}
