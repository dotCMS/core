import { HttpErrorResponse } from '@angular/common/http';

import { serverMessage } from './server-message.util';

describe('serverMessage', () => {
    it('reads the message of the error body', () => {
        const error = new HttpErrorResponse({ status: 400, error: { message: 'Name taken' } });

        expect(serverMessage(error)).toBe('Name taken');
    });

    it('reads the first of the errors when the body lists them', () => {
        const error = new HttpErrorResponse({
            status: 400,
            error: { errors: [{ message: 'Bad port' }, { message: 'Bad address' }] }
        });

        expect(serverMessage(error)).toBe('Bad port');
    });

    it('falls back to the request message when the body has none', () => {
        const error = new HttpErrorResponse({ status: 0, url: '/api/x' });

        expect(serverMessage(error)).toBe(error.message);
    });

    it('reads any other error', () => {
        expect(serverMessage(new Error('Boom'))).toBe('Boom');
        expect(serverMessage('plain')).toBe('plain');
    });
});
