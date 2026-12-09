package de.kiaim.cinnamon.test.platform.helper.fhir;

import ca.uhn.fhir.context.FhirContext;
import de.kiaim.cinnamon.model.configuration.data.file.FhirJoinedResource;
import de.kiaim.cinnamon.model.configuration.data.file.FhirWideConfiguration;
import de.kiaim.cinnamon.platform.helper.fhir.FhirBundleEntry;
import de.kiaim.cinnamon.platform.helper.fhir.FhirColumn;
import de.kiaim.cinnamon.platform.helper.fhir.FhirColumnPath;
import de.kiaim.cinnamon.platform.helper.fhir.FhirFlattener;
import de.kiaim.cinnamon.platform.helper.fhir.FhirPatientReferences;
import de.kiaim.cinnamon.platform.helper.fhir.FhirPatientResourceStatistics;
import de.kiaim.cinnamon.platform.helper.fhir.FhirTable;
import de.kiaim.cinnamon.platform.helper.fhir.FhirWideTable;
import de.kiaim.cinnamon.test.util.ResourceHelper;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Resource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for the wide layout of the {@link FhirFlattener} without a Spring context.
 * Uses {@code fhir-bundle-wide.json}, which contains:
 * <ul>
 *     <li>p1: Observations o1 (2024-03-01), o2 (2024-01-15), o3 (2024-02-10), AllergyIntolerance a1,
 *     Encounter e1</li>
 *     <li>p2 (urn:uuid full URL): Observation o4 (absolute reference), Condition c1 (urn:uuid reference)</li>
 *     <li>p3: no resources</li>
 *     <li>Orphan Observations referencing a Group and a missing patient</li>
 * </ul>
 */
public class FhirWideFlattenerTest {

	private static final FhirContext FHIR_CONTEXT = FhirContext.forR4();

	/**
	 * Column of a resource id, e.g. {@code Patient.id} or {@code Observation[0].id}.
	 */
	private static final Pattern ID_COLUMN = Pattern.compile("^[A-Za-z]+(\\[\\d+])?\\.id$");

	private static final Pattern UUID_PATTERN =
			Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

	private final FhirFlattener flattener = new FhirFlattener(FHIR_CONTEXT);

	@Test
	public void oneRowPerPatientInBundleOrder() throws IOException {
		final FhirTable table = flattenWideFixture(joined("Observation", 5)).table();

		assertEquals(3, table.rows().size());
		assertEquals(List.of("female", "male", "other"), columnValues(table, "Patient.gender"));
		assertEquals("MRN-001", value(table, 0, "Patient.identifier[0].value"),
		             "Identifiers are no references and must be kept");
	}

	@Test
	public void resolvesAllReferenceForms() throws IOException {
		final FhirWideTable result = flattenWideFixture(joined("Observation", 5), joined("Condition", 5),
		                                                joined("AllergyIntolerance", 5));
		final FhirTable table = result.table();

		// Relative reference
		assertEquals("73.0", value(table, 0, "Observation[1].valueQuantity.value"));
		// Absolute reference to a patient with an urn:uuid full URL
		assertEquals("181", value(table, 1, "Observation[0].valueQuantity.value"));
		// urn:uuid reference
		assertEquals("38341003", value(table, 1, "Condition[0].code.coding[0].code"));
		// Reference in the patient element instead of subject
		assertEquals("227493005", value(table, 0, "AllergyIntolerance[0].code.coding[0].code"));

		assertNull(value(table, 2, "Observation[0].status"), "p3 has no observations");
		assertEquals(Map.of("Observation", 2), result.orphans());
		assertEquals(Map.of(), result.truncated());
	}

	@Test
	public void keepsBundleOrderAndTruncates() throws IOException {
		final FhirWideTable result = flattenWideFixture(joined("Observation", 2));
		final FhirTable table = result.table();

		assertEquals("71.5", value(table, 0, "Observation[0].valueQuantity.value"));
		assertEquals("73.0", value(table, 0, "Observation[1].valueQuantity.value"));
		assertFalse(table.columnNames().stream().anyMatch(name -> name.startsWith("Observation[2]")));
		assertEquals(Map.of("Observation", 1), result.truncated());
	}

	@Test
	public void sortsBeforeTruncating() throws IOException {
		final FhirWideTable result = flattenWideFixture(new FhirJoinedResource("Observation", 2, "effectiveDateTime"));
		final FhirTable table = result.table();

		// The most recent ones o1 (March) and o3 (February) are kept, o2 (January) is skipped
		assertEquals("71.5", value(table, 0, "Observation[0].valueQuantity.value"));
		assertEquals("72.2", value(table, 0, "Observation[1].valueQuantity.value"));
		assertEquals(Map.of("Observation", 1), result.truncated());
	}

