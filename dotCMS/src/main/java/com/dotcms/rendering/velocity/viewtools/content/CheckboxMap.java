package com.dotcms.rendering.velocity.viewtools.content;

import com.dotmarketing.business.APILocator;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.structure.model.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * The class helps get at the values and options of a Checkbox Field belonging to a piece of content. 
 * 
 * @author Jason Tesser
 * @since 1.9.1.3
 */
public class CheckboxMap {

	/**
	 * All the possible options
	 */
	private List<String> options = new ArrayList<>();
	private List<String> values = new ArrayList<>();
	private List<String> selectedValues = new ArrayList<>();
	/** The value the field stores, printed by {@link #toString()}. */
	private final Object storedValue;
	
	public CheckboxMap(Field field, Contentlet content) {
		String[] pairs = (field.getValues()!=null?field.getValues():"").split("\r\n");
		for (int j = 0; j < pairs.length; j++) {
		    String pair = pairs[j];
		    String[] tokens = pair.split("\\|");
		    String name = tokens.length > 0 ? tokens[0] : "";
		    options.add(name);
		    values.add(tokens.length > 1 ? tokens[1].trim() : name.trim());
		}
		Object vals = APILocator.getContentletAPI().getFieldValue(content, field);
		storedValue = vals;
		if(vals != null && vals.toString().trim().length()>0){
			if(!vals.toString().contains(",")){
				selectedValues.add(vals.toString());
			}else{
				for(String v : vals.toString().split(",")){
					selectedValues.add(v);
				}
			}
		}
	}

	/**
	 * @return the options
	 */
	public List<String> getOptions() {
		return options;
	}

	/**
	 * @return the value
	 * DEPRECATED: This is a years-old typo that was not reflected in the documentation.
	 * getValues() has been added below as the corrected form; getValue() will remain
	 * in place for now to retain backwards compatibility.
	 */
	public List<String> getValue() {
		return values;
	}
	
	/**
	 * @return all checkbox values
	 */
	public List<String> getValues() {
		return values;
	}

	/**
	 * Prints the value the field stores (the selected values, comma separated), as the raw {@link Contentlet} prints
	 * it, so a template moved from {@code $estool.esSearch} to {@code $estool.search} renders the same text. The
	 * options and the selected values stay available through the getters.
	 *
	 * @return the stored value, or an empty string if there is none
	 */
	@Override
	public String toString() {
		return storedValue == null ? "" : storedValue.toString();
	}

	/**
	 * @return the selectedValues
	 */
	public List<String> getSelectedValues() {
		return selectedValues;
	}
}
