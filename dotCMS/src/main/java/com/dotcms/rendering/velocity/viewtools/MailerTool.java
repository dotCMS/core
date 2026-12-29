package com.dotcms.rendering.velocity.viewtools;

import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotmarketing.util.Mailer;
import com.liferay.util.StringPool;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import org.apache.velocity.tools.view.context.ViewContext;
import org.apache.velocity.tools.view.tools.ViewTool;

/**
 * Simple Email Sender ViewTool for DotCMS
 * <p>
 * Sending email and handing out a {@link Mailer} are only available to code whose author may use
 * the restricted view tools, as decided by
 * {@link RestrictedViewToolAccess#renderingAuthorHasAccess(HttpServletRequest)}: code last saved
 * by a user holding the Scripting Developer role (being a CMS Administrator does not stand in
 * for it, as for the other restricted tools). For any other author
 * {@link #sendEmail} returns an error text without building a message, and {@link #getMailer()}
 * returns {@code null}. The object {@link #getMailer()} hands out is a {@link TemplateMail}, which
 * only offers what {@link #sendEmail} itself sets: no attachments, Cc, Bcc or custom headers.
 * 
 * @author Christopher Falzone <cfalzone@edinboro.edu>
 * @author Jason Tesser
 * @version 1.9.1
 */
public class MailerTool implements ViewTool {

    /**
     * Text returned by {@link #sendEmail} when the author of the code being rendered may not use
     * this tool.
     */
    static final String NOT_ALLOWED_MESSAGE =
            "Sending email is not allowed for the author of this code";

    private HttpServletRequest request;

    /**
     * Sends an email
     * 
     * Example: #set($error = $mailer.sendEmail( 'them@theirdomain.com', 'you@yourdomain.com', 'The
     * Subject', 'The Message', false)) #if($UtilMethods.isSet($error)) ## Custom Error Handling #else
     * <p>
     * Your message was sent
     * </p>
     * #end
     * 
     * @param to email address to send to
     * @param from email address to send from
     * @param subject subject of the email
     * @param message the message to send
     * @param html Whether or not to send it in HTML
     * @return Empty if Successful, or the error message otherwise
     */
    public String sendEmail(final String to, final String from, final String subject, final String message,
                    final boolean html) {
        return sendEmail(to, from, subject, message, html, null);
    }

    /**
     * Sends an email with custom headers
     *
     * Example:
     * <pre>
     * #set($headerMap = {})
     * $!headerMap.put("Reply-To", "reply@yourdomain.com")
     * $!headerMap.put("X-Priority", "1")
     * #set($error = $mailer.sendEmail('them@theirdomain.com', 'you@yourdomain.com',
     *                                'The Subject', 'The Message', false, $headerMap))
     * #if($UtilMethods.isSet($error))
     *   ## Custom Error Handling
     * #else
     *   <p>Your message was sent</p>
     * #end
     * </pre>
     *
     * @param to email address to send to
     * @param from email address to send from
     * @param subject subject of the email
     * @param message the message to send
     * @param html Whether or not to send it in HTML
     * @param customHeaders Map containing custom headers with header names as keys and header values as values
     * @return Empty if Successful, or the error message otherwise; an error message as well, with
     * nothing built, when the author of the code being rendered may not use this tool
     */
    public String sendEmail(final String to, final String from, final String subject, final String message, final boolean html, final Map<String, String> customHeaders) {
        if (!authorHasAccess()) {
            return NOT_ALLOWED_MESSAGE;
        }
        final Mailer mailer = new Mailer();
        final String[] froms = from.split(" ");
        if (froms.length == 2) {
            mailer.setFromName(froms[0]);
            mailer.setFromEmail(froms[1]);
        } else {
            mailer.setFromEmail(from);
        }
        mailer.setToEmail(to);
        mailer.setSubject(subject);

        if(html) {
            mailer.setHTMLBody(message);
        } else {
            mailer.setTextBody(message);
        }

        // Process headers from map - cleaner approach
        if(customHeaders != null && !customHeaders.isEmpty()) {
            for(Map.Entry<String, String> entry : customHeaders.entrySet()) {
                mailer.addHeader(entry.getKey(), entry.getValue());
            }
        }

        if(mailer.sendMessage()) {
            return StringPool.BLANK;
        }

        return mailer.getErrorMessage();
    }

