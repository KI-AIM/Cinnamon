package de.kiaim.cinnamon.platform.model.dto;

import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/**
 * Attribute present in the data.
 *
 * @author Daniel Preciado-Marquez
 */
@Schema(description = "Attribute present in the data.")
@AllArgsConstructor
@Getter
public class DataAttribute {

	/**
	 * The index of the attribute in the data.
	 */
	@Schema(description = "The index of the attribute in the data.")
	private final int index;

	/**
	 * The name of the attribute in the data. Empty if the data has no header.
	 */
	@Schema(description = "The name of the attribute in the data. Empty if the data has no header.")
	private final String name;

	/**
	 * Estimated configuration for the attribute.
	 * Null if no estimation is available, e.g., because all attributes are configured.
	 */
	@Schema(description = "Estimated configuration for the attribute. Null if no estimation is available.")
	@Nullable
	private final ColumnConfiguration estimatedConfiguration;

	/**
	 * Confidence of the estimation between 0 and 1.
	 * Null if no estimation is available.
	 */
	@Schema(description = "Confidence of the estimation between 0 and 1. Null if no estimation is available.")
	@Nullable
	private final Float confidence;
}
