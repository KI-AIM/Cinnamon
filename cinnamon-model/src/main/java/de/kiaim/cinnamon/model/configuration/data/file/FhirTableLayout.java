package de.kiaim.cinnamon.model.configuration.data.file;

/**
 * Layout of the table created from the resources of a FHIR bundle.
 *
 * @author Daniel Preciado-Marquez
 */
public enum FhirTableLayout {
	/**
	 * One row per resource of a single resource type.
	 */
	SINGLE,
	/**
	 * One row per patient, containing the patient and the resources referencing the patient.
	 */
	WIDE,
}
