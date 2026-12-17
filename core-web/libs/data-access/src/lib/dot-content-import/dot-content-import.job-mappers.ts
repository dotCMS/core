import {
    DotImportCompletedEvent,
    DotImportJobParameters,
    DotJob,
    DotJobState
} from '@dotcms/dotcms-models';

import { isJobCompletionState } from '../dot-job-queue/dot-job-outcome';

import type { DotActiveImport } from './dot-content-import.service';

/**
 * A CSV import job as the import the Drive restores while it runs, or `null` for a preview, which
 * belongs to the import dialog.
 */
export const toActiveImport = (
    job: Pick<DotJob<DotImportJobParameters>, 'id' | 'parameters'>
): DotActiveImport | null =>
    job.parameters?.cmd === 'publish'
        ? {
              id: job.id,
              userId: job.parameters.userId,
              fileName: job.parameters.fileName ?? job.parameters.contentType
          }
        : null;

/** The counts a finished import recorded under `result.metadata.data.summary`. */
const importSummary = (job: DotJob<DotImportJobParameters>): Record<string, unknown> => {
    const data = job.result?.metadata?.['data'] as
        | { summary?: Record<string, unknown> }
        | undefined;

    return data?.summary ?? {};
};

const countOf = (value: unknown): number | undefined =>
    typeof value === 'number' ? value : undefined;

/** A finished CSV import job as the `IMPORT_CONTENTLETS_COMPLETED` event the server sends. */
export const toImportCompletedEvent = (
    job: DotJob<DotImportJobParameters>
): DotImportCompletedEvent => {
    const summary = importSummary(job);
    const fields = {
        created: countOf(summary['created']),
        updated: countOf(summary['updated']),
        failed: countOf(summary['failed']),
        message: job.result?.errorDetail?.message
    };

    return {
        jobId: job.id,
        state: job.state,
        cmd: job.parameters?.cmd ?? 'publish',
        ...Object.fromEntries(Object.entries(fields).filter(([, value]) => value !== undefined))
    };
};

/**
 * Whether a CSV import in this state is over, with its outcome to show. Unlike the other runs,
 * a plain `FAILED` import has its event sent: imports are never retried.
 */
export const settlesImport = (state: DotJobState): boolean =>
    state === 'FAILED' || isJobCompletionState(state);
