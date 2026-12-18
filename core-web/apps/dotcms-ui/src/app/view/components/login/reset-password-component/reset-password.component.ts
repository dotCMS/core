import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { AbstractControl, FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';

import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';

import { take } from 'rxjs/operators';

import { DotRouterService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { DotAutofocusDirective, DotFieldRequiredDirective } from '@dotcms/ui';

import { PASSWORD_RULES } from '../shared/password-rules';
import { DotLoginPageStateService } from '../shared/services/dot-login-page-state.service';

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
        if (this.resetPasswordForm.invalid) {
            return;
        }

        this.message = '';
        this.#loginService
            .changePassword(
                this.resetPasswordForm.controls.password.value,
                this.#route.snapshot.paramMap.get('token') ?? ''
            )
            .pipe(take(1))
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
