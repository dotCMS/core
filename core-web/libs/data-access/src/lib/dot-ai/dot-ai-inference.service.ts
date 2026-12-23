import { Observable } from 'rxjs';

import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';

import { map } from 'rxjs/operators';

import { DotAiInferenceModel } from '@dotcms/dotcms-models';

import { AI_INFERENCE_ENDPOINT } from './dot-ai.constants';

/** The OpenAI list envelope `GET /models` answers with. */
interface InferenceModelList {
    object?: string;
    data?: DotAiInferenceModel[];
}

/**
 * The OpenAI-compatible inference family at `/api/inference/v1`, which reads the site's dotAI
 * App. Chat itself is not called from here: the browser agent streams it through the AI SDK's
 * own provider, which needs a `fetch`, not an `HttpClient`.
 */
@Injectable({ providedIn: 'root' })
export class DotAiInferenceService {
    readonly #http = inject(HttpClient);

    /**
     * Every model the site's dotAI App configures, of every type. A failed request is passed
     * on: the caller decides what an unconfigured or unreachable site looks like.
     */
    getModels(): Observable<DotAiInferenceModel[]> {
        return this.#http
            .get<InferenceModelList>(`${AI_INFERENCE_ENDPOINT}/models`)
            .pipe(map(({ data }) => data ?? []));
    }
}
