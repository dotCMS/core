/*
 *  UtilMethods.java
 *
 *  Created on March 4, 2002, 2:56 PM
 */
package com.dotmarketing.util;

import com.dotcms.rest.api.v1.system.ConfigurationHelper;
import com.dotcms.util.MimeTypeUtils;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.structure.model.Field;
import com.dotmarketing.portlets.structure.model.Structure;
import com.google.common.annotations.VisibleForTesting;
import com.liferay.portal.language.LanguageException;
import com.liferay.portal.language.LanguageUtil;
import com.liferay.portal.model.Company;
import com.liferay.portal.model.User;
import com.liferay.util.StringPool;
import com.liferay.util.Xss;
import com.sun.mail.pop3.POP3SSLStore;
import io.vavr.Tuple2;
import org.apache.velocity.context.Context;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import javax.activation.DataHandler;
import javax.activation.DataSource;
import javax.mail.BodyPart;
import javax.mail.FetchProfile;
import javax.mail.Flags.Flag;
import javax.mail.Folder;
import javax.mail.Header;
import javax.mail.Message;
import javax.mail.Message.RecipientType;
import javax.mail.MessagingException;
import javax.mail.Session;
import javax.mail.Store;
import javax.mail.URLName;
import javax.mail.internet.MimeMultipart;
import javax.mail.util.ByteArrayDataSource;

/**
 * @author will
 * @created April 23, 2002
 */
/**
 * @author Carlos Rivas
 *
 */
public class EmailUtils {

	private static final int MAX_EMAIL_LOGO_BYTES = 2 * 1024 * 1024;
	private static final Set<String> EMAIL_LOGO_TYPES =
			Set.of("image/png", "image/jpeg", "image/gif", "image/webp", "image/svg+xml");
	private static final String EMAIL_LOGO_CID = "logo@dotcms";
	private static final String ACTION_STYLE = "display:inline-block;padding:12px 24px;background-color:#2a2941;"
			+ "color:#ffffff;border-radius:3px;font-size:14px;text-decoration:none";
	private static final String ACTION_ROW_STYLE = "margin:20px 0;text-align:center";

	@SuppressWarnings({ "unchecked"})

	// Use a MailerWrapperFactory to create Mailer instances.
	private static MailerWrapperFactory mailerFactory = new MailerWrapperFactoryImpl();

	/**
	 * Replaces the factory that creates the mailers used by {@link #sendMail}. Meant for tests that
	 * need to capture outgoing mail; pass {@code new MailerWrapperFactoryImpl()} to restore the default.
	 *
	 * @param factory the factory that creates the mailers
	 */
	@VisibleForTesting
	public static void setMailerWrapperFactory(MailerWrapperFactory factory) {
		mailerFactory = factory;
	}