	@Test
	public void sortsMissingValuesLast() throws IOException {
		final var bundle = """
				{"resourceType":"Bundle","type":"collection","entry":[
				  {"resource":{"resourceType":"Patient","id":"p1"}},
				  {"resource":{"resourceType":"Encounter","id":"e1","status":"finished",
				    "class":{"code":"AMB"},"subject":{"reference":"Patient/p1"}}},
				  {"resource":{"resourceType":"Encounter","id":"e2","status":"planned",
				    "class":{"code":"AMB"},"subject":{"reference":"Patient/p1"},"period":{"start":"2024-05-01"}}},
				  {"resource":{"resourceType":"Encounter","id":"e3","status":"cancelled",
				    "class":{"code":"AMB"},"subject":{"reference":"Patient/p1"},"period":{"start":"2023-05-01"}}}
				]}""";

		final FhirTable table = flattener.flattenWide(entries(bundle), configuration(
				new FhirJoinedResource("Encounter", 3, "period.start"))).table();

		assertEquals(List.of("planned", "cancelled", "finished"),
		             List.of(value(table, 0, "Encounter[0].status"), value(table, 0, "Encounter[1].status"),
		                     value(table, 0, "Encounter[2].status")));
	}

	@Test
	public void skipsIdsAndReferences() throws IOException {
		final FhirTable table = flattenWideFixture(joined("Observation", 5), joined("Condition", 5),
		                                           joined("AllergyIntolerance", 5)).table();

		for (final String columnName : table.columnNames()) {
			assertFalse(ID_COLUMN.matcher(columnName).matches(), "Id column " + columnName);
			assertFalse(columnName.contains(".subject."), "Reference column " + columnName);
			assertFalse(columnName.contains(".patient."), "Reference column " + columnName);
			assertFalse(columnName.contains(".encounter."), "Reference column " + columnName);
			assertFalse(columnName.contains(".performer["), "Reference column " + columnName);
		}
	}

	@Test
	public void ordersColumnsByAnchorThenConfiguredTypeThenIndex() throws IOException {
		final FhirTable table = flattenWideFixture(joined("Condition", 5), joined("Observation", 5)).table();

		final List<String> prefixes = new ArrayList<>(new LinkedHashSet<>(
				table.columnNames().stream().map(name -> FhirColumnPath.parse(name).prefix()).toList()));
		assertEquals(List.of("Patient", "Condition[0]", "Observation[0]", "Observation[1]", "Observation[2]"),
		             prefixes);

		// Inside a resource, the order of the specification is kept
		final List<String> observationColumns = table.columnNames().stream()
		                                             .filter(name -> name.startsWith("Observation[0]."))
		                                             .toList();
		assertTrue(observationColumns.indexOf("Observation[0].status") <
		           observationColumns.indexOf("Observation[0].valueQuantity.value"));
	}

	@Test
	public void keepsFhirTypesOfJoinedColumns() throws IOException {
		final FhirTable table = flattenWideFixture(joined("Observation", 5)).table();

		assertEquals("dateTime", column(table, "Observation[0].effectiveDateTime").fhirType());
		assertEquals("decimal", column(table, "Observation[0].valueQuantity.value").fhirType());
		assertEquals("date", column(table, "Patient.birthDate").fhirType());
		assertNotNull(column(table, "Observation[0].status").allowedCodes(), "Required bindings are kept");
	}

	@Test
	public void columnsCanBeParsed() throws IOException {
		final FhirTable table = flattenWideFixture(joined("Observation", 5), joined("Condition", 5)).table();

		for (final String columnName : table.columnNames()) {
			final FhirColumnPath path = FhirColumnPath.parse(columnName);
			assertEquals(columnName, path.prefix() + "." + path.elementPath());
			assertEquals("Patient".equals(path.resourceType()), !path.hasIndex(), columnName);
			assertTrue(Set.of("Patient", "Observation", "Condition").contains(path.resourceType()), columnName);
		}
	}

	@Test
	public void resolvesByIdWhenFullUrlDiffers() throws IOException {
		// The full URL of the patient in this bundle does not match its id, the observations reference the id
		final var result = flattener.flattenWide(entries(ResourceHelper.loadFhirBundleAsString()),
		                                         configuration(joined("Observation", 100)));

		assertEquals(1, result.table().rows().size());
		assertEquals(Map.of(), result.orphans());
		assertNotNull(value(result.table(), 0, "Observation[19].status"));
	}

