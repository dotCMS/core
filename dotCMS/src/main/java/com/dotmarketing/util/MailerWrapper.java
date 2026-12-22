package com.dotmarketing.util;

import javax.activation.DataSource;

public interface MailerWrapper {
    void setToEmail(String email);
    void setToName(String name);
    void setSubject(String subject);
    void setHTMLBody(String htmlBody);

    default void setHTMLBody(final String htmlBody, final String contentId, final DataSource image) {
        setHTMLBody(htmlBody);
    }

    void setFromEmail(String email);
    void sendMessage();
    void setFromName(String s);
    void setHTMLAndTextBody(String emailText);
    void setTextBody(String emailText);
}

