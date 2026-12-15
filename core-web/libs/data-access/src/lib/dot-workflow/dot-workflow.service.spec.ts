import { createHttpFactory, HttpMethod, SpectatorHttp } from '@openng/spectator/vitest';

import { CONTENT_TYPE_WORKFLOW_SCHEMES_ERROR_CODE } from '@dotcms/dotcms-models';
import { mockWorkflows } from '@dotcms/utils-testing';

import { DotWorkflowSchemesPartialError, DotWorkflowService } from './dot-workflow.service';
import { DotCMSWorkflowMock, mockWorkflowstatus } from './utils/mocks';

describe('DotWorkflowService', () => {
    let spectator: SpectatorHttp<DotWorkflowService>;
    const createHttp = createHttpFactory(DotWorkflowService);

    beforeEach(() => (spectator = createHttp()));

    it('should get workflows', () => {
        spectator.service.get().subscribe((res) => {
            expect(res).toEqual(DotCMSWorkflowMock);
        });

        spectator.expectOne('/api/v1/workflow/schemes', HttpMethod.GET).flush({
            entity: DotCMSWorkflowMock
        });
    });

    it('should get default workflow', () => {
        const defaultSystemWorkflow = mockWorkflows.filter((workflow) => workflow.system);

        spectator.service.getSystem().subscribe((res) => {
            expect(res).toEqual(defaultSystemWorkflow[0]);
        });

        spectator.expectOne('/api/v1/workflow/schemes', HttpMethod.GET);
    });

    it('should get workflow status by inode', () => {
        spectator.service
            .getWorkflowStatus('499b58f8-26cd-4931-9dca-677fd6040b31')
            .subscribe((res) => {
                expect(res).toEqual(mockWorkflowstatus);
            });

        spectator
            .expectOne(
                '/api/v1/workflow/status/499b58f8-26cd-4931-9dca-677fd6040b31',
                HttpMethod.GET
            )
            .flush({
                entity: mockWorkflowstatus
            });
    });

    describe('getSchemesByContentTypes', () => {
        const SCHEMES_URL = '/api/v1/workflow/contenttypes/schemes';
        const scheme = { ...DotCMSWorkflowMock[0], id: 'scheme-1' };
        // A 200 answer for two types where the server could not read the second one's schemes.
        const partialAnswer = {
            entity: [{ contentTypeId: 'blog-id', contentTypeVariable: 'Blog', schemes: [scheme] }],
            errors: [
                {
                    errorCode: CONTENT_TYPE_WORKFLOW_SCHEMES_ERROR_CODE.SCHEMES_FETCH_FAILED,
                    message: 'Failed to retrieve schemes for content type',
                    fieldName: 'news-id'
                }
            ]
        };

        const answer = (body: object) =>
            spectator.controller.expectOne((request) => request.url === SCHEMES_URL).flush(body);

        it('should return the schemes it could read when some could not be', () => {
            const next = vi.fn();

            spectator.service.getSchemesByContentTypes(['Blog', 'News']).subscribe(next);
            answer(partialAnswer);

            expect(next).toHaveBeenCalledWith([scheme]);
        });

        it('should error, when asked, if the schemes of some content types could not be read', () => {
            const next = vi.fn();
            const error = vi.fn();

            spectator.service
                .getSchemesByContentTypes(['Blog', 'News'], { failOnPartial: true })
                .subscribe({ next, error });
            answer(partialAnswer);

            expect(next).not.toHaveBeenCalled();
            expect(error).toHaveBeenCalledWith(expect.any(DotWorkflowSchemesPartialError));
            expect(error).toHaveBeenCalledWith(
                expect.objectContaining({ contentTypeIds: ['news-id'] })
            );
        });

        it('should not error, when asked, for a content type that does not exist', () => {
            const next = vi.fn();

            spectator.service
                .getSchemesByContentTypes(['Blog', 'Gone'], { failOnPartial: true })
                .subscribe(next);
            answer({
                ...partialAnswer,
                errors: [
                    {
                        errorCode: CONTENT_TYPE_WORKFLOW_SCHEMES_ERROR_CODE.CONTENT_TYPE_NOT_FOUND,
                        message: 'Content type not found',
                        fieldName: 'Gone'
                    }
                ]
            });

            expect(next).toHaveBeenCalledWith([scheme]);
        });
    });
});
