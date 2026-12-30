<%String contents =UtilMethods.htmlifyString(FileUtils.readFileToString(contentlet.getBinary(field.getVelocityVarName()))); %>


<style type="text/css">
    #editor {
        position: relative;
	  	width: 95%;
        height: 95%;
        border:1px solid #C0C0C0;
    }
    .ace_scrollbar {
    	overflow: auto;
	}
	.dijitDialogPaneContent {
	    height: 100% !important;
	}
    .editor-options {
        margin-top: 5px;
    }
</style>

<%String textEditorVar = field.getVelocityVarName();%>
<script language="JavaScript">
	// One editor per binary field: its state and functions are named after the field, so that two
	// editable binary fields on the same content never share an editor, an upload or a file name.
	var aceEditor<%=textEditorVar%>;
	var changed<%=textEditorVar%> = false;
	// The field's value when the text was first edited: a file picked or removed in the uploader
	// afterwards changes it, and then that choice is kept over the edited text.
	var editedValue<%=textEditorVar%> = null;

	function aceAreaParser<%=textEditorVar%>(parser){
		aceEditor<%=textEditorVar%> = ace.edit("<%=textEditorVar%>_ACE");
		aceEditor<%=textEditorVar%>.setTheme("ace/theme/textmate");
		aceEditor<%=textEditorVar%>.getSession().setMode("ace/mode/"+parser);
		aceEditor<%=textEditorVar%>.clearSelection();
		aceEditor<%=textEditorVar%>.on("change", function(){
			if (!changed<%=textEditorVar%>) {
				editedValue<%=textEditorVar%> = dijit.byId('<%=textEditorVar%>').fileNameField.value;
			}
			changed<%=textEditorVar%> = true;
		});
	}

	function handleWrapMode<%=textEditorVar%>(e) {
		aceEditor<%=textEditorVar%>.getSession().setUseWrapMode(e);
	}

	function loadAce<%=textEditorVar%>(fileName) {
		var parser = "text";
		switch(fileName) {
			case 'css':
				parser="css";
				break;
			case 'vtl':
				parser="velocity";
				break;
			case 'html':
				parser="text";
				break;
			case 'htm':
				parser="html";
				break;
			case 'js':
				parser = "jsp";
				break;
			case 'xml':
				parser = "xml";
				break;
			case 'sql':
				parser = "sql";
				break;
			case 'php':
				parser = "php";
				break;
		}
		aceAreaParser<%=textEditorVar%>(parser);
	}

	// Runs when the content is saved: an edited text is uploaded as a new file with the stored
	// file's name, and the field takes the id the upload returns, as when a file is picked in the
	// uploader above. Uploading at save time keeps the id fresh however long the editor stayed
	// open. Returns false when the upload did not give a file, so the save stops instead of storing
	// the content without the edit; the user is told why, except on an autosave.
	function saveText<%=textEditorVar%>(isAutoSave){
		if(!changed<%=textEditorVar%>) {
			return true;
		}
		var uploader = dijit.byId('<%=textEditorVar%>');
		if (uploader.fileNameField.value !== editedValue<%=textEditorVar%>) {
			return true;
		}
		var fileName = '<%=StringEscapeUtils.escapeJavaScript(contentlet.getBinary(textEditorVar).getName())%>';
		var formData = new FormData();
		formData.append("files", new File([aceEditor<%=textEditorVar%>.getValue()], fileName, {type: "text/plain"}));

		var message = "Error! Upload failed";
		var xhr = new XMLHttpRequest();
		var answer = null;
		try {
			// A synchronous send throws when the server can not be reached
			xhr.open("POST", "/api/v1/temp?maxFileLength=" + uploader.maxFileLength, false);
			xhr.send(formData);
			answer = JSON.parse(xhr.responseText);
		} catch (e) {
			console.error("Unexpected upload response", xhr.status);
		}
		var uploaded = answer && answer.tempFiles && answer.tempFiles.length > 0 ? answer.tempFiles[0] : null;
		if (xhr.status !== 200 || !uploaded || !uploaded.id) {
			if (uploaded && uploaded.message) {
				message = uploaded.message;
			} else if (answer && answer.message) {
				message = answer.message;
			}
			if (!isAutoSave) {
				alert(message);
			}
			return false;
		}
		uploader.fileNameField.value = uploaded.id;
		editedValue<%=textEditorVar%> = uploaded.id;
		return true;
	}

	window.binaryTextEditorUploads = window.binaryTextEditorUploads || [];
	window.binaryTextEditorUploads.push(saveText<%=textEditorVar%>);

</script>


<%@page import="org.apache.commons.io.FileUtils"%>
<%@page import="java.nio.file.Paths"%>
<%@page import="java.nio.file.Files"%>
<%@page import="com.dotmarketing.portlets.contentlet.model.Contentlet"%>
<%@page import="com.dotmarketing.util.UtilMethods"%>

<div id="<%=textEditorVar%>_fileTextEditorDiv">
    <div style="height:600px;max-width:900px;border:1px solid silver" 
        id="<%=field.getVelocityVarName()%>_ACE"><%=contents %></div>
        <div class="editor-options">
			<div class="checkbox">
            	<input id="<%=textEditorVar%>_wrapEditor" name="<%=textEditorVar%>_wrapEditor" data-dojo-type="dijit/form/CheckBox" value="true" onChange="handleWrapMode<%=textEditorVar%>" />
            	<label for="<%=textEditorVar%>_wrapEditor"><%= LanguageUtil.get(pageContext, "Wrap-Code") %></label>
			</div>
        </div>
</div>

<input type="hidden" id="<%=field.getVelocityVarName()%>_hidden_field" value="<%=contents %>">

<script>
loadAce<%=textEditorVar%>("<%=StringEscapeUtils.escapeJavaScript(UtilMethods.getFileExtension(contentlet.getBinary(textEditorVar).getName()))%>")
</script>
