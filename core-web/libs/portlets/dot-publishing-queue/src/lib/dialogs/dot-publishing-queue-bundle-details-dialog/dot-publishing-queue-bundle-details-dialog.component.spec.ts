import {
    byTestId,
    createComponentFactory,
    mockProvider,
    Spectator
} from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { signal } from '@angular/core';

import { DotMessageService, DotPublishingQueueService } from '@dotcms/data-access';
import {
    ComponentStatus,
    EndpointDetailView,
    PublishAuditStatus,
    PublishingJobDetailView
} from '@dotcms/dotcms-models';
import { MockDotMessageService } from '@dotcms/utils-testing';

import { DotPublishingQueueBundleDetailsDialogComponent } from './dot-publishing-queue-bundle-details-dialog.component';

import { DotPublishingQueueStore } from '../../store/dot-publishing-queue.store';

const detailFixture = (
    overrides: Partial<PublishingJobDetailView> = {}
): PublishingJobDetailView => ({
    bundleId: 'b-1',
    bundleName: 'My Bundle',
    status: PublishAuditStatus.SUCCESS,
    filterName: 'Default',
    filterKey: 'default.yml',
    assetCount: 2,
    environments: [
        {
            id: 'env-1',
            name: 'Prod',
            endpoints: [
                {
                    id: 'ep-1',
                    serverName: 'srv1',
                    address: '127.0.0.1',
                    port: '443',
                    protocol: 'https',
                    status: PublishAuditStatus.SUCCESS,
                    statusMessage: 'ok',
                    stackTrace: null
                }
            ]
        }
    ],
    timestamps: {
        bundleStart: '2026-06-08T10:00:00Z',
        bundleEnd: '2026-06-08T10:01:00Z',
        publishStart: '2026-06-08T10:01:00Z',
        publishEnd: '2026-06-08T10:02:00Z',
        createDate: '2026-06-08T10:00:00Z',
        statusUpdated: '2026-06-08T10:02:00Z'
    },
    numTries: 1,
    scheduledPublishDate: null,
    pushedBy: null,
    createdBy: null,
    direction: null,
    originHost: null,
    ...overrides
});

