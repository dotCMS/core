import {
    Spectator,
    byTestId,
    createComponentFactory,
    mockProvider
} from '@openng/spectator/vitest';

import { Clipboard } from '@angular/cdk/clipboard';
import { WritableSignal, signal } from '@angular/core';

import { MessageService } from 'primeng/api';

import { DotMessageService } from '@dotcms/data-access';
import { DotSite } from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { WINDOW } from '@dotcms/utils';
import { MockDotMessageService, createFakeSite } from '@dotcms/utils-testing';

import { DotUvePageLinksComponent } from './dot-uve-page-links.component';

import { DotPageApiParams } from '../../../../../services/dot-page-api/dot-page-api.service';
import { PERSONA_KEY } from '../../../../../shared/consts';
import { MOCK_RESPONSE_HEADLESS } from '../../../../../shared/mocks';
import { UVEStore } from '../../../../../store/dot-uve.store';

const PAGE_PARAMS: DotPageApiParams = {
    url: '/my-page',
    clientHost: 'https://example.com',
    language_id: '1',
    [PERSONA_KEY]: 'dot:persona'
};

const MESSAGES = {
    Copied: 'Copied',
    'uve.toolbar.page.urls.title': 'Page URLs',
    'uve.toolbar.page.live.url': 'Live URL',
    'uve.toolbar.page.current.view.url': 'Current View URL',
    'uve.toolbar.page.current.site.url': 'Site URL'
};

describe('DotUvePageLinksComponent', () => {
    let spectator: Spectator<DotUvePageLinksComponent>;
    let siteDetails: WritableSignal<DotSite | null>;
    let pageParams: WritableSignal<DotPageApiParams>;

    const createComponent = createComponentFactory({
        component: DotUvePageLinksComponent,
        providers: [
            {
                provide: UVEStore,
                useFactory: () => ({ pageParams, pageAsset: signal(MOCK_RESPONSE_HEADLESS) })
            },
            { provide: GlobalStore, useFactory: () => ({ siteDetails }) },
            { provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) },
            { provide: WINDOW, useValue: window },
            mockProvider(MessageService),
            mockProvider(Clipboard)
        ],
        detectChanges: false
    });

    /** PrimeNG renders the clickable, named `<button>` inside the `p-button` host. */
    const buttonIn = (host: Element | null) => host?.querySelector('button') as HTMLButtonElement;

    const openLinks = () => {
        spectator.click(buttonIn(spectator.query(byTestId('uve-toolbar-copy-url'))));
        spectator.detectChanges();
    };

    beforeEach(() => {
        siteDetails = signal(createFakeSite({ hostname: 'demo.dotcms.com' }));
        pageParams = signal(PAGE_PARAMS);
        spectator = createComponent();
    });

    it('should name its button, which is only an icon', () => {
        spectator.detectChanges();

        expect(buttonIn(spectator.query(byTestId('uve-toolbar-copy-url')))).toHaveAttribute(
            'aria-label',
            'Page URLs'
        );
    });

    it.each([
        {
            case: 'joins the client host and the page path',
            url: '/my-page',
            clientHost: 'https://example.com',
            expected: 'https://example.com/my-page'
        },
        {
            case: 'drops a trailing /index',
            url: '/my-page/index',
            clientHost: 'https://example.com',
            expected: 'https://example.com/my-page'
        },
        {
            case: 'drops a trailing /index.html',
            url: '/my-page/index.html',
            clientHost: 'https://example.com',
            expected: 'https://example.com/my-page'
        },
        {
            case: 'falls back to the window origin without a client host',
            url: '/my-page',
            clientHost: undefined,
            expected: `${window.location.origin}/my-page`
        },
        {
            case: 'falls back to the root path without a url',
            url: '',
            clientHost: 'https://example.com',
            expected: 'https://example.com/'
        }
    ])('should list the live URL: $case', ({ url, clientHost, expected }) => {
        pageParams.set({ ...PAGE_PARAMS, url, clientHost });
        spectator.detectChanges();
        openLinks();

        const [liveUrl] = spectator.queryAll(byTestId('copy-url-link'), { root: true });

        expect(liveUrl).toHaveAttribute('href', expected);
    });

    it('should list the live URL, the current view URL and the current site URL', () => {
        const siteId = MOCK_RESPONSE_HEADLESS.site.identifier;

        spectator.detectChanges();
        openLinks();

        const labels = spectator
            .queryAll(byTestId('copy-url-label'), { root: true })
            .map((label) => label.textContent.trim());
        const links = spectator
            .queryAll(byTestId('copy-url-link'), { root: true })
            .map((link) => link.getAttribute('href'));

        expect(labels).toEqual(['Live URL', 'Current View URL', 'Site URL']);
        expect(links).toEqual([
            'https://example.com/my-page',
            `https://example.com/my-page?language_id=1&com.dotmarketing.persona.id=dot%3Apersona&host_id=${siteId}`,
            'https://demo.dotcms.com/my-page'
        ]);
    });

    it('should leave the site URL out when no site is selected', () => {
        siteDetails.set(null);
        spectator.detectChanges();
        openLinks();

        const labels = spectator
            .queryAll(byTestId('copy-url-label'), { root: true })
            .map((label) => label.textContent.trim());

        expect(labels).toEqual(['Live URL', 'Current View URL']);
    });

    it('should copy the chosen URL and show the "Copied" toast', () => {
        spectator.detectChanges();
        openLinks();

        const [liveUrlCopyButton] = spectator.queryAll(byTestId('copy-url-button'), {
            root: true
        });
        spectator.click(buttonIn(liveUrlCopyButton));

        expect(spectator.inject(Clipboard).copy).toHaveBeenCalledWith(
            'https://example.com/my-page'
        );
        expect(spectator.inject(MessageService).add).toHaveBeenCalledWith({
            severity: 'success',
            summary: 'Copied',
            life: 3000
        });
    });
});