	@Test
	public void unflattenWideRoundTrip() throws IOException {
		final FhirWideConfiguration configuration = configuration(joined("Observation", 5), joined("Condition", 5),
		                                                          joined("AllergyIntolerance", 5),
		                                                          joined("Encounter", 5));
		final FhirTable table = flattener.flattenWide(entries(ResourceHelper.loadFhirBundleWideAsString()),
		                                              configuration).table();

		final List<FhirBundleEntry> rebuilt = new ArrayList<>();
		final List<List<Resource>> resourcesByRow = new ArrayList<>();
		for (final List<@Nullable String> row : table.rows()) {
			final List<Resource> resources = flattener.unflattenWide(table.columnNames(), row);
			resourcesByRow.add(resources);
			resources.forEach(resource -> rebuilt.add(new FhirBundleEntry(null, resource)));
		}

		// p1: patient, 3 observations, 1 encounter, 1 allergy; p2: patient, 1 observation, 1 condition; p3: patient
		assertEquals(List.of(6, 3, 1), resourcesByRow.stream().map(List::size).toList());

		final Set<String> ids = new LinkedHashSet<>();
		for (final List<Resource> resources : resourcesByRow) {
			final Resource patient = resources.get(0);
			assertEquals("Patient", patient.fhirType());
			for (final Resource resource : resources) {
				assertTrue(UUID_PATTERN.matcher(resource.getIdPart()).matches(), resource.getIdPart());
				assertTrue(ids.add(resource.getIdPart()), "Ids are unique");
			}
			for (final Resource child : resources.subList(1, resources.size())) {
				assertEquals(Optional.of("Patient/" + patient.getIdPart()), FhirPatientReferences.getReference(child));
			}
		}

		// Flattening the rebuilt resources results in the same table
		final FhirWideTable reflattened = flattener.flattenWide(rebuilt, configuration);
		assertEquals(Map.of(), reflattened.orphans());
		assertEquals(table.columnNames(), reflattened.table().columnNames());
		assertEquals(table.rows(), reflattened.table().rows());
	}

	@Test
	public void unflattenWideSkipsEmptyResources() {
		final List<String> columnNames = List.of("Patient.gender", "Observation[0].status", "Observation[1].status",
		                                         "Condition[0].clinicalStatus.coding[0].code");
		final List<Resource> resources = flattener.unflattenWide(columnNames,
		                                                         Arrays.asList("male", "final", null, ""));

		assertEquals(List.of("Patient", "Observation"), resources.stream().map(Resource::fhirType).toList());

		final List<Resource> onlyPatient = flattener.unflattenWide(columnNames, Arrays.asList(null, null, null, null));
		assertEquals(1, onlyPatient.size(), "The patient is always created");
		assertEquals("Patient", onlyPatient.get(0).fhirType());
	}

	@Test
	public void unflattenWideInvalidColumns() {
		final List<@Nullable String> values = Arrays.asList("x", "y");
		assertThrows(IllegalArgumentException.class,
		             () -> flattener.unflattenWide(List.of("Patient[0].gender", "Observation[0].status"), values),
		             "The patient has no index");
		assertThrows(IllegalArgumentException.class,
		             () -> flattener.unflattenWide(List.of("Patient.gender", "Observation.status"), values),
		             "Joined resources need an index");
		assertThrows(IllegalArgumentException.class,
		             () -> flattener.unflattenWide(List.of("Patient.gender", "Practitioner[0].active"), values),
		             "Practitioner cannot be joined");
		assertThrows(IllegalArgumentException.class,
		             () -> flattener.unflattenWide(List.of("Patient.gender", "invalid"), values));
	}

	@Test
	public void isWideLayout() {
		assertTrue(FhirFlattener.isWideLayout(List.of("Patient.gender", "Observation[0].status")));
		assertFalse(FhirFlattener.isWideLayout(List.of("Patient.gender", "Patient.name[0].family")));
		assertFalse(FhirFlattener.isWideLayout(List.of("Observation.status")));
		assertFalse(FhirFlattener.isWideLayout(List.of()));
	}

	@Test
	public void countMaxResourcesPerPatient() throws IOException {
		final Map<String, Integer> counts = flattener.analyzePatientResources(
				entries(ResourceHelper.loadFhirBundleWideAsString())).maxResourcesPerPatient();

		// p1 has three observations, the orphaned observations are not counted
		assertEquals(Map.of("AllergyIntolerance", 1, "Condition", 1, "Encounter", 1, "Observation", 3), counts);
		assertEquals(List.of("AllergyIntolerance", "Condition", "Encounter", "Observation"),
		             List.copyOf(counts.keySet()), "Sorted by resource type");
	}

