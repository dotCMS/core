<%@page import="com.dotcms.repackage.javax.portlet.WindowState"%>
<%@page import="com.liferay.portal.language.LanguageUtil"%>
<%@page import="org.quartz.CronTrigger"%>
<%@page import="java.text.SimpleDateFormat"%>
<%@page import="java.text.DateFormat"%>
<%@page import="org.quartz.Trigger"%>
<%@page import="org.quartz.JobDetail"%>
<%@page import="java.util.Set"%>
<%@page import="com.dotmarketing.quartz.ScheduledTask"%>
<%@page import="com.dotmarketing.quartz.QuartzUtils"%>
<%@page import="java.util.Date"%>
<%@page import="java.util.ArrayList"%>
<%@page import="java.util.Arrays"%>
<%@page import="java.util.List"%>
<%@page import="com.dotmarketing.business.APILocator"%>
<%@ page import="com.dotmarketing.util.UtilMethods" %>
<%@ page import="com.dotmarketing.beans.Host" %>
<%@ page import="com.dotmarketing.business.web.WebAPILocator"%>
<%@page import="com.liferay.util.Xss"%>
<%
	java.util.Hashtable params2 = new java.util.Hashtable ();
	params2.put("struts_action", new String [] {"/ext/scheduler/view_schedulers"} );
	params2.put("pageNumber",new String[] { "1" });
	
	String referrer2 = com.dotmarketing.util.PortletURLUtil.getRenderURL(request, WindowState.MAXIMIZED.toString(), params2);
	// Both delete endpoints need a CMS Administrator for the jobs listed here
	final boolean canDeleteSystemJobs = APILocator.getUserAPI().isCMSAdmin(com.liferay.portal.util.PortalUtil.getUser(request));
%>
<%@ include file="/html/common/uservalidation.jsp"%>
<script type="text/javascript">
// showDotCMSErrorMessage writes its text as HTML, so server text is escaped first
const asPlainText = (text) => new Option(String(text)).innerHTML;
// Deletes a job that cannot be loaded, one at a time, then shows the list again
let deletingSystemJob = false;
function deleteJobWithError(name, group) {
	if (deletingSystemJob || !confirm('<%= UtilMethods.escapeSingleQuotes(LanguageUtil.get(pageContext, "message.Scheduler.confirm.delete")) %>')) {
		return;
	}
	deletingSystemJob = true;
	// A job's name or group may hold characters a URL path refuses (an encoded "/" or ";"), so both
	// go by query parameter: User Jobs to the scheduler endpoint, other groups to the maintenance one
	const url = group === 'User Job'
		? '/api/v1/scheduler/jobs?' + new URLSearchParams({jobName: name})
		: '/api/v1/maintenance/_systemJobs?' + new URLSearchParams({group: group, name: name});
	fetch(url, {
		method: 'DELETE'
	}).then(async (response) => {
		if (response.ok) {
			self.location = '<%= referrer2 %>';
			return;
		}
		const body = await response.json().catch(() => ({}));
		deletingSystemJob = false;
		showDotCMSErrorMessage(asPlainText((body.errors && body.errors.length) ? body.errors[0].message
			: (body.message || response.statusText)));
	}).catch((error) => {
		deletingSystemJob = false;
		showDotCMSErrorMessage(asPlainText(error));
	});
}
</script>
<%String[] groups = QuartzUtils.getScheduler().getJobGroupNames(); %>

<%for(String myGroup : groups) {%>
	<%String[] tasks =  QuartzUtils.getScheduler().getJobNames(myGroup);%>

	<div style="padding:10px;">
		<h3><%= LanguageUtil.get(pageContext, "Group") %>: <%=myGroup %></h3>
	</div>
	<table class="listingTable">
	<tr>
	<th><%= LanguageUtil.get(pageContext, "scheduler.job.class") %></th>
	<th><%= LanguageUtil.get(pageContext, "scheduler.job.durable") %></th>
	<th><%= LanguageUtil.get(pageContext, "scheduler.job.stateful") %></th>
	<th><%= LanguageUtil.get(pageContext, "scheduler.job.sequential") %></th>
	<th><%= LanguageUtil.get(pageContext, "scheduler.job.runsAt") %></th>
	<th><%= LanguageUtil.get(pageContext, "scheduler.job.misfire") %></th>
	</tr>




	<%for(String t : tasks){%>
	<%try{ %>
		<%JobDetail d = QuartzUtils.getScheduler().getJobDetail(t, myGroup);  %>
		<% Trigger trig  =null;%>
		<%for(Trigger x :  QuartzUtils.getScheduler().getTriggersOfJob(t, myGroup) ) {trig=x;break;}%>





		<tr>
			<td>

				<%=d.getJobClass() %>
			</td>
			<td>
				<%=d.isDurable() %>
			</td>
			<td>
				<%=d.isStateful() %>
			</td>
			<td>
				<%=d.isVolatile()%>
			</td>

			<td>
				<%if(trig !=null && trig.getNextFireTime()!=null){ %>
					<%=new SimpleDateFormat("yyyy-MM-dd 'at' HH:mm:ss  z").format( trig.getNextFireTime()) %>
				<%}%>
		

			</td>
			<td>
				<%if(trig !=null){ %>
					<%if(CronTrigger.MISFIRE_INSTRUCTION_DO_NOTHING == trig.getMisfireInstruction()){ %>
						<%= LanguageUtil.get(pageContext, "scheduler.job.misfire.donothing") %>
					<%}else if(CronTrigger.MISFIRE_INSTRUCTION_FIRE_ONCE_NOW == trig.getMisfireInstruction()){ %>
						<%= LanguageUtil.get(pageContext, "scheduler.job.misfire.fireOnce") %>
					<%}%>
				<%} %>
			</td>




		</tr>
		<%}catch(Exception e){%>
		<tr><td><%=t%></td><td colspan="4" class="red"><%=LanguageUtil.get(pageContext, "an-unexpected-error-occurred")+"<br/>"+e.getMessage() %></td>
		<td colspan="2"><% if (canDeleteSystemJobs) { %><button type="button" data-job-name="<%= Xss.encodeForHTMLAttribute(t) %>" data-job-group="<%= Xss.encodeForHTMLAttribute(myGroup) %>" onclick="deleteJobWithError(this.dataset.jobName, this.dataset.jobGroup)">
			<%= UtilMethods.escapeSingleQuotes(LanguageUtil.get(pageContext, "Delete")) %>
						</button><% } %>
		</td></tr>
		<%} %>
	<%} %>


	</table>
<%}%>