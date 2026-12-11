package de.kiaim.cinnamon.platform.model.dto;

import de.kiaim.cinnamon.model.configuration.data.attributes.ColumnConfiguration;
import de.kiaim.cinnamon.model.enumeration.AttributeMatchingStrategy;
import de.kiaim.cinnamon.model.enumeration.HandleConfigOnlyStrategy;
import de.kiaim.cinnamon.model.enumeration.HandleDataOnlyStrategy;
import de.kiaim.cinnamon.model.validation.UniqueColumnIndexConstraint;
import de.kiaim.cinnamon.model.validation.UniqueColumnNamesConstraint;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * Request for replacing the attribute matching of the original data.
 *
 * @author Daniel Preciado-Marquez
 */
@Schema(description = "Request for replacing the attribute matching of the original data.")
@NoArgsConstructor
@Getter @Setter
public class AttributeMatchingRequest {

	/**
	 * Configurations of the attributes matched to the data.
	 * The index refers to the attribute in the data.
	 * Attributes of the data can be missing, they stay unresolved.
	 * Attributes with {@link de.kiaim.cinnamon.model.enumeration.AttributePresence#IGNORED} are not imported,
	 * they do not require a type.
	 * The content of the configurations is not validated to allow storing drafts.
	 */
	@Schema(description = "Configurations of the attributes matched to the data. The index refers to the attribute in the data. Attributes of the data can be missing.")
	@NotNull
	@UniqueColumnIndexConstraint
	@UniqueColumnNamesConstraint
	private List<ColumnConfiguration> attributes = new ArrayList<>();

	/**
	 * Configurations of attributes that are not matched to the data.
	 * Their presence defines whether they cause an error when storing the dataset.
	 */
	@Schema(description = "Configurations of attributes that are not matched to the data. Their presence defines whether they cause an error when storing the dataset.")
	@NotNull
	private List<ColumnConfiguration> unmatchedAttributes = new ArrayList<>();

	/**
	 * New matching strategy, null to keep the current one.
	 * If changed, the configurations of the import configuration are converted to the new strategy
	 * and the attributes are matched again.
	 * Converting to {@link AttributeMatchingStrategy#FHIR_PATH} fails
	 * if attributes with the same FHIR path have different settings.
	 */
	@Schema(description = "New matching strategy, null to keep the current one. If changed, the configurations are converted to the new strategy and the attributes are matched again.")
	@Nullable
	private AttributeMatchingStrategy attributeMatching = null;

	/**
	 * New handling of attributes only present in the configuration, null to keep the current one.
	 */
	@Schema(description = "New handling of attributes only present in the configuration, null to keep the current one.")
	@Nullable
	private HandleConfigOnlyStrategy handleConfigOnly = null;

	/**
	 * New handling of attributes only present in the data, null to keep the current one.
	 * If changed, the attributes are matched again, so the new handling is applied to unresolved attributes.
	 */
	@Schema(description = "New handling of attributes only present in the data, null to keep the current one. If changed, the attributes are matched again.")
	@Nullable
	private HandleDataOnlyStrategy handleDataOnly = null;
}
