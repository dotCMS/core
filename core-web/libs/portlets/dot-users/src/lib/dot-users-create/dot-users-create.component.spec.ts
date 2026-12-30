import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of } from 'rxjs';
import { Mock, vi } from 'vitest';

import { signal } from '@angular/core';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';

import { DynamicDialogConfig, DynamicDialogRef } from 'primeng/dynamicdialog';
import { Password } from 'primeng/password';

import {
    DotHttpErrorManagerService,
    DotMessageService,
    DotRolesService
} from '@dotcms/data-access';
import { GlobalStore } from '@dotcms/store';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotUsersCreateComponent } from './dot-users-create.component';

import { DotUserFormPayload, DotUsersService } from '../services/dot-users.service';
import { createFakeUser, createFakeUserDetail } from '../testing/dot-user.mock';

const MOCK_USER = createFakeUser();
const MOCK_USER_DETAIL = createFakeUserDetail();

/** `p-tab` value of the Permissions tab. */
const PERMISSIONS_TAB = 2;

/**
 * Stands in for `GlobalStore.loggedUser`. A real signal, so a test that
 * sets it after the component exists still drives the effect that
 * disables the Active toggle.
 */
const loggedUser = signal<{ userId: string } | null>(null);

/** p-button doesn't forward clicks itself — reach the inner native button. */
function saveButton(spectator: Spectator<DotUsersCreateComponent>): HTMLButtonElement {
    return spectator
        .query(byTestId('users-dialog-save-btn'))!
        .querySelector('button') as HTMLButtonElement;
}

const MESSAGES = {
    'users.dialog.tabs.profile': 'Profile',
    'users.dialog.tabs.roles': 'Roles',
    'users.dialog.tabs.permissions': 'Permissions',
    'users.dialog.tabs.api-tokens': 'API Tokens',
    'users.dialog.save': 'Save Changes',
    'users.dialog.create': 'Create',
    'users.dialog.delete.button': 'Delete User',
    'users.dialog.delete-confirm.header': 'Delete user',
    'users.dialog.warning.form-errors': 'Please fill in all required fields.',
    'users.cancel': 'Cancel'
};