	public static  void  SendContentSubmitEmail (Map <String, String> map, Structure structure,
			List<String> emails) {
		Map<String, String> parameters = new HashMap<>();
		parameters.putAll(map);

		List<Field> fields = structure.getFields();
		List paramlist = new ArrayList(map.keySet());
		HashMap<String, String> paramtomail = new HashMap<>();
		StringBuffer Body = new StringBuffer();
		// checks if the parameters belongs to the structure
		int numFields= fields.size();
		int fieldsAdded=0;
		int fieldsIndex=1;
		String val = "";
		String paramVal = "";
		String fParam = "";
		String keysOrdered="";
		for (Field field : fields) {
			for (Object param : paramlist){		
				String fieldName = field.getFieldName().contains(",")?field.getFieldName().replaceAll(",", "&#44;"):field.getFieldName();
				if ((field.getVelocityVarName().equals(param.toString()) || field.getFieldName().equals(param.toString())) && !APILocator.getFieldAPI().isElementConstant(field) && !field.getFieldType().equals(Field.FieldType.BINARY.toString()) && !field.getFieldType().equals(Field.FieldType.FILE.toString()) && !field.getFieldType().equals(Field.FieldType.IMAGE.toString())) {
					paramtomail.put(fieldName, map.get(param.toString()).toString());
					if(keysOrdered.equals("")){
						keysOrdered += fieldName;
					 }
					else{
						keysOrdered += ","+fieldName;
					}
					parameters.remove(field.getVelocityVarName());
				}
				
				if ((field.getVelocityVarName().equals(param.toString()) 
						|| field.getFieldName().equals(param.toString())) 
						&&(field.getFieldType().equals(Field.FieldType.BINARY.toString())								
								|| field.getFieldType().equals(Field.FieldType.IMAGE.toString())
								|| field.getFieldType().equals(Field.FieldType.FILE.toString()))) {//DOTCMS-5381
					paramVal = map.get(param.toString()).toString();
					fParam = param.toString();
					parameters.remove(field.getVelocityVarName());
					for (Object dupParam : paramlist){	
						val = map.get(dupParam.toString()).toString();	
						if(fParam!=""){
							if(val.equalsIgnoreCase(paramVal) && !(fParam.equalsIgnoreCase(dupParam.toString()))){
					 			parameters.remove(dupParam.toString()); 	 
								fParam = "";
					 			paramVal = "";
					 		}
					 	 }
					}
				}
				parameters.values();
			}
		}
		
       String [] keyset =keysOrdered.split(",");
		
       

		Body.append("<table border='0' cellpadding=3 cellspacing=1 bgcolor='#eeeeee'>");
		Body.append("<tr><td><b>New " + structure.getName() +"</b></td><td align='right'>" +new Date().toString() +"</td></tr>");
		for (String key : keyset) {
			String myVal = paramtomail.get(key);
			if(!UtilMethods.isSet(key)){
				continue;
			}
			Body.append("<tr bgcolor='#ffffff'>");
				Body.append("<td>");
					Body.append(key);
				Body.append("</td>");
				Body.append("<td>");
					Body.append(myVal);
				Body.append("</td>");
			Body.append("</tr>");

		}
		if(parameters.size() > 0){
			

			Body.append("<tr><td colspan=2><b>Other Information</td></tr>");
			for (Map.Entry<String, String> entry : parameters.entrySet()){
				Body.append("<tr bgcolor='#ffffff'>");
					Body.append("<td>");
						Body.append(entry.getKey());
					Body.append("</td>");
					Body.append("<td>");
						Body.append(entry.getValue());
					Body.append("</td>");
				Body.append("</tr>");
			}
		}
		
		
		Body.append("</table>");
		for (String email : emails) {

			Mailer m = new Mailer();
			m.setFromEmail("Website");
			m.setFromEmail(CompanyUtils.getDefaultCompany().getEmailAddress());
			m.setToEmail(email);
			m.setSubject("New submittal: " + structure.getName());
			m.setHTMLBody(Body.toString());
			m.setFromEmail(Config.getStringProperty("EMAIL_SYSTEM_ADDRESS"));
			m.sendMessage();
		}

	}
	
