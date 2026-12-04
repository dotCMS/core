<%@ include file="/html/portlet/ext/scheduler/init.jsp" %>

<%@ page import="com.dotmarketing.portlets.scheduler.struts.SchedulerForm" %>
<%@ page import="com.dotmarketing.util.SchedulerJobLocator" %>
<%@ page import="com.dotcms.rest.api.v1.scheduler.SchedulerJobResource" %>
<%@ page import="com.dotmarketing.quartz.job.ContentImportThread" %>
<%@ page import="java.util.List" %>
<%@ page import="java.util.Iterator" %>
<%@ page import="com.dotmarketing.beans.Host" %>
<%@ page import="javax.servlet.jsp.PageContext" %>

<%
	SchedulerForm schedulerForm = null;

	if (request.getAttribute("SchedulerForm") != null) {
		schedulerForm = (SchedulerForm) request.getAttribute("SchedulerForm");
	}

	// Only offer the classes the user may save: the REST endpoint refuses the admin-only ones
	final boolean isCMSAdmin = com.dotmarketing.business.APILocator.getUserAPI().isCMSAdmin(user);
	List<String> listJobClasses = SchedulerJobLocator.getJobClassess().stream()
			.filter(c -> isCMSAdmin || !SchedulerJobResource.ADMIN_ONLY_CLASSES.contains(c))
			.collect(java.util.stream.Collectors.toList());
	// Every listed class needs a CMS Administrator, so other users can view jobs but not save them
	final boolean canSchedule = !listJobClasses.isEmpty();

%>

<%@page import="com.dotmarketing.util.UtilMethods"%>
<liferay:box top="/html/common/box_top.jsp" bottom="/html/common/box_bottom.jsp">
<liferay:param name="box_title" value='<%= UtilMethods.escapeSingleQuotes(LanguageUtil.get(pageContext, "Edit-Job")) %>' />
<style>
.aligncenter{
	margin-left: auto;
    margin-right: auto;
    width: 600px;
}
</style>
<script language="Javascript">
// showDotCMSErrorMessage writes its text as HTML, so server text is escaped first
const asPlainText = (text) => new Option(String(text)).innerHTML;




// Saves the job through the scheduler REST endpoint, then returns to the list of user jobs
function submitfm(form) {
	// One save at a time, so an earlier request cannot finish last and overwrite a later one
	if (form.dataset.saving === 'true' || !validate()) {
		return;
	}
	const valueOf = (name) => (form[name] && form[name].value) ? form[name].value : null;
	const checked = (id) => document.getElementById(id) != null && document.getElementById(id).checked;
	// Keep every named parameter, including empty values and names such as __proto__; clearing the
	// name removes a parameter
	const properties = Object.create(null);
	// A text area shows CR and CRLF as LF and control characters as spaces, so a value left as it
	// was is sent from its saved copy, which keeps those characters (and a leading U+FEFF, which the
	// default decoder would drop)
	const savedValue = (valueField) => new TextDecoder('utf-8', {ignoreBOM: true}).decode(
		Uint8Array.from(atob(valueField.dataset.savedValue || ''), (ch) => ch.charCodeAt(0)));
	for (const field of form.querySelectorAll('input[name^="propertyName"]')) {
		const valueField = form[field.name.replace('propertyName', 'propertyValue')];
		if (field.value) {
			properties[field.value] = !valueField ? ''
				: valueField.value === valueField.defaultValue ? savedValue(valueField) : valueField.value;
		}
	}
	// The end date's hidden field is filled only when the date or time changes, so a saved end
	// date left as it was would otherwise be sent as empty and dropped
	if (checked('haveEndDate')) {
		// updateDate cannot read an emptied date or time box, so say so instead of failing silently
		if (!dijit.byId('endDateDate').get('value') || !dijit.byId('endDateTime').get('value')) {
			showDotCMSErrorMessage('<%= UtilMethods.escapeSingleQuotes(LanguageUtil.get(pageContext, "message.Scheduler.invalidDate")) %>');
			return;
		}
		updateDate('endDate');
	}
	const jobName = valueOf('jobName');
	const editMode = valueOf('editMode') === 'true';
	const job = {
		jobName: jobName,
		jobDescription: valueOf('jobDescription'),
		javaClass: dijit.byId('javaClass') ? dijit.byId('javaClass').get('value') : valueOf('javaClass'),
		cronExpression: valueOf('cronExpression'),
		startDate: checked('haveStartDate') ? valueOf('startDate') : null,
		endDate: checked('haveEndDate') ? valueOf('endDate') : null,
		properties: properties
	};
	form.dataset.saving = 'true';
	// The name goes in the query string, not the path, so names with characters such as ';' stay editable
	fetch('/api/v1/scheduler/jobs' + (editMode ? '?' + new URLSearchParams({jobName}) : ''), {
		method: editMode ? 'PUT' : 'POST',
		headers: {'Content-Type': 'application/json'},
		body: JSON.stringify(job)
	}).then(async (response) => {
		if (response.ok) {
			self.location = '<portlet:renderURL windowState="<%= WindowState.MAXIMIZED.toString() %>"><portlet:param name="struts_action" value="/ext/scheduler/view_schedulers" /><portlet:param name="group" value="user_jobs" /></portlet:renderURL>';
			return;
		}
		const body = await response.json().catch(() => ({}));
		delete form.dataset.saving;
		showDotCMSErrorMessage(asPlainText((body.errors && body.errors.length) ? body.errors[0].message : response.statusText));
	}).catch((error) => {
		delete form.dataset.saving;
		showDotCMSErrorMessage(asPlainText(error));
	});
}

