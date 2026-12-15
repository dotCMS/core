import {
    HttpClient,
    HttpContext,
    HttpErrorResponse,
    provideHttpClient,
    withInterceptors
} from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { DOT_KEEP_SESSION_ON_UNAUTHORIZED } from '@dotcms/data-access';
import { LoginService, LOGOUT_URL } from '@dotcms/dotcms-js';
import { WINDOW } from '@dotcms/utils';

import { serverErrorInterceptor } from './server-error.interceptor';

describe('serverErrorInterceptor', () => {
    let http: HttpClient;
    let httpMock: HttpTestingController;
    let location: { href: string };

    beforeEach(() => {
        // jsdom cannot navigate, so the redirect is read from a stand-in window.
        location = { href: '' };

        TestBed.configureTestingModule({
            providers: [
                provideHttpClient(withInterceptors([serverErrorInterceptor])),
                provideHttpClientTesting(),
                { provide: LoginService, useValue: { auth: { user: { userId: 'dotcms.org.1' } } } },
                { provide: WINDOW, useValue: { location } }
            ]
        });
        http = TestBed.inject(HttpClient);
        httpMock = TestBed.inject(HttpTestingController);
    });

    afterEach(() => {
        httpMock.verify();
    });

    it('signs a signed-in user out on a 401, swallowing the error', () => {
        const error = vi.fn();
        const complete = vi.fn();

        http.get('/api/v1/anything').subscribe({ error, complete });
        httpMock
            .expectOne('/api/v1/anything')
            .flush(null, { status: 401, statusText: 'Unauthorized' });

        expect(location.href).toContain(LOGOUT_URL);
        expect(error).not.toHaveBeenCalled();
        expect(complete).toHaveBeenCalled();
    });

    it('hands a 401 back to the caller when the request asks to keep the session', () => {
        let received: HttpErrorResponse | undefined;

        http.get('/api/v1/anything', {
            context: new HttpContext().set(DOT_KEEP_SESSION_ON_UNAUTHORIZED, true)
        }).subscribe({ error: (err: HttpErrorResponse) => (received = err) });
        httpMock
            .expectOne('/api/v1/anything')
            .flush(null, { status: 401, statusText: 'Unauthorized' });

        expect(received?.status).toBe(401);
        expect(location.href).toBe('');
    });

    it('passes any other error through', () => {
        let received: HttpErrorResponse | undefined;

        http.get('/api/v1/anything').subscribe({
            error: (err: HttpErrorResponse) => (received = err)
        });
        httpMock
            .expectOne('/api/v1/anything')
            .flush(null, { status: 403, statusText: 'Forbidden' });

        expect(received?.status).toBe(403);
    });
});