	// DOTCMS-6298
	public static List<Map<String,Object>> getEmails(String host,int port,boolean isSSL,String username,String password) throws MessagingException, IOException{
	    
		List<Map<String,Object>> emails = new ArrayList<>();
		
        String SSL_FACTORY = "javax.net.ssl.SSLSocketFactory";
        
        //If set to true, failure to create a socket using the specified socket factory class will cause the socket to be created using the java.net.Socket class.
        String fallback = "false";
        if(!isSSL)
        	fallback = "true";

        String portNumber = Integer.toString(port);
        Properties pop3Props = new Properties();

        pop3Props.setProperty("mail.pop3.socketFactory.class", SSL_FACTORY);
        pop3Props.setProperty("mail.pop3.socketFactory.fallback", fallback);
        pop3Props.setProperty("mail.pop3.port",  portNumber);
        pop3Props.setProperty("mail.pop3.socketFactory.port", portNumber);

        URLName url = new URLName("pop3", host, port, "",username, password);

        Session session = Session.getInstance(pop3Props, null);
        Store store = new POP3SSLStore(session, url);
        store.connect();

        Folder folder = store.getFolder("INBOX");

        folder.open(Folder.READ_WRITE);

        Message[] msgs = folder.getMessages();

        if(msgs.length < 1){
        	return emails;
        }

        // Use a suitable FetchProfile
        FetchProfile fp = new FetchProfile();
        fp.add(FetchProfile.Item.CONTENT_INFO);
        folder.fetch(msgs, fp);

        for (int i = 0; i < msgs.length; i++) {
        	Message msg = msgs[i];
        	Map<String, Object> email = new HashMap<>();
            getEmailContents(msg,email);

            // FROM
            if ((msg.getFrom()) != null) {
            	email.put("From", getDataBetweenAngBrkts(msg.getFrom()[0].toString()));
            }

            // TO
            if ((msg.getRecipients(Message.RecipientType.TO)) != null) {
            	String to = "";
            	for (int j = 0; j < msg.getRecipients(RecipientType.TO).length; j++) {
            		to += getDataBetweenAngBrkts(msg.getRecipients(RecipientType.TO)[j].toString())+",";
				}
            	email.put("To", to.substring(0, to.length()-1));
            }

            // SUBJECT
            email.put("Subject", getCleanSubject(msg.getSubject()));

            // DATE
            Date d = msg.getSentDate();
            if(d != null){
            	SimpleDateFormat sdf2 = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
    			String d2 = sdf2.format(d);
    			email.put("Date", d2.toString());
            }

            // CC
            if(msg.getRecipients(RecipientType.CC) != null){
            	String cc = "";
            	for (int j = 0; j < msg.getRecipients(RecipientType.CC).length; j++) {
					cc += getDataBetweenAngBrkts(msg.getRecipients(RecipientType.CC)[j].toString())+",";
				}
            	email.put("Cc", cc.substring(0, cc.length()-1));
            }
            
            // BCC
            if(msg.getRecipients(RecipientType.BCC) != null){
            	String bcc = "";
            	for (int j = 0; j < msg.getRecipients(RecipientType.BCC).length; j++) {
					bcc += getDataBetweenAngBrkts(msg.getRecipients(RecipientType.BCC)[j].toString())+",";
				}
            	email.put("Bcc", bcc.substring(0, bcc.length()-1));
            }

            // MESSAGE-ID
            //email.put("Message-ID",msg.getHeader("Message-ID")[0]);
            
            @SuppressWarnings("unchecked")
			Enumeration<Header> headers = msg.getAllHeaders();
            while(headers.hasMoreElements()){
            	Header header = headers.nextElement();
            	
            	if(header.getName().equals("Message-ID"))
            			email.put("Message-ID", getDataBetweenAngBrkts(header.getValue()));
            	
            	if(header.getName().equals("In-Reply-To"))
        			email.put("In-Reply-To", getDataBetweenAngBrkts(header.getValue()));
            	
            	if(header.getName().equals("References"))
        			email.put("References", header.getValue());            	
            }

            emails.add(email);
            msg.setFlag(Flag.DELETED, true);
        }

        folder.close(true);

        store.close();

        return emails;
	}
	
	private static String getDataBetweenAngBrkts(String originalString) {		
		char chr;
		StringBuffer strBfr = new StringBuffer();
		for (int i = 0; i < originalString.length(); i++) {
			chr = originalString.charAt(i);
			if(chr == '<'){
				strBfr.delete(0, strBfr.length());
				continue;
			}
			if(chr == '>'){
				return strBfr.toString();				
			}
			strBfr.append(chr);
		}
		return "";
	}


