package com.dotmarketing.quartz;

import org.quartz.JobPersistenceException;

/**
 * Thrown when a save that may only update a job finds no job of that name and group, for example
 * because it was deleted after the caller checked for it. Nothing is saved.
 */
public class JobNotFoundException extends JobPersistenceException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception for the job that was not found.
     *
     * @param jobName  the job's name
     * @param jobGroup the job's group
     */
    public JobNotFoundException(final String jobName, final String jobGroup) {
        super("No job " + jobGroup + "." + jobName + " to update");
    }
}
