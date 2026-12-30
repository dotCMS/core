import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it } from 'vitest';

import { AddToBundleService, DotCurrentUserService, DotMessageService } from '@dotcms/data-access';
import { LoggerService } from '@dotcms/dotcms-js';
import { DotBundle } from '@dotcms/dotcms-models';

import { DotAddToBundleComponent } from './dot-add-to-bundle.component';

const BUNDLES: DotBundle[] = [
    { id: 'b1', name: 'Release 1' },
    { id: 'b2', name: 'Release 2' }
];

describe('DotAddToBundleComponent', () => {
    let spectator: Spectator<DotAddToBundleComponent>;

    const createComponent = createComponentFactory({
        component: DotAddToBundleComponent,
        componentProviders: [
            mockProvider(AddToBundleService, {
                getBundles: () => of(BUNDLES),
                addToBundle: () => of({ errors: 0, errorMessages: [] })
            }),
            mockProvider(DotCurrentUserService)
        ],
        providers: [
            mockProvider(DotMessageService, { get: (key: string) => key }),
            mockProvider(LoggerService)
        ],
        detectChanges: false
    });

    // `root`: the dialog renders its content and footer in an overlay outside the host.
    const bundleInput = (): HTMLInputElement =>
        spectator.query<HTMLInputElement>(byTestId('add-bundle-input'), {
            root: true
        }) as HTMLInputElement;

    const open = async (): Promise<void> => {
        spectator = createComponent({ props: { assetIdentifier: 'asset-1' } });
        spectator.detectChanges();
        await spectator.fixture.whenStable();
        spectator.detectChanges();
    };

    beforeEach(() => {
        sessionStorage.clear();
    });

    describe('the last bundle used', () => {
        it('should preselect the bundle the legacy push-publishing dialog stored', async () => {
            sessionStorage.setItem(
                'lastSelectedBundle',
                JSON.stringify({ name: 'Release 2', id: 'b2' })
            );

            await open();

            expect(bundleInput().value).toBe('Release 2');
        });

        it('should open with no bundle when nothing was stored', async () => {
            await open();

            expect(bundleInput().value).toBe('');
        });

        it('should open with no bundle, and still open, when the stored value is not a bundle', async () => {
            sessionStorage.setItem('lastSelectedBundle', '{not json');

            await open();

            expect(bundleInput()).toBeTruthy();
            expect(bundleInput().value).toBe('');
        });

        it('should store the bundle under the key and shape the legacy dialog reads, after adding', async () => {
            await open();

            spectator.typeInElement('Release 3', bundleInput());
            spectator.detectChanges();
            const add = spectator.query(byTestId('dotDialogAcceptAction'), { root: true });
            expect(add).toBeTruthy();
            spectator.click(add ?? undefined);

            expect(JSON.parse(sessionStorage.getItem('lastSelectedBundle') ?? 'null')).toEqual({
                id: 'Release 3',
                name: 'Release 3'
            });
        });
    });
});