	@Test
	public void countResources() throws IOException {
		final Map<String, Integer> counts = flattener.analyzePatientResources(
				entries(ResourceHelper.loadFhirBundleWideAsString())).resourceCounts();

		// Four observations reference a patient of the bundle, the orphaned observations are not counted
		assertEquals(Map.of("AllergyIntolerance", 1, "Condition", 1, "Encounter", 1, "Observation", 4), counts);
	}

	@Test
	public void countMaxResourcesPerPatientEdgeCases() {
		final var orphansOnly = """
				{"resourceType":"Bundle","type":"collection","entry":[
				  {"resource":{"resourceType":"Patient","id":"p1"}},
				  {"resource":{"resourceType":"Practitioner","id":"pr1"}},
				  {"resource":{"resourceType":"Condition","id":"c1","subject":{"reference":"Patient/other"},
				               "onsetDateTime":"2020-01-01"}}
				]}""";
		final FhirPatientResourceStatistics orphanStatistics = flattener.analyzePatientResources(entries(orphansOnly));
		assertEquals(Map.of("Condition", 0), orphanStatistics.maxResourcesPerPatient(),
		             "Unsupported types are skipped, types with only orphans have a count of 0");
		assertEquals(Map.of("Condition", 0), orphanStatistics.resourceCounts());
		assertEquals(Map.of("Condition", Map.of()), orphanStatistics.sortPaths(),
		             "Orphans do not contribute sort paths");

		final var withoutPatients = """
				{"resourceType":"Bundle","type":"collection","entry":[
				  {"resource":{"resourceType":"Condition","id":"c1","subject":{"reference":"Patient/p1"}}}
				]}""";
		final FhirPatientResourceStatistics noPatientStatistics =
				flattener.analyzePatientResources(entries(withoutPatients));
		assertEquals(Map.of(), noPatientStatistics.maxResourcesPerPatient());
		assertEquals(Map.of(), noPatientStatistics.resourceCounts());
		assertEquals(Map.of(), noPatientStatistics.sortPaths());
	}

	@Test
	public void collectSortPaths() throws IOException {
		final Map<String, Map<String, Integer>> sortPaths = flattener.analyzePatientResources(
				entries(ResourceHelper.loadFhirBundleWideAsString())).sortPaths();

		// The orphaned observations are not counted
		assertEquals(Map.of("AllergyIntolerance", Map.of(),
		                    "Condition", Map.of("onsetDateTime", 1),
		                    "Encounter", Map.of("period.start", 1, "period.end", 1),
		                    "Observation", Map.of("effectiveDateTime", 4)),
		             sortPaths);
		assertEquals(List.of("period.start", "period.end"), List.copyOf(sortPaths.get("Encounter").keySet()),
		             "Paths are in the order of the elements");

		sortPaths.forEach((type, paths) -> paths.keySet().forEach(
				path -> assertTrue(flattener.isValidSortPath(type, path), type + "." + path)));
	}

	@Test
	public void collectSortPathsSkipsRepeatingAndMetadata() {
		final var bundle = """
				{"resourceType":"Bundle","type":"collection","entry":[
				  {"resource":{"resourceType":"Patient","id":"p1"}},
				  {"resource":{"resourceType":"Observation","id":"o1","status":"final",
				               "meta":{"lastUpdated":"2024-01-01T00:00:00Z"},
				               "extension":[{"url":"https://example.org/ext","valueDateTime":"2024-01-01"}],
				               "subject":{"reference":"Patient/p1"},
				               "effectivePeriod":{"start":"2024-01-01"},
				               "issued":"2024-01-02T00:00:00Z",
				               "component":[{"code":{"text":"c"},"valueDateTime":"2024-01-03"}]}},
				  {"resource":{"resourceType":"Observation","id":"o2","status":"final",
				               "subject":{"reference":"Patient/p1"},
				               "issued":"2024-01-04T00:00:00Z"}}
				]}""";

		final Map<String, Integer> sortPaths =
				flattener.analyzePatientResources(entries(bundle)).sortPaths().get("Observation");

		assertEquals(Map.of("effectivePeriod.start", 1, "issued", 2), sortPaths,
		             "Meta, extensions and repeating elements are skipped");
	}

	@Test
	public void bundleWithoutPatients() {
		final var bundle = """
				{"resourceType":"Bundle","type":"collection","entry":[
				  {"resource":{"resourceType":"Observation","status":"final","code":{"text":"x"},
				    "subject":{"reference":"Patient/p1"}}}
				]}""";

		final FhirWideTable result = flattener.flattenWide(entries(bundle), configuration(joined("Observation", 1)));

		assertTrue(result.table().rows().isEmpty());
		assertTrue(result.table().columns().isEmpty());
		assertEquals(Map.of("Observation", 1), result.orphans());
	}