function cancelEdit() {
	self.location = '<portlet:renderURL><portlet:param name="struts_action" value="/ext/scheduler/view_schedulers" /></portlet:renderURL>';
}


// Deletes the job through the scheduler REST endpoint, then returns to the list of user jobs
function deleteSchedule(form) {
	// A save still in flight could recreate the job after the delete, so wait for it to finish
	if (form.dataset.saving === 'true') {
		return;
	}
	if(confirm('<%= UtilMethods.escapeSingleQuotes(LanguageUtil.get(pageContext, "message.Scheduler.confirm.delete")) %>')){
		// Blocks Save, and a second Delete, while the delete is on its way
		form.dataset.saving = 'true';
		fetch('/api/v1/scheduler/jobs?' + new URLSearchParams({jobName: form['jobName'].value}), {
			method: 'DELETE'
		}).then(async (response) => {
			if (response.ok) {
				self.location = '<portlet:renderURL windowState="<%= WindowState.MAXIMIZED.toString() %>"><portlet:param name="struts_action" value="/ext/scheduler/view_schedulers" /><portlet:param name="group" value="user_jobs" /></portlet:renderURL>';
				return;
			}
			const body = await response.json().catch(() => ({}));
			delete form.dataset.saving;
			showDotCMSErrorMessage(asPlainText((body.errors && body.errors.length) ? body.errors[0].message : response.statusText));
		}).catch((error) => {
			delete form.dataset.saving;
			showDotCMSErrorMessage(asPlainText(error));
		});
	}
}
	 function validate() {
		   return dijit.byId("cronExpression").required=true;
		 }


	 function updateDate(varName) {
			var field = $(varName);
			var dateValue ="";
			var myDate = dijit.byId(varName + "Date");
			var x = new Date();
			if(myDate != null){
				x = myDate.getValue();
			}
			var month = (x.getMonth() +1) + "";
			month = (month.length < 2) ? "0" + month : month;
			var day = (x.getDate() ) + "";
			day = (day.length < 2) ? "0" + day : day;
			year = x.getFullYear();
			dateValue= year + "-" + month + "-" + day + " ";

			if (dijit.byId(varName + 'Time') != null) {
				var time = dijit.byId(varName + 'Time').value;
				var hour = time.getHours();
				if(hour < 10) hour = "0" + hour;
				var min = time.getMinutes();
				if(min < 10) min = "0" + min;
				dateValue += hour + ":" + min;
			} else {
				dateValue += "00:00";
			}

			field.value = dateValue;
		}
