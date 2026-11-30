import { of, Subscription } from 'rxjs';

import { HttpErrorResponse } from '@angular/common/http';
import {
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    computed,
    inject,
    signal
} from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';

import { AccordionModule } from 'primeng/accordion';
import { MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { FileSelectEvent, FileUploadModule } from 'primeng/fileupload';
import { MessageModule } from 'primeng/message';
import { MultiSelectModule } from 'primeng/multiselect';
import { SelectModule } from 'primeng/select';
import { TagModule } from 'primeng/tag';
import { TooltipModule } from 'primeng/tooltip';

import {
    catchError,
    distinctUntilChanged,
    finalize,
    map,
    startWith,
    switchMap
} from 'rxjs/operators';

import {
    DotAlertConfirmService,
    DotContentImportService,
    DotContentTypeService,
    DotFieldService,
    DotMessageService,
    DotWorkflowsActionsService
} from '@dotcms/data-access';
import {
    DotCMSClazzes,
    DotCMSContentletWorkflowActions,
    DotCMSContentTypeField,
    DotContentImportForm,
    DotImportJob,
    DotImportValidationMessage
} from '@dotcms/dotcms-models';
import {
    DotContentTypeComponent,
    DotContentTypePageLoader,
    DotFieldRequiredDirective,
    DotMessagePipe
} from '@dotcms/ui';
import { getDownloadLink } from '@dotcms/utils';

import { ROOT_PATH, SYSTEM_HOST_PATH } from '../../../shared/constants';
import { DotContentDriveStore } from '../../../store/dot-content-drive.store';

/** The Host content type's variable: sites are not imported from a CSV, as in Content Search. */
const HOST_CONTENT_TYPE = 'Host';

/** The language value that asks for a multilingual file, as Content Search's import sends it. */
export const MULTILINGUAL_LANGUAGE = '-1';

/**
 * Field kinds that can't be key fields, as Content Search's import leaves them out: relationships,
 * the relationship and permission tabs, binaries kept as files or images, and layout fields.
 */
const NON_KEY_FIELD_CLAZZES: ReadonlySet<string> = new Set([
    DotCMSClazzes.RELATIONSHIP,
    DotCMSClazzes.RELATIONSHIPS_TAB,
    DotCMSClazzes.PERMISSION_TAB,
    DotCMSClazzes.FILE,
    DotCMSClazzes.IMAGE,
    DotCMSClazzes.LINE_DIVIDER,
    DotCMSClazzes.TAB_DIVIDER,
    DotCMSClazzes.ROW,
    DotCMSClazzes.COLUMN
]);

/** Where the dialog is: filling the form, waiting for the preview, or reading it. */
type DotImportStep = 'form' | 'previewing' | 'preview';

/**
 * Orders preview messages for reading: messages about the whole file first, then by line.
 *
 * @param messages warnings or errors as the server returns them
 */
const byLine = (messages: DotImportValidationMessage[] = []): DotImportValidationMessage[] =>
    [...messages].sort(
        (a, b) => (a.row ?? Number.NEGATIVE_INFINITY) - (b.row ?? Number.NEGATIVE_INFINITY)
    );

/**
 * Warnings that only repeat what the form already says (no field picked to match by) or name no
 * field to fix ("not all the fields match"). The preview leaves them out.
 */
const UNHELPFUL_WARNING_CODES: ReadonlySet<string> = new Set([
    'NO_KEY_FIELDS',
    'INCOMPLETE_HEADERS'
]);

/**
 * Notes the preview leaves out of Info: the unique fields notice repeats the Unique badge in the
 * match list, and the error a clash gives.
 */
const UNHELPFUL_INFO_CODES: ReadonlySet<string> = new Set(['UNIQUE_FIELD']);

/**
 * Errors the preview says in plain words instead of the server's text, which can read like a
 * stack trace ("Contentlet with ID 'Unknown/New' … - Fields: [UNIQUE]: …"). Built from the
 * message's code, field and value only; the text is never parsed. Each sentence holds for every
 * place the server raises that code as an error. Warnings keep the server's text: there, some of
 * these codes mean something else.
 *
 * `{0}` is the field's name, `{1}` the offending value. A message without the value a sentence
 * needs keeps the server's text.
 */
const READABLE_ERRORS: Readonly<Record<string, { key: string; needsValue: boolean }>> = {
    DUPLICATE_UNIQUE_VALUE: { key: 'content-drive.import.preview.error.unique', needsValue: true },
    INVALID_DATE_FORMAT: { key: 'content-drive.import.preview.error.date', needsValue: true },
    INVALID_NUMBER_FORMAT: { key: 'content-drive.import.preview.error.number', needsValue: true },
    VALIDATION_FAILED_PATTERN: {
        key: 'content-drive.import.preview.error.pattern',
        needsValue: true
    },
    INVALID_FIELD_TYPE: { key: 'content-drive.import.preview.error.type', needsValue: true },
    REQUIRED_FIELD_MISSING: {
        key: 'content-drive.import.preview.error.required',
        needsValue: false
    }
};

/**
 * Writes consecutive lines as ranges: `[2, 3, 4, 6, 8, 9]` is "2–4, 6, 8–9".
 *
 * @param rows the lines, in ascending order
 */
const asRanges = (rows: number[]): string => {
    const ranges: string[] = [];
    let start = rows[0];
    rows.forEach((row, index) => {
        const next = rows[index + 1];
        if (next !== row + 1) {
            ranges.push(start === row ? String(start) : `${start}–${row}`);
            start = next;
        }
    });

    return ranges.join(', ');
};

/**
 * A preview problem as the dialog shows it: once, however many lines it happens on.
 *
 * `field` and `value` are only set when they add something to the message: not when it is told in
 * plain words, which name them, and for the value, not when the message already gives it.
 */
export interface DotImportMessageEntry {
    message: string;
    lines: string;
    field?: string;
    value?: string;
}

/** A labelled choice for a select. */
interface DotImportOption {
    label: string;
    value: string;
}

/**
 * A workflow action choice. `scheme` names the workflow scheme the action belongs to, which is
 * what tells two actions of the same name apart.
 */
interface DotImportActionOption extends DotImportOption {
    scheme: string;
}

/**
 * Labels workflow actions with their name and their scheme, in the order the server lists them.
 * Actions without a Save step are left out: they only run on content that already exists, so
 * every row an import would create fails with them ("The content must be saved").
 */
const toActionOptions = (actions: DotCMSContentletWorkflowActions[]): DotImportActionOption[] =>
    actions
        .filter(({ action }) => action.hasSaveActionlet !== false)
        .map(({ action, scheme }) => ({
            label: action.name,
            value: action.id,
            scheme: scheme.name
        }));

/**
 * Imports content from a CSV into the Drive (#37896).
 *
 * The form offers only what an import can actually use: the content types the user can write to
 * (in the shared content type selector, paged by the server),
 * the workflow actions Content Search's import offers for that type, and its indexed fields as key
 * fields. Preview is never disabled; trying it with something missing says what is missing instead.
 */
@Component({
    selector: 'dot-content-drive-dialog-import',
    imports: [
        ReactiveFormsModule,
        AccordionModule,
        ButtonModule,
        FileUploadModule,
        MessageModule,
        MultiSelectModule,
        SelectModule,
        TagModule,
        TooltipModule,
        DotContentTypeComponent,
        DotFieldRequiredDirective,
        DotMessagePipe
    ],
    templateUrl: './dot-content-drive-dialog-import.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { class: 'flex min-h-0 flex-1 flex-col' }
})
export class DotContentDriveDialogImportComponent {
    readonly #formBuilder = inject(FormBuilder);
    readonly #store = inject(DotContentDriveStore);
    readonly #importService = inject(DotContentImportService);
    readonly #contentTypeService = inject(DotContentTypeService);
    readonly #workflowsService = inject(DotWorkflowsActionsService);
    readonly #fieldService = inject(DotFieldService);
    readonly #dotMessageService = inject(DotMessageService);
    readonly #alertConfirmService = inject(DotAlertConfirmService);
    readonly #messageService = inject(MessageService);
    readonly #destroyRef = inject(DestroyRef);
    #previewRequest?: Subscription;
    /** Whether the dialog is still open; an import sent from it can finish after it closes. */
    #open = true;
    /**
     * The last successful preview and what it was asked for, so previewing the same file and
     * options again shows it without a second wait. Compared by value: going back to the form makes
     * the shared selector hand its value back, which must not count as a change.
     */
    #lastPreview: { file: File; form: string; job: DotImportJob } | null = null;

    readonly importForm = this.#formBuilder.group({
        // Filled from the Drive's filter once that type is known to be writable (see constructor).
        contentType: this.#formBuilder.control<string | null>(null, Validators.required),
        language: this.#formBuilder.control<string | null>(
            this.#workingLanguage(),
            Validators.required
        ),
        workflowActionId: this.#formBuilder.control<string | null>(null, Validators.required),
        fields: this.#formBuilder.nonNullable.control<string[]>([]),
        file: this.#formBuilder.control<File | null>(null, Validators.required)
    });

    /**
     * Pages of the content types the user can import into, for the shared content type selector:
     * only those they can write to, never Host, as Content Search's import (FR-004).
     */
    readonly contentTypePageLoader: DotContentTypePageLoader = (options) =>
        this.#contentTypeService.getWritableContentTypes({
            page: options.page,
            per_page: options.per_page,
            filter: options.filter,
            exclude: [HOST_CONTENT_TYPE]
        });
    /**
     * Keeps Key Fields as tall as the other selects whatever it holds. With chips, the theme halves
     * the label's padding and the chip sets the height, so the field shrank once a chip was added
     * and grew back when the last one was removed; this floor is the empty label's own height.
     */
    readonly keyFieldsLabelClass = 'min-h-[calc(2*var(--p-multiselect-padding-y)+1lh)]';
    /**
     * The preview's error and warning sections, both closed when it appears (FR-012): their
     * headers and counts stay side by side, so a long first list can't hide the second.
     */
    readonly openSections: string[] = [];
    /** The picked type's workflow actions that can create content, each with its scheme. */
    readonly $workflowActions = signal<DotImportActionOption[]>([]);
    /** The picked type's fields that can serve as key fields. */
    readonly $keyFields = signal<DotCMSContentTypeField[]>([]);
    /** Whether the user has tried to preview, which is when missing inputs start being reported. */
    readonly $submitted = signal(false);
    /** Where the dialog is. */
    readonly $step = signal<DotImportStep>('form');
    /** Whether a preview is running, during which the file can't be replaced or removed. */
    readonly $previewing = computed(() => this.$step() === 'previewing');
    /**
     * Why the last preview or import couldn't run, in the server's words (#37896, US5). Shown in
     * the dialog, with every input kept, so the user can fix the form or the file and try again.
     */
    readonly $error = signal<string | null>(null);
    /** The finished preview job, while the preview is shown. */
    readonly $preview = signal<DotImportJob | null>(null);

    /** The preview's headline numbers. */
    readonly $summary = computed(() => {
        const result = this.$preview()?.result;
        const parsedRows = result?.data?.processed?.parsedRows ?? 0;

        return {
            // The server counts the header line as a parsed row.
            rowsRead: Math.max(parsedRows - 1, 0),
            headersMatched: result?.file?.headers?.valid?.length ?? 0,
            keyFields: (result?.keyFields ?? []).join(', '),
            toCreate: result?.data?.summary?.created ?? 0,
            toUpdate: result?.data?.summary?.updated ?? 0,
            failed: result?.data?.summary?.failed ?? 0
        };
    });

    /**
     * Where the rows will land, worded for the preview: the path, how many rows, and why they go
     * there when it isn't the file's own site/folder column. A path with no folder below the site
     * is a site root.
     */
    readonly $destinations = computed(() =>
        (this.$preview()?.result?.destinations ?? []).map((destination) => ({
            path: destination.path,
            isSiteRoot: /^\/\/[^/]+\/?$/.test(destination.path),
            rows:
                destination.rows === 1
                    ? this.#dotMessageService.get('content-drive.import.preview.destination.row')
                    : this.#dotMessageService.get(
                          'content-drive.import.preview.destination.rows',
                          String(destination.rows)
                      ),
            source:
                destination.source === 'CONTENT_TYPE_DEFAULT'
                    ? this.#dotMessageService.get(
                          'content-drive.import.preview.destination.source.content-type-default'
                      )
                    : destination.source === 'EXISTING'
                      ? this.#dotMessageService.get(
                            'content-drive.import.preview.destination.source.existing'
                        )
                      : null
        }))
    );

    /**
     * Whether no row lands in the folder the Drive is showing. Rows are placed by the file, not by
     * where the user opened the dialog, so this says so when the two differ. Only a folder counts:
     * when the Drive shows a whole site there is no single folder to compare with.
     */
    readonly $destinationsSkipViewedFolder = computed(() => {
        const path = this.#store.path();
        const destinations = this.$destinations();
        if (!path || path === ROOT_PATH || path === SYSTEM_HOST_PATH || !destinations.length) {
            return false;
        }

        const folder = `//${this.#store.currentSite()?.hostname}${path.endsWith('/') ? path : `${path}/`}`;

        return !destinations.some(
            (destination) => destination.path.toLowerCase() === folder.toLowerCase()
        );
    });

    /**
     * The note under the Summary figures: the key fields the rows are matched by, when there are
     * any. The server's information lines are left out: they restate the content type ("there are
     * unique fields…", "3 relationship fields…"), not anything about this file, and the rows they
     * would affect are listed as errors already.
     */
    readonly $summaryNotes = computed(() =>
        this.$summary().keyFields
            ? [
                  {
                      text: `${this.#dotMessageService.get('content-drive.import.match-by.summary')}: ${this.$summary().keyFields}`,
                      testId: 'import-summary-key-fields'
                  }
              ]
            : []
    );

    /** "Will import" splits into new and updated content; the tooltip says how. */
    readonly $willImportTooltip = computed(
        () =>
            `${this.#dotMessageService.get('content-drive.import.preview.will-import.tooltip')} ` +
            this.#dotMessageService.get(
                'content-drive.import.preview.will-import.split',
                String(this.$summary().toCreate),
                String(this.$summary().toUpdate)
            )
    );

    /** The preview's warnings, file-wide ones first, then by line. */
    readonly $previewWarnings = computed(() =>
        this.#toEntries(
            (this.$preview()?.result?.warning ?? []).filter(
                ({ code }) => !code || !UNHELPFUL_WARNING_CODES.has(code)
            )
        )
    );
    /**
     * The server's information lines, minus the two the Summary figures already say: "Import
     * statistics…" and "N headers found…". Neither has a code; the header count is told from the
     * relationship line, which also starts with a number, by having no field.
     */
    readonly $previewInfo = computed(() =>
        // Notes without a code are the importer's own tallies (headers found, statistics,
        // relationship fields), which the summary shows or the user has nothing to do about.
        this.#toEntries(
            (this.$preview()?.result?.info ?? []).filter(
                ({ code }) => !!code && !UNHELPFUL_INFO_CODES.has(code)
            )
        )
    );

    /** The preview's errors, file-wide ones first, then by line. */
    readonly $previewErrors = computed(() => this.#toEntries(this.$preview()?.result?.error, true));

    /**
     * The display name of each of the picked type's fields, by variable, so a message can name
     * "URL Title" rather than `urlTitle`.
     */
    readonly $fieldNames = signal<ReadonlyMap<string, string>>(new Map());

    /**
     * Turns the server's messages into the entries the preview lists. The same problem (same
     * code, field and value) on several lines is one entry naming its lines as ranges; a different
     * value is its own entry, so every value can be seen. Messages about the whole file come first,
     * then by line.
     *
     * @param messages errors, warnings or info as the server returns them
     * @param readable whether known error codes are told in plain words (errors only)
     */
    #toEntries(
        messages: DotImportValidationMessage[] = [],
        readable = false
    ): DotImportMessageEntry[] {
        const groups = new Map<string, DotImportValidationMessage[]>();
        byLine(messages).forEach((message) => {
            const key = message.code
                ? [
                      message.code,
                      message.field ?? '',
                      message.value ?? '',
                      message.field ? '' : message.message
                  ].join('|')
                : message.message;
            groups.set(key, [...(groups.get(key) ?? []), message]);
        });

        return [...groups.values()].map((group) => {
            const [first] = group;
            const rows = [
                ...new Set(
                    group
                        .map(({ row }) => row)
                        .filter((row): row is number => row !== undefined && row !== null)
                )
            ];
            const plain = readable ? this.#readable(first) : null;
            const valueIsNew = !!first.value && !first.message.includes(first.value);

            return {
                message: plain ?? first.message,
                lines: this.#linesLabel(rows),
                field: plain ? undefined : first.field,
                value: !plain && valueIsNew ? first.value : undefined
            };
        });
    }

    /**
     * An error told in plain words, or `null` when its code isn't one the preview words itself
     * (see {@link READABLE_ERRORS}) or the message lacks what the sentence needs.
     *
     * @param message an error as the server returns it
     */
    #readable(message: DotImportValidationMessage): string | null {
        const readable = message.code ? READABLE_ERRORS[message.code] : undefined;
        if (!readable || !message.field || (readable.needsValue && !message.value)) {
            return null;
        }

        const name = this.$fieldNames().get(message.field) ?? message.field;
        // A unique value clashes either because it is taken, or because the row's key fields
        // matched several items that can't all take it; only the second says how many matched.
        const matches = message.context?.['matches'];
        if (
            message.code === 'DUPLICATE_UNIQUE_VALUE' &&
            typeof matches === 'number' &&
            matches > 1
        ) {
            return this.#dotMessageService.get(
                'content-drive.import.preview.error.unique-matches',
                name,
                message.value ?? '',
                String(matches)
            );
        }

        // Line 1 is the header: a required field with no column at all.
        const key =
            message.code === 'REQUIRED_FIELD_MISSING' && (message.row ?? 1) <= 1
                ? 'content-drive.import.preview.error.required-column'
                : readable.key;

        return this.#dotMessageService.get(key, name, message.value ?? '');
    }

    /**
     * Names the lines a problem happens on: "Line 3", or "Lines 2–4, 6" with consecutive lines as
     * ranges, so even a long list is never cut.
     *
     * @param rows the lines, in order
     */
    #linesLabel(rows: number[]): string {
        if (rows.length === 0) {
            return '';
        }

        return rows.length === 1
            ? this.#dotMessageService.get('content-drive.import.preview.line', String(rows[0]))
            : this.#dotMessageService.get('content-drive.import.preview.lines', asRanges(rows));
    }

    /** Every language, plus the multilingual option last. */
    readonly $languageOptions = computed<DotImportOption[]>(() => [
        ...this.#store.languages().map((language) => ({
            label: language.countryCode
                ? `${language.language} (${language.countryCode})`
                : language.language,
            value: String(language.id)
        })),
        {
            label: this.#dotMessageService.get('content-drive.import.language.multilingual'),
            value: MULTILINGUAL_LANGUAGE
        }
    ]);

    protected readonly $value = toSignal(this.importForm.valueChanges, {
        initialValue: this.importForm.getRawValue()
    });

    /** The picked CSV's name, shown in the drop area. */
    readonly $fileName = computed(() => this.$value().file?.name ?? null);

    /**
     * The picked CSV's size, row and column counts, as "12 KB · 2 rows · 10 columns". Counts come
     * from reading the file in the browser, so they arrive a moment after the pick; when the file
     * can't be read, only the size is shown.
     */
    readonly $fileMeta = signal<string | null>(null);

    /** Whether the user asked for a multilingual file. */
    readonly $isMultilingual = computed(() => this.$value().language === MULTILINGUAL_LANGUAGE);

    /** Which inputs to flag, once the user has tried to preview. */
    readonly $fieldErrors = computed(() => {
        const value = this.$value();
        const submitted = this.$submitted();

        return {
            contentType: submitted && !value.contentType,
            language: submitted && !value.language,
            workflowActionId: submitted && !value.workflowActionId,
            file: submitted && !value.file,
            fields:
                submitted &&
                value.language === MULTILINGUAL_LANGUAGE &&
                (value.fields ?? []).length === 0
        };
    });

    /**
     * Whether the import will skip rows. Counted from failed rows, not from the error list: an
     * error about the whole file (a key field missing from it, for one) skips no row.
     */
    readonly $skipsRows = computed(() => this.$summary().failed > 0);

    /**
     * Why the previewed import can't do anything, so the dialog stops it instead of running an
     * import that changes nothing: the preview is a dry run of the import itself, so its counts
     * decide, not the kind of error (a key field missing from the file, for one, is reported as an
     * error yet ignored). `null` when the import can run.
     */
    readonly $importBlockedReason = computed(() => {
        const { toCreate, toUpdate } = this.$summary();

        return toCreate + toUpdate === 0
            ? this.#dotMessageService.get('content-drive.import.preview.blocked.nothing-to-import')
            : null;
    });

    constructor() {
        this.importForm.controls.contentType.valueChanges
            .pipe(
                // A type prefilled from the Drive's filter needs its options too, and an initial
                // value never reaches valueChanges.
                startWith(this.importForm.controls.contentType.value),
                // The shared selector hands back the value it is given, so showing the form again
                // after a preview reports the same type; only a different one is a change.
                distinctUntilChanged(),
                switchMap((contentType) => {
                    // A workflow action or key field picked for the previous type means nothing
                    // for this one, so they go before the new type's options arrive.
                    this.importForm.patchValue({ workflowActionId: null, fields: [] });
                    this.$workflowActions.set([]);
                    this.$keyFields.set([]);
                    this.$fieldNames.set(new Map());

                    return contentType ? this.#loadTypeOptions(contentType) : of(null);
                }),
                takeUntilDestroyed(this.#destroyRef)
            )
            .subscribe((options) => {
                if (options) {
                    this.$workflowActions.set(options.actions);
                    this.#setKeyFields(options.keyFields);
                    this.$fieldNames.set(
                        new Map(options.fields.map((field) => [field.variable, field.name]))
                    );
                }
            });

        // A preview describes one exact file and set of options; any change makes it stale, and
        // so does the reason the last attempt failed.
        this.importForm.valueChanges.pipe(takeUntilDestroyed(this.#destroyRef)).subscribe(() => {
            this.$error.set(null);
            this.backToForm();
        });

        this.#prefillWorkingContentType();

        this.#destroyRef.onDestroy(() => {
            this.#open = false;
            this.#previewRequest?.unsubscribe();
        });
    }

    /** Whether the import request is on its way, so it can't be sent a second time. */
    readonly $importing = signal(false);

    /**
     * Picks the one type the Drive is filtered by, when the user can write to it. The Drive's filter
     * lists every type the user can read, and a type they can only read would fail every row.
     */
    #prefillWorkingContentType(): void {
        const working = this.#workingContentType();
        if (!working) {
            return;
        }

        this.#contentTypeService
            .getWritableContentTypes({ filter: working, exclude: [HOST_CONTENT_TYPE] })
            .pipe(takeUntilDestroyed(this.#destroyRef))
            .subscribe(({ contentTypes }) => {
                const writable = contentTypes.find(
                    (type) => type.variable.toLowerCase() === working.toLowerCase()
                );
                const control = this.importForm.controls.contentType;
                if (writable && !control.value) {
                    control.setValue(writable.variable);
                }
            });
    }

    /** The name of a dropped file the uploader refused for not being a CSV; `null` otherwise. */
    readonly $rejectedFile = signal<string | null>(null);

    /**
     * Keeps the CSV the user picked. The uploader refuses anything that isn't `.csv` without a
     * word, which a dropped file never had (the picker only offers CSV files): it still reports the
     * selection, with no accepted file. That is said under the drop area, and the CSV already
     * chosen, if any, is kept.
     *
     * @param event the file upload's selection
     */
    onFileSelect(event: FileSelectEvent): void {
        if (this.$previewing()) {
            return;
        }

        const file = event.currentFiles?.[0] ?? null;
        const dropped = event.files?.[0];
        if (!file && dropped) {
            this.$rejectedFile.set(dropped.name);

            return;
        }

        this.$rejectedFile.set(null);
        this.importForm.controls.file.setValue(file);
        this.#readFileMeta(file);
    }

    /**
     * Lists the type's key fields with the unique ones first: a unique field matches at most one
     * item, so it is the field to pick for updating existing content.
     *
     * @param fields the type's fields that can be keys, in server order
     */
    #setKeyFields(fields: DotCMSContentTypeField[]): void {
        this.$keyFields.set([
            ...fields.filter((field) => field.unique),
            ...fields.filter((field) => !field.unique)
        ]);
    }

    /** Forgets the picked CSV. */
    onFileClear(): void {
        if (this.$previewing()) {
            return;
        }

        this.importForm.controls.file.setValue(null);
        this.$fileMeta.set(null);
        this.$rejectedFile.set(null);
    }

    /**
     * Reads the picked CSV to describe it as "12 KB · 2 rows · 10 columns": the size at once, the
     * counts once the file arrives. Rows are the non-empty lines minus the header; columns, the
     * commas of the first line plus one.
     *
     * @param file the picked CSV
     */
    #readFileMeta(file: File | null): void {
        if (!file) {
            this.$fileMeta.set(null);

            return;
        }

        const kb = `${Math.max(Math.round(file.size / 1024), 1)} KB`;
        file.text()
            .then((text) => {
                // A later pick may have finished reading first; its details are the ones to keep.
                if (this.importForm.controls.file.value !== file) {
                    return;
                }

                const lines = text.split(/\r\n|\r|\n/).filter((line) => line.trim().length > 0);
                const rows = String(Math.max(lines.length - 1, 0));
                const columns = String(lines.length ? lines[0].split(',').length : 0);
                this.$fileMeta.set(
                    this.#dotMessageService.get('content-drive.import.file.meta', kb, rows, columns)
                );
            })
            .catch(() => {
                if (this.importForm.controls.file.value === file) {
                    this.$fileMeta.set(kb);
                }
            });
    }

    /**
     * Leaves the preview, or the wait for it, and returns to the form with every input kept.
     */
    backToForm(): void {
        this.#previewRequest?.unsubscribe();
        this.importForm.enable({ emitEvent: false });
        this.$preview.set(null);
        this.$step.set('form');
    }

    /**
     * Asks the user to confirm the import. When rows will be skipped, the question says how many,
     * as Content Search does; otherwise it is Content Search's usual question. Rows are counted,
     * not error messages: one row can carry several errors, and an error about the whole file
     * belongs to no row.
     */
    confirmImport(): void {
        if (this.$importing()) {
            return;
        }

        const message = this.$skipsRows()
            ? this.#dotMessageService.get(
                  'content-drive.import.preview.errors-will-be-skipped',
                  String(this.$summary().failed)
              )
            : this.#dotMessageService.get('message.contentlet.proceed.importing');

        this.#alertConfirmService.confirm({
            header: this.#dotMessageService.get('Import-Content'),
            message,
            accept: () => this.#startImport()
        });
    }

    /**
     * Starts the preview, or flags what is missing.
     *
     * Nothing is sent while a required input is empty, or while a multilingual file has no key
     * field: Content Search refuses both, and saying so here is quicker than a failed job.
     */
    preview(): void {
        this.$submitted.set(true);

        if (Object.values(this.$fieldErrors()).some(Boolean)) {
            return;
        }

        const { file } = this.importForm.getRawValue();
        const form = this.#requestForm();
        const formKey = JSON.stringify(form);
        this.$error.set(null);

        // Nothing changed since the last preview: show it again rather than wait a second time.
        const last = this.#lastPreview;
        if (last && last.file === file && last.form === formKey) {
            this.$preview.set(last.job);
            this.$step.set('preview');

            return;
        }

        this.#previewRequest?.unsubscribe();
        this.$step.set('previewing');
        // Locked, not hidden: the user sees what is being previewed while it runs.
        this.importForm.disable({ emitEvent: false });
        this.#previewRequest = this.#importService
            .preview(file as File, form)
            .pipe(finalize(() => this.importForm.enable({ emitEvent: false })))
            .subscribe({
                next: (job) => {
                    if (job.state !== 'SUCCESS') {
                        this.#fail(job.result?.error?.[0]?.message);

                        return;
                    }

                    this.#lastPreview = { file: file as File, form: formKey, job };
                    this.$preview.set(job);
                    this.$step.set('preview');
                },
                error: (error: HttpErrorResponse) => this.#fail(this.#reasonOf(error))
            });
    }

    /**
     * Starts the import with exactly the previewed file and options, then hands the run to the
     * status toast and closes: the import runs in the background (#37896, FR-019).
     */
    #startImport(): void {
        const { file } = this.importForm.getRawValue();
        const form = this.#requestForm();

        this.$error.set(null);
        this.$importing.set(true);
        // Not tied to the dialog: once the file is sent the server may start the job, so closing
        // the dialog meanwhile must still hand the run to the status toast, or report the failure.
        this.#importService.importContent(file as File, form).subscribe({
            next: ({ jobId }) => {
                this.#store.startImportRun(jobId, (file as File).name);
                if (this.#open) {
                    this.#store.closeDialog();
                }
            },
            error: (error: HttpErrorResponse) => {
                const reason = this.#reasonOf(error) ?? this.#genericFailure();
                if (this.#open) {
                    // The dialog stays open on the preview, so the user can go back and fix it.
                    this.$importing.set(false);
                    this.$error.set(reason);

                    return;
                }

                this.#messageService.add({
                    severity: 'error',
                    summary: this.#dotMessageService.get('Import-Content'),
                    detail: reason
                });
            }
        });
    }

    /**
     * Downloads the CSV template of the picked content type, under the name Content Search gives
     * it.
     */
    downloadSample(): void {
        const { contentType } = this.importForm.getRawValue();
        if (!contentType) {
            return;
        }

        this.#importService
            .downloadSample(contentType)
            .pipe(takeUntilDestroyed(this.#destroyRef))
            .subscribe((blob) => getDownloadLink(blob, 'CSV_Template.csv').click());
    }

    /**
     * Returns to the form, keeping every input, and says why the attempt failed.
     *
     * @param reason the server's message, when it gave one
     */
    #fail(reason: string | undefined): void {
        this.$preview.set(null);
        this.$step.set('form');
        this.$error.set(reason ?? this.#genericFailure());
    }

    /**
     * The server's own reason for refusing a preview or an import. A refusal comes back as a
     * failed job (`entity.result.error`); anything else may carry a plain `message`.
     *
     * @param error the HTTP failure
     */
    #reasonOf(error: HttpErrorResponse): string | undefined {
        const body = error?.error;

        return body?.entity?.result?.error?.[0]?.message ?? body?.message ?? undefined;
    }

    /** The message used when the server gave no reason of its own. */
    #genericFailure(): string {
        return this.#dotMessageService.get('content-drive.import.error.generic');
    }

    /** The import options as the server takes them, with the site the Drive is browsing. */
    #requestForm(): DotContentImportForm {
        const { contentType, language, workflowActionId, fields } = this.importForm.getRawValue();

        return {
            contentType: contentType as string,
            language: language as string,
            workflowActionId: workflowActionId as string,
            fields,
            site: this.#store.currentSite()?.identifier as string
        };
    }

    /** Closes the dialog without importing anything. */
    closeDialog(): void {
        this.#store.closeDialog();
    }

    /**
     * The content type the user is working in: the one type the Drive is filtered by, or none when
     * the filter holds none or several, since then there is no single type to assume.
     */
    #workingContentType(): string | null {
        const filter = this.#store.getFilterValue('contentType');
        const selected = Array.isArray(filter) ? filter : filter ? [filter] : [];

        return selected.length === 1 ? selected[0] : null;
    }

    /**
     * The language the user is working in: the one language the Drive is filtered by, or the
     * default language when the filter holds none or several.
     */
    #workingLanguage(): string | null {
        const filter = this.#store.getFilterValue('languageId');
        const selected = Array.isArray(filter) ? filter : filter ? [filter] : [];

        if (selected.length === 1) {
            return selected[0];
        }

        const defaultLanguageId = this.#store.defaultLanguageId?.();

        return defaultLanguageId === undefined || defaultLanguageId === null
            ? null
            : String(defaultLanguageId);
    }

    /**
     * Loads what depends on the picked content type: its workflow actions and its key fields.
     *
     * @param contentType the picked content type's variable
     */
    #loadTypeOptions(contentType: string) {
        const actions$ = this.#workflowsService.getDefaultActions(contentType).pipe(
            map(toActionOptions),
            catchError(() => of([] as DotImportActionOption[]))
        );

        // Every field: the key fields are the indexed ones, and the preview names any of them.
        const fields$ = this.#fieldService
            .getFields(contentType)
            .pipe(catchError(() => of([] as DotCMSContentTypeField[])));

        return actions$.pipe(
            switchMap((actions) =>
                fields$.pipe(
                    map((fields) => ({
                        actions,
                        fields,
                        keyFields: fields.filter(
                            (field) => field.indexed && !NON_KEY_FIELD_CLAZZES.has(field.clazz)
                        )
                    }))
                )
            )
        );
    }
}
