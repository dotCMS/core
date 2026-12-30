import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';

import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';
import { FileUpload } from 'primeng/fileupload';

import {
    DotHttpErrorManagerService,
    DotMessageDisplayService,
    DotMessageService
} from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotConfigurationBackgroundDialogComponent } from './dot-configuration-background-dialog.component';

import { DotConfigurationAssetService } from '../../services/dot-configuration-asset.service';

describe('DotConfigurationBackgroundDialogComponent', () => {
    let spectator: Spectator<DotConfigurationBackgroundDialogComponent>;

    const createComponent = createComponentFactory({
        component: DotConfigurationBackgroundDialogComponent,
        providers: [
            { provide: DotMessageService, useValue: new MockDotMessageService({}) },
            mockProvider(DynamicDialogRef, { close: vi.fn() }),
            mockProvider(DotConfigurationAssetService, {
                uploadImage: vi.fn().mockReturnValue(of('/dA/new-id/asset/custom.jpg'))
            }),
            mockProvider(DotHttpErrorManagerService, { handle: vi.fn() }),
            mockProvider(DotMessageDisplayService, { push: vi.fn() })
        ],
        detectChanges: false
    });

    const open = (current: string) => {
        spectator = createComponent({
            providers: [{ provide: DynamicDialogConfig, useValue: { data: { current } } }]
        });
        spectator.detectChanges();
    };

    const pressed = () =>
        spectator.queryAll('[aria-checked="true"]').map((tile) => tile.getAttribute('data-testid'));

    const tiles = () => spectator.queryAll<HTMLButtonElement>('[role="radio"]');

    const clickButton = (testId: string) =>
        spectator.click(
            spectator.query(byTestId(testId))?.querySelector('button') as HTMLButtonElement
        );

    afterEach(() => vi.clearAllMocks());

    it('does not show the native "No file chosen" text next to Upload Image', () => {
        open('');

        expect(spectator.query(byTestId('configuration-background-upload'))).not.toContainText(
            'No file chosen'
        );
    });

    it('shows the 11 bundled backgrounds and None', () => {
        open('');

        expect(spectator.queryAll(byTestId('configuration-background-tile'))).toHaveLength(11);
        expect(spectator.query(byTestId('configuration-background-none-tile'))).toExist();
    });

    it('highlights the current background', () => {
        open('/html/images/backgrounds/bg-3.jpg');
        const [, , third] = spectator.queryAll(byTestId('configuration-background-tile'));

        expect(third).toHaveAttribute('aria-checked', 'true');
        expect(pressed()).toHaveLength(1);
    });

    it('highlights None when no background is set', () => {
        open('');

        expect(pressed()).toEqual(['configuration-background-none-tile']);
    });

    it('shows a stored custom background as its own tile', () => {
        open('/dA/old-id/asset/office.jpg');

        expect(spectator.query(byTestId('configuration-background-custom-tile'))).toHaveAttribute(
            'aria-checked',
            'true'
        );
    });

    describe('keyboard and screen readers', () => {
        it('is a group of options, one per background', () => {
            open('');

            expect(spectator.query(byTestId('configuration-background-gallery'))).toHaveAttribute(
                'role',
                'radiogroup'
            );
            expect(tiles()).toHaveLength(12);
        });

        it('names each tile once: the thumbnail is decorative next to its file name', () => {
            open('/dA/old-id/asset/office.jpg');

            for (const image of spectator.queryAll('[role="radio"] img')) {
                expect(image).toHaveAttribute('alt', '');
            }
            expect(tiles()[0]).toHaveText('bg-1.jpg');
        });

        it('puts only the selected background in the Tab order, so the dialog opens on it', () => {
            open('/html/images/backgrounds/bg-11.jpg');

            const inTabOrder = tiles().filter((tile) => tile.tabIndex === 0);

            expect(inTabOrder).toHaveLength(1);
            expect(inTabOrder[0]).toHaveText('bg-11.jpg');
            expect(tiles()[0].tabIndex).toBe(-1);
        });

        it('puts the first tile in the Tab order when no tile matches the background', () => {
            open('/html/images/old-screen-background.png');

            expect(tiles().filter((tile) => tile.tabIndex === 0)).toEqual([tiles()[0]]);
        });

        it('moves to the next background with the arrow keys and focuses it', () => {
            open('/html/images/backgrounds/bg-1.jpg');

            spectator.dispatchKeyboardEvent(tiles()[0], 'keydown', 'ArrowRight');
            spectator.detectChanges();

            expect(tiles()[1]).toHaveAttribute('aria-checked', 'true');
            expect(document.activeElement).toBe(tiles()[1]);
        });

        it('wraps from the first background to the last with ArrowLeft', () => {
            open('/html/images/backgrounds/bg-1.jpg');

            spectator.dispatchKeyboardEvent(tiles()[0], 'keydown', 'ArrowLeft');
            spectator.detectChanges();

            expect(pressed()).toEqual(['configuration-background-none-tile']);
            expect(document.activeElement).toBe(tiles()[tiles().length - 1]);
        });
    });

    it('applies the chosen background', () => {
        open('');
        const [first] = spectator.queryAll(byTestId('configuration-background-tile'));
        spectator.click(first);

        clickButton('configuration-background-apply-btn');

        expect(spectator.inject(DynamicDialogRef).close).toHaveBeenCalledWith(
            '/html/images/backgrounds/bg-1.jpg'
        );
    });

    it('applies None as an empty value', () => {
        open('/html/images/backgrounds/bg-3.jpg');
        spectator.click(byTestId('configuration-background-none-tile'));

        clickButton('configuration-background-apply-btn');

        expect(spectator.inject(DynamicDialogRef).close).toHaveBeenCalledWith('');
    });

    it('closes without a value on cancel', () => {
        open('');

        clickButton('configuration-background-cancel-btn');

        expect(spectator.inject(DynamicDialogRef).close).toHaveBeenCalledWith();
    });

    it('uploads an image and selects it', () => {
        open('');
        const file = new File(['x'], 'custom.jpg', { type: 'image/jpeg' });

        spectator.triggerEventHandler(FileUpload, 'onSelect', {
            originalEvent: new Event('change'),
            files: [file],
            currentFiles: [file]
        });
        spectator.detectChanges();

        expect(spectator.inject(DotConfigurationAssetService).uploadImage).toHaveBeenCalledWith(
            file
        );
        expect(pressed()).toEqual(['configuration-background-custom-tile']);
    });

    it('reports a failed upload and keeps the previous selection', () => {
        open('');
        const error = new Error('upload failed');
        vi.mocked(spectator.inject(DotConfigurationAssetService).uploadImage).mockReturnValueOnce(
            throwError(() => error)
        );
        const file = new File(['x'], 'custom.jpg');

        spectator.triggerEventHandler(FileUpload, 'onSelect', {
            originalEvent: new Event('change'),
            files: [file],
            currentFiles: [file]
        });
        spectator.detectChanges();

        expect(spectator.inject(DotHttpErrorManagerService).handle).toHaveBeenCalledWith(error);
        expect(pressed()).toEqual(['configuration-background-none-tile']);
    });
});
