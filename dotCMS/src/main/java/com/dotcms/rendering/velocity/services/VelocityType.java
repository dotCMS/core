package com.dotcms.rendering.velocity.services;


import com.dotmarketing.util.UtilMethods;

public enum VelocityType {
    CONTAINER("container"), 
    CONTENT("contentlet"), 
    CONTENT_MAP("oldContentMap"), 
    FIELD("fields"), 
    HTMLPAGE("dotHtmlPage"), 
    TEMPLATE("templateLayout"), 
    CONTENT_TYPE("contentType"), 
    SITE("site"),
    VTL("vtl"), 
    VELOCITY_MACROS("vm"),
    VELOCITY_LEGACY_VL("vl"),
    NOT_VELOCITY("not_velocity");
    final public String fileExtension;

    VelocityType(String fileExtension) {
        this.fileExtension = fileExtension.toLowerCase();
    }


    /**
     * Tells whether a resource of this type is Velocity that dotCMS builds from an object edited in dotCMS: a
     * container, template, page, content item, field, content type or site. The other types are files read by path,
     * such as a {@code .vtl} or {@code .vm} file. {@link DotResourceLoader} makes the same split.
     *
     * @return {@code true} for a resource built from a stored object
     */
    public boolean isBuiltFromStoredObject() {
        switch (this) {
            case CONTAINER:
            case CONTENT:
            case FIELD:
            case HTMLPAGE:
            case TEMPLATE:
            case CONTENT_TYPE:
            case SITE:
                return true;
            default:
                return false;
        }
    }

    public static VelocityType resolveVelocityType(final String path) {
;        final String extension = UtilMethods.getFileExtension(path);


        for (final VelocityType val : VelocityType.values()) {
            if (extension.equals(val.fileExtension)) {
                return val;
            }
        }
        return VelocityType.NOT_VELOCITY;
    }
}
