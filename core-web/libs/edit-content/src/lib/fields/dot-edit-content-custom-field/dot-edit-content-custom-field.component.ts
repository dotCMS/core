import { ChangeDetectionStrategy, Component, computed, input, viewChild } from '@angular/core';
import { ReactiveFormsModule } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { SkeletonModule } from 'primeng/skeleton';

import {
    ContentTypeCustomField,
    DotCMSContentlet,
    DotRenderModes,
    NEW_RENDER_MODE_VARIABLE_KEY
} from '@dotcms/dotcms-models';
import { DotMessagePipe } from '@dotcms/ui';

import { IframeFieldComponent } from './components/iframe-field/iframe-field.component';
import { NativeFieldComponent } from './components/native-field/native-field.component';

import { DotCardFieldContentComponent } from '../dot-card-field/components/dot-card-field-content.component';
import { DotCardFieldFooterComponent } from '../dot-card-field/components/dot-card-field-footer.component';
import { DotCardFieldLabelComponent } from '../dot-card-field/components/dot-card-field-label/dot-card-field-label.component';
import { DotCardFieldComponent } from '../dot-card-field/dot-card-field.component';
import { BaseWrapperField } from '../shared/base-wrapper-field';
import { loadingOf } from '../shared/field-loading.util';

/**
 * This component renders custom fields in the DotCMS content editor.
 * Supports two render modes:
 * - IFRAME: Legacy VTL-based fields rendered in an iframe (with modal/inline options)
 * - NATIVE: Modern web components rendered directly in the DOM
 *
 * The render mode is determined by the 'newRenderMode' field variable.
 */
@Component({
    selector: 'dot-edit-content-custom-field',
    imports: [
        ButtonModule,
        InputTextModule,
        DialogModule,
        ReactiveFormsModule,
        DotMessagePipe,
        DotCardFieldComponent,
        DotCardFieldContentComponent,
        DotCardFieldFooterComponent,
        DotCardFieldLabelComponent,
        IframeFieldComponent,
        NativeFieldComponent,
        SkeletonModule
    ],
    templateUrl: './dot-edit-content-custom-field.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush
})
export class DotEditContentCustomFieldComponent extends BaseWrapperField<ContentTypeCustomField> {
    /**
     * The field to render. Narrowed to the custom-field arm because the native leg hands it to
     * `dot-native-field`, which only accepts that arm; the dispatcher's `@switch` on `fieldType`
     * is what guarantees it.
     */
    $field = input.required<ContentTypeCustomField>({ alias: 'field' });
    /**
     * The content type to render the field for.
     */
    $contentType = input<string>(null, { alias: 'contentType' });
    /**
     * The contentlet to render the field for.
     */
    $contentlet = input<DotCMSContentlet>(null, { alias: 'contentlet' });
    /**
     * The render mode to use.
     *
     * Read the way the backend reads it (trimmed, any case), because the backend decides whether
     * the field comes with `rendered` HTML at all. Matching only the exact lowercase spelling made
     * `IFRAME` mount the native component, which then had nothing to show.
     */
    $renderMode = computed(() => {
        const field = this.$field();
        if (!field) return DotRenderModes.IFRAME;

        const renderMode = field.fieldVariables
            ?.find((variable) => variable.key === NEW_RENDER_MODE_VARIABLE_KEY)
            ?.value?.trim()
            .toLowerCase();

        if (!renderMode || renderMode === DotRenderModes.IFRAME) {
            return DotRenderModes.IFRAME;
        }

        return DotRenderModes.COMPONENT;
    });
    /**
     * Whether the render mode is IFRAME.
     */
    $isIframeStrategy = computed(() => this.$renderMode() === DotRenderModes.IFRAME);

    /** The iframe custom field, when the field renders in an iframe. */
    protected readonly $iframeField = viewChild(IframeFieldComponent);

    /** The native custom field, when the field renders as a component. */
    protected readonly $nativeField = viewChild(NativeFieldComponent);

    /**
     * Whether the field's own page (iframe) or script (native) is still loading (#38884). Applies
     * to new content too: there is nothing to interact with until the field has loaded.
     */
    protected override readonly $isLoading = loadingOf(this.$iframeField, this.$nativeField);

    /**
     * The field's own page or scripts write its value, outside Angular's change detection and
     * possibly a task after they report loaded (an iframe's `load` handler, a script's callback),
     * so ready is reported one task later.
     */
    protected override readonly settleLoadingNextTask = true;
}
