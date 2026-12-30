import { createFakeRelationshipField } from '@dotcms/utils-testing';

import {
    getSelectionModeByCardinality,
    getContentTypeIdFromRelationship,
    getRelationshipSettings,
    needsCardinalityConstraintCheck
} from './index';

describe('Relationship Field Utils', () => {
    describe('getSelectionModeByCardinality', () => {
        describe('parent side (isParentField=true)', () => {
            it('should return "single" for ONE_TO_ONE', () => {
                expect(getSelectionModeByCardinality(2, true)).toBe('single');
            });

            it('should return "multiple" for ONE_TO_MANY', () => {
                expect(getSelectionModeByCardinality(0, true)).toBe('multiple');
            });

            it('should return "multiple" for MANY_TO_MANY', () => {
                expect(getSelectionModeByCardinality(1, true)).toBe('multiple');
            });

            it('should return "single" for MANY_TO_ONE', () => {
                expect(getSelectionModeByCardinality(3, true)).toBe('single');
            });
        });

        describe('child side (isParentField=false)', () => {
            it('should return "single" for ONE_TO_ONE', () => {
                expect(getSelectionModeByCardinality(2, false)).toBe('single');
            });

            it('should return "single" for ONE_TO_MANY', () => {
                expect(getSelectionModeByCardinality(0, false)).toBe('single');
            });

            it('should return "multiple" for MANY_TO_MANY', () => {
                expect(getSelectionModeByCardinality(1, false)).toBe('multiple');
            });

            it('should return "single" for MANY_TO_ONE', () => {
                expect(getSelectionModeByCardinality(3, false)).toBe('single');
            });
        });

        describe('backward compatible (no isParentField)', () => {
            it('should return "single" for ONE_TO_ONE', () => {
                expect(getSelectionModeByCardinality(2)).toBe('single');
            });

            it('should return "multiple" for ONE_TO_MANY', () => {
                expect(getSelectionModeByCardinality(0)).toBe('multiple');
            });
        });

        it('should throw error for invalid cardinality', () => {
            const invalidCardinality = 999;
            expect(() => getSelectionModeByCardinality(invalidCardinality)).toThrow(
                `Invalid relationship type for cardinality: ${invalidCardinality}`
            );
        });
    });

    describe('getContentTypeIdFromRelationship', () => {
        it('should extract content type ID from relationship field with dot notation', () => {
            const field = createFakeRelationshipField({
                relationships: {
                    cardinality: 0,
                    isParentField: true,
                    velocityVar: 'contentTypeId.fieldName'
                }
            });

            const result = getContentTypeIdFromRelationship(field);
            expect(result).toBe('contentTypeId');
        });

        it('should extract content type ID from relationship field', () => {
            const field = createFakeRelationshipField({
                relationships: {
                    cardinality: 0,
                    isParentField: true,
                    velocityVar: 'contentTypeId'
                }
            });

            const result = getContentTypeIdFromRelationship(field);
            expect(result).toBe('contentTypeId');
        });

        it('should return null when relationships property is missing', () => {
            const field = createFakeRelationshipField({
                contentTypeId: null,
                relationships: null
            });

            const result = getContentTypeIdFromRelationship(field);
            expect(result).toBeNull();
        });

        it('should return null when velocityVar is missing', () => {
            const field = createFakeRelationshipField({
                relationships: null
            });

            const result = getContentTypeIdFromRelationship(field);
            expect(result).toBeNull();
        });

        it('should return null when velocityVar has invalid format', () => {
            const field = createFakeRelationshipField({
                relationships: {
                    cardinality: 0,
                    isParentField: true,
                    velocityVar: ''
                }
            });

            const result = getContentTypeIdFromRelationship(field);
            expect(result).toBeNull();
        });

        it('should return null when velocityVar starts with dot', () => {
            const field = createFakeRelationshipField({
                relationships: {
                    cardinality: 0,
                    isParentField: true,
                    velocityVar: '.fieldName'
                }
            });

            const result = getContentTypeIdFromRelationship(field);
            expect(result).toBeNull();
        });
    });

    describe('getRelationshipSettings', () => {
        it('publishes the cardinality and parent role the field carries', () => {
            const field = createFakeRelationshipField({
                variable: 'relationship_field',
                relationships: {
                    cardinality: 0,
                    isParentField: false,
                    velocityVar: 'child-ct.relationship_field'
                }
            });

            const result = getRelationshipSettings(field);

            expect(result.relationships).toEqual({ cardinality: 0, isParentField: false });
        });

        it('defaults isParentField to true when the server omits it', () => {
            const field = createFakeRelationshipField({
                variable: 'relationship_field',
                relationships: {
                    cardinality: 1,
                    velocityVar: 'child-ct.relationship_field'
                } as never
            });

            const result = getRelationshipSettings(field);

            // The parent side is what the editor assumed before the descriptor existed, so a
            // payload without the flag keeps behaving exactly as it always has.
            expect(result.relationships).toEqual({ cardinality: 1, isParentField: true });
        });

        it('rejects a field whose relationships the server left out', () => {
            const field = createFakeRelationshipField({
                variable: 'relationship_field',
                relationships: undefined
            });

            // The field shows this as an error, and nothing can be added to it.
            expect(() => getRelationshipSettings(field)).toThrow(
                'Invalid field: missing cardinality'
            );
        });

        it('derives the selection mode from the descriptor', () => {
            // Cardinality 1 is MANY_TO_MANY, the only relationship a child side may multi-select.
            const field = createFakeRelationshipField({
                variable: 'relationship_field',
                relationships: {
                    cardinality: 1,
                    isParentField: false,
                    velocityVar: 'child-ct.relationship_field'
                }
            });

            const result = getRelationshipSettings(field);

            expect(result.selectionMode).toBe('multiple');
        });

        it('keeps the child side single for anything other than many-to-many', () => {
            // Cardinality 0 is ONE_TO_MANY: one parent, many children, so a child picks one.
            const field = createFakeRelationshipField({
                variable: 'relationship_field',
                relationships: {
                    cardinality: 0,
                    isParentField: false,
                    velocityVar: 'child-ct.relationship_field'
                }
            });

            const result = getRelationshipSettings(field);

            expect(result.selectionMode).toBe('single');
        });
    });

    describe('needsCardinalityConstraintCheck', () => {
        it('should return true for ONE_TO_ONE when isParentField is true', () => {
            expect(needsCardinalityConstraintCheck(2, true)).toBe(true);
        });

        it('should return true for ONE_TO_MANY when isParentField is true', () => {
            expect(needsCardinalityConstraintCheck(0, true)).toBe(true);
        });

        it('should return false for ONE_TO_ONE when isParentField is false', () => {
            expect(needsCardinalityConstraintCheck(2, false)).toBe(false);
        });

        it('should return false for ONE_TO_MANY when isParentField is false', () => {
            expect(needsCardinalityConstraintCheck(0, false)).toBe(false);
        });

        it('should return false for MANY_TO_MANY regardless of isParentField', () => {
            expect(needsCardinalityConstraintCheck(1, true)).toBe(false);
            expect(needsCardinalityConstraintCheck(1, false)).toBe(false);
        });

        it('should return false for MANY_TO_ONE regardless of isParentField', () => {
            expect(needsCardinalityConstraintCheck(3, true)).toBe(false);
            expect(needsCardinalityConstraintCheck(3, false)).toBe(false);
        });

        it('should return false for invalid cardinality', () => {
            expect(needsCardinalityConstraintCheck(999, true)).toBe(false);
        });
    });
});
