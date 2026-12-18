package com.dotmarketing.util;

import java.util.ArrayList;
import java.util.List;

public class SchedulerJobLocator {

	/**
	 * Returns the job classes the Scheduler form offers. Every class listed here can run; an
	 * abstract class or one that no longer exists does not belong on the list.
	 *
	 * @return the fully qualified class names, in the order the form shows them
	 */
	public static List<String> getJobClassess(){

		List<String> jobsList = new ArrayList<>();
		jobsList.add("com.dotmarketing.quartz.job.BinaryCleanupJob");
		jobsList.add("com.dotmarketing.quartz.job.CascadePermissionsJob");
		jobsList.add("com.dotmarketing.quartz.job.ContentFromEmailJob");
		jobsList.add("com.dotmarketing.quartz.job.ContentImportThread");
		jobsList.add("com.dotmarketing.quartz.job.ResetPermissionsJob");
		jobsList.add("com.dotmarketing.quartz.job.UsersToDeleteThread");
		jobsList.add("com.dotcms.enterprise.linkchecker.LinkCheckerJob");
		
		return jobsList;
	}

}
