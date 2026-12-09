package com.dotcms.rendering.velocity.viewtools.content;

import com.dotcms.contenttype.transform.field.LegacyFieldTransformer;
import com.dotcms.rendering.velocity.viewtools.content.util.NodeTypes;
import com.dotcms.rendering.velocity.viewtools.content.util.RenderableFactory;
import com.dotcms.tiptap.TiptapMarkdown;
import com.dotcms.util.JsonUtil;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.portlets.contentlet.model.Contentlet;
import com.dotmarketing.portlets.structure.model.Field;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONException;
import com.dotmarketing.util.json.JSONObject;
import com.liferay.util.StringPool;
import org.apache.commons.lang.builder.ToStringBuilder;
import org.apache.velocity.context.Context;

import java.io.PrintWriter;
import java.io.Serializable;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * Converts the json into a map and gets returned when it is requested like this $contentlet.storyBlock (var name of the field is storyBlock).
 * This will allow you to do:
 * $contentlet.storyBlock.type
 * $contentlet.storyBlock.content
 * $contentlet.storyBlock.toHtml
 */
public class StoryBlockMap implements Renderable, Serializable {

    final static String DEFAULT_TEMPLATE_STOCK_BLOCK_PATH = "static/storyblock/";
    final static RenderableFactory renderableFactory = new RenderableFactory();

    private final String type;
    private final String content;
    private final JSONObject jsonContFieldValue;
    private final String htmlContFieldValue;
    private final Context context;

    private static final String TYPE_KEY = "type";
    private static final String CONTENT_KEY = "content";
    private static final String HTML_CONTENT = "html";

    public StoryBlockMap(final Field field, final Contentlet contentlet, final Context context) throws JSONException {
        final com.dotcms.contenttype.model.field.Field fieldTransformed = new LegacyFieldTransformer(field).from();
        final Object contFieldValue = APILocator.getContentletAPI().getFieldValue(contentlet,fieldTransformed);
        if (JsonUtil.isValidJSON(contFieldValue.toString())) {
            this.jsonContFieldValue = new JSONObject(contFieldValue.toString());
            this.htmlContFieldValue = StringPool.BLANK;
            this.type = jsonContFieldValue.get(TYPE_KEY).toString();
            this.content = jsonContFieldValue.get(CONTENT_KEY).toString();
        } else {
            this.htmlContFieldValue = contFieldValue.toString();
            this.jsonContFieldValue = null;
            this.type = HTML_CONTENT;
            this.content = this.htmlContFieldValue;
        }
        this.context = context;
    }

    public StoryBlockMap(final Object contFieldValue) throws JSONException {

        if (null == contFieldValue || !UtilMethods.isSet(contFieldValue.toString())) {

            throw new JSONException("Invalid Json Value");
        }

        if (JsonUtil.isValidJSON(contFieldValue.toString())) {
            this.jsonContFieldValue = new JSONObject(contFieldValue.toString());
            this.htmlContFieldValue = StringPool.BLANK;
            this.type = jsonContFieldValue.get(TYPE_KEY).toString();
            this.content = jsonContFieldValue.get(CONTENT_KEY).toString();
        } else {
            this.htmlContFieldValue = contFieldValue.toString();
            this.jsonContFieldValue = null;
            this.type = HTML_CONTENT;
            this.content = this.htmlContFieldValue;
        }
        this.context = null;
    }

    /**
     * Returns the type of content that this Story Block field is holding. For example, {@code "doc"}.
     *
     * @return The Story Block type.
     */
    public String getType() {
        return type;
    }

    /**
     * Returns the raw content of this Story Block field. If it holds plain HTML code, it will return it s it is. If it
     * holds JSON data, it will return the value of the {@code content} attribute.
     *
     * @return The raw content.
     */
    public String getContent() {
        return content;
    }

    @Override
    public String toString() {
        return ToStringBuilder.reflectionToString(this);
    }

    /**
     * Renders the Story Block as HTML using the default templates under {@code static/storyblock/}.
     * Attributes left empty in the editor are left out of the output, see {@link #renderableItems()}.
     *
     * @return the rendered HTML, or the raw value when the field holds plain HTML instead of JSON
     */
    @Override
    public String toHtml() {
        final StringBuilder builder = new StringBuilder();
        if (UtilMethods.isSet(this.htmlContFieldValue)) {
            builder.append(this.htmlContFieldValue);
            return builder.toString();
        }
        try {
            final JSONArray items = this.renderableItems();
            for (int i = 0; i < items.length(); ++i) {
                final JSONObject jsonObjectItem = items.getJSONObject(i);
                final Renderable renderable = renderableFactory.create(jsonObjectItem, NodeTypes.typeKey(jsonObjectItem), this.context);
                builder.append(renderable.toHtml());
            }
        } catch (final JSONException e) {
            Logger.debug(this, e.getMessage(), e);
            this.addError(DEFAULT_TEMPLATE_STOCK_BLOCK_PATH, builder, e);
        }

        return builder.toString();
    }

    /**
     * Returns this Story Block's content as markdown. When the field holds raw HTML
     * (no Tiptap JSON) it's returned unchanged.
     */
    public String toMarkdown() {
        if (this.jsonContFieldValue == null) {
            return UtilMethods.isSet(this.htmlContFieldValue) ? this.htmlContFieldValue : StringPool.BLANK;
        }
        return TiptapMarkdown.toMarkdown(this.jsonContFieldValue);
    }

