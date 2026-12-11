package de.kiaim.cinnamon.platform.model.dto;

import de.kiaim.cinnamon.model.configuration.data.ImportConfigurationDTO;
import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

/**
 * Overview of the attribute matching between the import configuration and the data.
 *
 * @author Daniel Preciado-Marquez
 */
@Schema(description = "Overview of the attribute matching between the import configuration and the data.")
@AllArgsConstructor
@Getter
public class AttributeImportOverview {

	/**
	 * The import configuration as stored in the database.
	 */
	@Schema(description = "The import configuration as stored in the database.")
	private final ImportConfigurationDTO importConfiguration;

	/**
	 * Configurations of the attributes matched to the data, ordered by their index.
	 * The index refers to the attribute in the data.
	 * Contains configurations of ignored attributes with {@link de.kiaim.cinnamon.model.enumeration.AttributePresence#IGNORED}.
	 */
	@Schema(description = "Configurations of the attributes matched to the data. The index refers to the attribute in the data. Contains configurations of ignored attributes.")
	private final List<ColumnConfiguration> matchedAttributes;

	/**
	 * Configurations that do not match any attribute in the data.
	 * Cause an error if they are required, see {@link de.kiaim.cinnamon.model.enumeration.AttributePresence}.
	 */
	@Schema(description = "Configurations that do not match any attribute in the data. Cause an error if they are required, either by their presence or by handleConfigOnly.")
	private final List<ColumnConfiguration> unmatchedAttributes;

	/**
	 * Indices of the attributes in the data that are not imported.
	 * Can refer to attributes with and without configuration.
	 */
	@Schema(description = "Indices of the attributes in the data that are not imported. Can refer to attributes with and without configuration.")
	private final List<Integer> ignoredAttributes;

	/**
	 * All attributes in the data, ordered by their index, including the estimated configuration if available.
	 */
	@Schema(description = "All attributes in the data, ordered by their index, including the estimated configuration if available.")
	private final List<DataAttribute> dataAttributes;
}
