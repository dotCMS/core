import { Spectator, byTestId, createComponentFactory } from '@openng/spectator/vitest';

import { ButtonModule } from 'primeng/button';

import { DotMessageService } from '@dotcms/data-access';
import { DotMessagePipe } from '@dotcms/ui';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotEmaInfoDisplayComponent } from './dot-ema-info-display.component';

import { InfoOptions } from '../../../../../shared/models';

describe('DotEmaInfoDisplayComponent - Presentational', () => {
    let spectator: Spectator<DotEmaInfoDisplayComponent>;
    let emittedActions: string[] = [];

    const createComponent = createComponentFactory({
        component: DotEmaInfoDisplayComponent,
        imports: [ButtonModule, DotMessagePipe],
        providers: [
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    'uve.toolbar.variant.back': 'Variant {0}. Back to the experiment'
                })
            }
        ],
        detectChanges: false
    });

    beforeEach(() => {
        emittedActions = [];
        spectator = createComponent();

        // Subscribe to output events
        spectator.component.actionClicked.subscribe((optionId) => {
            emittedActions.push(optionId);
        });
    });

    describe('Component Creation', () => {
        it('should create', () => {
            expect(spectator.component).toBeTruthy();
        });
    });

    describe('when options are provided with action icon', () => {
        beforeEach(() => {
            const options: InfoOptions = {
                info: {
                    message: 'editpage.editing.variant',
                    args: ['Variant A']
                },
                icon: 'pi pi-file-edit',
                id: 'variant',
                actionIcon: 'pi pi-arrow-left'
            };
            spectator.setInput('options', options);
            spectator.detectChanges();
        });

        it('should display action button when actionIcon is provided', () => {
            const actionButton = spectator.query(byTestId('info-action'));
            expect(actionButton).toBeTruthy();
        });

        it('should name the variant, and say where the button goes', () => {
            const button = spectator.query('[data-testId="info-action"] button');

            expect(spectator.query(byTestId('info-text'))).toHaveText('Variant A');
            expect(button).toHaveAttribute(
                'aria-label',
                'Variant Variant A. Back to the experiment'
            );
        });

        it('should emit actionClicked event when action button is clicked', () => {
            const actionButton = spectator.query(byTestId('info-action'));
            expect(actionButton).toBeTruthy();

            // Call handleAction directly (it's public and this is what the button calls)
            spectator.component.handleAction();

            expect(emittedActions).toHaveLength(1);
            expect(emittedActions[0]).toBe('variant');
        });
    });

    describe('when options indicate device action', () => {
        beforeEach(() => {
            const options: InfoOptions = {
                info: {
                    message: 'Viewing on Mobile Device',
                    args: []
                },
                icon: 'pi pi-mobile',
                id: 'device',
                actionIcon: 'pi pi-times'
            };
            spectator.setInput('options', options);
            spectator.detectChanges();
        });

        it('should emit device option ID when action is triggered', () => {
            spectator.component.handleAction();

            expect(emittedActions).toHaveLength(1);
            expect(emittedActions[0]).toBe('device');
        });
    });

    describe('when options indicate social media action', () => {
        beforeEach(() => {
            const options: InfoOptions = {
                info: {
                    message: 'Viewing Facebook Preview',
                    args: []
                },
                icon: 'pi pi-facebook',
                id: 'socialMedia',
                actionIcon: 'pi pi-times'
            };
            spectator.setInput('options', options);
            spectator.detectChanges();
        });

        it('should emit socialMedia option ID when action is triggered', () => {
            spectator.component.handleAction();

            expect(emittedActions).toHaveLength(1);
            expect(emittedActions[0]).toBe('socialMedia');
        });
    });

    describe('when options are null or undefined', () => {
        beforeEach(() => {
            spectator.setInput('options', undefined);
            spectator.detectChanges();
        });

        it('should not display anything when options are undefined', () => {
            const actionButton = spectator.query(byTestId('info-action'));
            const infoText = spectator.query(byTestId('info-text'));

            expect(actionButton).toBeFalsy();
            expect(infoText).toBeFalsy();
        });

        it('should not emit event when handleAction is called with no options', () => {
            spectator.component.handleAction();
            expect(emittedActions).toHaveLength(0);
        });
    });

    describe('handleAction method', () => {
        it('should emit optionId when called with valid options', () => {
            const options: InfoOptions = {
                info: { message: 'Test', args: [] },
                icon: 'pi pi-test',
                id: 'test-action',
                actionIcon: 'pi pi-check'
            };
            spectator.setInput('options', options);
            spectator.detectChanges();

            spectator.component.handleAction();

            expect(emittedActions).toEqual(['test-action']);
        });

        it('should not emit when options have no id', () => {
            const options: InfoOptions = {
                info: { message: 'Test', args: [] },
                icon: 'pi pi-test',
                id: null!,
                actionIcon: 'pi pi-check'
            };
            spectator.setInput('options', options);
            spectator.detectChanges();

            spectator.component.handleAction();

            expect(emittedActions).toHaveLength(0);
        });
    });
});
