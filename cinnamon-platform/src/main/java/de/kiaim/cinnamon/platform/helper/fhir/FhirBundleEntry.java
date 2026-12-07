package de.kiaim.cinnamon.platform.helper.fhir;

import org.hl7.fhir.r4.model.Resource;
import org.jspecify.annotations.Nullable;

/**
 * A resource of a bundle together with the full URL of its entry, which is needed to resolve references,
 * e.g. {@code urn:uuid:} references in transaction bundles.
 *
 * @param fullUrl  The full URL of the entry, null if the entry has none.
 * @param resource The resource.
 * @author Daniel Preciado-Marquez
 */
public record FhirBundleEntry(@Nullable String fullUrl, Resource resource) {
}
