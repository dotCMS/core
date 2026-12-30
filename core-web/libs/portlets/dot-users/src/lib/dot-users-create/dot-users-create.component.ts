import { CommonModule } from '@angular/common';
import {
    ChangeDetectionStrategy,
    Component,
    computed,
    effect,
    inject,
    signal,
    untracked
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormBuilder, FormsModule, ReactiveFormsModule, Validators } from '@angular/forms';

import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';
import { InputTextModule } from 'primeng/inputtext';
import { SkeletonModule } from 'primeng/skeleton';
import { TabsModule } from 'primeng/tabs';
import { TooltipModule } from 'primeng/tooltip';

import { ComponentStatus } from '@dotcms/dotcms-models';
import { GlobalStore } from '@dotcms/store';
import { DotMessagePipe } from '@dotcms/ui';

import {
    DotUsersFormGroup,
    PASSWORD_MAX_LENGTH,
    PASSWORD_MIN_LENGTH,
    passwordComplexityValidator,
    passwordsMatchValidator
} from './dot-users-form.model';
import { DotUsersCreateStore } from './store/dot-users-create.store';
import { DotUsersApiTokensTabComponent } from './tabs/dot-users-api-tokens-tab/dot-users-api-tokens-tab.component';
import { DotUsersPermissionsTabComponent } from './tabs/dot-users-permissions-tab/dot-users-permissions-tab.component';
import { DotUsersProfileTabComponent } from './tabs/dot-users-profile-tab/dot-users-profile-tab.component';
import { DotUsersRolesTabComponent } from './tabs/dot-users-roles-tab/dot-users-roles-tab.component';

import { DotUsersReplacementPickerComponent } from '../components/dot-users-replacement-picker/dot-users-replacement-picker.component';
import { DotUserFormPayload, DotUserListItem } from '../services/dot-users.service';

interface DialogData {
    user?: DotUserListItem;
}

/**
 * Payload the list component consumes on `DynamicDialogRef.onClose`.
 * The `action` discriminant tells the list which store method to
 * dispatch — the shape stays flat so the list can add cases (e.g.
 * bulk actions) without breaking the union.
 *
 * `gettingStartedChange` is set only when the Show Getting Started
 * toggle diverges from the initial state; the store chains a
 * separate toolgroup PUT after the primary save.
 */
export type DotUsersDialogResult =
    | {
          action: 'save';
          mode: 'create' | 'update';
          payload: DotUserFormPayload;
          gettingStartedChange?: 'add' | 'remove';
      }
    | { action: 'delete'; userId: string; replacementUserId?: string };

/**
 * Additional-info keys the Profile tab surfaces as first-class fields.
 * These are conventional dotCMS keys — the backend stores them inside
 * `User.additionalInfo` (a free-form map) and returns them unchanged.
 */
const ADDITIONAL_INFO_KEYS = ['prefix', 'suffix', 'title', 'company', 'website'] as const;

/**
 * Well-known role keys that back the three editable Access toggles.
 * The `PUT /api/v1/users` endpoint identifies roles by `roleKey`, not
 * `id`, so we send these values directly in the outbound `roles` list.
 */
const ACCESS_ROLE_KEYS = {
    cmsAdmin: 'CMS Administrator',
    backend: 'DOTCMS_BACK_END_USER',
    frontend: 'DOTCMS_FRONT_END_USER'
} as const;

/**
 * Bare list of the three access-role keys, handed to
 * `<dot-users-roles-tab>` so the shuttle hides them entirely. The
 * Access toggles are the sole UI for those three; without this the
 * shuttle could grant `CMS Administrator` to a non-admin whose
 * initial fetch didn't include that id, and the shell's merge
 * (`accessRoleIds` derived from the initial fetch) would never
 * strip it — see Adrian's #37457 review.
 */
const ACCESS_ROLE_KEYS_LIST: readonly string[] = Object.values(ACCESS_ROLE_KEYS);

/** `p-tab` value of the Permissions tab. */
const PERMISSIONS_TAB = 2;

/**
 * Create / Edit User dialog. Hosts the four-tab experience (Profile,
 * Roles, Permissions, API Tokens) inside the shared PrimeNG dynamic
 * dialog frame. Owns the top-level reactive form, mode detection
 * (create vs edit), and orchestrates each tab as a standalone
 * presentational sub-component.
 *
 * With #36720 all four tabs are real. In edit mode Save is disabled on
 * the Permissions tab because the embedded JSP owns its own save
 * button.
 */
