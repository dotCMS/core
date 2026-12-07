import { SpectatorHost, createHostFactory } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { Component } from '@angular/core';

import { DotCardFieldContentComponent } from './components/dot-card-field-content.component';
import { DotCardFieldFooterComponent } from './components/dot-card-field-footer.component';
import { DotCardFieldLabelComponent } from './components/dot-card-field-label/dot-card-field-label.component';
import { DotCardFieldComponent } from './dot-card-field.component';

import { DotEditContentStore } from '../../store/edit-content.store';

@Component({
    standalone: false,
    selector: 'dot-custom-host',
    template: ''
})
export class MockHostComponent {}

describe('DotCardFieldComponent', () => {
    let spectator: SpectatorHost<DotCardFieldComponent, MockHostComponent>;

    const createHost = createHostFactory({
        component: DotCardFieldComponent,
        host: MockHostComponent,
        imports: [
            DotCardFieldLabelComponent,
            DotCardFieldContentComponent,
            DotCardFieldFooterComponent
        ],
        detectChanges: false
    });

    /**
     * `spectator.query` returns `T | null`. An optional chain would make every `toBeNull`
     * assertion below pass just as happily when the element is absent, which is the opposite of
     * what those tests are for — so this fails loudly instead.
     */
    const must = (selector: string): Element => {
        const el = spectator.query(selector);
        if (!el) {
            throw new Error(`expected ${selector} to render`);
        }

        return el;
    };

    const render = (hasError = false) => {
        spectator = createHost(
            `<dot-card-field [hasError]="${hasError}">
                <label dotCardFieldLabel variableName="title" [isRequired]="true">Title</label>
                <dot-card-field-content>
                    <input id="title" />
                </dot-card-field-content>
            </dot-card-field>`
        );
        spectator.detectChanges();
    };

    describe('the .field wrapper', () => {
        it('should wrap its projected content in a .field element', () => {
            render();

            expect(spectator.query('.field')).toBeTruthy();
        });

        it('should NOT keep the hand-rolled flex layout the global .field class replaces', () => {
            render();

            expect(spectator.query('.flex.flex-col.gap-2')).toBeNull();
        });
    });

    /**
     * The load-bearing assertion of #37460.
     *
     * `.form .field > label` in apps/dotcms-ui/src/style.css is a DIRECT-CHILD selector. While the
     * label sits inside a `<dot-card-field-label>` host element, that host is the label's DOM
     * parent and the rule never matches — the label keeps rendering at the inherited 14px/400,
     * which is the reported bug.
     *
     * This asserts the structural precondition only. It cannot assert that the rule APPLIES: the
     * test run compiles no CSS at all (the global sheet is an application-level Tailwind build,
     * and vite.config.mts installs stubScss()), so getComputedStyle returns the jsdom default
     * either way. AC-105 covers that in the browser.
     *
     * Worth having anyway, precisely because `display: contents` on the old wrapper would fix the
     * LAYOUT while leaving this relationship — and the typography — unchanged. That is the failure
     * that looks like success, and this test is what refuses it.
     */
    describe('label placement (AC-105 precondition)', () => {
        it('should render the label as a DIRECT child of .field', () => {
            render();

            const label = spectator.query('label');

            expect(label).toBeTruthy();
            expect(label?.parentElement?.classList.contains('field')).toBe(true);
        });

        it('should not interpose any element between .field and the label', () => {
            render();

            expect(must('.field').querySelector(':scope > label')).toBeTruthy();
        });
    });

    describe('the error marker', () => {
        it('should render the scroll anchor when the field has an error', () => {
            render(true);

            expect(spectator.query('.field-error-marker')).toBeTruthy();
        });

        it('should not render the scroll anchor when the field has no error', () => {
            render(false);

            expect(spectator.query('.field-error-marker')).toBeNull();
        });
    });

    /**
     * AC-209, second half — the control itself must say it is mandatory.
     *
     * The red asterisk is decorative `::after` content: it is deliberately absent from the label's
     * accessible name, which is what stops a screen reader announcing "star". That leaves nothing
     * conveying "required" to assistive technology unless the control carries it.
     *
     * Set here rather than in the eighteen field templates because the control is whatever each
     * field projects — a native input, a PrimeNG combobox, a contenteditable — and a11y should not
     * depend on each template remembering.
     */
    describe('required state for assistive technology (AC-209)', () => {
        const renderWith = (isRequired: boolean, control = '<input id="title" />') => {
            spectator = createHost(
                `<dot-card-field [hasError]="false" [isRequired]="${isRequired}">
                    <label dotCardFieldLabel variableName="title" [isRequired]="${isRequired}">Title</label>
                    <dot-card-field-content>${control}</dot-card-field-content>
                </dot-card-field>`
            );
            spectator.detectChanges();
        };

        it('should mark a required field control as required', () => {
            renderWith(true);

            expect(must('input').getAttribute('aria-required')).toBe('true');
        });

        it('should not mark a control that is not required', () => {
            renderWith(false);

            expect(must('input').getAttribute('aria-required')).toBeNull();
        });

        it('should keep the asterisk out of the accessible name', () => {
            renderWith(true);

            expect(must('label').textContent).not.toContain('*');
        });

        it('should reach a composite widget whose focusable element is not a native input', () => {
            renderWith(true, '<div id="title" role="combobox" tabindex="0"></div>');

            expect(must('[role="combobox"]').getAttribute('aria-required')).toBe('true');
        });

        it('should mark nothing rather than guess when the label points at no element', () => {
            renderWith(true, '<span role="combobox" tabindex="0"></span><textarea></textarea>');

            expect(must('[role="combobox"]').getAttribute('aria-required')).toBeNull();
            expect(must('textarea').getAttribute('aria-required')).toBeNull();
        });

        // Text Area and WYSIWYG both render an editor-mode dropdown ABOVE their textarea, so
        // "first focusable descendant" marks the wrong control on exactly the fields where it
        // matters most. The label's `for` names the real one.
        it('should mark the control the label points at, not the first focusable one', () => {
            renderWith(
                true,
                '<span role="combobox" tabindex="0"></span><textarea id="title"></textarea>'
            );

            expect(must('textarea').getAttribute('aria-required')).toBe('true');
            expect(must('[role="combobox"]').getAttribute('aria-required')).toBeNull();
        });
    });
    describe('loading state (#38884)', () => {
        const renderLoading = (loading: boolean) => {
            spectator = createHost(
                `<dot-card-field [hasError]="false" [loading]="${loading}">
                    <label dotCardFieldLabel variableName="title">Title</label>
                    <dot-card-field-content><input id="title" /></dot-card-field-content>
                </dot-card-field>`
            );
            spectator.detectChanges();
        };

        it('should mark the field busy while it is loading', () => {
            renderLoading(true);

            expect(must('.field').getAttribute('aria-busy')).toBe('true');
        });

        it('should not mark the field busy once it is ready', () => {
            renderLoading(false);

            expect(must('.field').getAttribute('aria-busy')).toBeNull();
        });

        it('should not mark the field busy when no loading state is given', () => {
            render();

            expect(must('.field').getAttribute('aria-busy')).toBeNull();
        });
    });

    describe('reporting loading to the editor (#38884)', () => {
        const setFieldLoading = vi.fn();

        const createReportingHost = createHostFactory({
            component: DotCardFieldComponent,
            host: MockHostComponent,
            imports: [DotCardFieldContentComponent],
            providers: [{ provide: DotEditContentStore, useValue: { setFieldLoading } }],
            detectChanges: false
        });

        let reporting: SpectatorHost<
            DotCardFieldComponent,
            MockHostComponent & { loading: boolean }
        >;

        const renderInField = (loading: boolean, variable: string | null = 'title') => {
            const attr = variable ? `data-field-variable="${variable}"` : '';
            reporting = createReportingHost(
                `<div ${attr}>
                    <dot-card-field [hasError]="false" [loading]="loading">
                        <dot-card-field-content><input id="title" /></dot-card-field-content>
                    </dot-card-field>
                </div>`,
                { hostProps: { loading } }
            );
            reporting.detectChanges();
        };

        beforeEach(() => {
            vi.useFakeTimers();
            setFieldLoading.mockClear();
        });

        afterEach(() => vi.useRealTimers());

        it('should report the field loading at once', () => {
            renderInField(true);

            expect(setFieldLoading).toHaveBeenCalledExactlyOnceWith('title', true);
        });

        it('should report the field ready only after the current task', () => {
            renderInField(true);

            reporting.setHostInput({ loading: false });
            reporting.detectChanges();

            expect(setFieldLoading).not.toHaveBeenCalledWith('title', false);

            vi.runAllTimers();

            expect(setFieldLoading).toHaveBeenLastCalledWith('title', false);
            expect(setFieldLoading).toHaveBeenCalledTimes(2);
        });

        it('should keep one report open when loading starts again before ready lands', () => {
            renderInField(true);

            reporting.setHostInput({ loading: false });
            reporting.detectChanges();
            reporting.setHostInput({ loading: true });
            reporting.detectChanges();
            vi.runAllTimers();

            expect(setFieldLoading).toHaveBeenCalledExactlyOnceWith('title', true);
        });

        it('should report nothing for a field that never loads', () => {
            renderInField(false);
            vi.runAllTimers();

            expect(setFieldLoading).not.toHaveBeenCalled();
        });

        it('should report nothing outside an editor field', () => {
            renderInField(true, null);

            expect(setFieldLoading).not.toHaveBeenCalled();
        });

        it('should close its report when destroyed while loading', () => {
            renderInField(true);

            reporting.fixture.destroy();

            expect(setFieldLoading).toHaveBeenLastCalledWith('title', false);
        });

        it('should close its report once when destroyed during the settle window', () => {
            renderInField(true);
            reporting.setHostInput({ loading: false });
            reporting.detectChanges();

            reporting.fixture.destroy();
            vi.runAllTimers();

            expect(setFieldLoading.mock.calls).toEqual([
                ['title', true],
                ['title', false]
            ]);
        });
    });
});