	private static void getEmailContents(Message message, Map<String, Object> email) throws MessagingException, IOException {
		
		int totalAttachments = 0;

		String msgBodyTxt = new String("");

		String contentType = message.getContentType();

		String messageId = message.getHeader("Message-ID")[0];

		String alphanumericMsgId = messageId.replaceAll("[^a-zA-Z0-9]", "");

		File tempEmailDir = new File(APILocator.getFileAssetAPI().getRealAssetPathTmpBinary() + File.separator + "email" );

		File messageFolder = new File(tempEmailDir.getPath() + File.separator + alphanumericMsgId);
		if(!messageFolder.exists())
			messageFolder.mkdirs();

		if(!contentType.contains("multipart")){//PLAIN/TEXT WITHOUT ATTACHEMENTS

			msgBodyTxt = (String)message.getContent();

		}else{

			MimeMultipart msgContent = (MimeMultipart) message.getContent();
			int msgContentsCount = msgContent.getCount();

			BodyPart msgContentPart;
			String disposition;	//	NULL implies message body, "attachment" implies attachment

			for (int i = 0; i < msgContentsCount; i++) {

				msgContentPart = msgContent.getBodyPart(i);

				disposition = msgContentPart.getDisposition();

				if(disposition == null){	// MESSAGE BODY

					if(msgContentPart.getContentType().contains("multipart")){	// RICH TEXT FORMATTING

						MimeMultipart multiPartMsgBody = (MimeMultipart) msgContentPart.getContent();
						int mulPartMsgBodyCount = multiPartMsgBody.getCount();

						for (int j = 0; j < mulPartMsgBodyCount; j++) {

							BodyPart mulPartContentBodyPart = multiPartMsgBody.getBodyPart(j);

							if(mulPartContentBodyPart.getContentType().contains("multipart")){//RTF WITH EMBEDDED IMAGES/MULTIPART

								MimeMultipart msgBodyRichText = (MimeMultipart) msgContentPart.getContent();

								for (int k = 0; k < msgBodyRichText.getCount(); k++) {

									BodyPart msgBodyRichTextPart = msgBodyRichText.getBodyPart(k);

									if(msgBodyRichTextPart.getContentType().contains("multipart")){
										MimeMultipart actualRTF = (MimeMultipart) msgBodyRichTextPart.getContent();

										for (int m = 0; m < actualRTF.getCount(); m++) {

											BodyPart actualTextPart = actualRTF.getBodyPart(m);

											//rtf PLAIN text
											if(actualTextPart.getContentType().contains("plain")){
												msgBodyTxt = (String)actualTextPart.getContent();
											}

											//RTF html text
											if(actualTextPart.getContentType().contains("html")){
												msgBodyTxt = (String)actualTextPart.getContent();
											}
										}
									}else{
										// RIGHT NOW NOT HANDLING THE EMBEDDED IMAGES OR EMOTIONS INSIDE THE RTF BODY.
									}
								}
							}else{
								//rtf PLAIN text
								if(mulPartContentBodyPart.getContentType().contains("plain")){
									msgBodyTxt = (String)mulPartContentBodyPart.getContent();
								}

								//RTF html text
								if(mulPartContentBodyPart.getContentType().contains("html")){
									msgBodyTxt = (String)mulPartContentBodyPart.getContent();
								}
							}
						}
					}else{
						//plain text with NO attachments
						if(msgContentPart.getContentType().contains("plain")){
							msgBodyTxt = (String)msgContentPart.getContent();
						}
						//html text with NO attachments
						if(msgContentPart.getContentType().contains("html")){
							msgBodyTxt = (String)msgContentPart.getContent();
						}
					}
				}else{	// ATTACHMENTS
					File attachmentDir = new File(messageFolder.getPath() + File.separator + "attachment" + i);
					if(!attachmentDir.exists())
						attachmentDir.mkdirs();

					DataHandler attachmentDataHandler = msgContentPart.getDataHandler();

					File attachment = new File(attachmentDir.getPath() + File.separator + attachmentDataHandler.getName());
					if(!attachment.exists())
						attachment.createNewFile();

					try (OutputStream os = Files.newOutputStream(attachment.toPath())){
                        attachmentDataHandler.writeTo(os);
                    }

					totalAttachments++;
					email.put("attachment"+totalAttachments, attachment);
				}
			}
		}
		email.put("totalAttachments", totalAttachments);
		email.put("Body", msgBodyTxt);
	}

