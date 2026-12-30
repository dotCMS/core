import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { discardPeriodicTasks, fakeAsync, flush, tick } from '@angular/core/testing';

import { Button } from 'primeng/button';
import { Tooltip } from 'primeng/tooltip';

import { DotMessageService } from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotCopyButtonComponent } from './dot-copy-button.component';

import { DotClipboardUtil } from '../../services/clipboard/ClipboardUtil';

const messageServiceMock = new MockDotMessageService({
    Copy: 'Copy',
    Copied: 'Copied'
});

describe('DotCopyButtonComponent', () => {
    let spectator: Spectator<DotCopyButtonComponent>;
    let dotClipboardUtil: DotClipboardUtil;

    const createComponent = createComponentFactory({
        component: DotCopyButtonComponent,
        imports: [Tooltip, Button],
        providers: [{ provide: DotMessageService, useValue: messageServiceMock }, DotClipboardUtil]
    });

    beforeEach(() => {
        spectator = createComponent({
            props: { copy: 'Text to copy' }
        });
        // Component provides its own DotClipboardUtil; spy on that instance so copy() is used
        dotClipboardUtil = spectator.fixture.debugElement.injector.get(DotClipboardUtil);
        vi.spyOn(dotClipboardUtil, 'copy').mockResolvedValue(true);
        spectator.detectChanges();
    });

    describe('with label', () => {
        beforeEach(() => {
            spectator.setInput('label', 'Label');
            spectator.detectChanges();
        });

        it('should show label', () => {
            const button = spectator.query(byTestId('copy-to-clipboard'));
            expect(button?.textContent?.trim()).toBe('Label');
        });

        it('should not show label', () => {
            spectator.setInput('label', null);
            spectator.detectChanges();
            const button = spectator.query(byTestId('copy-to-clipboard'));
            expect(button?.textContent?.trim()).toBe('');
        });

        it('should copy text to clipboard', fakeAsync(() => {
            const stopPropagation = vi.fn();
            const event = { stopPropagation } as unknown as MouseEvent;
            spectator.component.copyUrlToClipboard(event);
            spectator.detectChanges();
            flush(); // flush copy() promise

            expect(dotClipboardUtil.copy).toHaveBeenCalledWith('Text to copy');
            expect(stopPropagation).toHaveBeenCalledTimes(1);
        }));
    });

    it.each(['pi', 'material-symbols-rounded'])(
        'does not take focus when the page opens (%s)',
        (iconStyle) => {
            spectator.setInput('iconStyle', iconStyle);
            spectator.detectChanges();

            expect(spectator.query('[autofocus]')).not.toExist();
        }
    );

    describe('accessible name', () => {
        it('names an icon-only button after its tooltip', () => {
            spectator.setInput('tooltipText', 'Copy URL');
            spectator.detectChanges();

            expect(
                spectator.query(byTestId('copy-to-clipboard'))?.querySelector('button')
            ).toHaveAttribute('aria-label', 'Copy URL');
        });

        it('names an icon-only button "Copy" when it has no tooltip', () => {
            expect(
                spectator.query(byTestId('copy-to-clipboard'))?.querySelector('button')
            ).toHaveAttribute('aria-label', 'Copy');
        });

        it('names an icon-only Material Symbols button too', () => {
            spectator.setInput('iconStyle', 'material-symbols-rounded');
            spectator.detectChanges();

            expect(
                spectator.query(byTestId('copy-to-clipboard'))?.querySelector('button')
            ).toHaveAttribute('aria-label', 'Copy');
        });

        it('leaves a labelled button to be named by its label', () => {
            spectator.setInput('label', 'Copy link');
            spectator.detectChanges();

            expect(
                spectator.query(byTestId('copy-to-clipboard'))?.querySelector('button')
            ).not.toHaveAttribute('aria-label');
        });
    });

    describe('with tooltip', () => {
        const TOOLTIP_SHOW_DELAY = 800;

        beforeEach(() => {
            spectator.setInput('tooltipText', 'Tooltip text');
            spectator.detectChanges();
        });

        it('should show tooltip', fakeAsync(() => {
            const button = spectator.query(byTestId('copy-to-clipboard'));
            button?.dispatchEvent(new Event('mouseenter'));
            spectator.detectChanges();

            tick(TOOLTIP_SHOW_DELAY);
            spectator.detectChanges();

            const tooltipElement = document.querySelector('[data-testid="tooltip-content"]');
            expect(tooltipElement).toBeTruthy();
            expect(tooltipElement?.textContent?.trim()).toBe('Tooltip text');
            discardPeriodicTasks();
        }));

        it('should show "Copied" in tooltip after clicking', fakeAsync(() => {
            const event = { stopPropagation: vi.fn() } as unknown as MouseEvent;
            spectator.component.copyUrlToClipboard(event);
            tick(0); // flush promise .then()
            spectator.detectChanges();

            expect(spectator.component.$tooltipText()).toBe('Copied');
            discardPeriodicTasks();
        }));

        it('should show "Error" in tooltip when the clipboard refuses the copy', fakeAsync(() => {
            vi.mocked(dotClipboardUtil.copy).mockResolvedValue(false);
            vi.spyOn(console, 'error').mockImplementation(() => undefined);
            const event = { stopPropagation: vi.fn() } as unknown as MouseEvent;
            spectator.component.copyUrlToClipboard(event);
            tick(0); // flush promise .then()
            spectator.detectChanges();

            expect(spectator.component.$tooltipText()).toBe('Error');
            discardPeriodicTasks();
        }));

        it('should reset tooltip text after 1 second', fakeAsync(() => {
            const event = { stopPropagation: vi.fn() } as unknown as MouseEvent;
            spectator.component.copyUrlToClipboard(event);
            tick(0); // flush promise .then()
            spectator.detectChanges();

            tick(1000);
            spectator.detectChanges();

            expect(spectator.component.$tooltipText()).toBe('Tooltip text');
        }));
    });
});
