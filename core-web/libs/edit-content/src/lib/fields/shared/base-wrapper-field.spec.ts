import { createComponentFactory, SpectatorFactory } from '@openng/spectator/vitest';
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

/** Renders a field and returns a helper that sets its widget's loading states in turn. */
function render<T extends TestLoadingFieldComponent>(
    create: SpectatorFactory<T>,
    withStore = true
) {
    log = [];
    setFieldLoading.mockClear();
    const spectator = create(
        withStore ? undefined : { providers: [{ provide: DotEditContentStore, useValue: null }] }
    );
    spectator.setInput('field', FIELD);
    spectator.detectChanges();

    const setLoading = (...states: boolean[]) =>
        states.forEach((loading) => {
            spectator.component.$widget().setLoading(loading);
            spectator.detectChanges();
        });

    return { spectator, setLoading };
}

describe('BaseWrapperField: reporting loading to the editor', () => {
    describe('a field whose widget writes during change detection', () => {
        const createComponent = createComponentFactory({
            component: TestLoadingFieldComponent,
            providers,
            detectChanges: false
        });

        it('should report nothing for a field that never loads', () => {
            render(createComponent);

            expect(setFieldLoading).not.toHaveBeenCalled();
        });

        // Fails if ready is reported from a plain effect, which runs before the widget's write.
        it('should report loading at once and ready only after the value the widget writes', () => {
            const { setLoading } = render(createComponent);

            setLoading(true);
            expect(log).toEqual(['loading:title']);

            setLoading(false);
            expect(log).toEqual(['loading:title', 'write', 'ready:title']);
        });

        it('should open one report per load, however many times loading is set', () => {
            const { setLoading } = render(createComponent);

            setLoading(true, true, false, true);

            expect(setFieldLoading.mock.calls).toEqual([
                ['title', true],
                ['title', false],
                ['title', true]
            ]);
        });

        it('should report nothing and not throw without the editor store', () => {
            const { setLoading } = render(createComponent, false);

            setLoading(true, false);

            expect(setFieldLoading).not.toHaveBeenCalled();
        });
    });

    describe('a field that settles one task later', () => {
        const createComponent = createComponentFactory({
            component: TestSettlingFieldComponent,
            providers,
            detectChanges: false
        });

        beforeEach(() => vi.useFakeTimers());
        afterEach(() => vi.useRealTimers());

        it('should report the field ready only after the current task', () => {
            const { setLoading } = render(createComponent);

            setLoading(true, false);
            expect(setFieldLoading).not.toHaveBeenCalledWith('title', false);

            vi.runAllTimers();
            expect(setFieldLoading.mock.calls).toEqual([
                ['title', true],
                ['title', false]
            ]);
        });

        // Fails if loading again does not cancel the pending ready report (the clearTimeout
        // in #openLoadingReport): the stale timer would report a loading field ready.
        it('should not report ready when the field loads again before the settle task runs', () => {
            const { setLoading } = render(createComponent);

            setLoading(true, false, true);
            vi.runAllTimers();

            expect(setFieldLoading.mock.calls).toEqual([['title', true]]);
        });

        it.each([
            ['while loading', [true]],
            ['during the settle window', [true, false]]
        ])('should close its report once when destroyed %s', (_when, states) => {
            const { spectator, setLoading } = render(createComponent);
            setLoading(...states);

            spectator.fixture.destroy();
            vi.runAllTimers();

            expect(setFieldLoading.mock.calls).toEqual([
                ['title', true],
                ['title', false]
            ]);
        });
    });
});
