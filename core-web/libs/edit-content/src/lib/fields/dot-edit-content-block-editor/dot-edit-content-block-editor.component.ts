import { of } from 'rxjs';

import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ControlContainer, ReactiveFormsModule } from '@angular/forms';

import { catchError, map } from 'rxjs/operators';

import { BlockEditorModule } from '@dotcms/block-editor';
import { DotPropertiesService } from '@dotcms/data-access';
import { DotCMSContentlet, DotCMSContentTypeField, FeaturedFlags } from '@dotcms/dotcms-models';
import { DotCMSEditorComponent } from '@dotcms/new-block-editor';
import { DotMessagePipe } from '@dotcms/ui';

import { EDIT_CONTENT_HOST } from '../../services/host/edit-content-host.model';
import { DotEditContentStore } from '../../store/edit-content.store';
import { DotCardFieldContentComponent } from '../dot-card-field/components/dot-card-field-content.component';
import { DotCardFieldFooterComponent } from '../dot-card-field/components/dot-card-field-footer.component';
import { DotCardFieldLabelComponent } from '../dot-card-field/components/dot-card-field-label/dot-card-field-label.component';
import { DotFieldLoadingOverlayComponent } from '../dot-card-field/components/dot-field-loading-overlay/dot-field-loading-overlay.component';
import { DotCardFieldComponent } from '../dot-card-field/dot-card-field.component';
import { BaseWrapperField } from '../shared/base-wrapper-field';

@Component({
    selector: 'dot-edit-content-block-editor',
    imports: [
        ReactiveFormsModule,
        DotCardFieldComponent,
        DotCardFieldContentComponent,
        DotCardFieldLabelComponent,
        DotCardFieldFooterComponent,
        DotFieldLoadingOverlayComponent,
        DotMessagePipe,

        DotCMSEditorComponent,
        BlockEditorModule
    ],
    templateUrl: './dot-edit-content-block-editor.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    viewProviders: [
        {
            provide: ControlContainer,
            useFactory: () => inject(ControlContainer, { skipSelf: true, optional: true })
        }
    ]
})
export class DotEditContentBlockEditorComponent extends BaseWrapperField {
    /**
     * The store instance.
     * It is used to get the current language ID.
     */
    private readonly $store = inject(DotEditContentStore);

    private readonly dotPropertiesService = inject(DotPropertiesService);

    /**
     * The `FEATURE_FLAG_NEW_BLOCK_EDITOR` request: `undefined` while in flight. A failed request
     * settles as the new editor, so loading always ends, and is marked `failed`.
     */
    readonly #flagAnswer = toSignal(
        this.dotPropertiesService.getFeatureFlag(FeaturedFlags.FEATURE_FLAG_NEW_BLOCK_EDITOR).pipe(
            map((enabled) => ({ enabled, failed: false })),
            catchError(() => of({ enabled: true, failed: true }))
        )
    );

    /**
     * Resolves the `FEATURE_FLAG_NEW_BLOCK_EDITOR` flag — `undefined` while the HTTP request
     * is in flight, then `true` / `false` once it returns. Per the project-wide rule, a missing
     * flag resolves to `true` (`getFeatureFlag`), so the new editor renders unless the flag is
     * explicitly `false`. A failed request resolves to `true` too, so loading always ends.
     */
    readonly isNewBlockEditorEnabled = computed(() => this.#flagAnswer()?.enabled);

    /** Whether the flag that decides which editor to render is still resolving. */
    protected override readonly $isLoading = computed(
        () => this.isNewBlockEditorEnabled() === undefined
    );

    /** Set when the flag request failed, so the field says which editor it fell back to. */
    protected override readonly $loadError = computed(() =>
        this.#flagAnswer()?.failed ? 'dot.edit.content.field.loading.block-editor.error' : null
    );

    /** The editor writes its value from its own events, outside change detection. */
    protected override readonly settleLoadingNextTask = true;

    /**
     * A signal that holds the field.
     * It is used to display the field in the block editor component.
     */
    $field = input.required<DotCMSContentTypeField>({
        alias: 'field'
    });
    /**
     * A signal that holds the contentlet.
     * It is used to display the contentlet in the block editor component.
     */
    $contentlet = input.required<DotCMSContentlet>({
        alias: 'contentlet'
    });

    /**
     * A signal that holds the current language ID.
     * It is used to display the language ID in the block editor component.
     */
    readonly $languageId = computed(() => this.$store.currentLocale()?.id ?? 1);

    /**
     * The contentlet for the new block editor, in the language open in the editor. That editor takes
     * its language from the contentlet first, and a translation copied from another language keeps
     * the source contentlet's language until the first save.
     */
    protected readonly $contentletInOpenLanguage = computed(() => {
        const contentlet = this.$contentlet();
        const languageId = this.$store.currentLocale()?.id;

        return contentlet && languageId && contentlet.languageId !== languageId
            ? { ...contentlet, languageId }
            : contentlet;
    });

    /** Opens the contentlets an author edits from inside the editor (see {@link onContentletEdit}). */
    readonly #host = inject(EDIT_CONTENT_HOST);

    /**
     * The author asked to edit a contentlet embedded in the block editor. Either editor only asks;
     * the editor's host opens it (#38303, R8), stacked over this content so nothing here is lost.
     *
     * Ignored while the field loads: the editor is inert then, so only a script could ask.
     *
     * @param event The embedded contentlet: the new editor sends its full edit event, the old one
     * only these two keys.
     */
    onContentletEdit({ inode, contentType }: { inode: string; contentType: string }): void {
        if (this.$isLoading()) {
            return;
        }

        this.#host.openContent({
            request: { mode: 'edit', inode, contentType },
            source: 'block-editor'
        });
    }
}
