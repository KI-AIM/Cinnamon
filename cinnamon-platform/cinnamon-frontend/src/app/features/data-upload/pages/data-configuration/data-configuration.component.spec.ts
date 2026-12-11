import { FormArray, FormBuilder, FormGroup } from "@angular/forms";
import { AttributeImportOverview, DataAttribute } from "@shared/model/attribute-import-overview";
import { ColumnConfiguration } from "@shared/model/column-configuration";
import { DataScale } from "@shared/model/data-scale";
import { DataType } from "@shared/model/data-type";
import { plainToInstance } from "class-transformer";
import { FileType } from "@shared/model/file-configuration";
import { of, throwError } from "rxjs";

import { DataConfigurationComponent } from "./data-configuration.component";

describe("DataConfigurationComponent", () => {
	let component: any;
	let configurationService: any;
	let dataService: any;

	function column(index: number, name: string): ColumnConfiguration {
		return plainToInstance(ColumnConfiguration, {
			index: index, name: name, type: DataType.STRING, scale: DataScale.NOMINAL, configurations: [],
		});
	}

	function attribute(index: number, name: string, estimation: ColumnConfiguration | null = null): DataAttribute {
		return plainToInstance(DataAttribute, {
			index: index, name: name, estimatedConfiguration: estimation, confidence: estimation ? 0.8 : null,
		});
	}

	/**
	 * Creates an overview where the attributes 0 ("a") and 2 ("c") are matched.
	 */
	function overview(values: {
		unmatched?: ColumnConfiguration[],
		unconfigured?: DataAttribute[],
		ignored?: number[],
		handleConfigOnly?: 'ERROR' | 'IGNORE',
		matchedEstimations?: (ColumnConfiguration | null)[],
	}): AttributeImportOverview {
		const ignored = values.ignored ?? [];
		const matched = [column(0, "a"), column(2, "c")];
		matched.forEach(c => c.presence = ignored.includes(c.index) ? 'IGNORED' : null);
		const matchedAttributes = matched.map((c, i) =>
			attribute(c.index, c.name, values.matchedEstimations?.[i] ?? null));
		const dataAttributes = [...matchedAttributes, ...(values.unconfigured ?? [])]
			.sort((x, y) => x.index - y.index);

		return plainToInstance(AttributeImportOverview, {
			importConfiguration: {
				attributeMatching: 'NAME',
				handleConfigOnly: values.handleConfigOnly ?? 'IGNORE',
				handleDataOnly: 'ERROR',
				attributes: matched,
			},
			matchedAttributes: matched,
			unmatchedAttributes: values.unmatched ?? [],
			ignoredAttributes: ignored,
			dataAttributes: dataAttributes,
		});
	}

	function row(position: number): FormGroup {
		return component.getAttributeForms()[position];
	}

	function init(value: AttributeImportOverview) {
		component.initAttributeMatching(value, null);
	}

	beforeEach(() => {
		configurationService = {
			localAttributeMatching: null,
			storeAttributeMatching: jasmine.createSpy('storeAttributeMatching').and.returnValue(of({})),
		};
		dataService = {
			storeData: jasmine.createSpy('storeData').and.returnValue(of(1)),
		};

		component = new DataConfigurationComponent(
			configurationService,
			dataService,
			{invalidateCache: jasmine.createSpy('invalidateCache')} as any,
			{addError: jasmine.createSpy('addError')} as any,
			{} as any,
			new FormBuilder(),
			{
				isStepCompleted: () => false,
				updateNextStep: jasmine.createSpy('updateNextStep').and.returnValue(of(null)),
			} as any,
			{setLoadingStatus: jasmine.createSpy('setLoadingStatus')} as any,
			{setAndRouteToStep: () => of(null)} as any,
		);
		component.createDataSetConfigurationForm({createHoldOutSplit: false, holdOutSplitPercentage: 0.2});
	});

	it("should create one row per attribute in the data split into sections", () => {
		init(overview({unconfigured: [attribute(1, "b"), attribute(3, "")]}));

		expect(component.getAttributeForms().map((f: FormGroup) => f.get('index')!.value)).toEqual([0, 1, 2, 3]);
		expect(component.matchedPositions).toEqual([0, 2]);
		expect(component.unconfiguredPositions).toEqual([1, 3]);
		expect([row(1), row(3)].map(f => f.get('name')!.value)).toEqual(["b", "column_3"]);
		expect([row(1), row(3)].map(f => f.get('type')!.value)).toEqual([DataType.UNDEFINED, DataType.UNDEFINED]);
		// Unresolved attributes prevent confirming
		expect(component.isInvalid).toBeTrue();
	});

	it("should allow confirming when unconfigured attributes are ignored", () => {
		init(overview({unconfigured: [attribute(1, "b")], ignored: [1]}));
		expect(row(1).get('presence')!.value).toEqual('IGNORED');
		expect(component.numberIgnoredAttributes).toEqual(1);
		expect(component.isInvalid).toBeFalse();

		component.setPresence(row(1), null);
		expect(component.isInvalid).toBeTrue();

		component.setPresence(row(1), 'IGNORED');
		expect(component.isInvalid).toBeFalse();
	});

	it("should ignore invalid matched attributes", () => {
		init(overview({}));
		row(0).get('type')!.setValue(DataType.UNDEFINED);
		expect(component.isInvalid).toBeTrue();

		component.setPresence(row(0), 'IGNORED');
		expect(component.isInvalid).toBeFalse();
	});

	it("should apply the estimation and include the attribute", () => {
		const estimation = column(1, "");
		estimation.type = DataType.INTEGER;
		estimation.scale = DataScale.INTERVAL;
		init(overview({unconfigured: [attribute(1, "b", estimation)], ignored: [1]}));
		expect(component.getConfidence(1)).toBeNull();

		component.applyEstimation(1);

		expect(row(1).get('type')!.value).toEqual(DataType.INTEGER);
		expect(row(1).get('name')!.value).toEqual("b");
		expect(row(1).get('index')!.value).toEqual(1);
		expect(component.isIgnored(row(1))).toBeFalse();
		expect(component.getConfidence(1)).toEqual(0.8);
		expect(component.isInvalid).toBeFalse();
	});

	it("should only show the confidence if the attribute has the estimated type", () => {
		const estimation = column(0, "a");
		init(overview({matchedEstimations: [estimation, null]}));
		expect(component.getConfidence(0)).toEqual(0.8);
		expect(component.getConfidence(1)).toBeNull();

		row(0).get('type')!.setValue(DataType.INTEGER);
		expect(component.getConfidence(0)).toBeNull();
	});

	it("should assign an unmatched configuration to an attribute without configuration", () => {
		init(overview({unmatched: [column(7, "old_name")], unconfigured: [attribute(1, "b")]}));

		component.assignUnmatchedAttribute(component.unmatchedAttributes[0], 1);

		expect(row(1).get('name')!.value).toEqual("b");
		expect(row(1).get('index')!.value).toEqual(1);
		expect(row(1).get('type')!.value).toEqual(DataType.STRING);
		expect(component.unmatchedAttributes).toEqual([]);
		expect(component.isInvalid).toBeFalse();
	});

	it("should require unmatched configurations to be assigned or set to optional", () => {
		init(overview({unmatched: [column(7, "old_name")], handleConfigOnly: 'ERROR'}));
		expect(component.isInvalid).toBeTrue();

		component.setUnmatchedPresence(component.unmatchedAttributes[0], 'OPTIONAL');

		expect(component.isInvalid).toBeFalse();
		// Optional configurations are still shown
		expect(component.unmatchedAttributes.map((a: ColumnConfiguration) => a.name)).toEqual(["old_name"]);
		expect(component.unmatchedAttributes[0].presence).toEqual('OPTIONAL');

		component.setUnmatchedPresence(component.unmatchedAttributes[0], null);
		expect(component.unmatchedAttributes[0].presence).toBeNull();
		expect(component.isInvalid).toBeTrue();

		component.setUnmatchedPresence(component.unmatchedAttributes[0], 'IGNORED');
		expect(component.isInvalid).toBeFalse();
	});

	it("should respect the presence of unmatched configurations", () => {
		const required = column(7, "required");
		required.presence = 'REQUIRED';
		const ignored = column(8, "ignored");
		ignored.presence = 'IGNORED';
		init(overview({unmatched: [required, ignored, column(9, "default")], handleConfigOnly: 'IGNORE'}));

		// Only the explicitly required configuration blocks
		expect(component.isInvalid).toBeTrue();
		expect(component.unmatchedAttributes.map((a: ColumnConfiguration) => component.isRequired(a)))
			.toEqual([true, false, false]);

		component.setUnmatchedPresence(component.unmatchedAttributes[0], 'OPTIONAL');
		expect(component.isInvalid).toBeFalse();

		component.setUnmatchedPresence(component.unmatchedAttributes[2], 'REQUIRED');
		expect(component.isInvalid).toBeTrue();
	});

	it("should select the presence of attributes", () => {
		init(overview({unconfigured: [attribute(1, "b")], handleConfigOnly: 'ERROR'}));
		const matched = row(0);
		const unconfigured = row(1);

		// Without explicit presence, the strategy decides
		expect(component.getPresence(matched)).toEqual('DEFAULT');
		expect(component.defaultPresence).toEqual('REQUIRED');

		component.setPresence(matched, 'OPTIONAL');
		expect(matched.get('presence')!.value).toEqual('OPTIONAL');
		expect(component.getPresence(matched)).toEqual('OPTIONAL');

		// An explicit presence equal to the default is kept
		component.setPresence(matched, 'REQUIRED');
		expect(matched.get('presence')!.value).toEqual('REQUIRED');

		component.setPresence(matched, null);
		expect(matched.get('presence')!.value).toBeNull();
		expect(component.getPresence(matched)).toEqual('DEFAULT');

		component.setPresence(unconfigured, 'IGNORED');
		expect(component.isIgnored(unconfigured)).toBeTrue();
		expect(component.getPresence(unconfigured)).toEqual('IGNORED');
		expect(component.isInvalid).toBeFalse();

		component.setPresence(unconfigured, null);
		expect(component.isIgnored(unconfigured)).toBeFalse();
		expect(component.getPresence(unconfigured)).toEqual('DEFAULT');
		expect(component.isInvalid).toBeTrue();
	});

	it("should change the handling of configurations missing in the data locally", () => {
		init(overview({unmatched: [column(7, "old_name")], handleConfigOnly: 'ERROR'}));
		expect(component.isInvalid).toBeTrue();

		component.setHandleConfigOnly('IGNORE');

		expect(component.defaultPresence).toEqual('OPTIONAL');
		expect(component.isInvalid).toBeFalse();
		expect(configurationService.localAttributeMatching.handleConfigOnly).toEqual('IGNORE');
		expect(configurationService.storeAttributeMatching).not.toHaveBeenCalled();

		// The local handling is kept when initializing again
		init(overview({unmatched: [column(7, "old_name")], handleConfigOnly: 'ERROR'}));
		expect(component.handleConfigOnly).toEqual('IGNORE');
	});

	it("should store the matching when changing the handling of attributes missing in the configuration", () => {
		init(overview({unconfigured: [attribute(1, "b"), attribute(3, "d")], ignored: [3]}));
		component.setHandleConfigOnly('IGNORE');

		component.setHandleDataOnly('REMOVE_ATTRIBUTE');

		expect(configurationService.storeAttributeMatching).toHaveBeenCalledTimes(1);
		const [attributes, , handling] = configurationService.storeAttributeMatching.calls.mostRecent().args;
		// Unconfigured attributes are not sent, so the new handling applies to them, ignored ones stay ignored
		expect(attributes.map((a: ColumnConfiguration) => [a.name, a.presence ?? null]))
			.toEqual([["a", null], ["c", null], ["d", 'IGNORED']]);
		expect(handling).toEqual({handleConfigOnly: 'IGNORE', handleDataOnly: 'REMOVE_ATTRIBUTE'});
	});

	it("should keep the local state", () => {
		init(overview({unconfigured: [attribute(1, "b")]}));
		component.setPresence(row(1), 'IGNORED');

		expect(configurationService.localAttributeMatching.attributes[1].presence).toEqual('IGNORED');

		init(overview({unconfigured: [attribute(1, "b")]}));
		expect(component.isIgnored(row(1))).toBeTrue();
		expect(component.unconfiguredPositions).toEqual([1]);
	});

	it("should store the matching including ignored attributes before storing the data", () => {
		const estimation = column(1, "");
		init(overview({
			unmatched: [column(7, "old_name"), column(8, "discarded")],
			unconfigured: [attribute(1, "b", estimation), attribute(3, "d")],
			ignored: [2, 3],
		}));
		component.applyEstimation(1);
		component.setUnmatchedPresence(component.unmatchedAttributes[1], 'OPTIONAL');

		component.confirmConfiguration();

		expect(configurationService.storeAttributeMatching).toHaveBeenCalledTimes(1);
		const [attributes, unmatched] = configurationService.storeAttributeMatching.calls.mostRecent().args;
		// The ignored attributes are sent with their presence, with or without configuration
		expect(attributes.map((a: ColumnConfiguration) => [a.name, a.type, a.presence ?? null])).toEqual([
			["a", DataType.STRING, null],
			["b", DataType.STRING, null],
			["c", DataType.STRING, 'IGNORED'],
			["d", DataType.UNDEFINED, 'IGNORED'],
		]);
		expect(unmatched.map((a: ColumnConfiguration) => [a.name, a.presence ?? null]))
			.toEqual([["old_name", null], ["discarded", 'OPTIONAL']]);
		expect(dataService.storeData).toHaveBeenCalledOnceWith();
	});
	describe("matching by FHIR path", () => {
		const names = ["Patient.gender", "Observation[0].valueQuantity.value", "Observation[1].valueQuantity.value",
			"Observation[0].id", "Observation[1].id"];

		/**
		 * Creates an overview matched by FHIR path where the first three attributes are configured.
		 */
		function fhirOverview(): AttributeImportOverview {
			const matched = names.slice(0, 3).map((name, index) => column(index, name));
			matched[1].type = DataType.DECIMAL;
			matched[2].type = DataType.DECIMAL;
			return plainToInstance(AttributeImportOverview, {
				importConfiguration: {
					attributeMatching: 'FHIR_PATH',
					handleConfigOnly: 'IGNORE',
					handleDataOnly: 'ERROR',
					attributes: [],
				},
				matchedAttributes: matched,
				unmatchedAttributes: [],
				ignoredAttributes: [],
				dataAttributes: names.map((name, index) => attribute(index, name)),
			});
		}

		beforeEach(() => {
			component.fileType = FileType.FHIR_BUNDLE;
			component.initAttributeMatching(fhirOverview(), FileType.FHIR_BUNDLE);
		});

		it("should group the attributes by their FHIR path", () => {
			expect(component.groupPaths).toEqual(["Patient.gender", "Observation.valueQuantity.value",
				"Observation.valueQuantity.value", "Observation.id", "Observation.id"]);
			expect([0, 1, 2, 3, 4].map(position => component.getGroupSize(position))).toEqual([1, 2, 2, 2, 2]);
			// Groups of attributes without configuration are assigned as a whole
			expect(component.assignmentTargets).toEqual([{position: 3, label: "Observation.id (2 attributes)"}]);
		});

		it("should copy changes to all attributes of the group", () => {
			row(1).controls['type'].setValue(DataType.INTEGER);
			row(1).controls['scale'].setValue(DataScale.RATIO);
			component.setPresence(row(1), 'OPTIONAL');
			(row(1).controls['configurations'] as FormArray).push(
				component.createAdditionalConfigurationForm({name: 'RangeConfiguration', minValue: 0, maxValue: 10}));

			expect(row(2).controls['type'].value).toEqual(DataType.INTEGER);
			expect(row(2).controls['scale'].value).toEqual(DataScale.RATIO);
			expect(row(2).controls['presence'].value).toEqual('OPTIONAL');
			expect(row(2).controls['configurations'].getRawValue())
				.toEqual([{name: 'RangeConfiguration', minValue: 0, maxValue: 10}]);
			// The name is kept and other groups are not changed
			expect(row(2).controls['name'].value).toEqual("Observation[1].valueQuantity.value");
			expect(row(0).controls['type'].value).toEqual(DataType.STRING);
		});

		it("should apply the estimation to all attributes of the group", () => {
			component.dataAttributes[3].estimatedConfiguration = column(3, "");

			component.applyEstimation(3);

			expect(row(3).controls['type'].value).toEqual(DataType.STRING);
			expect(row(4).controls['type'].value).toEqual(DataType.STRING);
			expect(component.isInvalid).toBeFalse();
		});

		it("should offer FHIR path matching only for FHIR files", () => {
			const values = () => component.attributeMatchingOptions.map((o: { value: string }) => o.value);
			expect(values()).toEqual(['NAME', 'INDEX', 'FHIR_PATH']);

			component.attributeMatching = 'NAME';
			component.updateAttributeMatchingOptions(FileType.CSV);
			expect(values()).toEqual(['NAME', 'INDEX']);
		});
	});

	it("should not group attributes matched by name", () => {
		init(overview({unconfigured: [attribute(1, "Observation[0].id"), attribute(3, "Observation[1].id")]}));

		expect(component.getGroupSize(1)).toEqual(1);
		row(1).controls['type'].setValue(DataType.INTEGER);
		expect(row(3).controls['type'].value).toEqual(DataType.UNDEFINED);
		expect(component.assignmentTargets.map((t: { label: string }) => t.label)).toEqual(["Observation[0].id", "Observation[1].id"]);
	});

	it("should store the matching when changing the matching strategy", () => {
		init(overview({}));

		component.setAttributeMatching('INDEX');

		const [, , handling] = configurationService.storeAttributeMatching.calls.mostRecent().args;
		expect(handling).toEqual({attributeMatching: 'INDEX', handleConfigOnly: 'IGNORE'});
		expect(component.attributeMatching).toEqual('INDEX');
	});

	it("should keep the matching strategy if changing it fails", () => {
		init(overview({}));
		configurationService.storeAttributeMatching.and.returnValue(throwError(() => new Error("conflict")));

		component.setAttributeMatching('INDEX');

		expect(component.attributeMatching).toEqual('NAME');
	});
});
