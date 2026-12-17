import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of, Subject, throwError } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';

import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';
import { FileUpload } from 'primeng/fileupload';

import {
    DotCompanyConfigurationService,
    DotHttpErrorManagerService,
    DotMessageDisplayService,
    DotMessageService
} from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import {
    DotConfigurationLogoDialogComponent,
    LOGO_ACCEPT
} from './dot-configuration-logo-dialog.component';

import { DotConfigurationAssetService } from '../../services/dot-configuration-asset.service';

describe('DotConfigurationLogoDialogComponent', () => {
    let spectator: Spectator<DotConfigurationLogoDialogComponent>;

    const STOCK_LOGO = '/dA/stock-id/asset/dotcms-logo.png';
    const getDotcmsLogo = vi.fn();

    const createComponent = createComponentFactory({
        component: DotConfigurationLogoDialogComponent,
        providers: [
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    'configuration.validation.asset-path':
                        'Use an asset path that starts with /dA/.',
                    'configuration.validation.asset-not-found': 'No image was found at this path.',
                    'configuration.validation.required': 'This field is required.',
                    'configuration.logo-dialog.drop': 'Drag and drop an image here, or',
                    'configuration.logo-dialog.browse': 'choose a file',
                    'configuration.logo-dialog.drop.suffix': 'to upload.',
                    'configuration.logo-dialog.replace': 'replace'
                })
            },
            mockProvider(DynamicDialogRef, { close: vi.fn() }),
            mockProvider(DotConfigurationAssetService, {
                uploadImage: vi.fn().mockReturnValue(of('/dA/new-id/asset/brand.svg'))
            }),
            mockProvider(DotHttpErrorManagerService, { handle: vi.fn() }),
            mockProvider(DotMessageDisplayService, { push: vi.fn() }),
            mockProvider(DotCompanyConfigurationService, { getDotcmsLogo })
        ],
        detectChanges: false
    });

    const open = (current: string, offerDotcmsLogo = false) => {
        spectator = createComponent({
            providers: [
                { provide: DynamicDialogConfig, useValue: { data: { current, offerDotcmsLogo } } }
            ]
        });
        spectator.detectChanges();
    };

    const dotcmsLogoButton = () =>
        spectator
            .query(byTestId('configuration-logo-dotcms-btn'))
            ?.querySelector('button') as HTMLButtonElement;

    const applyButton = () =>
        spectator
            .query(byTestId('configuration-logo-apply-btn'))
            ?.querySelector('button') as HTMLButtonElement;

    const selectFile = (file: File) => {
        spectator.triggerEventHandler(FileUpload, 'onSelect', {
            originalEvent: new Event('change'),
            files: [file],
            currentFiles: [file]
        });
        spectator.detectChanges();
    };

    beforeEach(() => getDotcmsLogo.mockReturnValue(of(STOCK_LOGO)));

    afterEach(() => vi.clearAllMocks());

    describe('Use dotCMS Logo', () => {
        it('is not offered for the navbar logo', () => {
            open('');

            expect(spectator.query(byTestId('configuration-logo-dotcms-btn'))).not.toExist();
            expect(getDotcmsLogo).not.toHaveBeenCalled();
        });

        it('puts the stock logo in the field, applied like any other path', () => {
            open('/dA/logo-id/asset/custom.png', true);

            spectator.click(dotcmsLogoButton());
            spectator.detectChanges();
            spectator.click(applyButton());

            expect(spectator.inject(DynamicDialogRef).close).toHaveBeenCalledWith(STOCK_LOGO);
        });

        it('is disabled, without an error, when the instance has no stock logo', () => {
            getDotcmsLogo.mockReturnValue(throwError(() => new HttpErrorResponse({ status: 404 })));
            open('/dA/logo-id/asset/custom.png', true);

            expect(dotcmsLogoButton()).toBeDisabled();
            expect(spectator.inject(DotHttpErrorManagerService).handle).not.toHaveBeenCalled();
        });

        it('reports any other failure and stays disabled', () => {
            const error = new HttpErrorResponse({ status: 500 });
            getDotcmsLogo.mockReturnValue(throwError(() => error));
            open('/dA/logo-id/asset/custom.png', true);

            expect(dotcmsLogoButton()).toBeDisabled();
            expect(spectator.inject(DotHttpErrorManagerService).handle).toHaveBeenCalledWith(error);
        });
    });

    describe('drop zone', () => {
        const dropzoneIcon = () =>
            spectator.query(byTestId('configuration-logo-dropzone-icon')) as HTMLElement;

        it('invites to drag and drop or choose a file when there is no logo', () => {
            open('');

            const text = spectator.query(byTestId('configuration-logo-dropzone-text'));

            expect(text?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
                'Drag and drop an image here, or choose a file to upload.'
            );
            expect(dropzoneIcon()).toHaveText('upload');
        });

        it('opens the file picker on click', () => {
            open('/dA/logo-id/asset/logo.svg');
            const choose = vi.spyOn(spectator.query(FileUpload) as FileUpload, 'choose');

            spectator.click(byTestId('configuration-logo-dropzone'));

            expect(choose).toHaveBeenCalled();
        });

        it('opens with the invitation even when there is a current logo', async () => {
            open('/dA/logo-id/asset/logo.svg');
            await spectator.fixture.whenStable();

            expect(spectator.query(byTestId('configuration-logo-dropzone-text'))).toExist();
            expect(spectator.query(byTestId('configuration-logo-preview'))).not.toExist();
            expect(spectator.query(byTestId('configuration-logo-path'))).toHaveValue(
                '/dA/logo-id/asset/logo.svg'
            );
        });

        it('shows the selected logo inside the drop zone, with its name and a replace link', () => {
            open('/dA/logo-id/asset/logo.svg');
            spectator.typeInElement(
                '/dA/new-id/asset/brand.svg',
                byTestId('configuration-logo-path')
            );
            spectator.detectChanges();
            const dropzone = spectator.query(
                byTestId('configuration-logo-dropzone')
            ) as HTMLElement;

            expect(dropzone.querySelector('img')).toHaveAttribute(
                'src',
                '/dA/new-id/asset/brand.svg'
            );
            expect(dropzone).toContainText('brand.svg');
            expect(dropzone).toContainText('replace');
            expect(spectator.query(byTestId('configuration-logo-dropzone-text'))).not.toExist();
        });

        it('shows an uploaded image inside the drop zone', () => {
            open('/dA/logo-id/asset/logo.svg');

            selectFile(new File(['<svg/>'], 'brand.svg', { type: 'image/svg+xml' }));

            expect(spectator.query(byTestId('configuration-logo-preview'))).toHaveAttribute(
                'src',
                '/dA/new-id/asset/brand.svg'
            );
        });

        it('shows the dotCMS logo inside the drop zone once it is chosen', () => {
            open('/dA/logo-id/asset/custom.png', true);

            spectator.click(dotcmsLogoButton());
            spectator.detectChanges();

            expect(spectator.query(byTestId('configuration-logo-preview'))).toHaveAttribute(
                'src',
                STOCK_LOGO
            );
        });

        it('goes back to the invitation when the path returns to the current logo', () => {
            open('/dA/logo-id/asset/logo.svg');
            spectator.typeInElement(
                '/dA/new-id/asset/brand.svg',
                byTestId('configuration-logo-path')
            );
            spectator.detectChanges();

            spectator.typeInElement(
                '/dA/logo-id/asset/logo.svg',
                byTestId('configuration-logo-path')
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('configuration-logo-preview'))).not.toExist();
        });

        it('has no preview box outside the drop zone', () => {
            open('/dA/logo-id/asset/logo.svg');
            spectator.typeInElement(
                '/dA/new-id/asset/brand.svg',
                byTestId('configuration-logo-path')
            );
            spectator.detectChanges();
            const dropzone = spectator.query(
                byTestId('configuration-logo-dropzone')
            ) as HTMLElement;

            expect(spectator.queryAll('img').filter((img) => !dropzone.contains(img))).toHaveLength(
                0
            );
        });

        it('goes back to the invitation when the path has no image behind it', () => {
            open('');
            spectator.typeInElement(
                '/dA/doesnotexist/asset/x.png',
                byTestId('configuration-logo-path')
            );
            spectator.detectChanges();

            spectator.dispatchFakeEvent(
                spectator.query(byTestId('configuration-logo-preview')) as HTMLElement,
                'error'
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('configuration-logo-preview'))).not.toExist();
            expect(spectator.query(byTestId('configuration-logo-dropzone-text'))).toExist();
        });

        it('goes back to the invitation when the path is not an asset path', () => {
            open('');
            spectator.typeInElement('/application/logo.svg', byTestId('configuration-logo-path'));
            spectator.detectChanges();

            expect(spectator.query(byTestId('configuration-logo-preview'))).not.toExist();
            expect(spectator.query(byTestId('configuration-logo-dropzone-text'))).toExist();
        });

        it('shows a spinning icon and stays disabled while uploading', () => {
            open('/dA/logo-id/asset/logo.svg');
            vi.mocked(
                spectator.inject(DotConfigurationAssetService).uploadImage
            ).mockReturnValueOnce(new Subject<string>());

            selectFile(new File(['<svg/>'], 'brand.svg', { type: 'image/svg+xml' }));

            expect(dropzoneIcon()).toHaveText('progress_activity');
            expect(dropzoneIcon()).toHaveClass('animate-spin');
            expect(spectator.query(byTestId('configuration-logo-dropzone'))).toBeDisabled();
        });
    });

    it('lets the picker offer the common web image formats', () => {
        open('/dA/logo-id/asset/logo.svg');

        expect(spectator.query(FileUpload)?.accept).toBe(LOGO_ACCEPT);
    });

    it.each(['.svg', '.png', '.jpg', '.jpeg', '.gif', '.webp'])('accepts %s', (extension) => {
        expect(LOGO_ACCEPT.split(',')).toContain(extension);
    });

    it('does not accept files that are not images', () => {
        expect(LOGO_ACCEPT).not.toMatch(/pdf|zip/);
    });

    it('starts with the current logo in the path field', async () => {
        open('/dA/logo-id/asset/logo.svg');
        await spectator.fixture.whenStable();

        expect(spectator.query(byTestId('configuration-logo-path'))).toHaveValue(
            '/dA/logo-id/asset/logo.svg'
        );
    });

    it('uploads a file and applies its asset path', () => {
        open('/dA/logo-id/asset/logo.svg');
        const file = new File(['<svg/>'], 'brand.svg', { type: 'image/svg+xml' });

        selectFile(file);
        spectator.click(applyButton());

        expect(spectator.inject(DotConfigurationAssetService).uploadImage).toHaveBeenCalledWith(
            file
        );
        expect(spectator.inject(DynamicDialogRef).close).toHaveBeenCalledWith(
            '/dA/new-id/asset/brand.svg'
        );
    });

    it('applies an asset path typed by hand', () => {
        open('/dA/logo-id/asset/logo.svg');

        spectator.typeInElement(
            '/dA/other-id/asset/other.png',
            byTestId('configuration-logo-path')
        );
        spectator.detectChanges();
        spectator.click(applyButton());

        expect(spectator.inject(DynamicDialogRef).close).toHaveBeenCalledWith(
            '/dA/other-id/asset/other.png'
        );
    });

    it('accepts an asset whose file name has spaces and parentheses', () => {
        open('/dA/logo-id/asset/logo.svg');

        spectator.typeInElement(
            '/dA/fa15df96/asset/image (8).png',
            byTestId('configuration-logo-path')
        );
        spectator.detectChanges();
        spectator.click(applyButton());

        expect(spectator.query(byTestId('configuration-logo-path-error'))).not.toExist();
        expect(spectator.inject(DynamicDialogRef).close).toHaveBeenCalledWith(
            '/dA/fa15df96/asset/image (8).png'
        );
    });

    it('rejects a path outside the asset store, keeping Apply enabled', () => {
        open('/dA/logo-id/asset/logo.svg');

        spectator.typeInElement('/application/logo.svg', byTestId('configuration-logo-path'));
        spectator.detectChanges();

        expect(spectator.query(byTestId('configuration-logo-path-error'))).toHaveText(
            'Use an asset path that starts with /dA/.'
        );
        expect(applyButton()).not.toBeDisabled();

        spectator.click(applyButton());

        expect(spectator.inject(DynamicDialogRef).close).not.toHaveBeenCalled();
    });

    it('does not allow leaving the logo empty, saying so on Apply', () => {
        open('');

        expect(applyButton()).not.toBeDisabled();

        spectator.click(applyButton());
        spectator.detectChanges();

        expect(spectator.query(byTestId('configuration-logo-path-error'))).toHaveText(
            'This field is required.'
        );
        expect(spectator.inject(DynamicDialogRef).close).not.toHaveBeenCalled();
    });

    it('ignores Apply while an upload is in progress', () => {
        open('/dA/logo-id/asset/logo.svg');
        const upload = new Subject<string>();
        vi.mocked(spectator.inject(DotConfigurationAssetService).uploadImage).mockReturnValueOnce(
            upload
        );

        selectFile(new File(['<svg/>'], 'brand.svg', { type: 'image/svg+xml' }));

        expect(applyButton()).not.toBeDisabled();

        spectator.click(applyButton());

        expect(spectator.inject(DynamicDialogRef).close).not.toHaveBeenCalled();
    });

    it('opens empty without showing an error', () => {
        open('');

        expect(spectator.query(byTestId('configuration-logo-path-error'))).not.toExist();
        expect(spectator.query(byTestId('configuration-logo-path'))).not.toHaveAttribute(
            'aria-invalid',
            'true'
        );
    });

    it('reports a failed upload and keeps the current logo', async () => {
        open('/dA/logo-id/asset/logo.svg');
        const error = new Error('upload failed');
        vi.mocked(spectator.inject(DotConfigurationAssetService).uploadImage).mockReturnValueOnce(
            throwError(() => error)
        );

        selectFile(new File(['x'], 'brand.png'));
        await spectator.fixture.whenStable();

        expect(spectator.inject(DotHttpErrorManagerService).handle).toHaveBeenCalledWith(error);
        expect(spectator.query(byTestId('configuration-logo-path'))).toHaveValue(
            '/dA/logo-id/asset/logo.svg'
        );
    });

    it('closes without a value on cancel', () => {
        open('/dA/logo-id/asset/logo.svg');

        spectator.click(
            spectator
                .query(byTestId('configuration-logo-cancel-btn'))
                ?.querySelector('button') as HTMLButtonElement
        );

        expect(spectator.inject(DynamicDialogRef).close).toHaveBeenCalledWith();
    });

    describe('an asset path with no image behind it', () => {
        const openWithMissingImage = () => {
            open('/dA/logo-id/asset/logo.svg');
            spectator.typeInElement(
                '/dA/doesnotexist/asset/x.png',
                byTestId('configuration-logo-path')
            );
            spectator.detectChanges();
        };
        const brokenPreview = () => {
            spectator.dispatchFakeEvent(
                spectator.query(byTestId('configuration-logo-preview')) as HTMLElement,
                'error'
            );
            spectator.detectChanges();
        };

        it('says nothing until Apply is clicked', () => {
            openWithMissingImage();

            brokenPreview();

            expect(spectator.query(byTestId('configuration-logo-path-error'))).not.toExist();
            expect(applyButton()).not.toBeDisabled();
        });

        it('says so on Apply and stays open', () => {
            openWithMissingImage();
            brokenPreview();

            spectator.click(applyButton());
            spectator.detectChanges();

            expect(spectator.query(byTestId('configuration-logo-path-error'))).toHaveText(
                'No image was found at this path.'
            );
            expect(spectator.query(byTestId('configuration-logo-path'))).toHaveAttribute(
                'aria-invalid',
                'true'
            );
            expect(spectator.inject(DynamicDialogRef).close).not.toHaveBeenCalled();
        });

        it('clears the error once another path is typed', () => {
            openWithMissingImage();
            brokenPreview();
            spectator.click(applyButton());
            spectator.detectChanges();

            spectator.typeInElement(
                '/dA/logo-id/asset/custom.png',
                byTestId('configuration-logo-path')
            );
            spectator.detectChanges();

            expect(spectator.query(byTestId('configuration-logo-path-error'))).not.toExist();
            expect(applyButton()).not.toBeDisabled();
        });
    });
});
