import { Observable } from 'rxjs';

import { Injectable, inject } from '@angular/core';

import { retry } from 'rxjs/operators';

import { DotContentTypeService } from '@dotcms/data-access';
import { ContentTypeRelationshipField, DotCMSContentType } from '@dotcms/dotcms-models';

import { RelationshipDescriptor, RelationshipFieldSettings } from '../models/relationship.models';
import { getContentTypeIdFromRelationship, getSelectionModeByCardinality } from '../utils';

/** Pause before the related content type is requested again after a failure. */
const RETRY_DELAY_MS = 1000;

/**
 * Reads what a relationship field needs besides its related items: the settings in the field's own
 * definition, and the related content type.
 */
@Injectable({
    providedIn: 'root'
})
export class RelationshipFieldService {
    readonly #dotContentTypeService = inject(DotContentTypeService);

    /**
     * Validates a relationship field and reads its settings from its own definition, with no
     * request.
     *
     * @param field - The relationship field.
     * @returns The related content type's id, the relationship descriptor and the selection mode.
     * @throws Error when the field is missing its cardinality, variable or content type.
     */
    prepareField(field: ContentTypeRelationshipField): RelationshipFieldSettings {
        const cardinality = field?.relationships?.cardinality ?? null;
        const contentTypeId = getContentTypeIdFromRelationship(field);

        if (cardinality === null) {
            throw new Error('Invalid field: missing cardinality');
        }
        if (!field?.variable) {
            throw new Error('Invalid field: missing variable');
        }
        if (!contentTypeId) {
            throw new Error('Invalid field: missing contentTypeId');
        }

        // Normalized once, here. The type makes `relationships` required on a relationship field,
        // but it arrives as raw HTTP JSON: the guards above are what actually establish it, so
        // everything downstream reads this descriptor instead of the field again. `isParentField`
        // keeps the long-standing parent-side default for a payload that omits it.
        const relationships: RelationshipDescriptor = {
            cardinality,
            isParentField: field.relationships?.isParentField ?? true
        };

        return {
            contentTypeId,
            relationships,
            selectionMode: getSelectionModeByCardinality(
                relationships.cardinality,
                relationships.isParentField
            )
        };
    }

    /**
     * Loads the related content type, trying once more when the request fails.
     *
     * @param contentTypeId - The id or variable of the related content type.
     * @returns The content type; errors when both requests fail.
     */
    loadContentType(contentTypeId: string): Observable<DotCMSContentType> {
        return this.#dotContentTypeService
            .getContentType(contentTypeId)
            .pipe(retry({ count: 1, delay: RETRY_DELAY_MS }));
    }
}
