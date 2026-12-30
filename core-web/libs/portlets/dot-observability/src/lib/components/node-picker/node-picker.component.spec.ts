import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';

import { Select } from 'primeng/select';

import { DotMessageService } from '@dotcms/data-access';
import { LoginService } from '@dotcms/dotcms-js';

import { DotObservabilityNodePickerComponent } from './node-picker.component';

import { ObservabilityStore } from '../../store/observability.store';
import { createObservabilityMessageService } from '../../testing/observability-messages.mock';
import {
    createObservabilityStoreMock,
    ObservabilityStoreMock
} from '../../testing/observability-store.mock';

const NODES = [
    { serverId: 'a', name: 'node-1', self: true },
    { serverId: 'b', name: 'node-2', self: false }
];

/** Choosing which node's health and metrics to see, defaulting to this node (User Story 7). */
describe('DotObservabilityNodePickerComponent', () => {
    let spectator: Spectator<DotObservabilityNodePickerComponent>;
    let store: ObservabilityStoreMock;

    const createComponent = createComponentFactory({
        component: DotObservabilityNodePickerComponent,
        detectChanges: false,
        providers: [
            mockProvider(LoginService, { currentUserLanguageId: 'en_US' }),
            { provide: DotMessageService, useFactory: createObservabilityMessageService }
        ]
    });

    beforeEach(() => {
        store = createObservabilityStoreMock();
        spectator = createComponent({
            providers: [{ provide: ObservabilityStore, useValue: store }]
        });
    });

    it('should not show a choice on a single node', () => {
        store.nodes.set([NODES[0]]);
        spectator.detectChanges();

        expect(spectator.query(byTestId('node-picker'))).toBeNull();
    });

    it('should offer every running node, this node chosen and labelled', async () => {
        store.nodes.set(NODES);
        spectator.detectChanges();
        // ngModel writes the value to the select asynchronously.
        await spectator.fixture.whenStable();

        const select = spectator.query(Select);
        expect(select?.inputId).toBe('observability-node-picker');
        expect(spectator.query('label[for="observability-node-picker"]')).not.toBeNull();
        expect(select?.options?.map((option) => option.label)).toEqual([
            'node-1 (this node)',
            'node-2'
        ]);
        expect(select?.modelValue()).toBe('a');
    });

    it('should choose another node, and this node as no choice', () => {
        store.nodes.set(NODES);
        spectator.detectChanges();

        spectator.triggerEventHandler(Select, 'onChange', { value: 'b' });
        spectator.triggerEventHandler(Select, 'onChange', { value: 'a' });

        expect(store.selectNode).toHaveBeenNthCalledWith(1, 'b');
        expect(store.selectNode).toHaveBeenNthCalledWith(2, null);
    });

    it('should keep showing a chosen node that left the running list', async () => {
        store.nodes.set(NODES);
        store.selectedNode.set('b');
        spectator.detectChanges();
        store.nodes.set([NODES[0]]);
        spectator.detectChanges();
        await spectator.fixture.whenStable();

        expect(spectator.query(byTestId('node-picker'))).not.toBeNull();
        expect(spectator.query(Select)?.modelValue()).toBe('b');
    });
});
