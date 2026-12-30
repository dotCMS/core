import { createComponentFactory } from '@openng/spectator/vitest';

import { Component, inject, Injectable, OnDestroy } from '@angular/core';

const destroyed: string[] = [];

@Injectable({ providedIn: 'root' })
class TeardownProbeService implements OnDestroy {
    ngOnDestroy(): void {
        destroyed.push('service');
    }
}

@Component({ selector: 'dot-teardown-probe', template: '' })
class TeardownProbeComponent {
    readonly service = inject(TeardownProbeService);
}

/**
 * Guards the teardown in test-setup.ts. Without it, Spectator's component factories keep every
 * test's injector alive, so root services such as DotEventsSocket outlive their test and can hold
 * the whole run open. Order matters: the second test reads what the first one left behind.
 */
describe('test teardown', () => {
    const createComponent = createComponentFactory(TeardownProbeComponent);

    it('builds a root service through a Spectator component factory', () => {
        expect(createComponent().component.service).toBeInstanceOf(TeardownProbeService);
    });

    it("destroyed the previous test's root injector", () => {
        expect(destroyed).toContain('service');
    });
});
