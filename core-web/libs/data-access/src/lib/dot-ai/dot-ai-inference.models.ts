import { DotAiInferenceModel } from '@dotcms/dotcms-models';

/** The OpenAI list envelope `GET /api/inference/v1/models` answers with. */
export interface InferenceModelList {
    object?: string;
    data?: DotAiInferenceModel[];
}
