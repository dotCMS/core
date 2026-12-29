import { createHttpFactory, HttpMethod, SpectatorHttp } from '@openng/spectator/vitest';
import { vi } from 'vitest';

import { HttpHeaders } from '@angular/common/http';

import {
    DotActionBulkRequestOptions,
    DotActionBulkResult,
    DotFireDefaultActionResult
} from '@dotcms/dotcms-models';
import { dotcmsContentletMock } from '@dotcms/utils-testing';

import { DotWorkflowActionsFireService } from './dot-workflow-actions-fire.service';

const mockBulkOptions: DotActionBulkRequestOptions = {
    workflowActionId: '1',
    contentletIds: ['1'],
    additionalParams: {
        assignComment: {
            comment: 'comment',
            assign: '12345'
        },
        pushPublish: {
            whereToSend: 'w',
            iWantTo: 'i',
            expireDate: 'e',
            expireTime: 'e',
            publishDate: 'p',
            publishTime: 'pp',
            filterKey: 'f',
            timezoneId: 'America/Costa_Rica'
        },
        additionalParamsMap: { _path_to_move: '' }
    }
};

describe('DotWorkflowActionsFireService', () => {
    let spectator: SpectatorHttp<DotWorkflowActionsFireService>;
    const createHttp = createHttpFactory(DotWorkflowActionsFireService);
    const defaultHeaders = new HttpHeaders()
        .set('Accept', '*/*')
        .set('Content-Type', 'application/json');

    beforeEach(() => (spectator = createHttp()));

    it('should fire a system action over one contentlet', () => {
        const data = { contentlet: { contentType: 'Host', hostName: 'demo.dotcms.com' } };
        const next = vi.fn();

        spectator.service
            .fireSystemAction({ actionId: 'PUBLISH', inode: 'inode-1', data })
            .subscribe(next);

        const req = spectator.expectOne(
            '/api/v1/workflow/actions/default/fire/PUBLISH?indexPolicy=WAIT_FOR&inode=inode-1',
            HttpMethod.PUT
        );
        expect(req.request.body).toEqual(data);

        req.flush({ entity: dotcmsContentletMock });
        expect(next).toHaveBeenCalledWith(dotcmsContentletMock);
    });

    it('should SAVE and return a new contentlet', () =>
        new Promise<void>((done) => {
            const mockResult = {
                name: 'test'
            };

            const requestBody = {
                contentlet: {
                    contentType: 'persona',
                    name: 'Test'
                }
            };

            spectator.service.newContentlet('persona', { name: 'Test' }).subscribe((res) => {
                expect(res).toEqual([mockResult]);
                done();
            });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/default/fire/NEW',
                HttpMethod.PUT
            );

            expect(req.request.body).toEqual(requestBody);
            expect(req.request.headers).toEqual(defaultHeaders);

            req.flush({
                entity: [mockResult]
            });
        }));

    it('should SAVE and return a new contentlet with FormData', () =>
        new Promise<void>((done) => {
            const mockResult = {
                name: 'test'
            };

            const file = new File(['hello'], 'hello.txt', { type: 'text/plain' });

            const requestBody = {
                contentlet: {
                    contentType: 'dotAsset',
                    file: file.name
                }
            };

            const formData = new FormData();
            formData.append('file', file);

            spectator.service
                .newContentlet('dotAsset', { file: file.name }, formData)
                .subscribe((res) => {
                    expect(res).toEqual([mockResult]);
                    done();
                });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/default/fire/NEW',
                HttpMethod.PUT
            );

            expect(req.request.body.get('json')).toEqual(JSON.stringify(requestBody));

            req.flush({
                entity: [mockResult]
            });
        }));

    it('should fire NEW with a baseType (no contentType) in the body', () =>
        new Promise<void>((done) => {
            const mockResult = { name: 'test' };

            const requestBody = {
                contentlet: {
                    baseType: 'FILEASSET',
                    name: 'Test'
                }
            };

            spectator.service
                .newContentletByBaseType('FILEASSET', { name: 'Test' })
                .subscribe((res) => {
                    expect(res).toEqual([mockResult]);
                    done();
                });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/default/fire/NEW',
                HttpMethod.PUT
            );

            expect(req.request.body).toEqual(requestBody);
            expect(req.request.body.contentlet.contentType).toBeUndefined();
            expect(req.request.headers).toEqual(defaultHeaders);

            req.flush({ entity: [mockResult] });
        }));

    it('should fire NEW with a baseType and FormData', () =>
        new Promise<void>((done) => {
            const mockResult = { name: 'test' };
            const file = new File(['hello'], 'hello.txt', { type: 'text/plain' });

            const requestBody = {
                contentlet: {
                    baseType: 'FILEASSET',
                    file: file.name
                }
            };

            const formData = new FormData();
            formData.append('file', file);

            spectator.service
                .newContentletByBaseType('FILEASSET', { file: file.name }, formData)
                .subscribe((res) => {
                    expect(res).toEqual([mockResult]);
                    done();
                });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/default/fire/NEW',
                HttpMethod.PUT
            );

            expect(req.request.body.get('json')).toEqual(JSON.stringify(requestBody));

            req.flush({ entity: [mockResult] });
        }));

    it('should EDIT and return the updated contentlet', () =>
        new Promise<void>((done) => {
            const mockResult = {
                inode: '123'
            };

            spectator.service
                .saveContentlet({ inode: '123', title: 'hello world' })
                .subscribe((res) => {
                    expect(res).toEqual([mockResult]);
                    done();
                });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/default/fire/EDIT?inode=123',
                HttpMethod.PUT
            );
            req.flush({
                entity: [mockResult]
            });
        }));

    it('should DESTROY and return the deleted contentlet', () =>
        new Promise<void>((done) => {
            const mockResult = {
                inode: '123'
            };

            spectator.service.deleteContentlet({ inode: '123' }).subscribe((res) => {
                expect(res).toEqual([mockResult]);
                done();
            });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/default/fire/DESTROY?inode=123',
                HttpMethod.PUT
            );

            req.flush({
                entity: [mockResult]
            });
        }));

    it('should PUBLISH and return a new contentlet', () =>
        new Promise<void>((done) => {
            const mockResult = {
                name: 'test'
            };

            const requestBody = {
                contentlet: {
                    contentType: 'persona',
                    name: 'test'
                }
            };

            spectator.service.publishContentlet('persona', { name: 'test' }).subscribe((res) => {
                expect(res).toEqual([mockResult]);
                done();
            });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/default/fire/PUBLISH',
                HttpMethod.PUT
            );

            expect(req.request.body).toEqual(requestBody);
            expect(req.request.headers).toEqual(defaultHeaders);

            req.flush({
                entity: [mockResult]
            });
        }));

    it('should PUBLISH, wait for index and return a new contentlet', () =>
        new Promise<void>((done) => {
            const mockResult = {
                name: 'test'
            };
            const requestBody = {
                contentlet: {
                    contentType: 'persona',
                    name: 'test'
                }
            };

            spectator.service
                .publishContentletAndWaitForIndex('persona', { name: 'test' })
                .subscribe((res) => {
                    expect(res).toEqual([mockResult]);
                    done();
                });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/default/fire/PUBLISH?indexPolicy=WAIT_FOR',
                HttpMethod.PUT
            );

            expect(req.request.body).toEqual(requestBody);
            expect(req.request.headers).toEqual(defaultHeaders);

            req.flush({
                entity: [mockResult]
            });
        }));

    it('should PUBLISH and Wait For Index with Individual Permissions', () =>
        new Promise<void>((done) => {
            const mockResult = {
                name: 'test'
            };

            const requestBody = {
                contentlet: {
                    contentType: 'persona',
                    name: 'test'
                },
                individualPermissions: { READ: ['123'], WRITE: ['456'] }
            };

            spectator.service
                .publishContentletAndWaitForIndex(
                    'persona',
                    { name: 'test' },
                    { READ: ['123'], WRITE: ['456'] }
                )
                .subscribe((res) => {
                    expect(res).toEqual([mockResult]);
                    done();
                });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/default/fire/PUBLISH?indexPolicy=WAIT_FOR',
                HttpMethod.PUT
            );

            expect(req.request.body).toEqual(requestBody);
            expect(req.request.headers).toEqual(defaultHeaders);

            req.flush({
                entity: [mockResult]
            });
        }));

    it('should create and return a new Content', () =>
        new Promise<void>((done) => {
            spectator.service
                .fireTo({
                    inode: '123',
                    actionId: 'new',
                    data: { id: '123' }
                })
                .subscribe((res) => {
                    expect(res).toEqual(dotcmsContentletMock);
                    done();
                });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/new/fire?indexPolicy=WAIT_FOR&inode=123',
                HttpMethod.PUT
            );

            req.flush({
                entity: dotcmsContentletMock
            });
        }));

    it('should fire bulk request', () =>
        new Promise<void>((done) => {
            const mockResult: DotActionBulkResult = {
                skippedCount: 1,
                successCount: 2,
                fails: []
            };

            spectator.service.bulkFire(mockBulkOptions).subscribe((res) => {
                expect(res).toEqual(mockResult);
                done();
            });

            const req = spectator.expectOne(
                '/api/v1/workflow/contentlet/actions/bulk/fire',
                HttpMethod.PUT
            );
            req.flush({
                entity: mockResult
            });
        }));

    it('should fire a default system action over multiple inodes and return its summary', () =>
        new Promise<void>((done) => {
            // The endpoint streams one entry per contentlet plus a summary. The summary is the only
            // honest source of success/fail counts: individual items can fail while the request is 200.
            const mockResult: DotFireDefaultActionResult = {
                results: [],
                summary: { affected: 2, successCount: 1, failCount: 1, time: 12 }
            };

            spectator.service
                .fireDefaultAction({ action: 'UNLOCK', inodes: ['1', '2'] })
                .subscribe((res) => {
                    expect(res).toEqual(mockResult);
                    done();
                });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/default/fire/UNLOCK?indexPolicy=WAIT_FOR',
                HttpMethod.POST
            );

            expect(req.request.body).toEqual({ contentlet: [{ inode: '1' }, { inode: '2' }] });

            req.flush({ entity: mockResult });
        }));

    /**
     * The experiment variant to save in (#38303, FR-022). Sent as the `variantName` query param, the
     * way the default-action endpoint already takes it, so the server can keep or fork the
     * contentlet's variant.
     */
    it('should send the variant to save in as a query param when fireTo is given one', () =>
        new Promise<void>((done) => {
            spectator.service
                .fireTo({
                    inode: '123',
                    actionId: 'save',
                    data: { contentlet: { title: 'x' } },
                    variantName: 'variant-a'
                })
                .subscribe((res) => {
                    expect(res).toEqual(dotcmsContentletMock);
                    done();
                });

            const req = spectator.expectOne(
                '/api/v1/workflow/actions/save/fire?indexPolicy=WAIT_FOR&inode=123&variantName=variant-a',
                HttpMethod.PUT
            );

            // The variant travels on the URL, never inside the contentlet body.
            expect(req.request.body).toEqual({ contentlet: { title: 'x' } });

            req.flush({ entity: dotcmsContentletMock });
        }));

    afterEach(() => {
        spectator.controller.verify();
    });
});
