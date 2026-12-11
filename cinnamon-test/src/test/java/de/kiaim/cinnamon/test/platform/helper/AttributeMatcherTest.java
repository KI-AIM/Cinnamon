package de.kiaim.cinnamon.test.platform.helper;

import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.data.Data;
import de.kiaim.cinnamon.model.data.DataRow;
import de.kiaim.cinnamon.model.data.DataSet;
import de.kiaim.cinnamon.model.data.StringData;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchingStrategy;
import de.kiaim.cinnamon.model.enumeration.AttributePresence;
import de.kiaim.cinnamon.model.enumeration.HandleConfigOnlyStrategy;
import de.kiaim.cinnamon.model.enumeration.DataScale;
import de.kiaim.cinnamon.model.enumeration.DataType;
import de.kiaim.cinnamon.model.enumeration.TransformationErrorType;
import de.kiaim.cinnamon.platform.exception.ApiException;
import de.kiaim.cinnamon.platform.helper.AttributeMatcher;
import de.kiaim.cinnamon.platform.helper.AttributeMatcher.DataOnlyHandling;
import de.kiaim.cinnamon.platform.model.DataRowTransformationError;
import de.kiaim.cinnamon.platform.model.DataTransformationError;
import de.kiaim.cinnamon.platform.model.TransformationResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class AttributeMatcherTest {

	@Test
	public void matchByNameDoesNotModifyInput() throws ApiException {
		final ColumnConfiguration b = attribute(7, "b");
		final ColumnConfiguration a = attribute(7, "a");

		final var result = match(List.of(b, a), AttributeMatchingStrategy.NAME, List.of("a", "b"),
		                         DataOnlyHandling.KEEP);

		assertEquals(List.of("a", "b"), names(result.matched()));
		assertEquals(List.of(0, 1), result.matched().stream().map(ColumnConfiguration::getIndex).toList());
		assertTrue(result.configOnly().isEmpty());
		assertEquals(7, a.getIndex(), "The input must not be modified!");
		assertEquals(7, b.getIndex(), "The input must not be modified!");
	}

	@Test
	public void matchByIndexUsesHeaderNames() throws ApiException {
		final var result = match(List.of(attribute(0, "x"), attribute(1, "y")), AttributeMatchingStrategy.INDEX,
		                         List.of("a", ""), DataOnlyHandling.KEEP);

		assertEquals(List.of("a", "y"), names(result.matched()));
	}

	@Test
	public void firstMatchWins() throws ApiException {
		final var result = match(List.of(attribute(0, "a"), attribute(0, "b")), AttributeMatchingStrategy.INDEX,
		                         List.of("", ""), DataOnlyHandling.KEEP);

		assertEquals(List.of("a"), names(result.matched()));
		assertEquals(List.of("b"), names(result.configOnly()));
		assertTrue(result.ignored().isEmpty());
	}

	@Test
	public void nameFallsBackToIndexWithoutHeader() throws ApiException {
		final var result = match(List.of(attribute(1, "b")), AttributeMatchingStrategy.NAME, List.of("", ""), DataOnlyHandling.KEEP);

		assertEquals(List.of(1), result.matched().stream().map(ColumnConfiguration::getIndex).toList());
	}

	@Test
	public void estimationOnlyCalledForUnresolvedAttributes() throws ApiException {
		final var result = AttributeMatcher.match(List.of(attribute(0, "a"), ignoreOnly("b")),
		                                          AttributeMatchingStrategy.NAME, List.of("a", "b"),
		                                          DataOnlyHandling.ESTIMATE,
		                                          () -> fail("Estimation must not be called!"));
		assertEquals(1, result.matched().size());
		assertEquals(List.of(1), result.ignored());

		final DataConfiguration estimation = new DataConfiguration();
		estimation.setConfigurations(new ArrayList<>(List.of(attribute(0, "estimated_a"), attribute(1, "b"))));
		final var estimated = AttributeMatcher.match(List.of(attribute(0, "a")), AttributeMatchingStrategy.NAME,
		                                             List.of("a", "b"), DataOnlyHandling.ESTIMATE,
		                                             () -> estimation);
		assertEquals(List.of("a", "b"), names(estimated.matched()));
	}

	@Test
	public void ignoredAttributesKeepTheirConfiguration() throws ApiException {
		final ColumnConfiguration b = attribute(1, "b");
		b.setPresence(AttributePresence.IGNORED);
		final var result = match(List.of(attribute(0, "a"), b, ignoreOnly("c"), ignoreOnly("unknown")),
		                         AttributeMatchingStrategy.NAME, List.of("a", "b", "c"), DataOnlyHandling.KEEP);

		// Configurations without type only ignore the attribute
		assertEquals(List.of("a", "b"), names(result.matched()));
		assertEquals(AttributePresence.IGNORED, result.matched().get(1).getPresence());
		assertEquals(List.of(1, 2), result.ignored());
		assertEquals(List.of("unknown"), names(result.configOnly()));
		assertTrue(AttributeMatcher.getUnresolved(result.matched(), result.ignored(), 3).isEmpty());
	}

	@Test
	public void presenceOverridesConfigOnlyStrategy() {
		final ColumnConfiguration attribute = attribute(0, "a");
		assertTrue(AttributeMatcher.isRequired(attribute, HandleConfigOnlyStrategy.ERROR));
		assertFalse(AttributeMatcher.isRequired(attribute, HandleConfigOnlyStrategy.IGNORE));

		attribute.setPresence(AttributePresence.REQUIRED);
		assertTrue(AttributeMatcher.isRequired(attribute, HandleConfigOnlyStrategy.IGNORE));

		attribute.setPresence(AttributePresence.OPTIONAL);
		assertFalse(AttributeMatcher.isRequired(attribute, HandleConfigOnlyStrategy.ERROR));

		attribute.setPresence(AttributePresence.IGNORED);
		assertFalse(AttributeMatcher.isRequired(attribute, HandleConfigOnlyStrategy.ERROR));
	}

	@Test
	public void ignoreDataOnly() throws ApiException {
		final var result = match(List.of(attribute(1, "b")), AttributeMatchingStrategy.NAME, List.of("a", "b", "c"), DataOnlyHandling.IGNORE);

		assertEquals(List.of(0, 2), result.ignored());
	}

	@Test
	public void dataSetConfigurationIsReIndexed() {
		final List<ColumnConfiguration> matched = List.of(attribute(0, "a"), attribute(1, "b"), attribute(3, "d"));
		matched.get(0).setPresence(AttributePresence.OPTIONAL);

		final DataConfiguration dataSet = AttributeMatcher.toDataSetConfiguration(matched, Set.of(1));
		assertEquals(List.of("a", "d"), names(dataSet.getConfigurations()));
		assertNull(dataSet.getConfigurations().get(0).getPresence(), "The dataset must not contain the presence!");
		assertEquals(List.of(0, 1), dataSet.getConfigurations().stream().map(ColumnConfiguration::getIndex).toList());
		assertEquals(List.of(0, 3), AttributeMatcher.getSourceIndices(matched, Set.of(1)));
		assertEquals(3, matched.get(2).getIndex(), "The input must not be modified!");

		final DataConfiguration read = AttributeMatcher.toReadConfiguration(matched, Set.of(1),
		                                                                    List.of("a", "b", "c", "d"));
		assertEquals(List.of("a", "b", "c", "d"), names(read.getConfigurations()));
		assertEquals(DataType.STRING, read.getConfigurations().get(1).getType());
	}

	@Test
	public void projectTransformationResult() {
		final List<Data> row = new ArrayList<>(List.of(new StringData("a"), new StringData("b"), new StringData("c")));
		final DataRowTransformationError rowError = new DataRowTransformationError(0);
		rowError.addError(new DataTransformationError(1, TransformationErrorType.FORMAT_ERROR, "x"));
		rowError.addError(new DataTransformationError(2, TransformationErrorType.FORMAT_ERROR, "y"));
		final DataRowTransformationError droppedError = new DataRowTransformationError(1);
		droppedError.addError(new DataTransformationError(1, TransformationErrorType.FORMAT_ERROR, "z"));

		final DataConfiguration dataSetConfiguration = AttributeMatcher.toDataSetConfiguration(
				List.of(attribute(0, "a"), attribute(2, "c")), Set.of());
		final TransformationResult result = AttributeMatcher.project(
				new TransformationResult(new DataSet(new ArrayList<>(List.of(new DataRow(row))), new DataConfiguration()),
				                         new ArrayList<>(List.of(rowError, droppedError))),
				List.of(0, 2), dataSetConfiguration);

		assertEquals(List.of(List.of("a", "c")), result.getDataSet().getData());
		assertEquals(1, result.getTransformationErrors().size());
		assertEquals(List.of(new DataTransformationError(1, TransformationErrorType.FORMAT_ERROR, "y")),
		             result.getTransformationErrors().get(0).getDataTransformationErrors());
	}

	private AttributeMatcher.Result match(final List<ColumnConfiguration> attributes,
	                                      final AttributeMatchingStrategy strategy,
	                                      final List<String> attributesInData,
	                                      final DataOnlyHandling dataOnly) throws ApiException {
		return AttributeMatcher.match(attributes, strategy, attributesInData, dataOnly, null);
	}

	private List<String> names(final List<ColumnConfiguration> attributes) {
		return attributes.stream().map(ColumnConfiguration::getName).toList();
	}

	private ColumnConfiguration ignoreOnly(final String name) {
		final ColumnConfiguration attribute = new ColumnConfiguration(null, name, null, null, new ArrayList<>());
		attribute.setPresence(AttributePresence.IGNORED);
		return attribute;
	}

	private ColumnConfiguration attribute(final int index, final String name) {
		return new ColumnConfiguration(index, name, DataType.STRING, DataScale.NOMINAL, new ArrayList<>());
	}
}
