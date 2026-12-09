package de.kiaim.cinnamon.test.platform.helper;

import de.kiaim.cinnamon.model.configuration.data.attributes.DataConfiguration;
import de.kiaim.cinnamon.model.enumeration.DataType;
import de.kiaim.cinnamon.platform.exception.BadDataConfigurationException;
import de.kiaim.cinnamon.platform.helper.DataschemeGenerator;
import de.kiaim.cinnamon.test.util.DataConfigurationTestHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class DataschemeGeneratorTest {

	private static DataschemeGenerator dataschemeGenerator;

	@BeforeAll
	static void beforeAll() {
		dataschemeGenerator = new DataschemeGenerator();
	}

	@Test
	void createSchema() {
		final DataConfiguration dataConfiguration = DataConfigurationTestHelper.generateDataConfiguration();
		final String query = assertDoesNotThrow(
				() -> dataschemeGenerator.createSchema(dataConfiguration, "data_set_1")
		);

		final String expected = "CREATE TABLE data_set_1(" +
		                        "\"column0_boolean\" boolean," +
		                        "\"column1_date\" date," +
		                        "\"column2_date_time\" timestamp," +
		                        "\"column3_decimal\" numeric," +
		                        "\"column4_integer\" integer," +
		                        "\"column5_string\" character varying," +
		                        "\"is_hold_out\" boolean," +
		                        "\"row_index\" integer" +
		                        ");";

		assertEquals(expected, query);
	}

	@Test
	void toIdentifierKeepsShortNames() {
		final String name = "a".repeat(DataschemeGenerator.MAX_IDENTIFIER_BYTES);
		assertEquals(name, DataschemeGenerator.toIdentifier(name));
	}

	@Test
	void toIdentifierShortensLongNamesUniquely() {
		final String prefix = "Observation[1].code.extension[0].valueCodeableConcept.coding[0]";
		final String code = DataschemeGenerator.toIdentifier(prefix + ".code");
		final String system = DataschemeGenerator.toIdentifier(prefix + ".system");

		assertNotEquals(code, system, "Names with a common prefix must not collide!");
		assertTrue(code.length() <= DataschemeGenerator.MAX_IDENTIFIER_BYTES);
		assertTrue(code.startsWith("Observation[1].code.extension[0]"));
		assertEquals(code, DataschemeGenerator.toIdentifier(prefix + ".code"), "Identifier must be deterministic!");
	}

	@Test
	void toIdentifierDoesNotSplitMultibyteCharacters() {
		final String identifier = DataschemeGenerator.toIdentifier("\u00e4".repeat(40));
		assertTrue(identifier.getBytes(StandardCharsets.UTF_8).length <= DataschemeGenerator.MAX_IDENTIFIER_BYTES);
		assertTrue(identifier.matches("^\u00e4+_[0-9a-f]{16}$"), identifier);
	}

	@Test
	void quoteColumnNameEscapesQuotes() {
		assertEquals("\"a\"\"b\"", DataschemeGenerator.quoteColumnName("a\"b"));
	}

	@Test
	void createSchemaWithUndefinedDataType() {
		final DataConfiguration dataConfiguration = DataConfigurationTestHelper.generateDataConfiguration();
		dataConfiguration.getConfigurations().get(0).setType(DataType.UNDEFINED);
		final BadDataConfigurationException exception = assertThrows(BadDataConfigurationException.class,
				() -> dataschemeGenerator.createSchema(dataConfiguration, "data_set_1")
		);

		assertEquals("PLATFORM_1_9_2", exception.getErrorCode(), "Unexpected error code!");
	}
}