	public static String getCleanSubject(String subject){
		subject = subject.replace("RE:", "");
		subject = subject.replace("Re:", "");
		subject = subject.replace("Fw:", "");
		subject = subject.replace("FW:", "");
		subject = subject.replace("Fwd:", "");
		while(subject.contains("  ")){
			subject = subject.replace("  ", " ");
		}
		return subject;
	}

	public static void sendResetPassword(final User user, final Company company, final Locale locale,
			final String url) throws LanguageException {
		final String subject = LanguageUtil.get(locale, "reset-password-email-subject");
		final DataSource logo = readEmailLogo();
		final String body = resetPasswordBody(locale, url);
		sendMail(user, company, subject, formatEmail(locale, subject, logo, body), logo);
	}

	public static void setTestEmailBody(final Mailer mail, final String adminUrl) {
		final String message = "This email was successfully sent by dotCMS.";
		final String body = """
				<p>%s</p>
				<p style="%s"><a href="%s" style="%s">Open dotCMS Admin</a></p>
				""".formatted(message, ACTION_ROW_STYLE, Xss.escapeHTMLAttrib(adminUrl), ACTION_STYLE);
		final DataSource logo = readEmailLogo();

		mail.setTextBody(message + "\n\n" + adminUrl);
		final String html = formatEmail(Locale.ENGLISH, "dotCMS Test Email", logo, body);
		if (logo == null) {
			mail.setHTMLBody(html);
		} else {
			mail.setHTMLBody(html, EMAIL_LOGO_CID, logo);
		}
	}

	private static DataSource readEmailLogo() {
		// Missing branding must not prevent email delivery.
		try {
			final File logo = APILocator.getCompanyAPI().getLoginLogoFile().orElse(null);
			return logo == null ? null : logoDataSource(logo);
		} catch (DotDataException | DotSecurityException | IOException | RuntimeException e) {
			Logger.warn(EmailUtils.class, "Unable to read the configured login logo for email", e);
			return null;
		}
	}

	private static DataSource logoDataSource(final File logo) throws IOException {
		try (InputStream input = Files.newInputStream(logo.toPath())) {
			final byte[] bytes = input.readNBytes(MAX_EMAIL_LOGO_BYTES + 1);
			if (bytes.length == 0 || bytes.length > MAX_EMAIL_LOGO_BYTES) {
				return null;
			}

			final String mimeType = MimeTypeUtils.getMimeType(logo);
			return EMAIL_LOGO_TYPES.contains(mimeType) ? new ByteArrayDataSource(bytes, mimeType) : null;
		}
	}

	private static String resetPasswordBody(final Locale locale, final String url) throws LanguageException {
		// Keep the existing localized instructions and style only the reset link.
		final Element body = Jsoup.parse(LanguageUtil.format(
				locale, "reset-password-email-body", Xss.escapeHTMLAttrib(url), false)).body();
		for (final Element link : body.select("a[href]")) {
			if (url.equals(link.attr("href"))) {
				link.text(LanguageUtil.get(locale, "reset-password"));
				link.attr("style", ACTION_STYLE);
				final Element paragraph = link.parent();
				if (paragraph != null && "p".equals(paragraph.tagName())) {
					paragraph.attr("style", ACTION_ROW_STYLE);
				}
			}
		}
		return body.html();
	}

