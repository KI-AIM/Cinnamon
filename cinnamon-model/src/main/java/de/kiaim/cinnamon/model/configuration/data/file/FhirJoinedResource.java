package de.kiaim.cinnamon.model.configuration.data.file;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/**
 * A resource type joined to the patient in the {@link FhirTableLayout#WIDE} layout.
 * Each joined resource of a patient is placed in its own group of columns, e.g. {@code Observation[0].status}.
 *
 * @author Daniel Preciado-Marquez
 */
@AllArgsConstructor @NoArgsConstructor
@Getter @Setter
@Schema(description = "A resource type joined to the patient in the wide layout.")
public class FhirJoinedResource {

	/**
	 * Maximum number of resources of one type that can be joined to a patient.
	 */
	public static final int MAX_COUNT_LIMIT = 100;

	/**
	 * The type of the resources to join.
	 */
	@Schema(description = "The type of the resources to join.", example = "Observation")
	@NotBlank(message = "Resource type must be present")
	private String resourceType = "";

	/**
	 * Maximum number of resources joined per patient. Further resources are skipped.
	 */
	@Schema(description = "Maximum number of resources joined per patient. Further resources are skipped.",
	        example = "10")
	@Min(value = 1, message = "Maximum count must be at least 1")
	@Max(value = MAX_COUNT_LIMIT, message = "Maximum count must be at most " + MAX_COUNT_LIMIT)
	private int maxCount = 1;

	/**
	 * Date element the resources are sorted by before applying {@link #maxCount}, e.g. {@code effectiveDateTime}.
	 * Resources are sorted most recent first, resources without a value last,
	 * so the most recent resources are kept.
	 * If null, the order of the bundle is kept.
	 */
	@Schema(description = "Date element the resources are sorted by before applying the maximum count. " +
	                      "Resources are sorted most recent first, so the most recent resources are kept. " +
	                      "If not set, the order of the bundle is kept.", example = "effectiveDateTime")
	@Nullable
	private String sortPath = null;

	/**
	 * Creates a joined resource keeping the order of the bundle.
	 *
	 * @param resourceType The type of the resources to join.
	 * @param maxCount     Maximum number of resources joined per patient.
	 */
	public FhirJoinedResource(final String resourceType, final int maxCount) {
		this(resourceType, maxCount, null);
	}
}