</script>
<html:form action="/ext/scheduler/edit_scheduler" styleId="fm">

	<div  id="mainTabContainer"  dolayout="false" dojoType="dijit.layout.TabContainer">
		  <div id="main" class="aligncenter" dojoType="dijit.layout.ContentPane" title="<%= LanguageUtil.get(pageContext, "Main") %>">
			<input type="hidden" name="jobGroup" id="jobGroup" value="User Job">
			<% if (!canSchedule) { %>
				<div class="callOutBox2"><%= LanguageUtil.get(pageContext, "message.Scheduler.adminRequired") %></div>
			<% } %>
			<dl>
					<dt>
						<b><%= LanguageUtil.get(pageContext, "Job-Name") %>:</b>
					</dt>
					<dd>
<%
	if (((schedulerForm.getJobGroup() == null) ||
		 (schedulerForm.getJobGroup().equals("User Job"))) &&
		(!schedulerForm.isEditMode())) {
%>
						<input  dojoType="dijit.form.TextBox" name="jobName" id="jobName" value="<%= Xss.encodeForHTMLAttribute(java.util.Objects.toString(schedulerForm.getJobName(), "")) %>" style="width: 300px;" type="text" >
<%
	} else {
%>
						<%= Xss.encodeForHTML(java.util.Objects.toString(schedulerForm.getJobGroup().equals("Recurrent Campaign") ? schedulerForm.getJobDescription() : schedulerForm.getJobName(), "")) %>
						<input  dojoType="dijit.form.TextBox" name="jobName" id="jobName" value="<%= Xss.encodeForHTMLAttribute(java.util.Objects.toString(schedulerForm.getJobName(), "")) %>" type="hidden" >
						<input  dojoType="dijit.form.TextBox" name="editMode" id="editMode" value="<%= schedulerForm.isEditMode()? "true" : "false" %>" type="hidden" >
<%
	}
%>
					</dd>
					<dt>
						<b><%= LanguageUtil.get(pageContext, "Job-Description") %>:</b>
					</dt>
					<dd>
<%
	if ((schedulerForm.getJobGroup() == null) || (schedulerForm.getJobGroup().equals("User Job"))) {
%>
						<input  dojoType="dijit.form.TextBox" name="jobDescription" id="jobDescription" value="<%= UtilMethods.isSet(schedulerForm.getJobDescription()) ? schedulerForm.getJobDescription() : "" %>"  style="width: 300px;" type="text" >
<%
	} else {
%>
						<%= schedulerForm.getJobGroup().equals("Recurrent Campaign") ? schedulerForm.getJobName() : schedulerForm.getJobDescription() %>
<%
	}
%>
					</dd>
					<dt>
						<b><%= LanguageUtil.get(pageContext, "Execute") %>:</b>
					</dt>
					<dd>
						<div id="startDateDiv">

