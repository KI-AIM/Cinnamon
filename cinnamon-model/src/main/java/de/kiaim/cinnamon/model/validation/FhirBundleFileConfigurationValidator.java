package de.kiaim.cinnamon.model.validation;

import de.kiaim.cinnamon.model.configuration.data.file.FhirBundleFileConfiguration;
import de.kiaim.cinnamon.model.configuration.data.file.FhirJoinedResource;
import de.kiaim.cinnamon.model.configuration.data.file.FhirWideConfiguration;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates that the configuration required by the layout of a {@link FhirBundleFileConfiguration} is set.
 * For the wide layout, additionally validates that each resource type is joined at most once
 * and that the patient, which is the anchor of each row, is not joined.
 * The content of the nested configurations is validated by their own constraints.
 *
 * @author Daniel Preciado-Marquez
 */
public class FhirBundleFileConfigurationValidator
		implements ConstraintValidator<FhirBundleFileConfigurationValid, FhirBundleFileConfiguration> {

	/**
	 * Resource type of the anchor of the wide layout.
	 */
	public static final String ANCHOR_RESOURCE_TYPE = "Patient";

	@Override
	public boolean isValid(@Nullable final FhirBundleFileConfiguration value,
	                       final ConstraintValidatorContext context) {
		// A missing layout is reported by the @NotNull constraint of the field
		if (value == null || value.getLayout() == null) {
			return true;
		}

		context.disableDefaultConstraintViolation();

		return switch (value.getLayout()) {
			case SINGLE -> validateSingle(value, context);
			case WIDE -> validateWide(value.getWideConfiguration(), context);
		};
	}

	private boolean validateSingle(final FhirBundleFileConfiguration value, final ConstraintValidatorContext context) {
		final String resourceType = value.getResourceType();
		if (resourceType == null || resourceType.isBlank()) {
			context.buildConstraintViolationWithTemplate("Resource type must be present")
			       .addPropertyNode("resourceType")
			       .addConstraintViolation();
			return false;
		}
		return true;
	}

	private boolean validateWide(@Nullable final FhirWideConfiguration wideConfiguration,
	                             final ConstraintValidatorContext context) {
		if (wideConfiguration == null) {
			context.buildConstraintViolationWithTemplate("Wide configuration must be present for the WIDE layout")
			       .addPropertyNode("wideConfiguration")
			       .addConstraintViolation();
			return false;
		}

		boolean valid = true;
		final Set<String> joinedTypes = new HashSet<>();
		final List<FhirJoinedResource> joinedResources = wideConfiguration.getJoinedResources();
		for (int i = 0; i < joinedResources.size(); i++) {
			final FhirJoinedResource joinedResource = joinedResources.get(i);
			// Null entries and blank types are reported by the constraints of the list and the joined resource
			if (joinedResource == null || joinedResource.getResourceType().isBlank()) {
				continue;
			}

			final String resourceType = joinedResource.getResourceType();
			final String message;
			if (ANCHOR_RESOURCE_TYPE.equals(resourceType)) {
				message = "Patient is the anchor of each row and cannot be joined";
			} else if (!joinedTypes.add(resourceType)) {
				message = "Resource type '" + resourceType + "' must only be joined once";
			} else {
				continue;
			}

			context.buildConstraintViolationWithTemplate(message)
			       .addPropertyNode("wideConfiguration")
			       .addPropertyNode("joinedResources")
			       .addPropertyNode("resourceType").inIterable().atIndex(i)
			       .addConstraintViolation();
			valid = false;
		}

		return valid;
	}
}
