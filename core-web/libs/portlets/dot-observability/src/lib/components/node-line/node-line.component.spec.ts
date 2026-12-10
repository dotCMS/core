import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { DotFormatDateService, DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotObservabilityNodeLineComponent } from './node-line.component';

import { createNode } from '../../testing/observability.mocks';

const messages = {
    'observability.node-line.node': 'Node {0}',
    'observability.node-line.updated': 'Updated',
    'observability.node-line.stale':
        'This data is out of date: the last refresh failed. Last updated'
};

describe('DotObservabilityNodeLineComponent', () => {
    let spectator: Spectator<DotObservabilityNodeLineComponent>;

    const createComponent = createComponentFactory({
        component: DotObservabilityNodeLineComponent,
        providers: [
            { provide: DotMessageService, useValue: new MockDotMessageService(messages) },
            mockProvider(DotFormatDateService, { localeOptions: { locale: { code: 'en-US' } } }),
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' })
        ]
    });

    function render(stale: boolean): void {
        spectator = createComponent({ detectChanges: false });
        spectator.setInput('node', createNode({ name: 'dotcms-node-2' }));
        spectator.setInput('updatedAt', '2026-12-09T13:58:00Z');
        spectator.setInput('stale', stale);
        spectator.detectChanges();
    }

    beforeEach(() => {
        vi.useFakeTimers();
        vi.setSystemTime(new Date('2026-12-09T14:00:00Z'));
    });

    afterEach(() => {
        vi.useRealTimers();
    });

    it('should name the node', () => {
        render(false);

        expect(spectator.query(byTestId('node-line-node'))).toHaveText('Node dotcms-node-2');
    });

    it('should say when the data was updated', () => {
        render(false);

        expect(spectator.query(byTestId('node-line-updated'))).toContainText('Updated');
        expect(spectator.query(byTestId('node-line-updated'))).toContainText('2 minutes ago');
    });

    it('should not say the data is out of date after a good refresh', () => {
        render(false);

        expect(spectator.query(byTestId('node-line-stale'))).not.toExist();
    });

    it('should say the data is out of date and how old it is after a failed refresh', () => {
        render(true);

        const stale = spectator.query(byTestId('node-line-stale'));
        expect(stale).toContainText('This data is out of date');
        expect(stale).toContainText('2 minutes ago');
    });
});