<%
	SimpleDateFormat sdf = new SimpleDateFormat(com.dotmarketing.util.WebKeys.DateFormats.DOTSCHEDULER_DATE);

	int[] monthIds = CalendarUtil.getMonthIds();
	String[] months = CalendarUtil.getMonths(locale);

	int currentYear = GregorianCalendar.getInstance().get(Calendar.YEAR);
	int previous = 100;

	if ((schedulerForm.getJobGroup() == null) || (schedulerForm.getJobGroup().equals("User Job"))) {
%>

							    	<%= LanguageUtil.get(pageContext, "From1") %>

<%
	Calendar startDateCalendar = null;
    SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd");
	Date startDate;
	try {
		startDate = sdf.parse(schedulerForm.getStartDate());
	} catch (Exception e) {
		try {
			SimpleDateFormat sdf2 = new SimpleDateFormat("yyyy-MM-dd HH:mm");
			startDate = sdf2.parse(schedulerForm.getStartDate());
		} catch (Exception ex) {
			startDate = new Date();
		}
	}

	if (schedulerForm.isHaveStartDate() ||
		!UtilMethods.isSet(schedulerForm.getJobGroup()) ||
		(UtilMethods.isSet(schedulerForm.getJobGroup()) &&
		 !schedulerForm.isHaveStartDate())) {
		startDateCalendar = GregorianCalendar.getInstance();
		startDateCalendar.setTime(startDate);
	}
	 String hour = (startDateCalendar.get(GregorianCalendar.HOUR_OF_DAY) < 10) ? "0"+startDateCalendar.get(GregorianCalendar.HOUR_OF_DAY) : ""+startDateCalendar.get(GregorianCalendar.HOUR_OF_DAY);
     String min = (startDateCalendar.get(GregorianCalendar.MINUTE) < 10) ? "0"+startDateCalendar.get(GregorianCalendar.MINUTE) : ""+startDateCalendar.get(GregorianCalendar.MINUTE);
%>
							<input type="checkbox" dojoType="dijit.form.CheckBox" value="true" <%=schedulerForm.isHaveStartDate()?"checked":""  %> id="haveStartDate" name="haveStartDate" />
							<input type="text" value="<%= df.format(startDate) %>" onChange="updateDate('startDate');" dojoType="dijit.form.DateTextBox" name="startDateDate"
                                            id="startDateDate" style="width:150px;" />
                            <input type="text" id="startDateTime" name="startDateTime" value='T<%=hour+":"+min%>:00' onChange="updateDate('startDate');"
                                            dojoType="dijit.form.TimeTextBox" style="width: 100px;" />
							<input type="hidden" name="startDate" value="" id="startDate">
							<script language="javascript">
							dojo.addOnLoad (function(){
<%
	if (!UtilMethods.isSet(schedulerForm.getJobGroup())) {
%>
								document.getElementById('haveStartDate').checked = true;
<%
	}
%>   		
								updateDate('startDate');
							});
							</script>
<%
	} else {%>

							    	<%= LanguageUtil.get(pageContext, "From1") %>

<%
	if (schedulerForm.isHaveStartDate()) {
		Calendar startDateCalendar = null;
		Date startDate;
		try {
			startDate = sdf.parse(schedulerForm.getStartDate());
		} catch (Exception e) {
			try {
				SimpleDateFormat sdf2 = new SimpleDateFormat("yyyy-MM-dd HH:mm");
				startDate = sdf2.parse(schedulerForm.getStartDate());
			} catch (Exception ex) {
				startDate = new Date();
			}
		}

		SimpleDateFormat sdf2 = new SimpleDateFormat("MMMM/dd/yyyy hh:mm:ss a");
%>
									&nbsp;&nbsp;&nbsp;<%= sdf2.format(startDate) %>
<%
	} else {
%>
									&nbsp;&nbsp;&nbsp;<%= LanguageUtil.get(pageContext, "Not-Specified") %>
<%
	}
%>
						</div>
					</dd>

<%
	}
