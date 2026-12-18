import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { of, throwError } from 'rxjs';
import { vi } from 'vitest';

import { HttpErrorResponse } from '@angular/common/http';

import { AutoComplete } from 'primeng/autocomplete';

import {
    DotHttpErrorManagerService,
    DotMessageService,
    DotPublishingEnvironmentsService
} from '@dotcms/data-access';
import { DotWhoCanSend } from '@dotcms/dotcms-models';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotEnvironmentFormComponent } from './dot-environment-form.component';

const ADMIN: DotWhoCanSend = { id: 'role-admin', name: 'CMS Admin', type: 'ROLE' };

describe('DotEnvironmentFormComponent', () => {
    let spectator: Spectator<DotEnvironmentFormComponent>;
    const searchWhoCanSend = vi.fn();
    const handle = vi.fn();

    const createComponent = createComponentFactory({
        component: DotEnvironmentFormComponent,
        providers: [
            { provide: DotMessageService, useValue: new MockDotMessageService({}) },
            mockProvider(DotPublishingEnvironmentsService, { searchWhoCanSend }),
            mockProvider(DotHttpErrorManagerService, { handle })
        ]
    });

    beforeEach(() => {
        searchWhoCanSend.mockReset();
        handle.mockReset();
        spectator = createComponent();
    });

    /** Types a search in the Who can send field. */
    function searchFor(query: string): void {
        spectator.triggerEventHandler(AutoComplete, 'completeMethod', {
            originalEvent: new Event('input'),
            query
        });
        spectator.detectChanges();
    }

    it('offers the users and roles the search finds', () => {
        searchWhoCanSend.mockReturnValue(of([ADMIN]));

        searchFor('adm');

        expect(searchWhoCanSend).toHaveBeenCalledWith('adm');
        expect(spectator.query(AutoComplete)?.suggestions).toEqual([ADMIN]);
    });

    it('reports a failed search and offers nothing, instead of looking like no match', () => {
        const error = new HttpErrorResponse({ status: 500 });
        searchWhoCanSend.mockReturnValueOnce(of([ADMIN])).mockReturnValue(throwError(() => error));
        searchFor('adm');

        searchFor('admi');

        expect(handle).toHaveBeenCalledWith(error);
        expect(spectator.query(AutoComplete)?.suggestions).toEqual([]);
        expect(spectator.query(byTestId('pe-env-form'))).toBeTruthy();
    });
});
