import { byTestId, createComponentFactory, Spectator } from '@openng/spectator/vitest';

import { DotMessageService } from '@dotcms/data-access';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotNetworkNodeListComponent } from './dot-network-node-list.component';

import { createDownNode, createNode } from '../../../testing/dot-network.mocks';

const MESSAGES = {
    'network.nodes': 'Nodes',
    'network.node.current': 'Current node',
    'network.node.contacted': 'Contacted {0}',
    'network.time.seconds-ago': '{0} seconds ago',
    'network.time.minutes-ago': '{0} minutes ago',
    'network.status.up': 'Up',
    'network.status.down': 'Down'
};

describe('DotNetworkNodeListComponent', () => {
    let spectator: Spectator<DotNetworkNodeListComponent>;

    const NODES = [createNode(), createDownNode()];

    const createComponent = createComponentFactory({
        component: DotNetworkNodeListComponent,
        providers: [{ provide: DotMessageService, useValue: new MockDotMessageService(MESSAGES) }],
        detectChanges: false
    });

    beforeEach(async () => {
        spectator = createComponent();
        spectator.setInput('nodes', NODES);
        spectator.setInput('currentServerId', NODES[0].serverId);
        spectator.setInput('selectedServerId', NODES[1].serverId);
        // `ngModel` hands its value to the listbox asynchronously.
        await spectator.fixture.whenStable();
        spectator.detectChanges();
    });

    it('should render one card per node with its identity and last contact', () => {
        const cards = spectator.queryAll(byTestId('network-node-card'));

        expect(cards).toHaveLength(2);
        expect(
            spectator.queryAll(byTestId('network-node-id')).map((el) => el.textContent?.trim())
        ).toEqual(['10b10fa5', 'e93aa517']);
        expect(spectator.queryAll(byTestId('network-node-name'))[0]).toHaveText(
            'dotcms-demo-56cc78659b-kgzws'
        );
        expect(spectator.queryAll(byTestId('network-node-contacted'))[0]).toHaveText(
            'Contacted 4 seconds ago'
        );
        expect(spectator.queryAll(byTestId('network-node-contacted'))[1]).toHaveText(
            'Contacted 12 minutes ago'
        );
    });

    it('should show the "Nodes" heading without a node count (FR-007 removed)', () => {
        expect(spectator.query('#network-nodes-heading')).toHaveText('Nodes');
        expect(spectator.query(byTestId('network-node-count'))).toBeNull();
    });

    it('should keep a truncated host name readable in full (FR-050)', () => {
        const names = spectator.queryAll(byTestId('network-node-name'));

        expect(names.map((el) => el.getAttribute('title'))).toEqual(NODES.map((n) => n.name));
    });

    it('should mark only the node serving the request as "Current node"', () => {
        const markers = spectator.queryAll(byTestId('network-node-current'));

        expect(markers).toHaveLength(1);
        expect(spectator.queryAll(byTestId('network-node-card'))[0]).toContainText('Current node');
    });

    it('should place the status before the "Current node" marker', () => {
        const card = spectator.queryAll(byTestId('network-node-card'))[0];
        const status = card.querySelector('[data-testid="network-node-status"]');
        const marker = card.querySelector('[data-testid="network-node-current"]');

        expect(status && marker && status.compareDocumentPosition(marker)).toBe(
            Node.DOCUMENT_POSITION_FOLLOWING
        );
    });

    it('should show each node status', () => {
        const statuses = spectator.queryAll(byTestId('network-node-status'));

        expect(statuses[0]).toHaveText('Up');
        expect(statuses[1]).toHaveText('Down');
    });

    it('should announce the list as a single-selection list named "Nodes" (FR-051)', () => {
        const list = spectator.query('[role="listbox"]');

        expect(list).toHaveAttribute('aria-label', 'Nodes');
        expect(list?.getAttribute('aria-multiselectable')).not.toBe('true');
    });

    it('should outline only the selected card', () => {
        const options = spectator.queryAll('[role="option"]');

        expect(options[0]).not.toHaveClass('border-primary!');
        expect(options[1]).toHaveClass('border-primary!');
    });

    it('should mark the selected option', () => {
        const options = spectator.queryAll('[role="option"]');

        expect(options).toHaveLength(2);
        expect(options[0].getAttribute('aria-selected')).toBe('false');
        expect(options[1].getAttribute('aria-selected')).toBe('true');
    });

    it('should emit the server id when an option is clicked', () => {
        let selected: string | undefined;
        spectator.output('selectNode').subscribe((id) => (selected = id as string));

        spectator.click(spectator.queryAll('[role="option"]')[0]);

        expect(selected).toBe(NODES[0].serverId);
    });

    it('should keep the selection when the selected option is clicked again (FR-014)', () => {
        let emitted = false;
        spectator.output('selectNode').subscribe(() => (emitted = true));

        spectator.click(spectator.queryAll('[role="option"]')[1]);
        spectator.detectChanges();

        expect(emitted).toBe(false);
        // The listbox clears its own value on that click; the entry must still look and
        // announce as selected, since the detail pane keeps showing that node.
        expect(spectator.queryAll('[role="option"]')[1]).toHaveAttribute('aria-selected', 'true');
        expect(spectator.queryAll('[role="option"]')[1]).toHaveClass('border-primary!');
    });

    it.each([
        ['null', null],
        ['blank', '']
    ])('should show a placeholder when a node name is %s (FR-052)', (_label, name) => {
        spectator.setInput('nodes', [createNode({ name })]);

        const el = spectator.query(byTestId('network-node-name'));
        expect(el).toHaveText('—');
        expect(el).toHaveAttribute('title', '—');
    });

    it.each([
        ['null', null],
        ['missing', undefined]
    ])(
        'should show a placeholder, not a wrong time, when the last contact is %s (FR-052)',
        (_label, value) => {
            // The backend contract (#38032) never sends this; the guard keeps a regression from
            // showing "0 seconds ago" or "NaN days ago".
            spectator.setInput('nodes', [
                createNode({ lastContactSeconds: value as unknown as number })
            ]);

            expect(spectator.query(byTestId('network-node-contacted'))).toHaveText('Contacted —');
        }
    );
});