%>
<%
	if ((schedulerForm.getJobGroup() == null) || (schedulerForm.getJobGroup().equals("User Job"))) {
%>
					<dd>
						<div id="endDateDiv">
							&nbsp;&nbsp;&nbsp;&nbsp;<%= LanguageUtil.get(pageContext, "To1") %>

<%
	Calendar endDateCalendar = null;
    SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd");
	Date endDate;
	try {
		endDate = sdf.parse(schedulerForm.getEndDate());
	} catch (Exception e) {
		try {
			SimpleDateFormat sdf2 = new SimpleDateFormat("yyyy-MM-dd HH:mm");
			endDate = sdf2.parse(schedulerForm.getEndDate());
		} catch (Exception ex) {
			endDate = new Date();
		}
	}

	if (schedulerForm.isHaveEndDate() ||
		!UtilMethods.isSet(schedulerForm.getJobGroup()) ||
		(UtilMethods.isSet(schedulerForm.getJobGroup()) &&
		 !schedulerForm.isHaveEndDate())) {
		endDateCalendar = GregorianCalendar.getInstance();
		endDateCalendar.setTime(endDate);
	}
	 String hour = (endDateCalendar.get(GregorianCalendar.HOUR_OF_DAY) < 10) ? "0"+endDateCalendar.get(GregorianCalendar.HOUR_OF_DAY) : ""+endDateCalendar.get(GregorianCalendar.HOUR_OF_DAY);
     String min = (endDateCalendar.get(GregorianCalendar.MINUTE) < 10) ? "0"+endDateCalendar.get(GregorianCalendar.MINUTE) : ""+endDateCalendar.get(GregorianCalendar.MINUTE);

%>
						 	<input type="checkbox" dojoType="dijit.form.CheckBox" value="true" <%=schedulerForm.isHaveEndDate()?"checked":""  %> id="haveEndDate" name="haveEndDate" />
							<input type="text" value="<%= df.format(endDate) %>" onChange="updateDate('endDate');" dojoType="dijit.form.DateTextBox" name="endDateDate"
                                            id="endDateDate" style="width:150px;" />
                            <input type="text" id="endDateTime" name="endDateTime" value='T<%=hour+":"+min%>:00' onChange="updateDate('endDate');"
                                            dojoType="dijit.form.TimeTextBox" style="width: 100px;" />
							<input type="hidden" name="endDate" value="" id="endDate">
		
<%
	} else {
%>
							<%= LanguageUtil.get(pageContext, "To1") %>

<%
	if (schedulerForm.isHaveEndDate()) {
	Calendar endDateCalendar = null;
		Date endDate;
		try {
			endDate = sdf.parse(schedulerForm.getEndDate());
		} catch (Exception e) {
			try {
				SimpleDateFormat sdf2 = new SimpleDateFormat("yyyy-MM-dd HH:mm");
				endDate = sdf2.parse(schedulerForm.getEndDate());
			} catch (Exception ex) {
				endDate = new Date();
			}
		}

		SimpleDateFormat sdf2 = new SimpleDateFormat("MMMM/dd/yyyy hh:mm:ss a");
%>
									&nbsp;&nbsp;&nbsp;<%= sdf2.format(endDate) %>
<%} else {%>
									&nbsp;&nbsp;&nbsp;<%= LanguageUtil.get(pageContext, "Not-Specified") %>
<%}%>

<%}%>

						</div>
					</dd>

					<dt>
						<b><%= LanguageUtil.get(pageContext, "Class-to-be-executed") %>:</b>
					</dt>
					<dd>
						<%if (!canSchedule) {%>
							<%= Xss.encodeForHTML(UtilMethods.isSet(schedulerForm.getJavaClass()) ? schedulerForm.getJavaClass() : "") %>
						<%} else if ((schedulerForm.getJobGroup() == null) || (schedulerForm.getJobGroup().equals("User Job"))) {%>
							<select id="javaClass" name="javaClass" dojoType="dijit.form.ComboBox" required="true" value="<%= UtilMethods.isSet(schedulerForm.getJavaClass()) ? schedulerForm.getJavaClass() : "" %>" style="width: 300px;">
								 <% for(String c : listJobClasses){ %>
									<option><%= c %></option>
								 <% } %>
							</select>
							<%
								// Only content imports run as the user who saved the job
								final String scheduledBy = (String) request.getAttribute("scheduledByUserName");
								final boolean isContentImport = ContentImportThread.class.getName().equals(schedulerForm.getJavaClass());
							%>
							<% if (isContentImport) { %>
								<div class="hint-text">
									<% if (UtilMethods.isSet(scheduledBy)) { %>
										<%= LanguageUtil.get(pageContext, "scheduler.job.runs-as") %>: <%= Xss.encodeForHTML(scheduledBy) %>.
									<% } %>
									<%= LanguageUtil.get(pageContext, "scheduler.job.runs-as-saving-user") %>
								</div>
							<% } else if (!UtilMethods.isSet(schedulerForm.getJavaClass())) { %>
								<div class="hint-text"><%= LanguageUtil.get(pageContext, "scheduler.job.runs-as-content-import") %></div>
							<% } %>
						<%} else {%>
							<input type="hidden" name="javaClass" value="<%= schedulerForm.getJavaClass() %>">
						<%}%>
					</dd>

			<dt>
				<span class="required"></span> <b><%= LanguageUtil.get(pageContext, "cron-expression") %>: </b> <br>
			</dt>
			<dd>
				<input name="cronExpression" id="cronExpression" type="text" dojoType='dijit.form.ValidationTextBox' style='width: 200px'" value="<%=schedulerForm.getCronExpression() %>" size="10" />
			</dd>
			<dt><span ></span> <b></b> <br></dt>
			<dd>
				<div style="width: 350px;  text-align: left;" id="cronHelpDiv" class="callOutBox2" >
					<h3><%= LanguageUtil.get(pageContext, "cron-examples") %></h3>
					<span style="font-size: 88%;">
						<p></p>
		        		<p><b><%= LanguageUtil.get(pageContext, "cron-once-an-hour") %>:</b> 0 0/60 * * * ?</p>
		       	 		<p><b><%= LanguageUtil.get(pageContext, "cron-twice-a-day") %>:</b> 0 0 10-11 ? * *</p>
			    		<p><b><%= LanguageUtil.get(pageContext, "cron-once-a-day-1am")%>:</b> 0 0 1 * * ?</p>
					</span>
				</div>
			</dd>
			</dl>
		</div>

		<div id="properties" dojoType="dijit.layout.ContentPane" title="<%= LanguageUtil.get(pageContext, "Parameters") %>">
