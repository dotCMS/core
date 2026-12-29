import { timer } from 'rxjs';

import { ChangeDetectionStrategy, Component, DestroyRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { AbstractControl, FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';

import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';

import { finalize, take, takeUntil } from 'rxjs/operators';

import { DotRouterService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { DotAutofocusDirective, DotFieldRequiredDirective } from '@dotcms/ui';

import { PASSWORD_RULES } from '../shared/password-rules';
import { DotLoginPageStateService } from '../shared/services/dot-login-page-state.service';

const SUBMIT_TIMEOUT_MS = 15_000;

@Component({
    selector: 'dot-reset-password-component',
    styleUrls: ['./reset-password.component.scss'],
    templateUrl: 'reset-password.component.html',
    changeDetection: ChangeDetectionStrategy.Eager,
    imports: [
        ReactiveFormsModule,
        ButtonModule,
        InputTextModule,
        MessageModule,
        DotAutofocusDirective,
        DotFieldRequiredDirective
    ]
})
export class ResetPasswordComponent {
    readonly #loginService = inject(LoginService);
    readonly #dotRouterService = inject(DotRouterService);
    readonly #route = inject(ActivatedRoute);
    readonly #destroyRef = inject(DestroyRef);
    protected readonly submitting = signal(false);

    // The login resolver populates the page state before the reset route opens.
    protected readonly $loginInfo = toSignal(inject(DotLoginPageStateService).get().pipe(take(1)), {
        requireSync: true
    });
    protected readonly rules = this.$loginInfo().entity.defaultPasswordPolicy ? PASSWORD_RULES : [];
    readonly #passwordValidators = this.rules.map(
        ({ key, pattern }) =>
            (control: AbstractControl<string>) =>
                pattern.test(control.value) ? null : { [key]: true }
    );

    readonly resetPasswordForm = inject(FormBuilder).nonNullable.group(
        {
            password: ['', [Validators.required, ...this.#passwordValidators]],
            confirmPassword: ['', Validators.required]
        },
        {
            validators: ({ value }: AbstractControl) =>
                value.confirmPassword && value.password !== value.confirmPassword
                    ? { passwordMismatch: true }
                    : null
        }
    );
    message = '';

    submit(): void {
        if (this.resetPasswordForm.invalid || this.submitting()) {
            return;
        }

        this.submitting.set(true);
        this.message = '';
        this.#loginService
            .changePassword(
                this.resetPasswordForm.controls.password.value,
                this.#route.snapshot.paramMap.get('token') ?? ''
            )
            .pipe(
                take(1),
                takeUntil(timer(SUBMIT_TIMEOUT_MS)),
                takeUntilDestroyed(this.#destroyRef),
                finalize(() => this.submitting.set(false))
            )
            .subscribe({
                next: () =>
                    this.#dotRouterService.goToLogin({ queryParams: { changedPassword: true } }),
                error: (response) => {
                    this.message =
                        response.error?.errors?.[0]?.message ?? response.error?.message ?? '';
                }
            });
    }
}
