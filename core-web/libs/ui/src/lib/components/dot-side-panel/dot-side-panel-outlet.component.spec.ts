import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import {
    Component,
    EnvironmentInjector,
    InjectionToken,
    Injector,
    createComponent as createAngularComponent,
    createEnvironmentInjector,
    inject,
    input,
    output,
    signal
} from '@angular/core';

import { DotMessageService } from '@dotcms/data-access';
import { GlobalStore } from '@dotcms/store';

import { DotSidePanelOutletComponent } from './dot-side-panel-outlet.component';

import {
    DotSidePanelContent,
    DotSidePanelRef,
    DotSidePanelService
} from '../../services/dot-side-panel/dot-side-panel.service';

/** A panel's content: an input, an output, its ref, and a guard on close. */
@Component({
    selector: 'dot-test-content',
    template: '<p data-testid="panel-content">{{ fileName() }}</p>'
})
class TestContentComponent implements DotSidePanelContent {
    readonly fileName = input('');
    readonly saved = output<string>();
    readonly panel = inject(DotSidePanelRef);
    readonly requestClose = vi.fn();
}

/** What stands in for a content while it loads. */
@Component({
    selector: 'dot-test-placeholder',
    template: '<p data-testid="panel-placeholder">Loading</p>'
})
class PlaceholderComponent {}

const ROUTE_SERVICE = new InjectionToken<string>('ROUTE_SERVICE');

/** Content that needs what its opener's route provides, as the Edit Content panel needs the page editor's `MessageService`. */
@Component({
    selector: 'dot-test-route-content',
    template: '<p data-testid="route-content">{{ fromRoute }}</p>'
})
class RouteContentComponent {
    readonly fromRoute = inject(ROUTE_SERVICE);
}

/** An opener the way the router creates one: with its route's injector as its environment. */
@Component({ selector: 'dot-test-opener', template: '' })
class OpenerComponent {
    readonly injector = inject(Injector);
}

