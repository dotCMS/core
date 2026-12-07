import { createComponentFactory, Spectator } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Component, effect, input, signal, untracked, viewChild } from '@angular/core';
import { ControlContainer } from '@angular/forms';

import { DotCMSContentlet, DotCMSContentTypeField } from '@dotcms/dotcms-models';
import { createFakeContentlet, createFakeTextField } from '@dotcms/utils-testing';

import { BaseWrapperField } from './base-wrapper-field';
import { loadingOf } from './field-loading.util';

import { DotEditContentStore } from '../../store/edit-content.store';

/** Everything the field tells the store and writes, in order. */
let log: string[] = [];

/**
 * A widget that loads, then writes its loaded value from a component effect during the render
 * that ends its loading, as the relationship, site or folder, category and file widgets do.
 */
@Component({ selector: 'dot-test-loading-widget', template: '' })
class TestLoadingWidgetComponent {
    readonly #loading = signal(false);
    readonly $isLoading = this.#loading.asReadonly();

    constructor() {
        effect(() => {
            const loading = this.$isLoading();
            untracked(() => {
                if (!loading && log.length) {
                    log.push('write');
                }
            });
        });
    }

    setLoading(loading: boolean): void {
        this.#loading.set(loading);
    }
}

@Component({
    selector: 'dot-test-loading-field',
    imports: [TestLoadingWidgetComponent],
    template: '<dot-test-loading-widget />'
})
class TestLoadingFieldComponent extends BaseWrapperField {
    $field = input.required<DotCMSContentTypeField>({ alias: 'field' });
    $contentlet = input<DotCMSContentlet>(createFakeContentlet(), { alias: 'contentlet' });

    readonly $widget = viewChild.required(TestLoadingWidgetComponent);
    protected override readonly $isLoading = loadingOf(this.$widget);
}

/** The same field, for a widget whose value is written outside Angular, a task later. */
@Component({
    selector: 'dot-test-settling-field',
    imports: [TestLoadingWidgetComponent],
    template: '<dot-test-loading-widget />'
})
class TestSettlingFieldComponent extends TestLoadingFieldComponent {
    protected override readonly settleLoadingNextTask = true;
}

const FIELD = createFakeTextField({ variable: 'title' });

const setFieldLoading = vi.fn((variable: string, loading: boolean) =>
    log.push(`${loading ? 'loading' : 'ready'}:${variable}`)
);

const providers = [
    { provide: DotEditContentStore, useValue: { setFieldLoading } },
    { provide: ControlContainer, useValue: { control: null } }
];

describe('BaseWrapperField: reporting loading to the editor (#38884)', () => {
    describe('a field whose widget writes during change detection', () => {
        let spectator: Spectator<TestLoadingFieldComponent>;

        const createComponent = createComponentFactory({
            component: TestLoadingFieldComponent,
            providers,
            detectChanges: false
        });

        const setLoading = (loading: boolean) => {
            spectator.component.$widget().setLoading(loading);
            spectator.detectChanges();
        };

        beforeEach(() => {
            log = [];
            setFieldLoading.mockClear();
            spectator = createComponent();
            spectator.setInput('field', FIELD);
            spectator.detectChanges();
        });

        it('should report nothing for a field that never loads', () => {
            expect(setFieldLoading).not.toHaveBeenCalled();
        });

        it('should report the field loading at once', () => {
            setLoading(true);

            expect(setFieldLoading).toHaveBeenCalledExactlyOnceWith('title', true);
        });

        it('should report ready only after the value the widget writes as its loading ends', () => {
            setLoading(true);
            setLoading(false);

            expect(log).toEqual(['loading:title', 'write', 'ready:title']);
        });

        it('should open one report however many times loading is set', () => {
            setLoading(true);
            spectator.detectChanges();
            setLoading(true);

            expect(setFieldLoading).toHaveBeenCalledExactlyOnceWith('title', true);
        });

        it('should open a new report when the field loads again', () => {
            setLoading(true);
            setLoading(false);
            setLoading(true);

            expect(setFieldLoading.mock.calls).toEqual([
                ['title', true],
                ['title', false],
                ['title', true]
            ]);
        });

        it('should close its report when destroyed while loading', () => {
            setLoading(true);

            spectator.fixture.destroy();

            expect(setFieldLoading).toHaveBeenLastCalledWith('title', false);
            expect(setFieldLoading).toHaveBeenCalledTimes(2);
        });
    });

    describe('a field that settles one task later', () => {
        let spectator: Spectator<TestSettlingFieldComponent>;

        const createComponent = createComponentFactory({
            component: TestSettlingFieldComponent,
            providers,
            detectChanges: false
        });

        const setLoading = (loading: boolean) => {
            spectator.component.$widget().setLoading(loading);
            spectator.detectChanges();
        };

        beforeEach(() => {
            vi.useFakeTimers();
            log = [];
            setFieldLoading.mockClear();
            spectator = createComponent();
            spectator.setInput('field', FIELD);
            spectator.detectChanges();
        });

        afterEach(() => vi.useRealTimers());

        it('should report the field ready only after the current task', () => {
            setLoading(true);
            setLoading(false);

            expect(setFieldLoading).not.toHaveBeenCalledWith('title', false);

            vi.runAllTimers();

            expect(setFieldLoading.mock.calls).toEqual([
                ['title', true],
                ['title', false]
            ]);
        });

        it('should keep one report open when loading starts again before ready lands', () => {
            setLoading(true);
            setLoading(false);
            setLoading(true);
            vi.runAllTimers();

            expect(setFieldLoading).toHaveBeenCalledExactlyOnceWith('title', true);
        });

        it('should close its report once when destroyed during the settle window', () => {
            setLoading(true);
            setLoading(false);

            spectator.fixture.destroy();
            vi.runAllTimers();

            expect(setFieldLoading.mock.calls).toEqual([
                ['title', true],
                ['title', false]
            ]);
        });
    });

    describe('outside the editor', () => {
        const createComponent = createComponentFactory({
            component: TestLoadingFieldComponent,
            providers: [{ provide: ControlContainer, useValue: { control: null } }],
            detectChanges: false
        });

        it('should report nothing and not throw without the editor store', () => {
            setFieldLoading.mockClear();
            const spectator = createComponent();
            spectator.setInput('field', FIELD);
            spectator.detectChanges();

            spectator.component.$widget().setLoading(true);
            spectator.detectChanges();
            spectator.component.$widget().setLoading(false);
            spectator.detectChanges();

            expect(setFieldLoading).not.toHaveBeenCalled();
        });
    });
});
