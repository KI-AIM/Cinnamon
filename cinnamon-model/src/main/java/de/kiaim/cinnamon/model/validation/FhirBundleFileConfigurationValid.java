package de.kiaim.cinnamon.model.validation;

import de.kiaim.cinnamon.model.configuration.data.file.FhirBundleFileConfiguration;
import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.*;

/**
 * Validates that the configuration required by the layout of a {@link FhirBundleFileConfiguration} is set.
 *
 * @author Daniel Preciado-Marquez
 */
@Target({ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = FhirBundleFileConfigurationValidator.class)
@Documented
public @interface FhirBundleFileConfigurationValid {
	String message() default "The configuration for the selected layout must be set!";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};
}
