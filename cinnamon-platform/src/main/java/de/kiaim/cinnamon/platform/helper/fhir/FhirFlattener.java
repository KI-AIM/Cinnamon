package de.kiaim.cinnamon.platform.helper.fhir;

import ca.uhn.fhir.context.BaseRuntimeElementDefinition;
import ca.uhn.fhir.context.FhirContext;
import de.kiaim.cinnamon.model.configuration.data.file.FhirJoinedResource;
import de.kiaim.cinnamon.model.configuration.data.file.FhirWideConfiguration;
import lombok.extern.slf4j.Slf4j;
import org.hl7.fhir.instance.model.api.IBaseResource;
import org.hl7.fhir.r4.model.Base;
import org.hl7.fhir.r4.model.BaseDateTimeType;
import org.hl7.fhir.r4.model.DomainResource;
import org.hl7.fhir.r4.model.Element;
import org.hl7.fhir.r4.model.EnumFactory;
import org.hl7.fhir.r4.model.Enumeration;
import org.hl7.fhir.r4.model.IdType;
import org.hl7.fhir.r4.model.Narrative;
import org.hl7.fhir.r4.model.PrimitiveType;
import org.hl7.fhir.r4.model.Property;
import org.hl7.fhir.r4.model.Reference;
import org.hl7.fhir.r4.model.Resource;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Converts FHIR R4 resources into a flat table and back, using the HAPI object model.
 * <p>
 * Columns are named by the position-based path of a primitive value, e.g. {@code Patient.name[0].given[1]}:
 * <ul>
 *     <li>Indices are only added for repeating elements and are the actual position in the list.</li>
 *     <li>Choice elements are named after the actual type, e.g. {@code Observation.valueQuantity.value}.</li>
 *     <li>The id of a resource contains only the id part, without the resource type, base URL or version.</li>
 *     <li>Extensions of primitive values ({@code _birthDate} in JSON) are placed below the primitive,
 *     e.g. {@code Patient.birthDate.extension[0].url}. They are also kept if the primitive has no value.</li>
 * </ul>
 * Each column carries the FHIR datatype of its values, which is used to derive the Cinnamon data type.
 * <p>
 * Narratives ({@code text.div}) are flattened as plain text using {@link FhirNarrativeText} with the type
 * {@link #NARRATIVE_TYPE}. Narratives without text are removed when unflattening, as FHIR requires a div.
 * <p>
 * In the wide layout ({@link #flattenWide}), each row contains a patient and the resources joined to it.
 * The columns of joined resources are prefixed with the type and position of the resource,
 * e.g. {@code Observation[1].status}, see {@link FhirColumnPath}.
 * <p>
 * Not supported yet: contained resources.
 * <p>
 * The class is thread-safe; HAPI model objects are created per call and the {@link FhirContext} is thread-safe.
 *
 * @author Daniel Preciado-Marquez
 */
@Component
@Slf4j
public class FhirFlattener {

	/**
	 * FHIR type of the narrative text column.
	 */
	public static final String NARRATIVE_TYPE = "xhtml";

	/**
	 * Name of the narrative element, which is not part of the HAPI children.
	 */
	private static final String NARRATIVE_DIV = "div";

	/**
	 * Resource type of the anchor of each row in the wide layout.
	 */
	private static final String PATIENT = "Patient";

	/**
	 * Properties that are not flattened.
	 */
	private static final Set<String> SKIPPED_PROPERTIES = Set.of("contained");

	/**
	 * Properties that are not searched for sort paths, as they do not describe the content of the resource.
	 */
	private static final Set<String> SKIPPED_SORT_PROPERTIES =
			Set.of("contained", "meta", "extension", "modifierExtension");

	/**
	 * Pattern of a path segment with an optional index, e.g. {@code given[1]}.
	 */
	private static final Pattern SEGMENT_PATTERN = Pattern.compile("^([A-Za-z0-9_]+)(?:\\[(\\d+)])?$");

	private final FhirContext fhirContext;

	/**
	 * Cache of resolved properties, keyed by the FHIR type of the parent and the segment name.
	 */
	private final Map<String, ResolvedProperty> propertyCache = new ConcurrentHashMap<>();

	public FhirFlattener(final FhirContext fhirContext) {
		this.fhirContext = fhirContext;
	}

	/**
	 * Flattens the resources of the given type into a table.
	 * Resources of other types are skipped.
	 * The columns are the union of the paths present in the resources, ordered like the elements in the FHIR
	 * specification and by index for repeating elements.
	 *
	 * @param resources    The resources.
	 * @param resourceType The resource type to be included in the table.
	 * @return The table.
	 */
	public FhirTable flatten(final Iterable<? extends IBaseResource> resources, final String resourceType) {
		final Map<String, ColumnInfo> columns = new HashMap<>();
		final List<Map<String, String>> resourceValues = new ArrayList<>();

		for (final IBaseResource resource : resources) {
			if (!(resource instanceof Resource r4Resource) || !resourceType.equals(r4Resource.fhirType())) {
				continue;
			}

			final Map<String, String> values = new HashMap<>();
			walk(r4Resource, resourceType, List.of(), values, columns, WalkOptions.SINGLE);
			resourceValues.add(values);
		}

		return toTable(columns, resourceValues);
	}

	/**
	 * Flattens the bundle into a table with one row per patient, in the order of the bundle.
	 * The resources of the configured types are joined to the patient they reference,
	 * see {@link FhirPatientReferences}. Each joined resource gets its own group of columns,
	 * e.g. {@code Observation[0].status}. Other resource types are skipped.
	 * <p>
	 * As the row links the resources, ids and references are not flattened. They are recreated when unflattening.
	 * Resources that do not reference a patient of the bundle are skipped and counted as orphans.
	 * If a patient has more resources of a type than configured, the resources are sorted by the sort path
	 * (most recent first, missing values last) or kept in the order of the bundle, and the remaining ones are skipped.
	 *
	 * @param entries       The entries of the bundle.
	 * @param configuration The configuration of the joined resources.
	 *                      The sort paths must be {@link #isValidSortPath valid}.
	 * @return The table and statistics about skipped resources.
	 */
	public FhirWideTable flattenWide(final List<FhirBundleEntry> entries, final FhirWideConfiguration configuration) {
		final PatientIndex index = indexPatients(entries);
		final List<Resource> patients = index.patients();
		final Map<String, Integer> patientIndices = index.indices();

		// Group the joined resources by patient and type
		final List<FhirJoinedResource> joinedResources = configuration.getJoinedResources();
		final List<List<List<Resource>>> childrenByType = new ArrayList<>(joinedResources.size());
		final Map<String, Integer> orphans = new LinkedHashMap<>();
		final Map<String, Integer> truncated = new LinkedHashMap<>();
		for (final FhirJoinedResource joinedResource : joinedResources) {
			final String resourceType = joinedResource.getResourceType();
			final List<List<Resource>> childrenByPatient = new ArrayList<>(patients.size());
			for (int i = 0; i < patients.size(); i++) {
				childrenByPatient.add(new ArrayList<>());
			}

			for (final FhirBundleEntry entry : entries) {
				final Resource resource = entry.resource();
				if (!resourceType.equals(resource.fhirType())) {
					continue;
				}

				final Integer patientIndex = FhirPatientReferences.getReference(resource)
				                                                  .map(reference -> resolvePatient(reference,
				                                                                                   patientIndices))
				                                                  .orElse(null);
				if (patientIndex == null) {
					orphans.merge(resourceType, 1, Integer::sum);
				} else {
					childrenByPatient.get(patientIndex).add(resource);
				}
			}

			final String sortPath = joinedResource.getSortPath();
			for (final List<Resource> children : childrenByPatient) {
				if (sortPath != null) {
					// Most recent first, so the most recent resources are kept.
					// The sort is stable, so resources with equal values keep the order of the bundle
					children.sort(Comparator.<Resource, @Nullable Date>comparing(
							child -> getSortValue(child, sortPath), Comparator.nullsLast(Comparator.reverseOrder())));
				}

				final int maxCount = joinedResource.getMaxCount();
				if (children.size() > maxCount) {
					truncated.merge(resourceType, children.size() - maxCount, Integer::sum);
					children.subList(maxCount, children.size()).clear();
				}
			}

			childrenByType.add(childrenByPatient);
		}

		// Flatten one row per patient
		final Map<String, ColumnInfo> columns = new HashMap<>();
		final List<Map<String, String>> rowValues = new ArrayList<>(patients.size());
		for (int patientIndex = 0; patientIndex < patients.size(); patientIndex++) {
			final Map<String, String> values = new HashMap<>();
			walk(patients.get(patientIndex), PATIENT, List.of(new SegmentKey(0, PATIENT, -1)), values, columns,
			     WalkOptions.WIDE);

			for (int typeIndex = 0; typeIndex < joinedResources.size(); typeIndex++) {
				final String resourceType = joinedResources.get(typeIndex).getResourceType();
				final List<Resource> children = childrenByType.get(typeIndex).get(patientIndex);
				for (int childIndex = 0; childIndex < children.size(); childIndex++) {
					walk(children.get(childIndex), FhirColumnPath.prefix(resourceType, childIndex),
					     List.of(new SegmentKey(typeIndex + 1, resourceType, childIndex)), values, columns,
					     WalkOptions.WIDE);
				}
			}

			rowValues.add(values);
		}

		if (!orphans.isEmpty() || !truncated.isEmpty()) {
			log.info("Skipped resources while joining to {} patients. Orphans: {}, exceeding the maximum count: {}",
			         patients.size(), orphans, truncated);
		}

		return new FhirWideTable(toTable(columns, rowValues), Map.copyOf(orphans), Map.copyOf(truncated));
	}

	/**
	 * Analyzes the resources of each type that can be joined to the patient, see {@link FhirPatientReferences},
	 * in a single pass over the bundle. Collects
	 * <ul>
	 *     <li>the maximum number of resources referencing a single patient of the bundle,
	 *     which helps to choose the maximum count of the joined resources in the wide layout,</li>
	 *     <li>the total number of resources referencing a patient of the bundle, and</li>
	 *     <li>the date and date-time elements present in the resources together with the number of resources
	 *     containing them, which can be used as sort path, see {@link #collectSortPaths}.</li>
	 * </ul>
	 * Resources that do not reference a patient of the bundle are not considered,
	 * so a type only containing such resources has a count of 0 and no sort paths.
	 *
	 * @param entries The entries of the bundle.
	 * @return The statistics. Contain only supported types present in the bundle,
	 * empty if the bundle does not contain patients.
	 */
	public FhirPatientResourceStatistics analyzePatientResources(final List<FhirBundleEntry> entries) {
		final PatientIndex index = indexPatients(entries);
		if (index.patients().isEmpty()) {
			return new FhirPatientResourceStatistics(Map.of(), Map.of(), Map.of());
		}

		final Map<String, Map<Integer, Integer>> countsByType = new TreeMap<>();
		final Map<String, Map<String, Integer>> sortPathsByType = new TreeMap<>();
		for (final FhirBundleEntry entry : entries) {
			final Resource resource = entry.resource();
			final String resourceType = resource.fhirType();
			if (!FhirPatientReferences.isSupported(resourceType)) {
				continue;
			}

			final Map<Integer, Integer> counts = countsByType.computeIfAbsent(resourceType, type -> new HashMap<>());
			final Map<String, Integer> sortPaths =
					sortPathsByType.computeIfAbsent(resourceType, type -> new LinkedHashMap<>());

			final Integer patientIndex = FhirPatientReferences.getReference(resource)
			                                                  .map(reference -> resolvePatient(reference,
			                                                                                   index.indices()))
			                                                  .orElse(null);
			if (patientIndex != null) {
				counts.merge(patientIndex, 1, Integer::sum);
				collectSortPaths(resource, "", sortPaths);
			}
		}

		final Map<String, Integer> maxCounts = new LinkedHashMap<>();
		final Map<String, Integer> totalCounts = new LinkedHashMap<>();
		countsByType.forEach((type, counts) -> {
			maxCounts.put(type, counts.values().stream().mapToInt(Integer::intValue).max().orElse(0));
			totalCounts.put(type, counts.values().stream().mapToInt(Integer::intValue).sum());
		});
		return new FhirPatientResourceStatistics(maxCounts, totalCounts, new LinkedHashMap<>(sortPathsByType));
	}

	/**
	 * Checks if the given sort path points to a date or date-time element of the given resource type,
	 * e.g. {@code effectiveDateTime} or {@code period.start}.
	 *
	 * @param resourceType The resource type.
	 * @param sortPath     The path relative to the resource, in the same format as the flattened columns.
	 * @return If resources of the given type can be sorted by the path.
	 */
	public boolean isValidSortPath(final String resourceType, final String sortPath) {
		try {
			// Create the path on an empty resource, which fails for unknown elements
			Base current = (Base) fhirContext.getResourceDefinition(resourceType).newInstance();
			for (final String segment : sortPath.split("\\.", -1)) {
				current = getOrCreateChild(current, segment);
			}
			return current instanceof BaseDateTimeType;
		} catch (final RuntimeException e) {
			return false;
		}
	}

	/**
	 * Builds the table from the collected columns and values.
	 *
	 * @param columns   Collected column information by path.
	 * @param rowValues The values by path of each row.
	 * @return The table.
	 */
	private static FhirTable toTable(final Map<String, ColumnInfo> columns, final List<Map<String, String>> rowValues) {
		final List<Map.Entry<String, ColumnInfo>> sortedColumns =
				columns.entrySet().stream().sorted(Map.Entry.comparingByValue(ColumnInfo.ORDER)).toList();
		final List<String> columnNames = sortedColumns.stream().map(Map.Entry::getKey).toList();
		final List<FhirColumn> fhirColumns = new ArrayList<>(sortedColumns.size());
		for (final Map.Entry<String, ColumnInfo> column : sortedColumns) {
			fhirColumns.add(new FhirColumn(column.getKey(), column.getValue().fhirType(),
			                               column.getValue().allowedCodes()));
		}

		final List<List<@Nullable String>> rows = new ArrayList<>(rowValues.size());
		for (final Map<String, String> values : rowValues) {
			final List<@Nullable String> row = new ArrayList<>(columnNames.size());
			for (final String columnName : columnNames) {
				row.add(values.get(columnName));
			}
			rows.add(row);
		}

		return new FhirTable(fhirColumns, rows);
	}

	/**
	 * Creates a resource from a flattened row.
	 * Values that cannot be set, e.g. because they do not match the FHIR datatype of the path,
	 * are skipped and logged.
	 *
	 * @param resourceType The type of the resource to create.
	 * @param columnNames  The column names containing the paths as created by {@link #flatten}.
	 * @param values       The values of the row, aligned with the column names. Null or empty values are skipped.
	 * @return The resource.
	 */
	public Resource unflatten(final String resourceType, final List<String> columnNames,
	                          final List<@Nullable String> values) {
		final Resource resource = (Resource) fhirContext.getResourceDefinition(resourceType).newInstance();

		for (int i = 0; i < columnNames.size(); i++) {
			final String value = values.get(i);
			if (value == null || value.isEmpty()) {
				continue;
			}

			try {
				setValue(resource, columnNames.get(i), value);
			} catch (final RuntimeException e) {
				log.warn("Skipping value for '{}' that cannot be converted to FHIR: {}", columnNames.get(i),
				         e.getMessage());
			}
		}

		removeNarrativeWithoutText(resource);

		return resource;
	}

	/**
	 * Returns the resource type of the given flattened columns, i.e. the first segment of the paths.
	 *
	 * @param columnNames The column names.
	 * @return The resource type.
	 * @throws IllegalArgumentException If there are no columns or the columns belong to different resource types.
	 */
	public static String getResourceType(final List<String> columnNames) {
		if (columnNames.isEmpty()) {
			throw new IllegalArgumentException("Cannot determine the resource type without columns.");
		}

		final String resourceType = columnNames.get(0).split("\\.", 2)[0];
		for (final String columnName : columnNames) {
			if (!columnName.startsWith(resourceType + ".")) {
				throw new IllegalArgumentException(
						"Column '" + columnName + "' does not belong to the resource type '" + resourceType + "'.");
			}
		}
		return resourceType;
	}

	/**
	 * Checks if the given columns were created by {@link #flattenWide},
	 * i.e. at least one column belongs to a joined resource, e.g. {@code Observation[0].status}.
	 *
	 * @param columnNames The column names.
	 * @return If the columns use the wide layout.
	 */
	public static boolean isWideLayout(final List<String> columnNames) {
		for (final String columnName : columnNames) {
			try {
				if (FhirColumnPath.parse(columnName).hasIndex()) {
					return true;
				}
			} catch (final IllegalArgumentException ignored) {
				// Invalid columns are reported when unflattening
			}
		}
		return false;
	}

	/**
	 * Creates the patient and the joined resources from a row of the wide layout, reversing {@link #flattenWide}.
	 * As ids and references are not flattened, every resource gets a new random UUID as id
	 * and the joined resources reference the patient by {@code Patient/<id>},
	 * see {@link FhirPatientReferences#setReference}.
	 * Joined resources without any value are skipped, as the patient had fewer resources than the maximum count.
	 * The patient is always created.
	 * Values that cannot be set are skipped and logged like in {@link #unflatten}.
	 *
	 * @param columnNames The column names as created by {@link #flattenWide}.
	 * @param values      The values of the row, aligned with the column names. Null or empty values are skipped.
	 * @return The patient followed by the joined resources in the order of the columns.
	 * @throws IllegalArgumentException If a column is not a valid path of the wide layout.
	 */
	public List<Resource> unflattenWide(final List<String> columnNames, final List<@Nullable String> values) {
		// Group the columns by resource, the patient first
		final Map<String, ResourceColumns> groups = new LinkedHashMap<>();
		groups.put(PATIENT, new ResourceColumns(PATIENT));
		for (int i = 0; i < columnNames.size(); i++) {
			final FhirColumnPath path = FhirColumnPath.parse(columnNames.get(i));
			if (path.hasIndex() == PATIENT.equals(path.resourceType())) {
				throw new IllegalArgumentException(
						"Column '" + columnNames.get(i) + "' is not a valid column of the wide layout. " +
						"Only joined resources have an index.");
			}
			if (path.hasIndex() && !FhirPatientReferences.isSupported(path.resourceType())) {
				throw new IllegalArgumentException(
						"Resource type '" + path.resourceType() + "' of column '" + columnNames.get(i) +
						"' cannot be joined to the patient.");
			}

			final ResourceColumns group = groups.computeIfAbsent(path.prefix(),
			                                                     prefix -> new ResourceColumns(path.resourceType()));
			group.columnNames().add(path.resourcePath());
			group.values().add(values.get(i));
		}

		final List<Resource> resources = new ArrayList<>(groups.size());
		final ResourceColumns patientColumns = Objects.requireNonNull(groups.remove(PATIENT));
		final Resource patient = unflatten(PATIENT, patientColumns.columnNames(), patientColumns.values());
		patient.setId(UUID.randomUUID().toString());
		resources.add(patient);
		final String patientReference = PATIENT + "/" + patient.getIdPart();

		for (final ResourceColumns group : groups.values()) {
			if (group.values().stream().allMatch(value -> value == null || value.isEmpty())) {
				continue;
			}

			final Resource resource = unflatten(group.resourceType(), group.columnNames(), group.values());
			if (resource.isEmpty()) {
				// All values were invalid
				continue;
			}

			resource.setId(UUID.randomUUID().toString());
			FhirPatientReferences.setReference(resource, patientReference);
			resources.add(resource);
		}

		return resources;
	}

	/**
	 * Recursively collects all primitive values of the given element.
	 *
	 * @param base    The element.
	 * @param path    The path of the element.
	 * @param key     The sort key of the element.
	 * @param values  Collected values by path.
	 * @param columns Collected column information by path.
	 * @param options Which elements are skipped.
	 */
	private void walk(final Base base, final String path, final List<SegmentKey> key,
	                  final Map<String, String> values, final Map<String, ColumnInfo> columns,
	                  final WalkOptions options) {
		final List<Property> properties = base.children();
		for (int position = 0; position < properties.size(); position++) {
			final Property property = properties.get(position);
			if (!property.hasValues() || SKIPPED_PROPERTIES.contains(property.getName())) {
				continue;
			}
			if (options.skipIds() && base instanceof Resource && "id".equals(property.getName())) {
				continue;
			}

			final boolean repeating = property.getMaxCardinality() > 1;
			final List<Base> propertyValues = property.getValues();
			for (int index = 0; index < propertyValues.size(); index++) {
				final Base value = propertyValues.get(index);
				if (value == null || value.isEmpty()) {
					continue;
				}
				if (options.skipReferences() && value instanceof Reference) {
					continue;
				}

				final String name = getElementName(property, value);
				final String childPath = path + "." + name + (repeating ? "[" + index + "]" : "");
				final List<SegmentKey> childKey = new ArrayList<>(key.size() + 1);
				childKey.addAll(key);
				childKey.add(new SegmentKey(position, name, repeating ? index : -1));

				if (value.isPrimitive()) {
					final String primitiveValue = base instanceof Resource resource && "id".equals(property.getName())
					                              ? resource.getIdElement().getIdPart()
					                              : value.primitiveValue();
					if (primitiveValue != null) {
						columns.putIfAbsent(childPath,
						                    new ColumnInfo(childKey, value.fhirType(), getAllowedCodes(value)));
						values.put(childPath, primitiveValue);
					}

					// Primitives can carry extensions (_birthDate in JSON), even without a value
					if (value instanceof Element element && element.hasExtension()) {
						walk(value, childPath, childKey, values, columns, options);
					}
				} else {
					walk(value, childPath, childKey, values, columns, options);
				}
			}
		}

		// The div of a narrative is not part of the children, add it after the status like in the specification
		if (base instanceof Narrative narrative && narrative.hasDiv()) {
			final String text = FhirNarrativeText.toPlainText(narrative.getDiv());
			if (!text.isEmpty()) {
				final String childPath = path + "." + NARRATIVE_DIV;
				final List<SegmentKey> childKey = new ArrayList<>(key.size() + 1);
				childKey.addAll(key);
				childKey.add(new SegmentKey(properties.size(), NARRATIVE_DIV, -1));
				columns.putIfAbsent(childPath, new ColumnInfo(childKey, NARRATIVE_TYPE, null));
				values.put(childPath, text);
			}
		}
	}

	/**
	 * Collects the patients of the bundle and indexes them by all keys a reference can use:
	 * {@code Patient/<id>} and the full URL of the entry.
	 *
	 * @param entries The entries of the bundle.
	 * @return The patients in the order of the bundle and their indices by key.
	 */
	private static PatientIndex indexPatients(final List<FhirBundleEntry> entries) {
		final List<Resource> patients = new ArrayList<>();
		final Map<String, Integer> patientIndices = new HashMap<>();
		for (final FhirBundleEntry entry : entries) {
			final Resource resource = entry.resource();
			if (!PATIENT.equals(resource.fhirType())) {
				continue;
			}

			final int patientIndex = patients.size();
			patients.add(resource);
			if (resource.getIdElement().hasIdPart()) {
				addPatientKey(patientIndices, PATIENT + "/" + resource.getIdElement().getIdPart(), patientIndex);
			}
			if (entry.fullUrl() != null) {
				addPatientKey(patientIndices, entry.fullUrl(), patientIndex);
			}
		}
		return new PatientIndex(patients, patientIndices);
	}

	/**
	 * Adds a key under which a patient can be referenced. If the key is ambiguous, the first patient is kept.
	 */
	private static void addPatientKey(final Map<String, Integer> patientIndices, final String key,
	                                  final int patientIndex) {
		final Integer existing = patientIndices.putIfAbsent(key, patientIndex);
		if (existing != null && existing != patientIndex) {
			log.warn("Multiple patients can be referenced by '{}', resources are joined to the first one.", key);
		}
	}

	/**
	 * Resolves the reference to the index of a patient.
	 * The reference is first matched exactly against the ids and full URLs of the patients,
	 * which covers relative references, full URLs and {@code urn:uuid:} references.
	 * Otherwise, absolute or versioned references to a patient are matched by their id part,
	 * e.g. {@code https://example.org/fhir/Patient/1/_history/2}.
	 *
	 * @param reference      The literal reference.
	 * @param patientIndices The patient indices by key.
	 * @return The index of the patient or null if the reference does not point to a patient of the bundle.
	 */
	@Nullable
	private static Integer resolvePatient(final String reference, final Map<String, Integer> patientIndices) {
		final Integer exactMatch = patientIndices.get(reference);
		if (exactMatch != null) {
			return exactMatch;
		}

		final IdType id = new IdType(reference);
		if (PATIENT.equals(id.getResourceType()) && id.hasIdPart()) {
			return patientIndices.get(PATIENT + "/" + id.getIdPart());
		}
		return null;
	}

	/**
	 * Returns the value of the date or date-time element at the given path, used for sorting.
	 * Repeating elements without index use the first value.
	 *
	 * @param resource The resource.
	 * @param sortPath The path relative to the resource, see {@link #isValidSortPath}.
	 * @return The value or null if the element is not present.
	 */
	@Nullable
	private Date getSortValue(final Resource resource, final String sortPath) {
		Base current = resource;
		for (final String segment : sortPath.split("\\.", -1)) {
			final Matcher matcher = SEGMENT_PATTERN.matcher(segment);
			if (!matcher.matches()) {
				return null;
			}
			final int index = matcher.group(2) != null ? Integer.parseInt(matcher.group(2)) : 0;

			final ResolvedProperty resolved = resolveProperty(current, matcher.group(1));
			final Property property = current.getNamedProperty(resolved.propertyName());
			if (property == null || property.getValues().size() <= index) {
				return null;
			}

			final Base value = property.getValues().get(index);
			if (value == null ||
			    (resolved.choiceType() != null && !resolved.choiceType().equals(value.fhirType()))) {
				return null;
			}
			current = value;
		}

		return current instanceof BaseDateTimeType dateTime ? dateTime.getValue() : null;
	}

	/**
	 * Collects the paths of the date and date-time elements with a value below the given element
	 * and increments their counts.
	 * Repeating elements and the {@link #SKIPPED_SORT_PROPERTIES} are not searched,
	 * so each path occurs at most once per resource and can be used as sort path, see {@link #isValidSortPath}.
	 *
	 * @param base      The element to search.
	 * @param path      The path of the element relative to the resource, empty for the resource itself.
	 * @param sortPaths The number of resources containing each path, in the order the paths were found.
	 */
	private static void collectSortPaths(final Base base, final String path, final Map<String, Integer> sortPaths) {
		for (final Property property : base.children()) {
			if (!property.hasValues() || property.getMaxCardinality() > 1 ||
			    SKIPPED_SORT_PROPERTIES.contains(property.getName())) {
				continue;
			}

			final Base value = property.getValues().get(0);
			if (value == null) {
				continue;
			}

			final String name = getElementName(property, value);
			final String childPath = path.isEmpty() ? name : path + "." + name;
			if (value instanceof BaseDateTimeType dateTime) {
				if (dateTime.getValue() != null) {
					sortPaths.merge(childPath, 1, Integer::sum);
				}
			} else if (!value.isPrimitive()) {
				collectSortPaths(value, childPath, sortPaths);
			}
		}
	}

	/**
	 * Returns the codes allowed for the given value.
	 * HAPI represents codes with a required binding as {@link Enumeration} of a Java enum containing all codes
	 * of the value set. Other codes are represented as {@code CodeType} and are not restricted.
	 *
	 * @param value The primitive value.
	 * @return The allowed codes or null if the value is not restricted.
	 */
	@Nullable
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static List<String> getAllowedCodes(final Base value) {
		if (!(value instanceof Enumeration<?> enumeration) || enumeration.getValue() == null) {
			return null;
		}
		final Enum<?> constant = enumeration.getValue();

		final EnumFactory factory = enumeration.getEnumFactory();
		final List<String> codes = new ArrayList<>();
		for (final Enum<?> candidate : constant.getDeclaringClass().getEnumConstants()) {
			// HAPI enums contain a NULL constant for unknown codes
			if (candidate.name().equals("NULL")) {
				continue;
			}
			final String code = factory.toCode(candidate);
			if (code != null) {
				codes.add(code);
			}
		}
		return codes.isEmpty() ? null : List.copyOf(codes);
	}

	/**
	 * Returns the element name of the value, resolving choice elements to the actual type,
	 * e.g. {@code value[x]} containing a Quantity becomes {@code valueQuantity}.
	 */
	private static String getElementName(final Property property, final Base value) {
		final String name = property.getName();
		if (!name.endsWith("[x]")) {
			return name;
		}

		final String type = value.fhirType();
		return name.substring(0, name.length() - 3) + Character.toUpperCase(type.charAt(0)) + type.substring(1);
	}

	/**
	 * Sets the value at the given path, creating all intermediate elements.
	 *
	 * @param resource The resource.
	 * @param path     The path as created by {@link #flatten}.
	 * @param value    The value to set.
	 */
	private void setValue(final Resource resource, final String path, final String value) {
		final String[] segments = path.split("\\.");
		if (!segments[0].equals(resource.fhirType())) {
			throw new IllegalArgumentException("Path does not start with the resource type " + resource.fhirType());
		}

		Base current = resource;
		for (int i = 1; i < segments.length - 1; i++) {
			current = getOrCreateChild(current, segments[i]);
		}

		final String lastSegment = segments[segments.length - 1];
		if (current instanceof Narrative narrative && lastSegment.equals(NARRATIVE_DIV)) {
			narrative.setDiv(FhirNarrativeText.toXhtml(value));
			return;
		}
		current = getOrCreateChild(current, lastSegment);

		if (!(current instanceof PrimitiveType<?> primitive)) {
			throw new IllegalArgumentException("Path does not point to a primitive value");
		}

		try {
			primitive.setValueAsString(value);
		} catch (final RuntimeException e) {
			// HAPI keeps the raw string of invalid values (e.g. unknown codes) and would encode it
			clear(primitive);
			throw e;
		}
	}

	/**
	 * Removes the narrative if it has no text.
	 * FHIR requires a div for narratives, but the text column can be empty, e.g. after the anonymization,
	 * while the status is still set.
	 *
	 * @param resource The resource.
	 */
	private static void removeNarrativeWithoutText(final Resource resource) {
		if (resource instanceof DomainResource domainResource && domainResource.hasText() &&
		    !domainResource.getText().hasDiv()) {
			domainResource.setText(null);
		}
	}

	@SuppressWarnings("unchecked")
	private static void clear(final PrimitiveType<?> primitive) {
		((PrimitiveType<Object>) primitive).setValue(null);
	}

	/**
	 * Returns the child of the given element described by the segment, creating it if it does not exist.
	 *
	 * @param parent  The parent element.
	 * @param segment The segment, e.g. {@code name[1]} or {@code valueQuantity}.
	 * @return The child element.
	 */
	private Base getOrCreateChild(final Base parent, final String segment) {
		final Matcher matcher = SEGMENT_PATTERN.matcher(segment);
		if (!matcher.matches()) {
			throw new IllegalArgumentException("Invalid path segment '" + segment + "'");
		}
		final String name = matcher.group(1);
		final int index = matcher.group(2) != null ? Integer.parseInt(matcher.group(2)) : -1;

		final ResolvedProperty property = resolveProperty(parent, name);
		final String propertyName = property.propertyName();

		if (property.choiceType() != null) {
			final List<Base> existing = parent.getNamedProperty(propertyName).getValues();
			if (!existing.isEmpty() && existing.get(0) != null &&
			    property.choiceType().equals(existing.get(0).fhirType())) {
				return existing.get(0);
			}

			final BaseRuntimeElementDefinition<?> definition = fhirContext.getElementDefinition(property.choiceType());
			if (definition == null) {
				throw new IllegalArgumentException("Unknown FHIR type '" + property.choiceType() + "'");
			}
			final Base child = (Base) definition.newInstance();
			parent.setProperty(propertyName, child);
			return child;
		}

		if (index >= 0) {
			while (parent.getNamedProperty(propertyName).getValues().size() <= index) {
				parent.makeProperty(propertyName.hashCode(), propertyName);
			}
			return parent.getNamedProperty(propertyName).getValues().get(index);
		}

		return parent.makeProperty(propertyName.hashCode(), propertyName);
	}

	/**
	 * Resolves the segment name to the property of the parent.
	 * Names of choice elements like {@code valueQuantity} are resolved to the property {@code value[x]}
	 * and the type {@code Quantity}.
	 */
	private ResolvedProperty resolveProperty(final Base parent, final String name) {
		return propertyCache.computeIfAbsent(parent.fhirType() + "." + name, ignored -> {
			final List<Property> children = parent.children();
			for (final Property child : children) {
				if (child.getName().equals(name)) {
					return new ResolvedProperty(name, null);
				}
			}

			for (final Property child : children) {
				final String childName = child.getName();
				if (!childName.endsWith("[x]")) {
					continue;
				}

				final String baseName = childName.substring(0, childName.length() - 3);
				if (!name.startsWith(baseName) || name.length() == baseName.length()) {
					continue;
				}

				final String typeSuffix = name.substring(baseName.length());
				for (final String type : child.getTypeCode().split("\\|")) {
					final String trimmedType = type.trim();
					if (trimmedType.equalsIgnoreCase(typeSuffix)) {
						return new ResolvedProperty(childName, trimmedType);
					}

					// Open types like Extension.value[x] allow any datatype
					if ("*".equals(trimmedType)) {
						final String resolvedType = resolveDatatype(typeSuffix);
						if (resolvedType != null) {
							return new ResolvedProperty(childName, resolvedType);
						}
					}
				}
			}

			throw new IllegalArgumentException("Unknown element '" + name + "' on " + parent.fhirType());
		});
	}

	/**
	 * Resolves the type part of a choice element name to the name of a FHIR datatype.
	 * Complex types are capitalized ({@code Quantity}), primitive types are not ({@code dateTime}).
	 *
	 * @param typeSuffix The type part of the element name, e.g. {@code Quantity} or {@code DateTime}.
	 * @return The FHIR datatype or null if there is no such datatype.
	 */
	@Nullable
	private String resolveDatatype(final String typeSuffix) {
		final String primitiveName = Character.toLowerCase(typeSuffix.charAt(0)) + typeSuffix.substring(1);
		for (final String candidate : List.of(typeSuffix, primitiveName)) {
			final BaseRuntimeElementDefinition<?> definition = fhirContext.getElementDefinition(candidate);
			if (definition != null && definition.getName().equals(candidate)) {
				return candidate;
			}
		}
		return null;
	}

	/**
	 * The columns of one resource in a row of the wide layout.
	 *
	 * @param resourceType The resource type.
	 * @param columnNames  The column names relative to the resource, e.g. {@code Observation.status}.
	 * @param values       The values aligned with the column names.
	 */
	private record ResourceColumns(String resourceType, List<String> columnNames, List<@Nullable String> values) {
		private ResourceColumns(final String resourceType) {
			this(resourceType, new ArrayList<>(), new ArrayList<>());
		}
	}

	/**
	 * The patients of a bundle and the keys they can be referenced by.
	 *
	 * @param patients The patients in the order of the bundle.
	 * @param indices  The index of the patient in {@code patients} by reference key.
	 */
	private record PatientIndex(List<Resource> patients, Map<String, Integer> indices) {
	}

	/**
	 * Elements that are skipped while flattening.
	 *
	 * @param skipIds        If the ids of resources are skipped.
	 * @param skipReferences If all references are skipped.
	 */
	private record WalkOptions(boolean skipIds, boolean skipReferences) {
		/**
		 * Options for the single layout, keeping all elements.
		 */
		private static final WalkOptions SINGLE = new WalkOptions(false, false);

		/**
		 * Options for the wide layout. Ids and references are recreated when unflattening,
		 * so they cannot be invalidated by the anonymization or synthesization.
		 */
		private static final WalkOptions WIDE = new WalkOptions(true, true);
	}

	/**
	 * A resolved property.
	 *
	 * @param propertyName The name of the property, e.g. {@code value[x]}.
	 * @param choiceType   The type for choice elements, e.g. {@code Quantity}, null otherwise.
	 */
	private record ResolvedProperty(String propertyName, @Nullable String choiceType) {
	}

	/**
	 * Sort key of a single path segment.
	 *
	 * @param position The position of the property in the parent's children, following the FHIR specification.
	 * @param name     The element name, distinguishing the types of choice elements.
	 * @param index    The index for repeating elements, -1 otherwise.
	 */
	private record SegmentKey(int position, String name, int index) {
		private static final Comparator<SegmentKey> ORDER = Comparator.comparingInt(SegmentKey::position)
		                                                              .thenComparing(SegmentKey::name)
		                                                              .thenComparingInt(SegmentKey::index);
	}

	/**
	 * Information about a column.
	 *
	 * @param key          The sort key of the path.
	 * @param fhirType     The FHIR datatype of the values.
	 * @param allowedCodes The codes allowed by a required binding, null if the values are not restricted.
	 */
	private record ColumnInfo(List<SegmentKey> key, String fhirType, @Nullable List<String> allowedCodes) {
		private static final Comparator<ColumnInfo> ORDER = (a, b) -> {
			final int length = Math.min(a.key.size(), b.key.size());
			for (int i = 0; i < length; i++) {
				final int result = SegmentKey.ORDER.compare(a.key.get(i), b.key.get(i));
				if (result != 0) {
					return result;
				}
			}
			return Integer.compare(a.key.size(), b.key.size());
		};
	}
}