<%
	// One row per saved parameter, padded with empty rows so a user job always offers at least six
	java.util.Map<String, String> properties = schedulerForm.getMap();
	List<java.util.Map.Entry<String, String>> parameters = new java.util.ArrayList<>();
	if (properties != null) {
		parameters.addAll(properties.entrySet());
	}
	boolean editableParameters = (schedulerForm.getJobGroup() == null) || (schedulerForm.getJobGroup().equals("User Job"));
	if (editableParameters) {
		while (parameters.size() < 6) {
			parameters.add(new java.util.AbstractMap.SimpleEntry<>("", ""));
		}
	}
	// Values are edited in a text area so line breaks survive editing; the HTML parser drops the line
	// break right after the opening tag, so a value that starts with one keeps it. The text area shows
	// CR and CRLF as LF and control characters as spaces, so each value is also kept in Base64 (UTF-8)
	// in data-saved-value, and a value the user leaves as it was is saved back from that copy unchanged
	boolean parameterShowed = false;
	for (int i = 0; i < parameters.size(); i++) {
		String key = parameters.get(i).getKey();
		String value = parameters.get(i).getValue();
		if (editableParameters) {
%>
				<b><%= LanguageUtil.get(pageContext, "Parameter-Name") %>: </b><input type="text" dojoType="dijit.form.TextBox" name="propertyName<%= i %>" id="propertyName<%= i %>" value="<%= Xss.encodeForHTMLAttribute(key) %>">&nbsp;&nbsp;
				<b><%= LanguageUtil.get(pageContext, "Parameter-Value") %>: </b><textarea rows="1" style="vertical-align: middle" name="propertyValue<%= i %>" id="propertyValue<%= i %>" data-saved-value="<%= java.util.Base64.getEncoder().encodeToString((value == null ? "" : value).getBytes(java.nio.charset.StandardCharsets.UTF_8)) %>">
<%= Xss.encodeForHTML(value) %></textarea>
				<br>
				<br>
<%
		} else if (UtilMethods.isSet(key)) {
			parameterShowed = true;
%>
				<b><%= LanguageUtil.get(pageContext, "Parameter-Name") %>: </b><%= Xss.encodeForHTML(key) %>&nbsp;&nbsp;
				<b><%= LanguageUtil.get(pageContext, "Parameter-Value") %>: </b><%= Xss.encodeForHTML(value) %>
				<br>
				<br>
<%
		}
	}
	if ((schedulerForm.getJobGroup() != null) && (schedulerForm.getJobGroup().equals("Recurrent Campaign")) && !parameterShowed) {
%>
			<%= LanguageUtil.get(pageContext, "There-are-no-Parameters-to-show") %>
<%
	}
%>
		</div>
	</div>
<%
	if ((schedulerForm.getJobGroup() == null) || (schedulerForm.getJobGroup().equals("User Job"))) {
%>
	<div class="buttonRow">
	<% if (canSchedule && (schedulerForm != null) && (UtilMethods.isSet(schedulerForm.getJobGroup()))) { %>
		<button dojoType="dijit.form.Button" onClick="deleteSchedule(document.getElementById('fm'))" iconClass="deleteIcon">
			<%= UtilMethods.escapeSingleQuotes(LanguageUtil.get(pageContext, "Delete")) %>
		</button>
	<% } %>
		<button dojoType="dijit.form.Button"  onClick="cancelEdit();return false;" iconClass="cancelIcon">
			<%= UtilMethods.escapeSingleQuotes(LanguageUtil.get(pageContext, "Cancel")) %>
		</button>
	<% if (canSchedule) { %>
		<button dojoType="dijit.form.Button" onClick="submitfm(document.getElementById('fm'))" iconClass="saveIcon">
			<%= UtilMethods.escapeSingleQuotes(LanguageUtil.get(pageContext, "Save")) %>
		</button>
	<% } %>
	</div>
<%
	}
%>
</html:form>
</liferay:box>