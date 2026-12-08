import { mockProvider } from '@openng/spectator/vitest';
import { Subject } from 'rxjs';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ApplicationInitStatus } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { Auth, LoginService, User } from '@dotcms/dotcms-js';

import { setDotStorageContext } from './dot-storage.core';
import { provideDotStorage } from './provide-dot-storage';

// Spy on the context setter while keeping the real core, so each test can see exactly which
// context the initializer set.
vi.mock('./dot-storage.core', async (importOriginal) => {
    const actual = await importOriginal<typeof import('./dot-storage.core')>();

    return { ...actual, setDotStorageContext: vi.fn(actual.setDotStorageContext) };
});

const setContext = vi.mocked(setDotStorageContext);

/** A user with the fields `Auth` requires. */
function fakeUser(userId: string): User {
    return {
        userId,
        admin: false,
        emailAddress: `${userId}@dotcms.com`,
        firstName: userId,
        lastName: 'Test'
    };
}

/** An `Auth` as `LoginService` reports it: `user` is the person actually signed in. */
function fakeAuth(userId: string, loginAsUserId?: string): Auth {
    return {
        user: fakeUser(userId),
        loginAsUser: loginAsUserId ? fakeUser(loginAsUserId) : null,
        isLoginAs: !!loginAsUserId
    };
}

/**
 * Sets up the app providers with `LoginService` reporting `auth` now, and runs the app
 * initializers. Returns the subject standing in for `LoginService.auth$`.
 */
async function init(auth: Auth | undefined): Promise<Subject<Auth>> {
    const auth$ = new Subject<Auth>();

    TestBed.configureTestingModule({
        providers: [
            provideDotStorage(),
            mockProvider(LoginService, { auth, auth$: auth$.asObservable() })
        ]
    });

    await TestBed.inject(ApplicationInitStatus).donePromise;

    return auth$;
}

/**
 * The app sets the storage context from the signed-in user (spec User Story 2, FR-007).
 */
describe('provideDotStorage', () => {
    afterEach(() => {
        setContext.mockClear();
        localStorage.clear();
        sessionStorage.clear();
    });

    it('sets the context from the user already signed in at startup', async () => {
        await init(fakeAuth('u1'));

        expect(setContext).toHaveBeenLastCalledWith({ userId: 'u1', loginAs: false });
    });

    it('sets the context from the first sign-in when no user is known at startup', async () => {
        const auth$ = await init(undefined);

        expect(setContext.mock.calls.every(([context]) => context.userId === null)).toBe(true);

        auth$.next(fakeAuth('u2'));

        expect(setContext).toHaveBeenLastCalledWith({ userId: 'u2', loginAs: false });
    });

    it('switches the context when a different user signs in', async () => {
        const auth$ = await init(fakeAuth('u1'));

        auth$.next(fakeAuth('u2'));

        expect(setContext).toHaveBeenLastCalledWith({ userId: 'u2', loginAs: false });
    });

    it('takes the user id from the signed-in user, never from the Login As user', async () => {
        await init(fakeAuth('admin', 'impersonated'));

        expect(setContext).toHaveBeenLastCalledWith({ userId: 'admin', loginAs: true });
        expect(setContext).not.toHaveBeenCalledWith(
            expect.objectContaining({ userId: 'impersonated' })
        );
    });

    it('sets loginAs to false when Login As ends (spec User Story 3)', async () => {
        const auth$ = await init(fakeAuth('admin', 'impersonated'));
        expect(setContext).toHaveBeenLastCalledWith({ userId: 'admin', loginAs: true });

        auth$.next({ user: fakeUser('admin'), loginAsUser: null, isLoginAs: false });

        expect(setContext).toHaveBeenLastCalledWith({ userId: 'admin', loginAs: false });
    });

    /**
     * The startup sweep (spec User Story 6, FR-014): an undeclared `dotcms:` key is gone once the
     * app has initialized, and a later user change doesn't sweep again.
     */
    it('sweeps undeclared keys once at startup, and not again when the user changes', async () => {
        const UNDECLARED = 'dotcms:app:spec.provide.undeclared';
        const value = JSON.stringify({ v: 1, at: 1, d: 'x' });
        localStorage.setItem(UNDECLARED, value);
        sessionStorage.setItem(UNDECLARED, value);

        const auth$ = await init(fakeAuth('u1'));

        expect(localStorage.getItem(UNDECLARED)).toBeNull();
        expect(sessionStorage.getItem(UNDECLARED)).toBeNull();

        localStorage.setItem(UNDECLARED, value);
        auth$.next(fakeAuth('u2'));

        expect(localStorage.getItem(UNDECLARED)).toBe(value);
    });

    /**
     * The sweep must see core-web's entries even when nothing else has loaded the registry yet,
     * as at startup in dotcms-ui, where the palette that uses them loads lazily. This file
     * doesn't import `DOT_STORAGE`, so only the provider can have loaded it.
     */
    it("keeps DOT_STORAGE's keys at startup, even when nothing else loaded the registry", async () => {
        const PALETTE_LAYOUT = 'dotcms:u=u1:uve.palette.layout';
        const value = JSON.stringify({ v: 1, at: 1, d: 'list' });
        localStorage.setItem(PALETTE_LAYOUT, value);

        await init(fakeAuth('u1'));

        expect(localStorage.getItem(PALETTE_LAYOUT)).toBe(value);
    });

    it('treats Login As as active only when isLoginAs is true', async () => {
        const auth$ = await init(fakeAuth('admin'));

        auth$.next({ user: fakeUser('admin'), loginAsUser: null });

        expect(setContext).toHaveBeenLastCalledWith({ userId: 'admin', loginAs: false });
    });
});
