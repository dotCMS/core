import { createHttpFactory, HttpMethod, SpectatorHttp } from '@openng/spectator/vitest';

import { DotAiInferenceModel } from '@dotcms/dotcms-models';

import { DotAiInferenceService } from './dot-ai-inference.service';
import { AI_INFERENCE_ENDPOINT } from './dot-ai.constants';

describe('DotAiInferenceService', () => {
    let spectator: SpectatorHttp<DotAiInferenceService>;

    const createHttp = createHttpFactory(DotAiInferenceService);

    const MODELS_URL = `${AI_INFERENCE_ENDPOINT}/models`;

    beforeEach(() => {
        spectator = createHttp();
    });

    it('should read the OpenAI-compatible family on the page origin', () => {
        expect(AI_INFERENCE_ENDPOINT).toBe('/api/inference/v1');
    });

    describe('getModels', () => {
        it('should GET the models and unwrap the OpenAI list envelope', () => {
            const data: DotAiInferenceModel[] = [
                { id: 'gpt-4o', type: 'chat' },
                { id: 'text-embedding-3-small', type: 'embedding' }
            ];
            let result: DotAiInferenceModel[] | undefined;

            spectator.service.getModels().subscribe((models) => (result = models));
            spectator.expectOne(MODELS_URL, HttpMethod.GET).flush({ object: 'list', data });

            expect(result).toEqual(data);
        });

        it('should answer an empty list when the response has no data', () => {
            let result: DotAiInferenceModel[] | undefined;

            spectator.service.getModels().subscribe((models) => (result = models));
            spectator.expectOne(MODELS_URL, HttpMethod.GET).flush({ object: 'list' });

            expect(result).toEqual([]);
        });

        it('should pass a failed request on to the caller', () => {
            let status: number | undefined;

            spectator.service.getModels().subscribe({
                error: (error: { status: number }) => (status = error.status)
            });
            spectator
                .expectOne(MODELS_URL, HttpMethod.GET)
                .flush(
                    { error: { message: 'Authentication required' } },
                    { status: 401, statusText: 'Unauthorized' }
                );

            expect(status).toBe(401);
        });
    });
});