describe('DotSidePanelOutletComponent', () => {
    let spectator: Spectator<DotSidePanelOutletComponent>;
    let sidePanels: DotSidePanelService;

    const createComponent = createComponentFactory({
        component: DotSidePanelOutletComponent,
        providers: [
            mockProvider(DotMessageService, { get: (key: string) => key }),
            // Opening a panel collapses the main navigation.
            mockProvider(GlobalStore, {
                isNavigationCollapsed: vi.fn().mockReturnValue(false),
                collapseNavigation: vi.fn(),
                expandNavigation: vi.fn()
            })
        ]
    });

    beforeEach(() => {
        spectator = createComponent();
        sidePanels = spectator.inject(DotSidePanelService);
    });

    // The drawers are appended to the body, so DOM queries search from the document root.
    const all = (testId: string): HTMLElement[] =>
        spectator.queryAll<HTMLElement>(byTestId(testId), { root: true });

    const open = (
        component:
            | TestContentComponentType
            | Promise<TestContentComponentType> = TestContentComponent,
        fileName = signal('header.vtl'),
        saved = vi.fn()
    ): DotSidePanelRef => {
        const ref = sidePanels.open(component, {
            heading: fileName,
            inputs: { fileName },
            outputs: { saved },
            injector: spectator.inject(Injector)
        });
        spectator.detectChanges();

        return ref;
    };

    const content = (): TestContentComponent =>
        spectator.query(TestContentComponent) as TestContentComponent;

    it('renders nothing while no panel is open', () => {
        expect(all('side-panel')).toHaveLength(0);
    });

    it("renders a drawer per open panel, with its heading and its content's inputs", () => {
        const fileName = signal('header.vtl');
        open(TestContentComponent, fileName);
        open(TestContentComponent, signal('footer.vtl'));

        expect(all('side-panel')).toHaveLength(2);
        expect(all('side-panel-title').map((title) => title.textContent?.trim())).toEqual([
            'header.vtl',
            'footer.vtl'
        ]);
        expect(all('panel-content')[0].textContent).toBe('header.vtl');

        fileName.set('renamed.vtl');
        spectator.detectChanges();

        expect(all('side-panel-title')[0].textContent?.trim()).toBe('renamed.vtl');
        expect(all('panel-content')[0].textContent).toBe('renamed.vtl');
    });

    it("gives the content its panel's ref and routes its outputs to the opener", () => {
        const saved = vi.fn();
        const ref = open(TestContentComponent, signal('header.vtl'), saved);

        content().saved.emit('done');

        expect(content().panel).toBe(ref);
        expect(saved).toHaveBeenCalledWith('done');
    });

    it('shows a spinner until lazily loaded content arrives', async () => {
        let resolve: (type: TestContentComponentType) => void = () => undefined;
        open(new Promise((done) => (resolve = done)));

        expect(all('side-panel-loading')).toHaveLength(1);
        expect(all('panel-content')).toHaveLength(0);

        resolve(TestContentComponent);
        await Promise.resolve();
        spectator.detectChanges();

        expect(all('side-panel-loading')).toHaveLength(0);
        expect(all('panel-content')).toHaveLength(1);
    });

    // A content can name what stands in for it while it loads, such as a skeleton shaped like it,
    // so the panel does not jump from a spinner to the content.
    it("shows the opener's placeholder instead of the spinner until the content arrives", async () => {
        let resolve: (type: TestContentComponentType) => void = () => undefined;
        sidePanels.open(new Promise<TestContentComponentType>((done) => (resolve = done)), {
            heading: 'header.vtl',
            placeholder: PlaceholderComponent,
            injector: spectator.inject(Injector)
        });
        spectator.detectChanges();

        expect(all('panel-placeholder')).toHaveLength(1);
        expect(all('side-panel-loading')).toHaveLength(0);

        resolve(TestContentComponent);
        await Promise.resolve();
        spectator.detectChanges();

        expect(all('panel-placeholder')).toHaveLength(0);
        expect(all('panel-content')).toHaveLength(1);
    });

    it("sends the close button to the content's guard", () => {
        open();

        spectator.click(all('side-panel-close')[0].querySelector('button') as HTMLElement);

        expect(content().requestClose).toHaveBeenCalled();
        expect(all('side-panel')).toHaveLength(1);
    });

    it('closes only the panel in front on Escape', () => {
        open();
        open(TestContentComponent, signal('footer.vtl'));
        const [behind, inFront] = spectator.queryAll(TestContentComponent);

        document.dispatchEvent(
            new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })
        );

        expect(inFront.requestClose).toHaveBeenCalledTimes(1);
        expect(behind.requestClose).not.toHaveBeenCalled();
    });

    it("resolves what the opener's route provides", () => {
        const routeInjector = createEnvironmentInjector(
            [{ provide: ROUTE_SERVICE, useValue: 'from the route' }],
            spectator.inject(EnvironmentInjector)
        );
        const opener = createAngularComponent(OpenerComponent, {
            environmentInjector: routeInjector
        });

        sidePanels.open(RouteContentComponent, {
            heading: 'header.vtl',
            injector: opener.instance.injector
        });
        spectator.detectChanges();

        expect(all('route-content')[0]?.textContent).toBe('from the route');

        opener.destroy();
        routeInjector.destroy();
    });

    it('takes the drawer away when the panel closes', () => {
        const ref = open();

        ref.close();
        spectator.detectChanges();

        expect(all('side-panel')).toHaveLength(0);
    });

    it("lays the content out as the content's ref says", () => {
        const ref = open();

        ref.contentStyleClass.set('p-0! flex');
        spectator.detectChanges();

        expect(
            spectator.query('.p-drawer-content', { root: true })?.classList.contains('flex')
        ).toBe(true);
    });
});

type TestContentComponentType = typeof TestContentComponent;
