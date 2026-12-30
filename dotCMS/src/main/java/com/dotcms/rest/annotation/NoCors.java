package com.dotcms.rest.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a REST resource that must never receive cross-origin response headers.
 *
 * <p>dotCMS ships CORS switched on for every endpoint through the {@code api.cors.default.*}
 * properties, so a resource that says nothing gets {@code Access-Control-Allow-Origin: *}. That is
 * the right default for the delivery APIs a browser is meant to call. It is the wrong one for an
 * endpoint that spends something on its caller's behalf. Advertising cross-origin support invites
 * putting a long-lived bearer token, with the full authority of its owner, in browser JavaScript
 * where any script on the page can read it; and where the endpoint also accepts the dotCMS session,
 * emitting no cross-origin headers is what keeps a page on another origin from calling it with a
 * logged-in user's session.</p>
 *
 * <p>The opt-out covers the browser's {@code OPTIONS} preflight too, even though Jersey answers
 * the preflight with a method it generates rather than with the annotated class: {@code CorsFilter}
 * finds the annotation among the handler classes of the matched path.</p>
 *
 * <p>Annotating the resource is what makes the exemption survive: the alternative is per-resource
 * {@code api.cors.<resourcename>.*} configuration, which is keyed on the class's simple name and
 * so breaks silently the moment the class is renamed, and which cannot express "emit nothing"
 * anyway — an entry with an empty value emits an empty header rather than none.</p>
 *
 * @see com.dotcms.rest.api.CorsFilter
 */
@Documented
@Inherited
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface NoCors {
}
