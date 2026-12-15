package com.dotcms.rendering.velocity.viewtools.content;

import com.dotmarketing.business.APILocator;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.structure.model.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * The class helps get at the values and options of a Select Field belonging to a piece of content. 
 * 
 * @author Jason Tesser
 * @since 1.9.1.3
 */
public class SelectMap {

	/**
	 * All the possible options
	 */
	private List<String> options = new ArrayList<>();
	private List<String> values = new ArrayList<>();
	private Object selectValue;
	
	public SelectMap(Field field, Contentlet content) {
		String[] pairs = (field.getValues()!=null?field.getValues():"").split("\r\n");
		for (int j = 0; j < pairs.length; j++) {
		    String pair = pairs[j];
		    String[] tokens = pair.split("\\|");
		    String name = tokens.length > 0 ? tokens[0] : "";
		    options.add(name);
		    values.add(tokens.length > 1 ? tokens[1].trim() : name.trim());
		}
		selectValue = APILocator.getContentletAPI().getFieldValue(content, field);
	}

	/**
	 * @return the options
	 */
	public List<String> getOptions() {
		return options;
	}

	/**
	 * @return the value
	 */
	public List<String> getValues() {
		return values;
	}

	/**
	 * Prints the value the field stores, as the raw {@link Contentlet} prints it, so a template moved from
	 * {@code $estool.esSearch} to {@code $estool.search} renders the same text. The options stay available through
	 * the getters.
	 *
	 * @return the stored value, or an empty string if there is none
	 */
	@Override
	public String toString() {
		return selectValue == null ? "" : selectValue.toString();
	}

	/**
	 * @return the selectValue
	 */
	public Object getSelectValue() {
		return selectValue;
	}
}
