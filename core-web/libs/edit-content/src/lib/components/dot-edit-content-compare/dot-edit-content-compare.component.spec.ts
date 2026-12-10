import { createComponentFactory, Spectator } from '@openng/spectator/vitest';
import { MockPipe } from 'ng-mocks';
import { vi } from 'vitest';

import { Component, input, signal } from '@angular/core';

import { DotCMSContentlet, DotContentCompareEvent, DotLanguage } from '@dotcms/dotcms-models';
import { DotContentCompareComponent } from '@dotcms/portlets/dot-ema/ui';
import { DotMessagePipe, DotRelativeDatePipe } from '@dotcms/ui';
import { createFakeContentlet, createFakeLanguage } from '@dotcms/utils-testing';

import {
    DEFAULT_LOCALE_ISO_KEY,
    DotEditContentCompareComponent
} from './dot-edit-content-compare.component';

import { DotEditContentStore } from '../../store/edit-content.store';

/** Stands in for `dot-content-compare` so the spec can read the `data` it receives. */
@Component({
    selector: 'dot-content-compare',
    template: ''
})
class DotContentCompareStubComponent {
    readonly data = input<DotContentCompareEvent>();
    readonly showActions = input<boolean>();
    readonly reverseColumns = input<boolean>();
}

describe('DotEditContentCompareComponent', () => {
    let spectator: Spectator<DotEditContentCompareComponent>;

    const compareContentlet = createFakeContentlet({
        inode: 'compare-inode',
        identifier: 'compare-identifier'
    });
    const $compareContentlet = signal<DotCMSContentlet | null>(compareContentlet);
    const $currentLocale = signal<DotLanguage | null>(null);

    const createComponent = createComponentFactory({
        component: DotEditContentCompareComponent,
        overrideComponents: [
            [
                DotEditContentCompareComponent,
                {
                    remove: {
                        imports: [DotContentCompareComponent, DotMessagePipe, DotRelativeDatePipe]
                    },
                    add: {
                        imports: [
                            DotContentCompareStubComponent,
                            MockPipe(DotMessagePipe, (key: string) => key),
                            MockPipe(DotRelativeDatePipe, () => '')
                        ]
                    }
                }
            ]
        ],
        providers: [
            {
                provide: DotEditContentStore,
                useValue: {
                    compareContentlet: $compareContentlet,
                    currentLocale: $currentLocale,
                    isSidebarOpen: vi.fn().mockReturnValue(true),
                    toggleSidebar: vi.fn()
                }
            }
        ]
    });

    const compareData = () =>
        spectator.query(DotContentCompareStubComponent)?.data() as DotContentCompareEvent;

    const showLocale = (locale: DotLanguage | null) => {
        $currentLocale.set(locale);
        spectator.detectChanges();
    };

    beforeEach(() => {
        $compareContentlet.set(compareContentlet);
        $currentLocale.set(null);
        spectator = createComponent();
    });

    describe('compare data', () => {
        it('should build the language key from languageCode and countryCode for a non-default locale', () => {
            showLocale(
                createFakeLanguage({
                    id: 2,
                    language: 'Spanish',
                    languageCode: 'es',
                    countryCode: 'ES'
                })
            );

            expect(compareData()).toEqual({
                inode: 'compare-inode',
                identifier: 'compare-identifier',
                language: 'es-es'
            });
        });

        it('should use only the languageCode when the locale has no country code', () => {
            showLocale(
                createFakeLanguage({
                    id: 3,
                    language: 'Italian',
                    languageCode: 'it',
                    countryCode: ''
                })
            );

            expect(compareData().language).toBe('it');
        });

        it('should normalize a mixed-case isoCode to lowercase when present', () => {
            showLocale(
                createFakeLanguage({
                    id: 2,
                    language: 'Spanish',
                    languageCode: 'es',
                    countryCode: 'ES',
                    isoCode: 'ES-es'
                })
            );

            expect(compareData().language).toBe('es-es');
        });

        it('should fall back to the default locale key when there is no current locale', () => {
            showLocale(null);

            expect(compareData().language).toBe(DEFAULT_LOCALE_ISO_KEY);
        });

        it('should keep resolving en-us for the default en-US locale (regression)', () => {
            showLocale(
                createFakeLanguage({
                    id: 1,
                    language: 'English',
                    languageCode: 'en',
                    countryCode: 'US'
                })
            );

            expect(compareData().language).toBe('en-us');
        });
    });
});
