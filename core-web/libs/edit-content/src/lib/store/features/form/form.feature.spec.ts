import { signalStore, withState } from '@ngrx/signals';
import { createServiceFactory, SpectatorService } from '@openng/spectator/vitest';

import { withForm } from './form.feature';

import { initialRootState } from '../../edit-content.store';

const TestStore = signalStore(withState(initialRootState), withForm());

describe('withForm', () => {
    let spectator: SpectatorService<InstanceType<typeof TestStore>>;
    let store: InstanceType<typeof TestStore>;

    const createStore = createServiceFactory({ service: TestStore });

    beforeEach(() => {
        spectator = createStore();
        store = spectator.service;
    });

    it('should start with an empty, clean form slice', () => {
        expect(store.form()).toEqual({ values: {}, baseline: {}, editedFields: {}, itemKey: null });
        expect(store.isFormDirty()).toBe(false);
    });

    describe('initFormState', () => {
        it('should set values and baseline to the built values and clear the edited fields', () => {
            store.initFormState({ title: 'A' }, 'id-1');
            store.markFieldEdited('title');
            store.onFormChange({ title: 'B' });

            store.initFormState({ title: 'C' }, 'id-1');

            expect(store.form()).toEqual({
                values: { title: 'C' },
                baseline: { title: 'C' },
                editedFields: {},
                itemKey: 'id-1'
            });
            expect(store.isFormDirty()).toBe(false);
        });

        it('should keep hasAttemptedSubmit on a rebuild of the same item', () => {
            store.initFormState({ title: 'A' }, 'id-1');
            store.markSubmitAttempted();

            store.initFormState({ title: 'A2' }, 'id-1');

            expect(store.hasAttemptedSubmit()).toBe(true);
        });

        it('should reset hasAttemptedSubmit when another item is opened', () => {
            store.initFormState({ title: 'A' }, 'id-1');
            store.markSubmitAttempted();

            store.initFormState({ title: 'B' }, 'id-2');

            expect(store.hasAttemptedSubmit()).toBe(false);
        });

        it('should reset hasAttemptedSubmit for new content', () => {
            store.initFormState({ title: '' }, null);
            store.markSubmitAttempted();

            store.initFormState({ title: '' }, null);

            expect(store.hasAttemptedSubmit()).toBe(false);
        });
    });

    describe('onFormChange', () => {
        beforeEach(() => {
            store.initFormState({ title: 'A', related: '', tags: [] }, 'id-1');
        });

        it('should adopt a change to a field the user has not edited as the baseline', () => {
            store.onFormChange({ title: 'A', related: 'x,y', tags: [] });

            expect(store.form().values['related']).toBe('x,y');
            expect(store.form().baseline['related']).toBe('x,y');
            expect(store.isFormDirty()).toBe(false);
        });

        it('should keep the baseline of an edited field, so the form is dirty', () => {
            store.markFieldEdited('title');

            store.onFormChange({ title: 'B', related: '', tags: [] });

            expect(store.form().values['title']).toBe('B');
            expect(store.form().baseline['title']).toBe('A');
            expect(store.isFormDirty()).toBe(true);
        });

        it('should not be dirty once an edited field is changed back to its baseline', () => {
            store.markFieldEdited('tags');
            store.onFormChange({ title: 'A', related: '', tags: ['a'] });
            expect(store.isFormDirty()).toBe(true);

            store.onFormChange({ title: 'A', related: '', tags: [] });

            expect(store.isFormDirty()).toBe(false);
        });

        it('should adopt a late load write to another field while one field is edited', () => {
            store.markFieldEdited('title');
            store.onFormChange({ title: 'B', related: '', tags: [] });

            store.onFormChange({ title: 'B', related: 'late', tags: [] });

            expect(store.form().baseline).toEqual({ title: 'A', related: 'late', tags: [] });
            expect(store.form().values).toEqual({ title: 'B', related: 'late', tags: [] });
        });

        it('should count every changed field as edited during a user event', () => {
            store.onFormChange({ title: 'A', related: 'set-by-script', tags: [] }, true);

            expect(store.form().baseline['related']).toBe('');
            expect(store.form().editedFields).toEqual({ related: true });
            expect(store.isFormDirty()).toBe(true);
        });

        it('should treat equal dates and arrays as unchanged', () => {
            const date = new Date('2026-01-01T00:00:00Z');
            store.initFormState({ publishDate: date, tags: ['a'] }, 'id-1');
            store.markFieldEdited('publishDate');
            store.markFieldEdited('tags');

            store.onFormChange({ publishDate: new Date(date.getTime()), tags: ['a'] });

            expect(store.isFormDirty()).toBe(false);
        });
    });

    describe('setFieldLoading (#38884)', () => {
        beforeEach(() => store.initFormState({ title: 'A', related: '', tags: '' }, 'id-1'));

        it('should adopt the value a loading field takes, even during a user event', () => {
            store.setFieldLoading('related', true);
            store.markFieldEdited('title');

            store.onFormChange({ title: 'Ab', related: 'r1,r2', tags: '' }, true);

            expect(store.form().baseline['related']).toBe('r1,r2');
            expect(store.form().editedFields).toEqual({ title: true });
            expect(store.isFormDirty()).toBe(true);
        });

        it('should keep the form pristine when only the loading field changes during a user event', () => {
            store.setFieldLoading('related', true);

            store.onFormChange({ title: 'A', related: 'r1,r2', tags: '' }, true);

            expect(store.isFormDirty()).toBe(false);
        });

        it('should ignore an interaction with a field that is still loading', () => {
            store.setFieldLoading('related', true);

            store.markFieldEdited('related');
            store.onFormChange({ title: 'A', related: 'r1', tags: '' });

            expect(store.form().editedFields).toEqual({});
            expect(store.isFormDirty()).toBe(false);
        });

        it('should drop an edited mark the field had when it starts loading', () => {
            store.markFieldEdited('related');

            store.setFieldLoading('related', true);
            store.onFormChange({ title: 'A', related: 'r1', tags: '' });

            expect(store.form().editedFields).toEqual({});
            expect(store.isFormDirty()).toBe(false);
        });

        it('should count a change as an edit again once the field is ready', () => {
            store.setFieldLoading('related', true);
            store.onFormChange({ title: 'A', related: 'r1', tags: '' });
            store.setFieldLoading('related', false);

            store.markFieldEdited('related');
            store.onFormChange({ title: 'A', related: 'r1,r2', tags: '' });

            expect(store.loadingFields()).toEqual({});
            expect(store.form().baseline['related']).toBe('r1');
            expect(store.isFormDirty()).toBe(true);
        });

        it('should keep a field loading until every open report is closed', () => {
            store.setFieldLoading('related', true);
            store.setFieldLoading('related', true);
            store.setFieldLoading('related', false);

            expect(store.loadingFields()).toEqual({ related: 1 });

            store.setFieldLoading('related', false);

            expect(store.loadingFields()).toEqual({});
        });

        it('should never go below zero for an unmatched ready report', () => {
            store.setFieldLoading('related', false);

            expect(store.loadingFields()).toEqual({});
        });

        it('should keep the loading fields when the form state is rebuilt', () => {
            store.setFieldLoading('related', true);

            store.initFormState({ title: 'A', related: '', tags: '' }, 'id-1');

            expect(store.loadingFields()).toEqual({ related: 1 });
        });
    });

    describe('markFormSaved', () => {
        it('should make the current values the baseline and clear the edited fields', () => {
            store.initFormState({ title: 'A' }, 'id-1');
            store.markFieldEdited('title');
            store.onFormChange({ title: 'B' });

            store.markFormSaved();

            expect(store.form()).toEqual({
                values: { title: 'B' },
                baseline: { title: 'B' },
                editedFields: {},
                itemKey: 'id-1'
            });
            expect(store.isFormDirty()).toBe(false);
        });
    });
});