describe('DotPublishingQueueBundleDetailsDialogComponent', () => {
    let spectator: Spectator<DotPublishingQueueBundleDetailsDialogComponent>;

    const detail = signal<PublishingJobDetailView | null>(null);
    const detailStatus = signal<ComponentStatus>(ComponentStatus.LOADING);
    const canDownloadBundle = signal<boolean | null>(null);
    const canDownloadManifest = signal<boolean | null>(null);

    const createComponent = createComponentFactory({
        component: DotPublishingQueueBundleDetailsDialogComponent,
        providers: [
            mockProvider(DotPublishingQueueStore, {
                detail,
                detailStatus,
                canDownloadBundle,
                canDownloadManifest
            }),
            mockProvider(DotPublishingQueueService, {
                getBundleDownloadUrl: vi.fn((id: string) => `/api/bundle/_download/${id}`),
                getBundleManifestUrl: vi.fn((id: string) => `/api/bundle/${id}/manifest`)
            }),
            {
                provide: DotMessageService,
                useValue: new MockDotMessageService({
                    'publishing-queue.detail.pushed-by': 'Pushed by',
                    'publishing-queue.direction.SENT': 'Sent',
                    'publishing-queue.direction.RECEIVED': 'Received',
                    'publishing-queue.pushed-by.from': 'from {0}'
                })
            }
        ]
    });

    beforeEach(() => {
        detail.set(null);
        detailStatus.set(ComponentStatus.LOADING);
        canDownloadBundle.set(null);
        canDownloadManifest.set(null);
        spectator = createComponent();
    });

    it('shows skeletons when loading', () => {
        expect(spectator.query(byTestId('pq-detail-meta'))).toBeFalsy();
    });

    it('renders metadata + endpoints once loaded', () => {
        detail.set(detailFixture());
        detailStatus.set(ComponentStatus.LOADED);
        spectator.detectChanges();
        expect(spectator.query(byTestId('pq-detail-meta'))).toBeTruthy();
        expect(spectator.queryAll(byTestId('pq-detail-endpoint-row')).length).toBe(1);
    });

    describe('download buttons (probe-driven)', () => {
        beforeEach(() => {
            detail.set(detailFixture());
            detailStatus.set(ComponentStatus.LOADED);
        });

        it('hides both buttons while probes are in flight (null)', () => {
            canDownloadBundle.set(null);
            canDownloadManifest.set(null);
            spectator.detectChanges();
            expect(spectator.query(byTestId('pq-detail-download-btn'))).toBeFalsy();
            expect(spectator.query(byTestId('pq-detail-download-manifest-btn'))).toBeFalsy();
        });

        it('shows the bundle button only when probeBundleDownload returned true', () => {
            canDownloadBundle.set(true);
            canDownloadManifest.set(false);
            spectator.detectChanges();
            expect(spectator.query(byTestId('pq-detail-download-btn'))).toBeTruthy();
            expect(spectator.query(byTestId('pq-detail-download-manifest-btn'))).toBeFalsy();
        });

        // They are links styled as buttons, and a link is underlined unless told otherwise.
        it('shows the download links without the link underline, like the buttons beside them', () => {
            canDownloadBundle.set(true);
            canDownloadManifest.set(true);
            spectator.detectChanges();

            expect(spectator.query(byTestId('pq-detail-download-btn'))).toHaveClass(
                'no-underline!'
            );
            expect(spectator.query(byTestId('pq-detail-download-manifest-btn'))).toHaveClass(
                'no-underline!'
            );
        });

        // An icon taller than the label would make the links taller than the Close button.
        it('keeps the download icons no taller than the label, so the links match Close in height', () => {
            canDownloadBundle.set(true);
            canDownloadManifest.set(true);
            spectator.detectChanges();

            ['pq-detail-download-btn', 'pq-detail-download-manifest-btn'].forEach((testId) =>
                expect(
                    spectator.query(byTestId(testId))?.querySelector('.material-symbols-rounded')
                ).toHaveClass('leading-none!')
            );
        });

        it('shows the manifest button only when probeBundleManifest returned true', () => {
            canDownloadBundle.set(false);
            canDownloadManifest.set(true);
            spectator.detectChanges();
            expect(spectator.query(byTestId('pq-detail-download-btn'))).toBeFalsy();
            expect(spectator.query(byTestId('pq-detail-download-manifest-btn'))).toBeTruthy();
        });

        it('shows both when both probes returned true', () => {
            canDownloadBundle.set(true);
            canDownloadManifest.set(true);
            spectator.detectChanges();
            expect(spectator.query(byTestId('pq-detail-download-btn'))).toBeTruthy();
            expect(spectator.query(byTestId('pq-detail-download-manifest-btn'))).toBeTruthy();
        });

        it('hides both when both probes returned false (artifacts purged)', () => {
            canDownloadBundle.set(false);
            canDownloadManifest.set(false);
            spectator.detectChanges();
            expect(spectator.query(byTestId('pq-detail-download-btn'))).toBeFalsy();
            expect(spectator.query(byTestId('pq-detail-download-manifest-btn'))).toBeFalsy();
        });
    });

    it('shows empty-endpoints message when environments is empty', () => {
        detail.set(detailFixture({ environments: [] }));
        detailStatus.set(ComponentStatus.LOADED);
        spectator.detectChanges();
        expect(spectator.query(byTestId('pq-detail-endpoints-empty'))).toBeTruthy();
    });

    it('does NOT render the assets section (moved to View Contents dialog)', () => {
        detail.set(detailFixture());
        detailStatus.set(ComponentStatus.LOADED);
        spectator.detectChanges();
        expect(spectator.query(byTestId('pq-detail-assets-shell'))).toBeFalsy();
        expect(spectator.query(byTestId('pq-detail-assets-table'))).toBeFalsy();
    });

    it('renders multiple environments inside a single table with the env name as a column', () => {
        detail.set(
            detailFixture({
                environments: [
                    {
                        id: 'env-A',
                        name: 'Prod',
                        endpoints: [
                            {
                                id: 'ep-A1',
                                serverName: 'srv-A1',
                                address: '10.0.0.1',
                                port: '443',
                                protocol: 'https',
                                status: PublishAuditStatus.SUCCESS,
                                statusMessage: 'ok',
                                stackTrace: null
                            }
                        ]
                    },
                    {
                        id: 'env-B',
                        name: 'Staging',
                        endpoints: [
                            {
                                id: 'ep-B1',
                                serverName: 'srv-B1',
                                address: '10.0.0.2',
                                port: '443',
                                protocol: 'https',
                                status: PublishAuditStatus.FAILED_TO_PUBLISH,
                                statusMessage: 'boom',
                                stackTrace: null
                            }
                        ]
                    }
                ]
            })
        );
        detailStatus.set(ComponentStatus.LOADED);
        spectator.detectChanges();

        // One table for everything (not one-per-env), no subheader rows
        expect(spectator.queryAll(byTestId('pq-detail-endpoint-table')).length).toBe(1);
        expect(spectator.queryAll(byTestId('pq-detail-env-row')).length).toBe(0);

        // Env name appears in the row itself, once per endpoint
        const rows = spectator.queryAll(byTestId('pq-detail-endpoint-row'));
        expect(rows.length).toBe(2);
        expect(rows[0].textContent).toContain('Prod');
        expect(rows[0].textContent).toContain('srv-A1');
        expect(rows[1].textContent).toContain('Staging');
        expect(rows[1].textContent).toContain('srv-B1');
    });

    describe('endpointAddress', () => {
        function makeEndpoint(over: Partial<EndpointDetailView> = {}): EndpointDetailView {
            return {
                id: 'x',
                serverName: 's',
                address: '',
                port: '',
                protocol: '',
                status: null,
                statusMessage: null,
                stackTrace: null,
                ...over
            };
        }

        beforeEach(() => {
            detail.set(detailFixture());
            detailStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();
        });

        it('returns null when the address is empty so the cell can show "—"', () => {
            expect(spectator.component.endpointAddress(makeEndpoint())).toBeNull();
            expect(
                spectator.component.endpointAddress(
                    makeEndpoint({ protocol: 'http', port: '8080' })
                )
            ).toBeNull();
        });

        it('builds the full URL when all parts are present', () => {
            expect(
                spectator.component.endpointAddress(
                    makeEndpoint({ protocol: 'https', address: '10.0.0.1', port: '443' })
                )
            ).toBe('https://10.0.0.1:443');
        });

        it('omits the protocol prefix when blank, and the :port when blank', () => {
            expect(
                spectator.component.endpointAddress(
                    makeEndpoint({ address: '10.0.0.1', port: '443' })
                )
            ).toBe('10.0.0.1:443');
            expect(
                spectator.component.endpointAddress(
                    makeEndpoint({ protocol: 'https', address: '10.0.0.1' })
                )
            ).toBe('https://10.0.0.1');
            expect(spectator.component.endpointAddress(makeEndpoint({ address: '10.0.0.1' }))).toBe(
                '10.0.0.1'
            );
        });
    });

    describe('scheduledFor meta row', () => {
        it('renders the row only when the bundle is in SCHEDULED status', () => {
            detail.set(
                detailFixture({
                    status: PublishAuditStatus.SCHEDULED,
                    scheduledPublishDate: '2026-09-15T14:30:00Z'
                })
            );
            detailStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();

            const row = spectator.query('[data-key="scheduledFor"]');
            expect(row).toBeTruthy();
            // DatePipe 'medium' format includes year — assert the year survived
            // rather than the exact locale-formatted output, which depends on TZ.
            expect(row?.textContent).toContain('2026');
        });

        it('omits the row for non-SCHEDULED statuses even when scheduledPublishDate is set', () => {
            detail.set(
                detailFixture({
                    status: PublishAuditStatus.SUCCESS,
                    scheduledPublishDate: '2026-09-15T14:30:00Z'
                })
            );
            detailStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();

            expect(spectator.query('[data-key="scheduledFor"]')).toBeFalsy();
        });
    });

    describe('Pushed by row (FR-044)', () => {
        const pushedBy = () => spectator.query(byTestId('pq-detail-pushed-by'));

        it('shows who pushed the bundle and that it was sent', () => {
            detail.set(detailFixture({ pushedBy: 'Jane Pusher', direction: 'SENT' }));
            detailStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();

            expect(pushedBy()).toContainText('Jane Pusher');
            expect(pushedBy()).toContainText('Sent');
        });

        it('shows the server a received bundle came from', () => {
            detail.set(detailFixture({ direction: 'RECEIVED', originHost: 'sender.example.com' }));
            detailStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();

            expect(pushedBy()).toContainText('Received');
            expect(pushedBy()).toContainText('from sender.example.com');
        });

        it('falls back to the creator, and shows no direction when it is unknown', () => {
            detail.set(detailFixture({ createdBy: 'Joe Maker' }));
            detailStatus.set(ComponentStatus.LOADED);
            spectator.detectChanges();

            expect(pushedBy()).toContainText('Joe Maker');
            expect(pushedBy()).not.toContainText('Sent');
            expect(pushedBy()).not.toContainText('Received');
        });
    });

    it('shows error state', () => {
        detail.set(null);
        detailStatus.set(ComponentStatus.ERROR);
        spectator.detectChanges();
        expect(spectator.query(byTestId('pq-detail-error'))).toBeTruthy();
    });
});
