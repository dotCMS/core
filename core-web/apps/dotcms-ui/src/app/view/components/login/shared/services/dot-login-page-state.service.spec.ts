import { of } from 'rxjs';
import { vi } from 'vitest';

import { TestBed } from '@angular/core/testing';

import { LoginService } from '@dotcms/dotcms-js';
import { DotLoginInformation } from '@dotcms/dotcms-models';
import { LoginServiceMock, mockLoginFormResponse } from '@dotcms/utils-testing';

import { DotLoginPageStateService, LOGIN_LABELS } from './dot-login-page-state.service';

describe('DotLoginPageStateServiceService', () => {
    let dotloginPageStateService: DotLoginPageStateService;
    let loginService: LoginService;

    beforeEach(() => {
        TestBed.configureTestingModule({
            providers: [
                DotLoginPageStateService,
                { provide: LoginService, useClass: LoginServiceMock }
            ],
            imports: []
        });

        dotloginPageStateService = TestBed.inject(DotLoginPageStateService);
        loginService = TestBed.inject(LoginService);
        vi.spyOn(loginService, 'getLoginFormInfo').mockReturnValue(of(mockLoginFormResponse));
    });

    it('should set new value to dotLoginInformation$ and call service correctly', () => {
        dotloginPageStateService.set('es_ES').subscribe();
        expect(loginService.getLoginFormInfo).toHaveBeenCalledWith('es_ES', LOGIN_LABELS);
        expect(loginService.getLoginFormInfo).toHaveBeenCalledTimes(1);
        dotloginPageStateService.get().subscribe((loginInfo: DotLoginInformation) => {
            expect(loginInfo.entity).toEqual(mockLoginFormResponse.entity);
            expect(loginInfo.i18nMessagesMap['emailAddressLabel']).toEqual('Email Address');
        });
    });

    describe('email placeholder', () => {
        const loginInfoWith = (
            authorizationType: string,
            companyEmail: string
        ): DotLoginInformation => ({
            ...mockLoginFormResponse,
            entity: { ...mockLoginFormResponse.entity, authorizationType, companyEmail },
            i18nMessagesMap: {
                ...mockLoginFormResponse.i18nMessagesMap,
                'email-address.placeholder': 'name{0}'
            }
        });

        const placeholderFor = (loginInfo: DotLoginInformation): string | undefined => {
            vi.mocked(loginService.getLoginFormInfo).mockReturnValue(of(loginInfo));
            let placeholder: string | undefined;
            dotloginPageStateService
                .set('en_US')
                .subscribe((info) => (placeholder = info.i18nMessagesMap['emailPlaceholder']));

            return placeholder;
        };

        it('asks the server for the placeholder text', () => {
            expect(LOGIN_LABELS).toContain('email-address.placeholder');
        });

        it('shows the company email domain when users sign in with their email', () => {
            expect(placeholderFor(loginInfoWith('emailAddress', '@qa-example.org'))).toBe(
                'name@qa-example.org'
            );
        });

        it('is empty when users sign in with a user ID', () => {
            expect(placeholderFor(loginInfoWith('userId', '@qa-example.org'))).toBe('');
        });

        it('is empty when the company has no email domain', () => {
            expect(placeholderFor(loginInfoWith('emailAddress', '@'))).toBe('');
        });
    });

    it('should update value of dotLoginInformation$', () => {
        dotloginPageStateService.update('es_ES');
        dotloginPageStateService.get().subscribe((loginInfo: DotLoginInformation) => {
            expect(loginInfo.entity).toEqual(mockLoginFormResponse.entity);
            expect(loginInfo.i18nMessagesMap['emailAddressLabel']).toEqual('Email Address');
        });
    });
});
