import { BehaviorSubject, Observable } from 'rxjs';

import { Injectable, inject } from '@angular/core';

import { map, take, tap } from 'rxjs/operators';

import { LoginService } from '@dotcms/dotcms-js';
import { DotLoginInformation } from '@dotcms/dotcms-models';

export const LOGIN_LABELS = [
    'email-address',
    'email-address.placeholder',
    'user-id',
    'password',
    'remember-me',
    'sign-in',
    'get-new-password',
    'cancel',
    'Server',
    'error.form.mandatory',
    'angular.login.component.community.licence.message',
    'reset-password-success',
    'a-new-password-has-been-sent-to-x',
    'welcome-login',
    'forgot-password',
    'cancel',
    'an-email-with-instructions-will-be-sent',
    'reset-password',
    'enter-password',
    're-enter-password',
    'change-password',
    'reset-password-confirmation-do-not-match',
    'message.forgot.password.password.updated',
    'Logout',
    'message.successfully.logout'
];

@Injectable()
export class DotLoginPageStateService {
    private loginService = inject(LoginService);

    private dotLoginInformation$: BehaviorSubject<DotLoginInformation> = new BehaviorSubject(null);

    get(): Observable<DotLoginInformation> {
        return this.dotLoginInformation$.asObservable();
    }

    set(lang: string): Observable<DotLoginInformation> {
        return this.loginService.getLoginFormInfo(lang, LOGIN_LABELS).pipe(
            take(1),
            map((loginInfo: DotLoginInformation) => {
                return {
                    ...loginInfo,
                    i18nMessagesMap: {
                        ...loginInfo.i18nMessagesMap,
                        emailAddressLabel: this.getUserNameLabel(loginInfo),
                        emailPlaceholder: this.getEmailPlaceholder(loginInfo)
                    }
                };
            }),
            tap((loginInfo: DotLoginInformation) => {
                this.dotLoginInformation$.next(loginInfo);
            })
        );
    }

    update(lang: string): void {
        this.set(lang).pipe(take(1)).subscribe();
    }

    /**
     * Example address for the user name field, built from the domain of the company's system
     * email (`companyEmail` comes as `@domain`), e.g. `name@dotcms.com`. Empty when users sign
     * in with a user ID or the company has no email domain.
     */
    private getEmailPlaceholder(loginInfo: DotLoginInformation): string {
        const { authorizationType, companyEmail } = loginInfo.entity;
        const template = loginInfo.i18nMessagesMap['email-address.placeholder'];

        if (authorizationType !== 'emailAddress' || !/^@.+/.test(companyEmail ?? '') || !template) {
            return '';
        }

        return template.replace('{0}', companyEmail);
    }

    private getUserNameLabel(loginInfo: DotLoginInformation): string {
        return loginInfo.entity.authorizationType === 'emailAddress'
            ? loginInfo.i18nMessagesMap['email-address']
            : loginInfo.i18nMessagesMap['user-id'];
    }
}
