package de.kiaim.cinnamon.platform.model.dto;

import de.kiaim.cinnamon.model.configuration.data.ImportConfigurationDTO;
import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

/**
 * Overview of the attribute matching between the uploaded configuration and the data.
 *
 * @author Daniel Preciado-Marquez
 */
@Schema(description = "Overview of the attribute matching between the uploaded configuration and the data.")
@AllArgsConstructor
@Getter
public class AttributeImportOverview {

	/**
	 * The import configuration stored in the database.
	 * The attributes only contain the attributes matched to the data, including the configurations of ignored
	 * attributes. The index refers to the attribute in the data.
	 */
	@Schema(description = "The import configuration. The attributes only contain the attributes matched to the data, including the configurations of ignored attributes. The index refers to the attribute in the data.")
	private final ImportConfigurationDTO importConfiguration;

	/**
	 * Attribute configurations that are only present in the configuration.
	 * Cause an error if they are required, see {@link de.kiaim.cinnamon.model.enumeration.AttributePresence}.
	 */
	@Schema(description = "Attribute configurations that are only present in the configuration. Cause an error if they are required, either by their presence or by handleConfigOnly.")
	private final List<ColumnConfiguration> configOnlyAttributes;

	/**
	 * Attributes that are only present in the data and are missing a configuration.
	 * They are either ignored, see {@link #ignoredAttributes}, or unresolved.
	 */
	@Schema(description = "Attributes that are only present in the data and are missing a configuration. They are either ignored or unresolved.")
	private final List<MissingAttribute> dataOnlyAttributes;

	/**
	 * Indices of the attributes in the data that are not imported.
	 * Can refer to attributes with and without configuration.
	 */
	@Schema(description = "Indices of the attributes in the data that are not imported. Can refer to attributes with and without configuration.")
	private final List<Integer> ignoredAttributes;
}