	private static String formatEmail(final Locale locale, final String subject, final DataSource logo,
			final String body) {
		final String header = logo == null ? "dotCMS"
				: "<img src=\"cid:" + EMAIL_LOGO_CID
						+ "\" width=\"128\" alt=\"dotCMS\" style=\"display:block;border:0;height:auto\">";
		return """
				<!doctype html>
				<html lang="%s">
				<head><meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1"></head>
				<body style="margin:0;background-color:#f5f8fa">
				<table role="presentation" width="100%%" cellspacing="0" cellpadding="0" bgcolor="#f5f8fa">
				  <tr><td align="center" style="padding:20px 12px">
				    <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" bgcolor="#ffffff"
				           style="max-width:660px;font-family:Helvetica Neue,Helvetica,Arial,sans-serif;color:#425b76">
				      <tr><td bgcolor="#eeeeee" style="padding:20px">%s</td></tr>
				      <tr><td style="padding:40px 32px;font-size:16px;line-height:1.5">
				        <h1 style="margin:0 0 20px;text-align:center;font-size:24px;font-weight:600">%s</h1>
				        %s
				      </td></tr>
				    </table>
				  </td></tr>
				</table>
				</body>
				</html>
				""".formatted(Xss.escapeHTMLAttrib(locale.toLanguageTag()), header,
				Xss.escapeHTMLAttrib(subject), body);
	}

	public static void sendMail(final User user, final Company company, final String subject, final String body) {
		sendMail(user, company, subject, body, null);
	}

	private static void sendMail(final User user, final Company company, final String subject, final String body,
			final DataSource logo) {
		final ConfigurationHelper helper = ConfigurationHelper.INSTANCE;

		final MailerWrapper mailer = mailerFactory.createMailer();
		mailer.setToEmail(user.getEmailAddress());
		mailer.setToName(user.getFullName());
		mailer.setSubject(subject);
		if (logo == null) {
			mailer.setHTMLBody(body);
		} else {
			mailer.setHTMLBody(body, EMAIL_LOGO_CID, logo);
		}

		final Tuple2<String, String> mailAndSender = helper.parseMailAndSender(company.getEmailAddress());
		mailer.setFromEmail(mailAndSender._1);
		mailer.setFromName(  UtilMethods.isSet(mailAndSender._2) ? mailAndSender._2 : company.getName() );
		mailer.sendMessage();

	}

	/**
	 * Parses custom headers from a string and adds them to the provided mail object.
	 * <p>
	 * Each header should be on a new line in the format: {@code Header-Name: Header-Value}.
	 * <p>
	 * The method evaluates the provided string using Velocity, trims each line, and splits only on the first colon.
	 * Empty or malformed lines (e.g., missing colon or empty name/value) are skipped with a warning.
	 *
	 * @param mail           The mail object to add headers to (must support {@code addHeader(String, String)})
	 * @param ctx            The Velocity context used to evaluate dynamic content in headers
	 * @param customHeaders  String containing headers in "Name: Value" format separated by newlines
	 */
	public static void processCustomHeaders(final Mailer mail, final Context ctx, final String customHeaders) {
		if (!UtilMethods.isSet(customHeaders)) {
			return;
		}
		try {
			final String evaluatedCustomHeaders = VelocityUtil.eval(customHeaders, ctx);
			String[] headerLines = evaluatedCustomHeaders.split("\\r?\\n|\\r");

			for (String line : headerLines) {
				line = line.trim();
				if (line.contains(StringPool.COLON)) {
					// Split only on the first colon
					String[] parts = line.split(StringPool.COLON, 2);
					String headerName = parts[0].trim();
					String headerValue = parts[1].trim();

					if (!headerName.isEmpty() && !headerValue.isEmpty()) {
						mail.addHeader(headerName, headerValue);
					} else {
						Logger.warn(EmailUtils.class, "Skipping header with empty name or value: " + line);
					}
				} else {
					Logger.warn(EmailUtils.class, "Skipping invalid header line (missing colon): " + line);
				}
			}
		} catch (Exception e) {
			Logger.error(EmailUtils.class, "Error processing custom headers: " + e.getMessage(), e);
		}
	}
}