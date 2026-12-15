package com.dotcms.rendering.velocity.services;


import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Optional;

import com.dotcms.contenttype.exception.NotFoundInDbException;
import com.dotcms.contenttype.model.field.ConstantField;
import com.dotcms.contenttype.model.field.Field;
import com.dotcms.contenttype.model.field.HiddenField;
import com.dotcms.contenttype.model.field.RelationshipField;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.CacheLocator;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.exception.DotSecurityException;
import com.dotmarketing.portlets.contentlet.business.ContentletAPI;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.PageMode;
import com.dotmarketing.util.UtilMethods;
import io.vavr.control.Try;

/**
 * @author Jason Tesser
 * @since 1.6.5
 *
 */
public class FieldLoader implements DotLoader {

	public static final String FIELD_CONSTANT="FIELD_CONSTANT";
	public InputStream buildVelocity(String fieldInode, String contentInode, PageMode mode,String filePath) throws DotDataException, DotSecurityException {

		Field field = APILocator.getContentTypeFieldAPI().find(fieldInode);
		if(!UtilMethods.isSet(field)){
			Logger.warn(this.getClass(),"Field not found.  Unable to load velocity code");
			return new ByteArrayInputStream("".toString().getBytes());
		}

		String contFieldValue = "";
		
		
		
		if(field instanceof ConstantField || field instanceof HiddenField){
			contFieldValue = field.values() == null ? "" : field.values();
		}else{
	        ContentletAPI conAPI = APILocator.getContentletAPI();
	        Contentlet content = conAPI.find(contentInode, APILocator.getUserAPI().getSystemUser(), true);
	        if(!UtilMethods.isSet(content)){
	            Logger.warn(this.getClass(),"Content not found.  Unable to load velocity code");
	            return new ByteArrayInputStream("".getBytes());
	        }
	        Object contFieldValueObject = conAPI.getFieldValue(content, field);
			contFieldValue = contFieldValueObject == null ? "" : contFieldValueObject.toString();
		}
		
		if(contFieldValue != null && contFieldValue.endsWith("#")){
			contFieldValue = contFieldValue.substring(0, contFieldValue.length()-1);
			contFieldValue += "$esc.h";
		}

		if(contFieldValue != null && contFieldValue.endsWith("$")){
			contFieldValue = contFieldValue.substring(0, contFieldValue.length()-1);
			contFieldValue += "$esc.d";
		}

        return writeOutVelocity(filePath, contFieldValue);


	}
	

    /**
     * Loads the Velocity code of a field resource. A constant field that no longer exists (a page cached before the
     * field was deleted can still ask for it) loads as empty content; any other missing field still throws.
     *
     * @param key the key of the field resource
     * @return the Velocity code of the field, empty for a deleted constant field
     * @throws DotDataException     if the field cannot be read, or is missing and is not a constant field
     * @throws DotSecurityException if the content holding the field's value cannot be read
     */
    @Override
    public InputStream writeObject(final VelocityResourceKey key) throws DotDataException, DotSecurityException {
        try {
            return this.buildVelocity(key.id2, key.id1, key.mode, key.path);
        } catch (final NotFoundInDbException e) {
            // A page cached while the field existed still parses its resource. For a field that holds the same
            // value for every content (a constant), a deleted field means there is nothing to run. For a field read
            // from a given content, a missing field is still an error.
            if (!key.path.contains("/" + FIELD_CONSTANT + "/")) {
                throw e;
            }
            Logger.warn(this.getClass(), "Field not found, so its constant renders nothing: " + key.path);
            return new ByteArrayInputStream(new byte[0]);
        }
    }
    
    public void invalidate(Field field, Optional<Contentlet> con) {
      for(PageMode mode : PageMode.values()) {
        invalidate(field, con, mode);
      }
    }

    public void invalidate(Field field) {
      this.invalidate(field, Optional.empty());
    }

    
    boolean isVelocityField(Field field, Optional<Contentlet> conOpt) {

        if (field != null && (field instanceof ConstantField || field instanceof HiddenField || field instanceof RelationshipField)) {
            return true;
        }
        if (conOpt.isEmpty()) {
            return false;
        }
        Optional<String> fieldValue = Try.of(() -> APILocator.getContentletAPI().getFieldValue(conOpt.get(), field).toString())
                        .toJavaOptional();

        return fieldValue.isPresent() && (fieldValue.get().contains("#") || fieldValue.get().contains("$"));



    }
    
    

    public void invalidate(Object obj, Optional<Contentlet> con, PageMode mode) {
        if (!isVelocityField((Field) obj, con)) {
            return;
        }
        VelocityResourceKey key = new VelocityResourceKey((Field) obj, con, mode);
        CacheLocator.getVeloctyResourceCache().remove(key);
    }

    @Override
    public void invalidate(Object obj, PageMode mode) {
      this.invalidate(obj,Optional.empty(), mode);
      
    }
}
