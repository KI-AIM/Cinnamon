package de.kiaim.cinnamon.platform.model.entity;

import de.kiaim.cinnamon.model.configuration.data.file.FileType;
import io.hypersistence.utils.hibernate.type.json.JsonType;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Type;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Entity class for the file metadata.
 * Attributes only depend on the file and file type.
 *
 * @author Daniel Preciado-Marquez
 */
@Embeddable
@NoArgsConstructor @AllArgsConstructor
@Getter @Setter
public class FileCompatibilityEntity {

    /**
     * The file types that are compatible with the file.
     */
    @Type(JsonType.class)
    @Column(columnDefinition = "json")
    private final Set<FileType> compatibleFileTypes = new HashSet<>();

    /**
     * The resource types contained in the FHIR bundle or NDJSON file.
     * Only relevant for files of type {@link de.kiaim.cinnamon.model.configuration.data.file.FileType#FHIR_BUNDLE} and
     * {@link de.kiaim.cinnamon.model.configuration.data.file.FileType#FHIR_NDJSON}.
     */
    @Type(JsonType.class)
    @Column(columnDefinition = "json")
    @Nullable
    private Set<String> fhirResourceTypes = null;

    /**
     * For each resource type of the FHIR bundle that can be joined to the patient,
     * the maximum number of resources referencing a single patient.
     * Only relevant for files of type {@link de.kiaim.cinnamon.model.configuration.data.file.FileType#FHIR_BUNDLE}.
     */
    @Type(JsonType.class)
    @Column(columnDefinition = "json")
    @Nullable
    private Map<String, Integer> fhirMaxResourcesPerPatient = null;

    /**
     * For each resource type of the FHIR bundle that can be joined to the patient,
     * the total number of resources referencing a patient of the bundle.
     * Only relevant for files of type {@link de.kiaim.cinnamon.model.configuration.data.file.FileType#FHIR_BUNDLE}.
     */
    @Type(JsonType.class)
    @Column(columnDefinition = "json")
    @Nullable
    private Map<String, Integer> fhirResourceCounts = null;

    /**
     * For each resource type of the FHIR bundle that can be joined to the patient,
     * the date and date-time elements usable as sort path, mapped to the number of resources containing them.
     * Only relevant for files of type {@link de.kiaim.cinnamon.model.configuration.data.file.FileType#FHIR_BUNDLE}.
     */
    @Type(JsonType.class)
    @Column(columnDefinition = "json")
    @Nullable
    private Map<String, Map<String, Integer>> fhirSortPaths = null;

}
