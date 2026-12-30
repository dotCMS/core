import { DOT_STORAGE, dotStorage } from '@dotcms/data-access';
import { DotDriveRunRecord, DotDriveRunType } from '@dotcms/dotcms-models';

/**
 * The runs this user started in this browser whose outcome has not been shown yet, by job id.
 *
 * Kept in the user's own `DOT_STORAGE` entry, so another user on the same browser never reads
 * them. During Login As the shared storage keeps writes in memory only, so a run started then is
 * never saved; the recovery also skips reading during Login As (see `withRunRecovery`).
 */
export const readDriveRuns = (): Record<string, DotDriveRunRecord> =>
    dotStorage.get(DOT_STORAGE.contentDrive.runs);

/** Remembers a run the server just accepted, so its outcome survives a reload or a lost socket. */
export const rememberDriveRun = (jobId: string, type: DotDriveRunType): void => {
    const runs = readDriveRuns();

    if (runs[jobId]?.type === type) {
        return;
    }

    dotStorage.set(DOT_STORAGE.contentDrive.runs, { ...runs, [jobId]: { type } });
};

/** Forgets runs whose outcome has been shown, or that the server no longer knows. */
export const forgetDriveRuns = (jobIds: readonly string[]): void => {
    const runs = readDriveRuns();
    const known = jobIds.filter((jobId) => Object.hasOwn(runs, jobId));

    if (!known.length) {
        return;
    }

    const remaining = { ...runs };
    known.forEach((jobId) => delete remaining[jobId]);
    dotStorage.set(DOT_STORAGE.contentDrive.runs, remaining);
};
