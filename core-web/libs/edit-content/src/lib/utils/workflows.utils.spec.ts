import { afterEach, vi } from 'vitest';

import { mockWorkflowsActions } from '@dotcms/utils-testing';

import { MOCK_WORKFLOW_DATA } from './edit-content.mock';
import { WORKFLOW_MOCKS } from './mocks';
import {
    getContentletStateFromStatus,
    getRememberedWorkflowScheme,
    parseWorkflows,
    parseWorkflowsWithDefault,
    rememberWorkflowScheme,
    WORKFLOW_SCHEME_STORAGE_KEY
} from './workflows.utils';

describe('Workflow Utils', () => {
    describe('parseWorkflows', () => {
        it('should return empty object when input is not an array', () => {
            expect(parseWorkflows(null)).toEqual({});
            expect(parseWorkflows(undefined)).toEqual({});
        });

        it('should parse real workflow data correctly', () => {
            const expected = {
                [MOCK_WORKFLOW_DATA[0].scheme.id]: {
                    actions: [{ ...MOCK_WORKFLOW_DATA[0].action }],
                    firstStep: { ...MOCK_WORKFLOW_DATA[0].firstStep },
                    scheme: { ...MOCK_WORKFLOW_DATA[0].scheme }
                },
                [MOCK_WORKFLOW_DATA[1].scheme.id]: {
                    actions: [{ ...MOCK_WORKFLOW_DATA[1].action }],
                    firstStep: { ...MOCK_WORKFLOW_DATA[1].firstStep },
                    scheme: { ...MOCK_WORKFLOW_DATA[1].scheme }
                }
            };

            expect(parseWorkflows(MOCK_WORKFLOW_DATA)).toEqual(expected);
        });
        it('should handle multiple schemes correctly', () => {
            const result = parseWorkflows(MOCK_WORKFLOW_DATA);

            expect(Object.keys(result)).toHaveLength(2);
            expect(result[MOCK_WORKFLOW_DATA[0].scheme.id].scheme.name).toBe('System Workflow');
            expect(result[MOCK_WORKFLOW_DATA[1].scheme.id].scheme.name).toBe('Blogs');
        });

        it('should handle empty array input', () => {
            expect(parseWorkflows([])).toEqual({});
        });
    });

    describe('parseWorkflows', () => {
        it('should return empty object when input is not an array', () => {
            expect(parseWorkflows(null)).toEqual({});
            expect(parseWorkflows(undefined)).toEqual({});
        });

        it('should correctly parse workflow data', () => {
            const result = parseWorkflows(MOCK_WORKFLOW_DATA);

            // Check structure for System Workflow
            expect(result['d61a59e1-a49c-46f2-a929-db2b4bfa88b2']).toBeDefined();
            expect(result['d61a59e1-a49c-46f2-a929-db2b4bfa88b2'].scheme.name).toBe(
                'System Workflow'
            );
            expect(result['d61a59e1-a49c-46f2-a929-db2b4bfa88b2'].actions).toHaveLength(1);
            expect(result['d61a59e1-a49c-46f2-a929-db2b4bfa88b2'].firstStep.name).toBe('New');

            // Check structure for Blogs workflow
            expect(result['2a4e1d2e-5342-4b46-be3d-80d3a2d9c0dd']).toBeDefined();
            expect(result['2a4e1d2e-5342-4b46-be3d-80d3a2d9c0dd'].scheme.name).toBe('Blogs');
            expect(result['2a4e1d2e-5342-4b46-be3d-80d3a2d9c0dd'].actions).toHaveLength(1);
            expect(result['2a4e1d2e-5342-4b46-be3d-80d3a2d9c0dd'].firstStep.name).toBe('Edit');
        });
    });

    describe('parseWorkflowsWithDefault', () => {
        /** Two schemes, one action each, built from typed mocks. */
        const { scheme, step } = WORKFLOW_MOCKS.EXISTING;
        const [action] = mockWorkflowsActions;
        const WORKFLOW_DATA: Parameters<typeof parseWorkflowsWithDefault>[0] = [
            { scheme: { ...scheme, id: 'system-id' }, action, firstStep: step },
            { scheme: { ...scheme, id: 'blogs-id', name: 'Blogs' }, action, firstStep: step }
        ];

        it('should select the scheme when there is only one', () => {
            const [only] = WORKFLOW_DATA;

            const result = parseWorkflowsWithDefault([only]);

            expect(result.schemes).toEqual(parseWorkflows([only]));
            expect(result.defaultSchemeId).toBe(only.scheme.id);
            expect(result.defaultScheme).toEqual({
                scheme: only.scheme,
                actions: [only.action],
                firstStep: only.firstStep
            });
        });

        it('should select nothing when there are two or more schemes', () => {
            const result = parseWorkflowsWithDefault(WORKFLOW_DATA);

            expect(Object.keys(result.schemes)).toHaveLength(2);
            expect(result.defaultSchemeId).toBeNull();
            expect(result.defaultScheme).toBeNull();
        });

        it('should select nothing when there are no schemes', () => {
            expect(parseWorkflowsWithDefault([])).toEqual({
                schemes: {},
                defaultSchemeId: null,
                defaultScheme: null
            });
        });

        // Developer review 2026-12-01 (AC-011): a remembered scheme is pre-selected.
        it('should select the preferred scheme among two or more', () => {
            const result = parseWorkflowsWithDefault(WORKFLOW_DATA, 'blogs-id');

            expect(result.defaultSchemeId).toBe('blogs-id');
            expect(result.defaultScheme?.scheme.name).toBe('Blogs');
        });

        it('should ignore a preferred scheme the content type no longer has', () => {
            const result = parseWorkflowsWithDefault(WORKFLOW_DATA, 'removed-id');

            expect(result.defaultSchemeId).toBeNull();
            expect(result.defaultScheme).toBeNull();
        });

        it('should keep the only scheme over a different preferred one', () => {
            const [only] = WORKFLOW_DATA;

            expect(parseWorkflowsWithDefault([only], 'blogs-id').defaultSchemeId).toBe(
                only.scheme.id
            );
        });
    });

    // One rule for loading saved content and for content just saved by an action (#38648).
    describe('getContentletStateFromStatus', () => {
        const { scheme, step } = WORKFLOW_MOCKS.EXISTING;

        it('should be existing when the content is on a scheme and a step', () => {
            expect(getContentletStateFromStatus({ scheme, step })).toBe('existing');
        });

        it('should be reset without a scheme or without a step', () => {
            expect(getContentletStateFromStatus({ scheme: null, step })).toBe('reset');
            expect(getContentletStateFromStatus({ scheme, step: null })).toBe('reset');
            expect(getContentletStateFromStatus({ scheme: null, step: null })).toBe('reset');
        });
    });

    /** Developer review 2026-12-01 (AC-011): the scheme picked per content type, in this browser. */
    describe('remembered workflow scheme', () => {
        afterEach(() => {
            localStorage.clear();
            vi.restoreAllMocks();
        });

        it('should return nothing when no scheme was remembered for the type', () => {
            expect(getRememberedWorkflowScheme('type-a')).toBeNull();
        });

        it('should remember one scheme per content type', () => {
            rememberWorkflowScheme('type-a', 'blogs-id');
            rememberWorkflowScheme('type-b', 'system-id');
            rememberWorkflowScheme('type-a', 'system-id');

            expect(getRememberedWorkflowScheme('type-a')).toBe('system-id');
            expect(getRememberedWorkflowScheme('type-b')).toBe('system-id');
        });

        it('should treat unreadable storage as nothing remembered', () => {
            localStorage.setItem(WORKFLOW_SCHEME_STORAGE_KEY, '{not json');

            expect(getRememberedWorkflowScheme('type-a')).toBeNull();
        });

        // Arca's review: an old or hand-edited value must not pass a non-string id on.
        it('should ignore a remembered value that is not a scheme id', () => {
            localStorage.setItem(
                WORKFLOW_SCHEME_STORAGE_KEY,
                JSON.stringify({ 'type-a': 42, 'type-b': { id: 'x' }, 'type-c': 'blogs-id' })
            );

            expect(getRememberedWorkflowScheme('type-a')).toBeNull();
            expect(getRememberedWorkflowScheme('type-b')).toBeNull();
            expect(getRememberedWorkflowScheme('type-c')).toBe('blogs-id');
        });

        it('should drop non-string entries when remembering another scheme', () => {
            localStorage.setItem(
                WORKFLOW_SCHEME_STORAGE_KEY,
                JSON.stringify({ 'type-a': 42, 'type-c': 'blogs-id' })
            );

            rememberWorkflowScheme('type-b', 'system-id');

            expect(JSON.parse(localStorage.getItem(WORKFLOW_SCHEME_STORAGE_KEY) ?? '{}')).toEqual({
                'type-b': 'system-id',
                'type-c': 'blogs-id'
            });
        });

        it('should not throw when storage is unavailable', () => {
            vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
                throw new Error('QuotaExceededError');
            });
            vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
                throw new Error('SecurityError');
            });

            expect(() => rememberWorkflowScheme('type-a', 'blogs-id')).not.toThrow();
            expect(getRememberedWorkflowScheme('type-a')).toBeNull();
        });
    });
});