@Component({
    selector: 'dot-users-create',
    imports: [
        CommonModule,
        FormsModule,
        ReactiveFormsModule,
        ButtonModule,
        DialogModule,
        InputTextModule,
        SkeletonModule,
        TabsModule,
        TooltipModule,
        DotMessagePipe,
        DotUsersReplacementPickerComponent,
        DotUsersProfileTabComponent,
        DotUsersRolesTabComponent,
        DotUsersPermissionsTabComponent,
        DotUsersApiTokensTabComponent
    ],
    templateUrl: './dot-users-create.component.html',
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { class: 'flex h-full min-h-0 flex-col' },
    // Dialog-scoped store: each dialog instance gets its own hydration
    // pipeline, keeping HTTP + status out of the component body.
    providers: [DotUsersCreateStore]
})
export class DotUsersCreateComponent {
    readonly #dialogRef = inject(DynamicDialogRef);
    readonly #config = inject<DynamicDialogConfig<DialogData>>(DynamicDialogConfig);
    readonly #fb = inject(FormBuilder);
    readonly #store = inject(DotUsersCreateStore);
    readonly #globalStore = inject(GlobalStore);

    readonly user = this.#config.data?.user ?? null;
    readonly isEdit = !!this.user;

    /**
     * True while this dialog is editing the account of whoever is signed
     * in. Null until `GlobalStore` resolves the logged user, so this
     * reads false on the first render and flips once it lands.
     */
    protected readonly $isOwnAccount = computed(
        () =>
            this.isEdit &&
            !!this.user?.userId &&
            this.user.userId === this.#globalStore.loggedUser()?.userId
    );

    /**
     * Template-visible alias so `<dot-users-roles-tab [excludedRoleKeys]>`
     * can bind the module-level constant without a per-component wrapper.
     */
    protected readonly ACCESS_ROLE_KEYS_LIST = ACCESS_ROLE_KEYS_LIST;