describe('DotUsersCreateComponent', () => {
    let spectator: Spectator<DotUsersCreateComponent>;
    let dialogRef: DynamicDialogRef;

    const createComponent = createComponentFactory({
        component: DotUsersCreateComponent,
        imports: [NoopAnimationsModule],
        providers: [
            { provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) },
            mockProvider(DotUsersService, {
                getUser: vi.fn().mockReturnValue(of(MOCK_USER_DETAIL)),
                getGettingStartedState: vi.fn().mockReturnValue(of(false)),
                setGettingStarted: vi.fn().mockReturnValue(of({})),
                getUsersPaginated: vi.fn().mockReturnValue(
                    of({
                        entity: [],
                        errors: [],
                        messages: [],
                        permissions: [],
                        i18nMessagesMap: {},
                        pagination: { currentPage: 1, perPage: 10, totalEntries: 0 }
                    })
                ),
                getApiTokens: vi.fn().mockReturnValue(of([])),
                createApiToken: vi.fn(),
                revokeApiToken: vi.fn(),
                deleteApiToken: vi.fn()
            }),
            mockProvider(DotRolesService, {
                getForUser: vi.fn().mockReturnValue(
                    of([
                        { id: 'role-back', name: 'Back End', roleKey: 'DOTCMS_BACK_END_USER' },
                        { id: 'role-personal', name: 'Personal', roleKey: 'user-42' }
                    ])
                ),
                getRoots: vi.fn().mockReturnValue(of([])),
                getById: vi.fn()
            }),
            mockProvider(DotHttpErrorManagerService, { handle: vi.fn() }),
            mockProvider(GlobalStore, {
                // A getter, so the component reads the live signal instead of a snapshot
                // taken when the provider was built.
                get loggedUser() {
                    return loggedUser;
                }
            })
        ]
    });

    beforeEach(() => {
        loggedUser.set(null);
    });

    describe('create mode', () => {
        beforeEach(() => {
            dialogRef = { close: vi.fn() } as unknown as DynamicDialogRef;
            spectator = createComponent({
                providers: [
                    { provide: DynamicDialogRef, useValue: dialogRef },
                    { provide: DynamicDialogConfig, useValue: { data: {} } }
                ]
            });
        });

        it('should render the four tabs', () => {
            expect(spectator.query(byTestId('users-dialog-tab-profile'))).toBeTruthy();
            expect(spectator.query(byTestId('users-dialog-tab-roles'))).toBeTruthy();
            expect(spectator.query(byTestId('users-dialog-tab-permissions'))).toBeTruthy();
            expect(spectator.query(byTestId('users-dialog-tab-api-tokens'))).toBeTruthy();
        });

        it('should mark password as required in create mode', () => {
            const password = spectator.component.form.controls.account.controls.password;
            expect(password.hasError('required')).toBe(true);
        });

        it('should refuse a password shorter than 15 characters', () => {
            const password = spectator.component.form.controls.account.controls.password;
            password.setValue('Aa1!bcdefghijk');

            expect(password.hasError('minlength')).toBe(true);
        });

        it('should refuse a password longer than 64 characters', () => {
            const password = spectator.component.form.controls.account.controls.password;
            password.setValue('Aa1!' + 'x'.repeat(61));

            expect(password.hasError('maxlength')).toBe(true);
        });

        it('should refuse a 15-character password that lacks a character class', () => {
            const password = spectator.component.form.controls.account.controls.password;
            password.setValue('Aa1bcdefghijklm');

            expect(password.hasError('passwordComplexity')).toBe(true);
        });

        it('should accept a password of 15 and of 64 characters with all four classes', () => {
            const password = spectator.component.form.controls.account.controls.password;

            password.setValue('Aa1!bcdefghijkl');
            expect(password.errors).toBeNull();

            password.setValue('Aa1!' + 'x'.repeat(60));
            expect(password.errors).toBeNull();
        });

        it('should not show a password strength meter on any password field', () => {
            const passwords = spectator.queryAll(Password);

            expect(passwords.length).toBeGreaterThan(0);
            passwords.forEach((field) => expect(field.feedback).toBe(false));
        });

        it('should not close on save when the form is invalid', () => {
            spectator.click(saveButton(spectator));

            expect(dialogRef.close).not.toHaveBeenCalled();
            // markAllAsTouched runs on invalid Save so field-level
            // errors surface immediately — verify by looking at the
            // required first-name control's touched state.
            expect(spectator.component.form.controls.account.controls.firstName.touched).toBe(true);
        });

        it('should surface the footer warning banner after an invalid Save click', () => {
            spectator.click(saveButton(spectator));
            spectator.detectChanges();

            expect(spectator.query(byTestId('users-dialog-warning'))).toBeTruthy();
            expect(spectator.component['$formWarning']()).toBe('users.dialog.warning.form-errors');
        });

        it('should hide the footer warning once the form becomes valid', () => {
            spectator.click(saveButton(spectator));
            expect(spectator.component['$formWarning']()).toBe('users.dialog.warning.form-errors');

            spectator.component.form.patchValue({
                account: {
                    firstName: 'Ada',
                    lastName: 'Lovelace',
                    email: 'ada@dotcms.com',
                    password: 'Xy7#abcdefghijklm',
                    confirmPassword: 'Xy7#abcdefghijklm'
                }
            });
            spectator.detectChanges();

            expect(spectator.component['$formWarning']()).toBeNull();
            expect(spectator.query(byTestId('users-dialog-warning'))).toBeNull();
        });

        it('should close with the form value on save when valid', () => {
            spectator.component.form.patchValue({
                account: {
                    firstName: 'Ada',
                    lastName: 'Lovelace',
                    email: 'ada@dotcms.com',
                    password: 'Xy7#abcdefghijklm',
                    confirmPassword: 'Xy7#abcdefghijklm'
                }
            });
            spectator.detectChanges();

            spectator.click(saveButton(spectator));

            expect(dialogRef.close).toHaveBeenCalledWith(
                expect.objectContaining({ action: 'save' })
            );
        });

        it('should always send `active` on create', () => {
            // On create there is no stored status to preserve, so the
            // toggle's value is the only source and must travel even
            // when the user never touched it.
            spectator.component.form.patchValue({
                account: {
                    firstName: 'Ada',
                    lastName: 'Lovelace',
                    email: 'ada@dotcms.com',
                    password: 'Xy7#abcdefghijklm',
                    confirmPassword: 'Xy7#abcdefghijklm'
                }
            });
            spectator.detectChanges();

            spectator.click(saveButton(spectator));

            expect(dialogRef.close).toHaveBeenCalledWith(
                expect.objectContaining({
                    action: 'save',
                    mode: 'create',
                    payload: expect.objectContaining({ active: true })
                })
            );
        });

        it('should send the password exactly as typed, spaces included', () => {
            const typed = ' Xy7#abcdefghijk ';
            spectator.component.form.patchValue({
                account: {
                    firstName: 'Ada',
                    lastName: 'Lovelace',
                    email: 'ada@dotcms.com',
                    password: typed,
                    confirmPassword: typed
                }
            });
            spectator.detectChanges();

            spectator.click(saveButton(spectator));

            expect(dialogRef.close).toHaveBeenCalledWith(
                expect.objectContaining({
                    action: 'save',
                    payload: expect.objectContaining({ password: typed })
                })
            );
        });

        it('should surface passwordMismatch when passwords do not match', () => {
            spectator.component.form.patchValue({
                account: {
                    password: 'abc123',
                    confirmPassword: 'different'
                }
            });

            expect(spectator.component.form.controls.account.errors?.['passwordMismatch']).toBe(
                true
            );
        });

        it('should keep canConfirmDelete false when the user is missing', () => {
            expect(spectator.component['$canConfirmDelete']()).toBe(false);
        });

        it('should render Save enabled in create mode (dataReady is true immediately)', () => {
            const button = saveButton(spectator);
            expect(button.disabled).toBe(false);
        });

        it('should keep Save enabled on the Permissions tab — that tab asks the user to save first', () => {
            spectator.component['$activeTab'].set(PERMISSIONS_TAB);
            spectator.detectChanges();

            expect(saveButton(spectator).disabled).toBe(false);
        });
    });

    describe('edit mode', () => {
        beforeEach(() => {
            dialogRef = { close: vi.fn() } as unknown as DynamicDialogRef;
            spectator = createComponent({
                providers: [
                    { provide: DynamicDialogRef, useValue: dialogRef },
                    { provide: DynamicDialogConfig, useValue: { data: { user: MOCK_USER } } }
                ]
            });
        });

        it('should disable Save on the Permissions tab — the embedded JSP owns its save', () => {
            spectator.component['$activeTab'].set(PERMISSIONS_TAB);
            spectator.detectChanges();

            expect(saveButton(spectator).disabled).toBe(true);
        });

        it('should disable Save when the Permissions tab is opened by clicking its header', () => {
            // Drives the real `[(value)]` binding instead of the signal, so
            // the tab's `[value]` staying in sync with PERMISSIONS_TAB is
            // itself under test — a reorder would break this, not slip by.
            expect(saveButton(spectator).disabled).toBe(false);

            spectator.click(byTestId('users-dialog-tab-permissions'));
            spectator.detectChanges();

            expect(spectator.component['$activeTab']()).toBe(PERMISSIONS_TAB);
            expect(saveButton(spectator).disabled).toBe(true);
        });

        it('should re-enable Save when navigating back off the Permissions tab', () => {
            spectator.component['$activeTab'].set(PERMISSIONS_TAB);
            spectator.detectChanges();
            expect(saveButton(spectator).disabled).toBe(true);

            spectator.component['$activeTab'].set(0);
            spectator.detectChanges();

            expect(saveButton(spectator).disabled).toBe(false);
        });

        it('should not close the dialog when save runs from the Permissions tab', () => {
            spectator.component['$activeTab'].set(PERMISSIONS_TAB);
            spectator.detectChanges();

            spectator.component['save']();

            expect(dialogRef.close).not.toHaveBeenCalled();
        });

        it('should load only the roles assigned to the user directly', () => {
            expect(spectator.inject(DotRolesService).getForUser).toHaveBeenCalledWith(
                expect.any(String),
                false
            );
        });

        it('should hydrate the form from the user data', () => {
            const account = spectator.component.form.controls.account.value;
            expect(account.firstName).toBe('Jane');
            expect(account.lastName).toBe('Doe');
            expect(account.email).toBe('jane@dotcms.com');
            expect(account.active).toBe(true);
        });

        it('should omit `active` when the Active toggle was never touched', () => {
            // The backend reads an absent `active` as "leave the status
            // as it is" (#38730). Resending the value the dialog loaded
            // would undo a deactivation another administrator made while
            // this dialog was open.
            spectator.component.form.controls.account.patchValue({ firstName: 'Renamed' });
            spectator.detectChanges();

            spectator.click(saveButton(spectator));

            const call = (dialogRef.close as Mock).mock.calls[0][0] as {
                payload: DotUserFormPayload;
            };
            expect(call.payload).not.toHaveProperty('active');
            expect(call.payload.firstName).toBe('Renamed');
        });

        it('should send `active` when the Active toggle was moved', () => {
            // `patchValue` on load leaves the control pristine, so a dirty
            // control is exactly what distinguishes a real toggle flip from
            // the loaded value.
            const active = spectator.component.form.controls.account.controls.active;
            active.setValue(false);
            active.markAsDirty();
            spectator.detectChanges();

            spectator.click(saveButton(spectator));

            expect(dialogRef.close).toHaveBeenCalledWith(
                expect.objectContaining({
                    action: 'save',
                    mode: 'update',
                    payload: expect.objectContaining({ active: false })
                })
            );
        });

        it('should disable the Active toggle on your own account', () => {
            // PUT /v1/users refuses to deactivate the caller's own account, and
            // this dialog closes on Save, so letting the toggle be moved would
            // throw away every other edit when the request comes back rejected.
            loggedUser.set({ userId: MOCK_USER.userId });
            spectator.detectChanges();

            expect(spectator.component.form.controls.account.controls.active.disabled).toBe(true);
        });

        it('should leave the Active toggle enabled on another user', () => {
            loggedUser.set({ userId: 'someone-else' });
            spectator.detectChanges();

            expect(spectator.component.form.controls.account.controls.active.enabled).toBe(true);
        });

        it('should NOT mark password as required in edit mode', () => {
            const password = spectator.component.form.controls.account.controls.password;
            expect(password.hasError('required')).toBe(false);
        });

        it('should hydrate access toggles from the loaded role keys', () => {
            const access = spectator.component.form.controls.access.getRawValue();
            // The mock returns DOTCMS_BACK_END_USER + the user's personal role.
            expect(access.backend).toBe(true);
            expect(access.cmsAdmin).toBe(false);
            expect(access.frontend).toBe(false);
        });

        it('should merge access toggles into `roles` and drop the personal role on save', () => {
            spectator.component.form.controls.access.patchValue({
                cmsAdmin: true,
                backend: true,
                frontend: false
            });

            spectator.detectChanges();
            spectator.click(saveButton(spectator));

            expect(dialogRef.close).toHaveBeenCalledWith(
                expect.objectContaining({
                    action: 'save',
                    mode: 'update',
                    payload: expect.objectContaining({
                        userId: 'user-42',
                        // Personal role (roleKey === userId) is filtered
                        // out to avoid the backend `Cannot alter users
                        // on this role` guard on editUsers=false roles.
                        roles: expect.arrayContaining(['DOTCMS_BACK_END_USER', 'CMS Administrator'])
                    })
                })
            );

            const call = (dialogRef.close as Mock).mock.calls[0][0] as {
                payload: { roles: string[] };
            };
            expect(call.payload.roles).not.toContain('user-42');
        });

        it('should hand the three access-role keys to the shuttle as `excludedRoleKeys`', () => {
            // The bug Adrian flagged (#37457) is only preventable when
            // the shuttle cannot emit access-role IDs in the first
            // place — the shell has no full role catalog to resolve
            // arbitrary IDs back to keys, so a defensive shell-only
            // strip cannot cover the case. The template exposes
            // `ACCESS_ROLE_KEYS_LIST` for the tab's `excludedRoleKeys`
            // input; verifying that alias is present is the smallest
            // check that pins the guarantee in place.
            const list = spectator.component['ACCESS_ROLE_KEYS_LIST'];
            expect(list).toEqual([
                'CMS Administrator',
                'DOTCMS_BACK_END_USER',
                'DOTCMS_FRONT_END_USER'
            ]);
        });

        it('should drop initial-fetch access-role IDs from the shuttle seed', () => {
            // Belt-and-suspenders: if a user was already a Back-end
            // User (the mock has `DOTCMS_BACK_END_USER` on them), the
            // shuttle seed excludes that id so the Granted panel does
            // not show a role that the tab would then filter out of
            // Available — which would read as a stuck row the user
            // can't move.
            expect(spectator.component['initialGrantedRoleIds']()).not.toContain('role-back');
            expect(spectator.component['initialGrantedRoleIds']()).toContain('role-personal');
        });

        it('should send exactly one identifier per access role even if the shuttle also carries the id', () => {
            // The pair (id from the shuttle + key added by the toggle)
            // would otherwise land as two entries for the same role.
            // The shell's strip catches the initial-fetch id; the tab's
            // `excludedRoleKeys` handling catches the rest. Either way
            // the payload contains the key exactly once.
            spectator.component['onGrantedRolesChange'](['role-back']);
            spectator.component.form.controls.access.patchValue({
                cmsAdmin: false,
                backend: true, // key `DOTCMS_BACK_END_USER` added by toggle
                frontend: false
            });
            spectator.detectChanges();
            spectator.click(saveButton(spectator));

            const call = (dialogRef.close as Mock).mock.calls[0][0] as {
                payload: { roles: string[] };
            };
            const backendEntries = call.payload.roles.filter(
                (id) => id === 'role-back' || id === 'DOTCMS_BACK_END_USER'
            );
            expect(backendEntries).toEqual(['DOTCMS_BACK_END_USER']);
        });

        it('should send an empty `roles: []` when the Roles tab clears every grant and access toggles are off', () => {
            // Simulate the Roles tab clearing everything.
            spectator.component['onGrantedRolesChange']([]);
            spectator.component.form.controls.access.patchValue({
                cmsAdmin: false,
                backend: false,
                frontend: false
            });

            spectator.detectChanges();
            spectator.click(saveButton(spectator));

            const call = (dialogRef.close as Mock).mock.calls[0][0] as {
                payload: { roles: string[] };
            };
            // Backend fix #37109 lets us send `roles: []` to actually
            // clear the user's membership. The FE relies on that being
            // included in the payload (not omitted) — otherwise the
            // backend still reads it as "don't touch".
            expect(call.payload.roles).toEqual([]);
        });

        it('should emit `gettingStartedChange: add` when the toggle flips ON', () => {
            spectator.component.form.controls.access.patchValue({ showGettingStarted: true });

            spectator.detectChanges();
            spectator.click(saveButton(spectator));

            expect(dialogRef.close).toHaveBeenCalledWith(
                expect.objectContaining({ gettingStartedChange: 'add' })
            );
        });

        const REPLACEMENT_USER = createFakeUser({
            userId: 'user-99',
            id: 'user-99',
            emailAddress: 'nobody@dotcms.com',
            firstName: 'Nobody',
            lastName: 'Else',
            fullName: 'Nobody Else',
            name: 'Nobody Else'
        });

        it('should require both email match AND a replacement user to enable delete confirmation', () => {
            spectator.component['openDeleteConfirm']();
            expect(spectator.component['$canConfirmDelete']()).toBe(false);

            spectator.component['onDeleteInputChange']('jane@dotcms.com');
            expect(spectator.component['$canConfirmDelete']()).toBe(false);

            spectator.component['onReplacementSelect'](REPLACEMENT_USER);
            expect(spectator.component['$canConfirmDelete']()).toBe(true);
        });

        it('should keep delete confirmation disabled when the picked replacement is the same user', () => {
            spectator.component['openDeleteConfirm']();
            spectator.component['onDeleteInputChange']('jane@dotcms.com');
            spectator.component['onReplacementSelect'](MOCK_USER);

            expect(spectator.component['$canConfirmDelete']()).toBe(false);
        });

        it('should close with delete action carrying the replacement userId when confirmed', () => {
            spectator.component['openDeleteConfirm']();
            spectator.component['onDeleteInputChange']('jane@dotcms.com');
            spectator.component['onReplacementSelect'](REPLACEMENT_USER);
            spectator.component['confirmDelete']();

            expect(dialogRef.close).toHaveBeenCalledWith(
                expect.objectContaining({
                    action: 'delete',
                    userId: 'user-42',
                    replacementUserId: 'user-99'
                })
            );
        });

        it('should not close when confirmDelete is called without matching input', () => {
            spectator.component['openDeleteConfirm']();
            spectator.component['confirmDelete']();

            expect(dialogRef.close).not.toHaveBeenCalled();
        });

        it('should reset the replacement user when the delete dialog re-opens', () => {
            spectator.component['openDeleteConfirm']();
            spectator.component['onReplacementSelect'](REPLACEMENT_USER);
            spectator.component['closeDeleteConfirm']();

            spectator.component['openDeleteConfirm']();

            expect(spectator.component['$replacementUser']()).toBeNull();
        });
    });
});
