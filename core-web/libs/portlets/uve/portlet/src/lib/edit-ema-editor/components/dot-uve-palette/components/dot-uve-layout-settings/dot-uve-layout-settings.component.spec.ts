import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { MockComponent } from 'ng-mocks';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
import { DotThemeComponent } from '@dotcms/ui';

import { DotUveLayoutSettingsComponent } from './dot-uve-layout-settings.component';

import { UVEStore } from '../../../../../store/dot-uve.store';
import { PageType } from '../../../../../store/models';
import { DotUveContainerSelectComponent } from '../../../dot-uve-container-select/dot-uve-container-select.component';

const SIDEBAR = {
    location: 'left',
    width: 'medium',
    containers: [{ identifier: 'side', uuid: '3', historyUUIDs: ['3'] }]
};

describe('DotUveLayoutSettingsComponent', () => {
    let spectator: Spectator<DotUveLayoutSettingsComponent>;

    const store = {
        pageAsset: signal<unknown>({ containers: { side: { container: { title: 'Side' } } } }),
        pageType: signal(PageType.TRADITIONAL),
        $layoutSettings: signal<unknown>({}),
        layoutSavedPage: signal(null),
        layoutScopeQuestion: signal<unknown>(null),
        layoutDeleteQuestion: signal<unknown>(null),
        layoutSaveStatus: signal<string>('idle'),
        $layoutIsBusy: (): boolean => store.layoutSaveStatus() === 'saving',
        layoutChangeSettings: vi.fn(),
        layoutLoadSettings: vi.fn()
    };

    const createComponent = createComponentFactory({
        component: DotUveLayoutSettingsComponent,
        overrideComponents: [
            [
                DotUveLayoutSettingsComponent,
                {
                    remove: { imports: [DotThemeComponent, DotUveContainerSelectComponent] },
                    add: {
                        imports: [
                            MockComponent(DotThemeComponent),
                            MockComponent(DotUveContainerSelectComponent)
                        ]
                    }
                }
            ]
        ],
        providers: [
            { provide: UVEStore, useValue: store },
            mockProvider(DotMessageService, { get: vi.fn((key: string) => key) })
        ]
    });

    const input = (id: string) =>
        spectator.query(`[data-testid="${id}"] input`) as HTMLInputElement;

    beforeEach(() => {
        vi.clearAllMocks();
        store.pageType.set(PageType.TRADITIONAL);
        store.layoutSaveStatus.set('idle');
        store.layoutScopeQuestion.set(null);
        store.$layoutSettings.set({
            themeId: 'theme',
            header: true,
            footer: false,
            sidebar: SIDEBAR
        });
        spectator = createComponent();
    });

    it('should show the header and footer as they are saved', async () => {
        await spectator.fixture.whenStable();
        spectator.detectChanges();

        expect(input('layout-header').checked).toBe(true);
        expect(input('layout-footer').checked).toBe(false);
    });

    it('should save the header and the footer as they change', () => {
        spectator.click(input('layout-header'));
        expect(store.layoutChangeSettings).toHaveBeenLastCalledWith({ header: false });

        spectator.click(input('layout-footer'));
        expect(store.layoutChangeSettings).toHaveBeenLastCalledWith({ footer: true });
    });

    it('should save the theme, and ignore an empty one', () => {
        spectator.triggerEventHandler(DotThemeComponent, 'onChange', null);
        expect(store.layoutChangeSettings).not.toHaveBeenCalled();

        spectator.triggerEventHandler(DotThemeComponent, 'onChange', 'other');
        expect(store.layoutChangeSettings).toHaveBeenCalledExactlyOnceWith({ themeId: 'other' });
    });

    it('should keep the containers when the sidebar changes sides', () => {
        spectator.triggerEventHandler('[data-testid="layout-sidebar"]', 'onChange', {
            value: 'right'
        });

        expect(store.layoutChangeSettings).toHaveBeenCalledExactlyOnceWith({
            sidebar: { ...SIDEBAR, location: 'right' }
        });
    });

    it('should pass on which containers go away with the sidebar', () => {
        spectator.triggerEventHandler('[data-testid="layout-sidebar"]', 'onChange', { value: '' });

        expect(store.layoutChangeSettings).toHaveBeenCalledExactlyOnceWith(
            { sidebar: expect.objectContaining({ location: '', containers: [] }) },
            SIDEBAR.containers
        );
    });

    it('should show a cancelled change as it was before', () => {
        const isHeaderOn = () => spectator.component['$settings']().header;

        store.layoutChangeSettings.mockImplementationOnce(() => store.layoutScopeQuestion.set({}));
        spectator.click(input('layout-header'));
        spectator.detectChanges();
        expect(isHeaderOn()).toBe(false);

        store.layoutScopeQuestion.set(null);
        spectator.detectChanges();
        expect(isHeaderOn()).toBe(true);
    });

    it('should add a container to the sidebar', () => {
        spectator.triggerEventHandler(DotUveContainerSelectComponent, 'containerChosen', 'extra');
        expect(store.layoutChangeSettings).toHaveBeenLastCalledWith({
            sidebar: {
                ...SIDEBAR,
                containers: [
                    ...SIDEBAR.containers,
                    { identifier: 'extra', uuid: '-1', historyUUIDs: [] }
                ]
            }
        });
    });

    it('should remove a container from the sidebar', () => {
        expect(spectator.query(byTestId('layout-sidebar-container'))).toHaveText('Side');

        spectator.click(
            spectator.query('[data-testid="layout-sidebar-remove"] button') as HTMLElement
        );
        expect(store.layoutChangeSettings).toHaveBeenLastCalledWith(
            { sidebar: { ...SIDEBAR, containers: [] } },
            SIDEBAR.containers
        );
    });

    it('should say that a site of its own decides whether to show the sidebar', () => {
        expect(spectator.query(byTestId('layout-sidebar-headless'))).toBeNull();

        store.pageType.set(PageType.HEADLESS);
        spectator.detectChanges();

        expect(spectator.query(byTestId('layout-sidebar-headless'))).not.toBeNull();
    });

    it('should wait while a change is being saved', async () => {
        store.layoutSaveStatus.set('saving');
        spectator.detectChanges();
        await spectator.fixture.whenStable();
        spectator.detectChanges();

        expect(input('layout-header').disabled).toBe(true);
    });
});
