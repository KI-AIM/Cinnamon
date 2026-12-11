import { Component, EventEmitter, Input, Output } from '@angular/core';
import { AttributePresence } from "@shared/model/column-configuration";

/**
 * Selection of the presence of an attribute configuration including an info dialog.
 */
@Component({
    selector: 'app-presence-select',
    templateUrl: './presence-select.component.html',
    styleUrls: ['./presence-select.component.less'],
    standalone: false
})
export class PresenceSelectComponent {
    /**
     * The selected presence, 'DEFAULT' if the configuration follows the import configuration.
     */
    @Input() public presence: AttributePresence | 'DEFAULT' = 'DEFAULT';
    /**
     * The presence used if the configuration does not define one, derived from the import configuration.
     */
    @Input() public defaultPresence: AttributePresence = 'REQUIRED';
    @Input() public disabled: boolean = false;
    @Input() public selectId: string = '';
    /**
     * If the space reserved for the error subscript of the form field is removed.
     */
    @Input() public hideErrorGap: boolean = false;

    /**
     * Emits when the user selects a presence, null if the configuration should follow the import configuration.
     */
    @Output() presenceChange = new EventEmitter<AttributePresence | null>();

    protected readonly presenceLabels: Record<AttributePresence, string> = {
        REQUIRED: 'Required',
        OPTIONAL: 'Optional',
        IGNORED: 'Ignored',
    };
    protected readonly presenceOptions: AttributePresence[] = ['REQUIRED', 'OPTIONAL', 'IGNORED'];

    /**
     * Emits the selected presence, mapping the default option to null.
     */
    protected selectPresence(value: AttributePresence | 'DEFAULT'): void {
        this.presenceChange.emit(value === 'DEFAULT' ? null : value);
    }
}