    readonly form: DotUsersFormGroup = this.#fb.nonNullable.group({
        account: this.#fb.nonNullable.group(
            {
                firstName: ['', [Validators.required]],
                lastName: ['', [Validators.required]],
                email: ['', [Validators.required, Validators.email]],
                // Length and complexity run in both modes — the passwordsMatchValidator on
                // the group treats an empty password as "keep current" for edit,
                // so a short value can't slip through on either flow.
                password: [
                    '',
                    [
                        Validators.minLength(PASSWORD_MIN_LENGTH),
                        Validators.maxLength(PASSWORD_MAX_LENGTH),
                        passwordComplexityValidator
                    ]
                ],
                confirmPassword: [''],
                active: [true]
            },
            { validators: [passwordsMatchValidator] }
        ),
        additionalInfo: this.#fb.nonNullable.group({
            prefix: [''],
            suffix: [''],
            title: [''],
            company: [''],
            website: ['']
        }),
        access: this.#fb.nonNullable.group({
            cmsAdmin: [false],
            backend: [true],
            frontend: [false],
            showGettingStarted: [true]
        })
    });

    protected readonly $activeTab = signal(0);
    protected readonly $deleteConfirmVisible = signal(false);
    protected readonly $deleteConfirmationInput = signal('');
    protected readonly $replacementUser = signal<DotUserListItem | null>(null);
    /**
     * Flips on when the user clicks Delete without a valid form.
     * Used to reveal a footer validation message; the button itself
     * stays enabled per design convention (no disabled buttons in UI).
     * Reset every time the picker or email input changes so the user
     * gets a fresh state after they course-correct.
     */
    protected readonly $deleteAttempted = signal(false);

    /**
     * Hydration signals surfaced from the dialog-scoped store — the
     * shell just reads them; the store owns the forkJoin + status.
     */
    protected readonly $isLoading = computed(
        () => this.#store.status() === ComponentStatus.LOADING
    );
    /**
     * Signals that the initial data is fully hydrated — profile fields,
     * assigned roles, and the getting-started state. In create mode
     * we short-circuit to `true` because there's nothing to load. Save
     * is disabled until this flips to `true`.
     */
    protected readonly $dataReady = computed(
        () => !this.isEdit || this.#store.status() === ComponentStatus.LOADED
    );

    /**
     * The embedded permissions JSP owns its own save button, so the
     * footer Save is a no-op while that tab is open — but only in edit
     * mode. In create mode the tab renders "save this user first", and
     * disabling Save there would leave the user with an instruction
     * they cannot act on without switching tabs.
     */
    protected readonly $isPermissionsTabOpen = computed(
        () => this.isEdit && this.$activeTab() === PERMISSIONS_TAB
    );

    protected readonly $isSaveDisabled = computed(
        () => !this.$dataReady() || this.$isPermissionsTabOpen()
    );

    /**
     * Flips true the first time the user clicks Save with an invalid
     * form. Stays true so `$formWarning` keeps surfacing on subsequent
     * edits until the form actually validates — the warning updates in
     * place through the reactive form status signal below.
     */
    protected readonly $saveAttempted = signal(false);

    /**
     * Signal mirror of the form's validity status. Powers the warning
     * banner reactively without wiring up manual change detection.
     * Seeded with the current status so the initial render already
     * reflects whatever validators fired synchronously.
     */
    readonly #$formStatus = toSignal(this.form.statusChanges, {
        initialValue: this.form.status
    });

    /**
     * i18n key rendered on the footer warning banner. Null hides the
     * banner. Depends on `#$formStatus` so it recomputes on every
     * validator transition, not only when the user clicks Save. When
     * multiple errors exist we prefer a specific message over the
     * generic "fill required fields" — the highlighted-field inline
     * errors still show the per-field detail.
     */
    protected readonly $formWarning = computed(() => {
        // Read the form status signal so the computed recomputes on
        // validity transitions.
        this.#$formStatus();
        if (!this.$saveAttempted() || this.$isSaveDisabled()) {
            return null;
        }
        if (!this.form.invalid) {
            return null;
        }

        return 'users.dialog.warning.form-errors';
    });

    /**
     * Role KEYS that hydrate the Roles tab's Granted panel. Sourced
     * from `getUserRoles` on edit-mode open; stays empty in create
     * mode.
     */
    protected readonly initialGrantedRoleIds = signal<string[]>([]);

    /**
     * Latest snapshot from the Roles tab. Populated on every
     * `grantedChange` emission (role IDs since #37218 landed) and
     * used to build the outbound `roles` field on save.
     */
    private readonly currentRoleIds = signal<string[] | null>(null);

    /**
     * ID list handed to the replacement picker so the user being
     * deleted is filtered out of the suggestion pool. Backed by a
     * getter so it stays trivially derivable from `this.user`.
     */
    protected readonly excludedReplacementIds = this.user?.userId ? [this.user.userId] : [];

    /**
     * Granular per-field validity for the delete confirm dialog. The
     * error strings are surfaced under each field only after the user
     * has actually tried to click Delete (`$deleteAttempted`) so an
     * untouched form stays clean-looking on open.
     */
    protected readonly $replacementError = computed(() => {
        if (!this.$deleteAttempted()) {
            return null;
        }

        const replacement = this.$replacementUser();
        if (!replacement) {
            return 'users.dialog.delete-confirm.replacement.required';
        }
        if (replacement.userId === this.user?.userId) {
            return 'users.dialog.delete-confirm.replacement.self';
        }

        return null;
    });

    protected readonly $emailConfirmError = computed(() => {
        if (!this.$deleteAttempted()) {
            return null;
        }

        const input = this.$deleteConfirmationInput().trim().toLowerCase();
        if (!input) {
            return 'users.dialog.delete-confirm.confirm.required';
        }

        const target = (this.user?.emailAddress ?? '').trim().toLowerCase();
        if (target && input !== target) {
            return 'users.dialog.delete-confirm.confirm.mismatch';
        }

        return null;
    });

    /**
     * i18n key for the delete-confirm dialog's footer warning. Reuses
     * the per-field computeds — same rule as the save flow: one banner
     * saying "fix highlighted fields", inline errors still explain
     * each one.
     */
    protected readonly $deleteWarning = computed(() => {
        if (!this.$deleteAttempted()) {
            return null;
        }
        if (this.$replacementError() || this.$emailConfirmError()) {
            return 'users.dialog.warning.form-errors';
        }

        return null;
    });

    protected readonly $canConfirmDelete = computed(() => {
        const target = (this.user?.emailAddress ?? '').trim().toLowerCase();
        if (!target) {
            return false;
        }

        const emailMatches = this.$deleteConfirmationInput().trim().toLowerCase() === target;
        const replacement = this.$replacementUser();
        const replacementValid = !!replacement && replacement.userId !== this.user?.userId;

        return emailMatches && replacementValid;
    });

    constructor() {
        if (this.user) {
            this.hydrateFromListItem(this.user);
            this.#store.loadUserDetail(this.user.userId);
        } else {
            this.enableCreatePasswordValidators();
        }

        // Watch the store for status transitions the shell has to
        // react to: `loaded` triggers form patching from the fetched
        // detail; `error` closes the dialog after the shared HTTP
        // error manager surfaces its toast (the store handles the
        // toast, we handle the dialog lifecycle).
        effect(() => {
            const status = this.#store.status();
            if (status === ComponentStatus.LOADED) {
                untracked(() => this.applyLoadedDetail());
            } else if (status === ComponentStatus.ERROR) {
                untracked(() => this.#dialogRef.close());
            }
        });

        // PUT /v1/users refuses to deactivate the caller's own account
        // (#38730), and this dialog closes the moment Save is clicked —
        // the request is sent by the list store afterwards, so a refusal
        // surfaces as a toast on a screen that no longer holds the form,
        // discarding every other edit that was typed. Taking the toggle
        // away for your own account keeps that request from being made.
        // The server guard stays: this is a convenience, not the rule.
        effect(() => {
            const control = this.form.controls.account.controls.active;
            if (this.$isOwnAccount()) {
                control.disable({ emitEvent: false });
            } else {
                control.enable({ emitEvent: false });
            }
        });
    }

    protected close(): void {
        this.#dialogRef.close();
    }

    protected save(): void {
        this.form.markAllAsTouched();
        if (this.form.invalid || this.$isSaveDisabled()) {
            // Reveal the footer warning banner. The button itself stays
            // enabled per design so users can always click and get an
            // explanation instead of a dead trigger.
            this.$saveAttempted.set(true);

            return;
        }

        const { payload, gettingStartedChange } = this.buildSavePayload();
        const result: DotUsersDialogResult = {
            action: 'save',
            mode: this.isEdit ? 'update' : 'create',
            payload,
            gettingStartedChange
        };

        this.#dialogRef.close(result);
    }

    protected openDeleteConfirm(): void {
        this.$deleteConfirmationInput.set('');
        this.$replacementUser.set(null);
        this.$deleteAttempted.set(false);
        this.$deleteConfirmVisible.set(true);
    }

    protected closeDeleteConfirm(): void {
        this.$deleteConfirmVisible.set(false);
    }

    protected confirmDelete(): void {
        const replacement = this.$replacementUser();
        if (!this.$canConfirmDelete() || !this.user?.userId || !replacement) {
            // Surface the footer hint instead of silently swallowing the
            // click — matches the design convention of always-enabled
            // buttons + contextual validation.
            this.$deleteAttempted.set(true);

            return;
        }

        const result: DotUsersDialogResult = {
            action: 'delete',
            userId: this.user.userId,
            replacementUserId: replacement.userId
        };

        this.#dialogRef.close(result);
    }

    protected onDeleteInputChange(value: string): void {
        this.$deleteConfirmationInput.set(value);
        this.$deleteAttempted.set(false);
    }

    protected onReplacementSelect(user: DotUserListItem | null): void {
        this.$replacementUser.set(user);
        this.$deleteAttempted.set(false);
    }

    /**
     * Fills the form with the fields the list row already knows about so
     * the dialog opens with the correct name / email / status even
     * before {@link loadUserDetail} finishes the round-trip.
     */
    private hydrateFromListItem(item: DotUserListItem): void {
        this.form.patchValue({
            account: {
                firstName: item.firstName ?? '',
                lastName: item.lastName ?? '',
                email: item.emailAddress ?? '',
                active: item.active ?? true
            },
            access: {
                cmsAdmin: item.admin ?? false,
                backend: item.backendUser ?? false,
                frontend: item.frontendUser ?? false,
                showGettingStarted: false
            }
        });
    }

    /**
     * Patches the form with the fully-hydrated detail from the store.
     * Called once when status transitions to `loaded`.
     */
    private applyLoadedDetail(): void {
        const detail = this.#store.detail();
        if (!detail) {
            return;
        }
        const roles = this.#store.directRoles();
        const roleKeySet = new Set(roles.map((role) => role.roleKey));
        const additionalInfo = this.#store.additionalInfo();

        this.form.patchValue({
            account: {
                firstName: detail.firstName ?? '',
                lastName: detail.lastName ?? '',
                email: detail.emailAddress ?? '',
                active: detail.active ?? true
            },
            additionalInfo: {
                prefix: (additionalInfo['prefix'] as string) ?? '',
                suffix: (additionalInfo['suffix'] as string) ?? '',
                title: (additionalInfo['title'] as string) ?? '',
                company: (additionalInfo['company'] as string) ?? '',
                website: (additionalInfo['website'] as string) ?? ''
            },
            access: {
                cmsAdmin: roleKeySet.has(ACCESS_ROLE_KEYS.cmsAdmin),
                backend: roleKeySet.has(ACCESS_ROLE_KEYS.backend),
                frontend: roleKeySet.has(ACCESS_ROLE_KEYS.frontend),
                showGettingStarted: this.#store.gettingStarted()
            }
        });
        this.form.markAsPristine();

        // Seed the Roles-tab integration signals so the Granted panel
        // opens with the user's current membership, and save picks up
        // the same list if the user never touches the tab. IDs since
        // #37218 (the backend accepts both, but IDs are the stable
        // identifier — keyless roles round-trip cleanly).
        //
        // The three access-role IDs are stripped here so the shuttle
        // never sees them — Access toggles are the sole UI for those.
        // Without the strip the tab's Granted panel would show the
        // three roles as pre-checked while the shuttle can no longer
        // revoke them (they're filtered out of Available by the tab's
        // `excludedRoleKeys` handler), which reads as a stuck state.
        const accessKeys = new Set<string>(ACCESS_ROLE_KEYS_LIST);
        const shuttleRoleIds = roles
            .filter((role) => !accessKeys.has(role.roleKey))
            .map((role) => role.id);
        this.initialGrantedRoleIds.set(shuttleRoleIds);
        this.currentRoleIds.set(shuttleRoleIds);
    }

    protected onGrantedRolesChange(roleIds: string[]): void {
        this.currentRoleIds.set(roleIds);
    }

    private enableCreatePasswordValidators(): void {
        const account = this.form.controls.account;
        // Layer `required` on top of the always-on length and complexity validators so
        // create mode rejects empty strings.
        account.controls.password.setValidators([
            Validators.required,
            Validators.minLength(PASSWORD_MIN_LENGTH),
            Validators.maxLength(PASSWORD_MAX_LENGTH),
            passwordComplexityValidator
        ]);
        account.controls.confirmPassword.setValidators([Validators.required]);
        account.controls.password.updateValueAndValidity({ emitEvent: false });
        account.controls.confirmPassword.updateValueAndValidity({ emitEvent: false });
    }

    /**
     * Builds the backend {@link DotUserFormPayload} plus a
     * `gettingStartedChange` instruction for the store to chain.
     *
     * When the Roles tab has taken ownership of role membership (via
     * `grantedChange`, tracked in `currentRoleIds`), its snapshot is
     * the source of truth for `payload.roles`. Otherwise we fall back
     * to `mergeRoleIdsForSave`, which composes the outbound list from
     * the fetched role IDs + access-toggle deltas — safe when the
     * user never opened the Roles tab.
     *
     * Password and additionalInfo are omitted when empty so the
     * backend keeps their existing values, and `active` is omitted on an
     * edit the Active toggle was not part of, for the same reason.
     */
    private buildSavePayload(): {
        payload: DotUserFormPayload;
        gettingStartedChange?: 'add' | 'remove';
    } {
        const raw = this.form.getRawValue();
        const account = raw.account;
        const additionalInfoValue = raw.additionalInfo;
        const access = raw.access;

        // Backend replaces `additionalInfo` wholesale (see
        // UserResource#save), so we spread the loaded map first to keep
        // any keys the profile tab does not surface, then overlay the
        // five managed fields. We always write those five — an empty
        // string wins over the stale value that would otherwise stick.
        const additionalInfo: Record<string, unknown> = { ...this.#store.additionalInfo() };
        for (const key of ADDITIONAL_INFO_KEYS) {
            additionalInfo[key] = (additionalInfoValue[key] ?? '').trim();
        }

        const payload: DotUserFormPayload = {
            firstName: account.firstName.trim(),
            lastName: account.lastName.trim(),
            email: account.email.trim()
        };

        // The backend reads an absent `active` as "leave the status as
        // it is" (#38730), so on an edit we send it only when the toggle
        // was actually moved. Otherwise a dialog opened before another
        // administrator deactivated this user would put them back on the
        // next unrelated save. `patchValue` on load does not mark a
        // control dirty, so `dirty` here means the user moved it.
        if (!this.isEdit || this.form.controls.account.controls.active.dirty) {
            payload.active = account.active;
        }

        if (this.user?.userId) {
            payload.userId = this.user.userId;
        }

        // Not trimmed: spaces are part of a valid password and are kept as typed.
        const password = account.password ?? '';
        if (password) {
            payload.password = password;
        }

        payload.additionalInfo = additionalInfo;

        // Compose the outbound role list from the "base" role IDs
        // (Roles tab's Granted snapshot when the user touched it,
        // otherwise the store's fetched role IDs) with the current
        // access-toggle deltas applied on top. `mergeRoleIdsForSave`
        // strips the three access-role IDs from the base and re-adds
        // whichever toggles are ON (as roleKeys — the backend resolves
        // both since #37218), so an Access flip is always reflected in
        // the payload regardless of Roles-tab state.
        payload.roles = this.mergeRoleIdsForSave(access);

        let gettingStartedChange: 'add' | 'remove' | undefined;
        if (access.showGettingStarted !== this.#store.gettingStarted()) {
            gettingStartedChange = access.showGettingStarted ? 'add' : 'remove';
        }

        return { payload, gettingStartedChange };
    }

    /**
     * Strips the user's implicit personal role from the outbound list.
     * The personal role is identified by `roleKey === userId` on the
     * fetched membership, so we resolve its id from the store rather
     * than trusting a specific identifier form in `entries`.
     *
     * `UserResource#processRoles` first calls `removeAllRolesFromUser`
     * (no `editUsers` guard) and then tries to re-add every entry in
     * the payload. Re-adding the personal role fails at
     * `RoleAPIImpl.addRoleToUser` because it has `editUsers=false`,
     * and the exception rolls the whole save back with `"Cannot alter
     * users on this role"`. Leaving that entry out of the payload
     * keeps the save from tripping the guard.
     */
    private filterOutgoingPersonalRole(entries: readonly string[]): string[] {
        const userId = this.user?.userId ?? '';
        if (!userId) {
            return [...entries];
        }

        const personal = this.#store.directRoles().find((role) => role.roleKey === userId);
        if (!personal) {
            // Personal role isn't in the fetched membership (create
            // mode, or an unexpected shape) — fall back to matching
            // the roleKey directly in case anything upstream added
            // it by key.
            return entries.filter((entry) => entry !== userId);
        }

        return entries.filter((entry) => entry !== personal.id && entry !== personal.roleKey);
    }

    /**
     * Merges the "base" role IDs with the current Access toggles.
     * The base is the Roles tab's Granted snapshot (`currentRoleIds`)
     * when the user touched it — otherwise the store's fetched IDs.
     *
     * `currentRoleIds` is seeded without the three access-role IDs
     * (see `applyLoadedDetail`), so if the shuttle has been touched
     * the strip below is a no-op. The strip still matters when the
     * shuttle was never touched: in that case `base` comes from the
     * initial fetch and *does* include access roles for admins /
     * back-end / front-end users, and we need to drop them so the
     * toggles remain the single source of truth for those keys.
     * Belt-and-suspenders — Adrian's #37457 review flagged that
     * relying on either half alone leaves a gap.
     */
    private mergeRoleIdsForSave(access: {
        cmsAdmin: boolean;
        backend: boolean;
        frontend: boolean;
    }): string[] {
        const base = this.currentRoleIds() ?? this.#store.directRoles().map((role) => role.id);
        const accessKeys = new Set<string>(ACCESS_ROLE_KEYS_LIST);
        const accessRoleIds = new Set(
            this.#store
                .directRoles()
                .filter((role) => accessKeys.has(role.roleKey))
                .map((role) => role.id)
        );
        const nonAccess = base.filter((id) => !accessRoleIds.has(id));
        const merged = new Set(nonAccess);

        if (access.cmsAdmin) merged.add(ACCESS_ROLE_KEYS.cmsAdmin);
        if (access.backend) merged.add(ACCESS_ROLE_KEYS.backend);
        if (access.frontend) merged.add(ACCESS_ROLE_KEYS.frontend);

        return this.filterOutgoingPersonalRole(Array.from(merged));
    }
}
