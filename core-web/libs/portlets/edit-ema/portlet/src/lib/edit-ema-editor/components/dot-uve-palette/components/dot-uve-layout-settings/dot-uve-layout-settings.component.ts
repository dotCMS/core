import { Component, computed, effect, inject, linkedSignal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { SelectChangeEvent, SelectModule } from 'primeng/select';
import { ToggleSwitchModule } from 'primeng/toggleswitch';

import { DotMessageService } from '@dotcms/data-access';
import { DotCMSColumnContainer, DotCMSLayout } from '@dotcms/types';
import { DotMessagePipe, DotThemeComponent } from '@dotcms/ui';

import { UVEStore, UVEStoreInstance } from '../../../../../store/dot-uve.store';
import { LayoutSettings } from '../../../../../store/features/layout/withLayoutEditing';
import { PageType } from '../../../../../store/models';
import { newContainer } from '../../../../../utils/layout-operations';
import { DotUveContainerSelectComponent } from '../../../dot-uve-container-select/dot-uve-container-select.component';

type Sidebar = DotCMSLayout['sidebar'];

const DEFAULT_WIDTH = 'medium';

/**
 * The parts of the layout around the rows: the theme, the header, the footer and the sidebar. Each
 * change is saved at once.
 */
@Component({
    selector: 'dot-uve-layout-settings',
    imports: [
        ButtonModule,
        DotMessagePipe,
        DotThemeComponent,
        DotUveContainerSelectComponent,
        FormsModule,
        SelectModule,
        ToggleSwitchModule
    ],
    templateUrl: './dot-uve-layout-settings.component.html',
    host: { class: 'block' }
})
export class DotUveLayoutSettingsComponent {
    protected readonly store = inject(UVEStore) as UVEStoreInstance;
    readonly #messages = inject(DotMessageService);

    protected readonly $isSaving = computed(() => this.store.layoutSaveStatus() === 'saving');
    protected readonly $isHeadless = computed(() => this.store.pageType() === PageType.HEADLESS);

    /** Whether a change waits for an answer, or is being saved. */
    readonly #isChanging = computed(
        () =>
            !!this.store.layoutScopeQuestion() ||
            !!this.store.layoutDeleteQuestion() ||
            this.$isSaving()
    );

    /**
     * What the controls show. A control changes before the change is saved, so this goes back to
     * the saved settings when the user cancels or the save fails.
     */
    protected readonly $settings = linkedSignal<
        { isChanging: boolean; status: string; saved: LayoutSettings },
        LayoutSettings
    >({
        source: () => ({
            isChanging: this.#isChanging(),
            status: this.store.layoutSaveStatus(),
            saved: this.store.$layoutSettings()
        }),
        computation: ({ isChanging, saved }, previous) =>
            isChanging && previous ? previous.value : { ...saved }
    });

    protected readonly $containers = computed(() => this.#containersOf(this.$settings().sidebar));

    protected readonly $containerTitles = computed(() => {
        const known = this.store.pageAsset()?.containers ?? {};

        return this.$containers().map(
            ({ identifier }) => known[identifier]?.container?.title ?? identifier
        );
    });

    protected readonly locations = ['', 'left', 'right'].map((value) => ({
        value,
        label: this.#messages.get(`uve.layout.sidebar.${value || 'none'}`)
    }));

    protected readonly widths = ['small', 'medium', 'large'].map((value) => ({
        value,
        label: this.#messages.get(`uve.layout.sidebar.width.${value}`)
    }));

    constructor() {
        effect(() => {
            const isKnown = !!this.store.layoutSavedPage();
            const status = this.store.layoutSaveStatus();
            this.store.pageAsset();

            if (!isKnown && (status === 'idle' || status === 'saved')) {
                untracked(() => this.store.layoutLoadSettings());
            }
        });
    }

    protected changeTheme(themeId: string | null): void {
        if (themeId && themeId !== this.store.$layoutSettings().themeId) {
            this.store.layoutChangeSettings({ themeId });
        }
    }

    protected changeHeader(header: boolean): void {
        this.$settings.update((settings) => ({ ...settings, header }));
        this.store.layoutChangeSettings({ header });
    }

    protected changeFooter(footer: boolean): void {
        this.$settings.update((settings) => ({ ...settings, footer }));
        this.store.layoutChangeSettings({ footer });
    }

    protected changeLocation({ value: location }: SelectChangeEvent): void {
        if (location) {
            this.#changeSidebar({ location });
        } else {
            this.#changeSidebar({ location, containers: [] }, this.$containers());
        }
    }

    protected changeWidth({ value: width }: SelectChangeEvent): void {
        this.#changeSidebar({ width });
    }

    protected addContainer(identifier: string): void {
        this.#changeSidebar({ containers: [...this.$containers(), newContainer(identifier)] });
    }

    protected removeContainer(index: number): void {
        const containers = this.$containers();

        this.#changeSidebar({ containers: containers.filter((_, i) => i !== index) }, [
            containers[index]
        ]);
    }

    #changeSidebar(
        change: { location?: string; width?: string; containers?: DotCMSColumnContainer[] },
        removed: DotCMSColumnContainer[] = []
    ): void {
        const saved = this.store.$layoutSettings().sidebar;
        const sidebar = {
            ...saved,
            location: saved?.location ?? '',
            width: saved?.width ?? DEFAULT_WIDTH,
            containers: this.#containersOf(saved),
            ...change
        } as unknown as Sidebar;

        this.$settings.update((settings) => ({ ...settings, sidebar }));

        if (removed.length) {
            this.store.layoutChangeSettings({ sidebar }, removed);
        } else {
            this.store.layoutChangeSettings({ sidebar });
        }
    }

    /** A sidebar holds container instances like a column, though its type says otherwise. */
    #containersOf(sidebar: Sidebar | undefined): DotCMSColumnContainer[] {
        return (sidebar?.containers ?? []) as unknown as DotCMSColumnContainer[];
    }
}