    /**
     * Returns this Story Block's content as markdown in the given flavor: {@code "READABLE"}
     * (default, human-first output — identical to {@link #toMarkdown()}) or {@code "ROUNDTRIP"}
     * (lossless — rich blocks emitted as {@code dotcms-*} fences that
     * {@code TiptapMarkdown.toTiptap} converts back without losing blocks). Case-insensitive;
     * unknown values fall back to READABLE.
     */
    public String toMarkdown(final String flavor) {
        if (this.jsonContFieldValue == null) {
            return UtilMethods.isSet(this.htmlContFieldValue) ? this.htmlContFieldValue : StringPool.BLANK;
        }
        return TiptapMarkdown.toMarkdown(this.jsonContFieldValue.toString(),
                TiptapMarkdown.flavorOf(flavor));
    }

    /**
     * Renders the Story Block as HTML, looking for a custom template for each block under
     * {@code baseTemplatePath} first and falling back to the default templates when there is none.
     * Attributes left empty in the editor are left out of the output, see {@link #renderableItems()}.
     *
     * @param baseTemplatePath folder holding the custom block templates, optionally prefixed with a host
     * @return the rendered HTML, or the raw value when the field holds plain HTML instead of JSON
     */
    @Override
    public String toHtml(final String baseTemplatePath) {
        final StringBuilder builder = new StringBuilder();
        if (UtilMethods.isSet(this.htmlContFieldValue)) {
            builder.append(this.htmlContFieldValue);
            return builder.toString();
        }
        try {
            final JSONArray items = this.renderableItems();
            for (int i = 0; i < items.length(); ++i) {
                final JSONObject jsonObjectItem = items.getJSONObject(i);
                final Renderable renderable = renderableFactory.create(jsonObjectItem, NodeTypes.typeKey(jsonObjectItem), this.context);
                builder.append(renderable.toHtml(baseTemplatePath));
            }
        } catch (final JSONException e) {
            Logger.debug(this, e.getMessage(), e);
            this.addError(baseTemplatePath, builder, e);
        }

        return builder.toString();
    }

    /**
     * Returns the top-level blocks to hand to the templates, with every attribute saved as JSON
     * {@code null} removed.
     * <p>
     * The editor saves an empty attribute (a table caption, a link title, a paragraph alignment...)
     * as JSON {@code null}, which the parser keeps as {@link JSONObject#NULL}. That object is not a
     * Java {@code null}: Velocity treats it as set in {@code #if($item.attrs.caption)} and prints it
     * as the word {@code "null"}. Removing those keys makes them behave like attributes that were
     * never written, so every template, default or custom, can rely on a plain {@code #if} check.
     * <p>
     * A copy is cleaned so that {@link #getJson()} and {@link #getContent()} keep returning the
     * saved value untouched.
     *
     * @return a cleaned copy of the {@code content} array of this Story Block
     * @throws JSONException if the saved value has no {@code content} array
     */
    private JSONArray renderableItems() throws JSONException {
        final JSONArray items = new JSONObject(this.jsonContFieldValue.toString()).getJSONArray(CONTENT_KEY);
        removeNullAttributes(items);
        return items;
    }

    /**
     * Walks a parsed JSON tree and removes, in place, every object key whose value is
     * {@link JSONObject#NULL}. Array entries are kept as they are so positions don't shift
     * (e.g. a {@code colwidth} array that holds a {@code null} width for one column).
     *
     * @param node a {@link JSONObject}, a {@link JSONArray} or a plain value (ignored)
     */
    static void removeNullAttributes(final Object node) {
        if (node instanceof JSONObject) {
            final JSONObject object = (JSONObject) node;
            final List<String> nullKeys = new ArrayList<>();
            for (final Object key : object.keySet()) {
                final Object value = object.opt(key.toString());
                if (JSONObject.NULL.equals(value)) {
                    nullKeys.add(key.toString());
                } else {
                    removeNullAttributes(value);
                }
            }
            nullKeys.forEach(object::remove);
        } else if (node instanceof JSONArray) {
            final JSONArray array = (JSONArray) node;
            for (int i = 0; i < array.length(); ++i) {
                removeNullAttributes(array.opt(i));
            }
        }
    }

    /**
     * Returns the JSON object representation of this Story Block field.
     *
     * @return The {@link JSONObject} field value.
     */
    public JSONObject getJson() {
        return this.jsonContFieldValue;
    }

    /**
     * Generates an error message when the Story Block Map fails to render its contents as plain HTML code.
     *
     * @param path    The Velocity Template used to render the contents of this Story Block Map.
     * @param builder The {@link StringBuilder} that will hold the error message.
     * @param e       The exception that caused the error.
     */
    private void addError(final String path, final StringBuilder builder, final Exception e) {
        // todo: this could be a generic rendereable too, for errors
        final StringWriter stringWriter = new StringWriter();
        e.printStackTrace(new PrintWriter(stringWriter, true));
        builder.append("<pre>")
                .append("<code>")
                .append("\tpath: ").append(path).append("\n")
                .append("\terror message: ").append(e.getMessage()).append("\n")
                .append("\terror stacktrace: ").append(stringWriter).append("\n")
                .append("</code>")
                .append("</pre>");
    }

}