	@Test
	public void singleLayoutStillContainsIdsAndReferences() throws IOException {
		final Bundle bundle = FHIR_CONTEXT.newJsonParser()
		                                  .parseResource(Bundle.class, ResourceHelper.loadFhirBundleWideAsString());
		final FhirTable table = flattener.flatten(
				bundle.getEntry().stream().map(Bundle.BundleEntryComponent::getResource).toList(), "Observation");

		assertTrue(table.columnNames().contains("Observation.id"));
		assertTrue(table.columnNames().contains("Observation.subject.reference"));
	}

	@Test
	public void isValidSortPath() {
		assertTrue(flattener.isValidSortPath("Observation", "effectiveDateTime"));
		assertTrue(flattener.isValidSortPath("Observation", "issued"), "instant is a date-time type");
		assertTrue(flattener.isValidSortPath("Encounter", "period.start"));
		assertTrue(flattener.isValidSortPath("Condition", "onsetDateTime"));
		assertTrue(flattener.isValidSortPath("Immunization", "occurrenceDateTime"));

		assertFalse(flattener.isValidSortPath("Observation", "status"), "Not a date");
		assertFalse(flattener.isValidSortPath("Observation", "effectivePeriod"), "Not a primitive");
		assertFalse(flattener.isValidSortPath("Observation", "unknown"));
		assertFalse(flattener.isValidSortPath("Observation", ""));
		assertFalse(flattener.isValidSortPath("Observation", "effectiveDateTime."));
		assertFalse(flattener.isValidSortPath("NoResource", "effectiveDateTime"));
	}

	@Test
	public void sortPathsOfferedByTheFrontendAreValid() {
		// Must match FHIR_SORT_PATHS in upload-file.component.ts
		final Map<String, List<String>> sortPaths = Map.of(
				"AllergyIntolerance", List.of("recordedDate", "onsetDateTime", "lastOccurrence"),
				"Condition", List.of("recordedDate", "onsetDateTime", "abatementDateTime"),
				"DiagnosticReport", List.of("effectiveDateTime", "issued"),
				"Encounter", List.of("period.start", "period.end"),
				"Immunization", List.of("occurrenceDateTime", "recorded"),
				"MedicationRequest", List.of("authoredOn"),
				"Observation", List.of("effectiveDateTime", "issued"),
				"Procedure", List.of("performedDateTime", "performedPeriod.start"));

		assertEquals(FhirPatientReferences.getSupportedResourceTypes(), sortPaths.keySet());
		sortPaths.forEach((resourceType, paths) -> paths.forEach(
				path -> assertTrue(flattener.isValidSortPath(resourceType, path), resourceType + "." + path)));
	}

	private FhirWideTable flattenWideFixture(final FhirJoinedResource... joinedResources) throws IOException {
		return flattener.flattenWide(entries(ResourceHelper.loadFhirBundleWideAsString()),
		                             configuration(joinedResources));
	}

	private static FhirJoinedResource joined(final String resourceType, final int maxCount) {
		return new FhirJoinedResource(resourceType, maxCount);
	}

	private static FhirWideConfiguration configuration(final FhirJoinedResource... joinedResources) {
		return new FhirWideConfiguration(new ArrayList<>(List.of(joinedResources)));
	}

	private static List<FhirBundleEntry> entries(final String bundle) {
		return FHIR_CONTEXT.newJsonParser().parseResource(Bundle.class, bundle).getEntry().stream()
		                   .map(entry -> new FhirBundleEntry(entry.hasFullUrl() ? entry.getFullUrl() : null,
		                                                     entry.getResource()))
		                   .toList();
	}

	private static FhirColumn column(final FhirTable table, final String name) {
		final int index = table.columnNames().indexOf(name);
		assertTrue(index >= 0, "Missing column " + name + " in " + table.columnNames());
		return table.columns().get(index);
	}

	@Nullable
	private static String value(final FhirTable table, final int row, final String columnName) {
		final int index = table.columnNames().indexOf(columnName);
		return index < 0 ? null : table.rows().get(row).get(index);
	}

	private static List<@Nullable String> columnValues(final FhirTable table, final String columnName) {
		final int index = table.columnNames().indexOf(columnName);
		assertTrue(index >= 0, "Missing column " + columnName);
		return table.rows().stream().map(row -> row.get(index)).toList();
	}
}