    /**
     * Keeps the request this tool is bound to, so each call can tell who wrote the code being
     * rendered. Anything other than a {@link ViewContext} keeps none, and each call then uses the
     * request being served on the current thread.
     *
     * @param initData the {@link ViewContext} of the render, when the tool is bound per request
     */
    @Override
    public void init(final Object initData) {
        this.request = initData instanceof ViewContext
                ? ((ViewContext) initData).getRequest()
                : null;
    }

    /**
     * Returns a new {@link TemplateMail} for code whose author may use this tool. It offers the
     * same fields as {@link #sendEmail} without custom headers, and never the {@link Mailer} it
     * wraps, so a template cannot attach files, add Cc or Bcc recipients or set headers through it.
     *
     * @return a new {@link TemplateMail}, or {@code null} when the author of the code being
     * rendered may not use this tool
     */
    public TemplateMail getMailer() {
        if (!authorHasAccess()) {
            return null;
        }
        return new TemplateMail(new Mailer());
    }

    /**
     * Tells whether the author of the code being rendered may use this tool.
     *
     * @return {@code true} only when {@link RestrictedViewToolAccess} grants access for the
     * request this tool is bound to, or the current thread's request when it is bound to none;
     * {@code false} with no request at all
     */
    private boolean authorHasAccess() {
        final HttpServletRequest current = null != this.request
                ? this.request
                : HttpServletRequestThreadLocal.INSTANCE.getRequest();
        return RestrictedViewToolAccess.renderingAuthorHasAccess(current);
    }

    /**
     * The message a template builds through {@link MailerTool#getMailer()}: recipient, sender,
     * subject and a text or HTML body, then sent. It holds a {@link Mailer} but never hands it
     * out, and offers none of its attachment, Cc, Bcc or header methods.
     */
    public static final class TemplateMail {

        private final Mailer mailer;

        /**
         * Wraps the message to be built.
         *
         * @param mailer the message this object fills and sends
         */
        TemplateMail(final Mailer mailer) {
            this.mailer = mailer;
        }

        /**
         * Sets the recipient's address.
         *
         * @param toEmail the address to send to
         */
        public void setToEmail(final String toEmail) {
            mailer.setToEmail(toEmail);
        }

        /**
         * Sets the recipient's display name.
         *
         * @param toName the name shown for the recipient
         */
        public void setToName(final String toName) {
            mailer.setToName(toName);
        }

        /**
         * Sets the sender's address.
         *
         * @param fromEmail the address the message is sent from
         */
        public void setFromEmail(final String fromEmail) {
            mailer.setFromEmail(fromEmail);
        }

        /**
         * Sets the sender's display name.
         *
         * @param fromName the name shown for the sender
         */
        public void setFromName(final String fromName) {
            mailer.setFromName(fromName);
        }

        /**
         * Sets the subject.
         *
         * @param subject the message's subject
         */
        public void setSubject(final String subject) {
            mailer.setSubject(subject);
        }

        /**
         * Sets a plain text body.
         *
         * @param textBody the message's text
         */
        public void setTextBody(final String textBody) {
            mailer.setTextBody(textBody);
        }

        /**
         * Sets an HTML body.
         *
         * @param htmlBody the message's HTML
         */
        public void setHTMLBody(final String htmlBody) {
            mailer.setHTMLBody(htmlBody);
        }

        /**
         * Sends the message.
         *
         * @return {@code true} when it was sent; {@code false} otherwise, with the reason in
         * {@link #getErrorMessage()}
         */
        public boolean sendMessage() {
            return mailer.sendMessage();
        }

        /**
         * Gives the reason the last send failed.
         *
         * @return the error message, empty when none
         */
        public String getErrorMessage() {
            return mailer.getErrorMessage();
        }
    }
}
