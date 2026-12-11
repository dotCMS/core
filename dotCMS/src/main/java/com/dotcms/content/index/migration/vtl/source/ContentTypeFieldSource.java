package com.dotcms.content.index.migration.vtl.source;

import static com.dotcms.content.index.migration.vtl.source.VersionRows.string;

import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.content.index.migration.vtl.CodePiece;
import com.dotcms.content.index.migration.vtl.CodePiece.Version;
import com.dotcms.content.index.migration.vtl.ObjectRef;
import com.dotcms.content.index.migration.vtl.Store;
import com.dotcms.contenttype.model.field.ConstantField;
import com.dotcms.contenttype.model.field.CustomField;
import com.dotcms.contenttype.model.field.HiddenField;
import com.dotcms.contenttype.model.type.WidgetContentType;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Velocity kept in content type field definitions ({@code field.field_values}): widget code and
 * widget pre-execute code, custom fields, and constant or hidden fields whose value contains
 * {@code $} or {@code #}, which the content loader merges as Velocity. The store is unversioned:
 * one piece per field, with no author and no lock.
 */
public class ContentTypeFieldSource implements CodeSource {

    /** Custom fields, in class-name and legacy {@code field_type} form. */
    private static final Set<String> CUSTOM_TYPES = Set.of(CustomField.class.getName(), "custom_field");

    /** Constant and hidden fields, in class-name and legacy {@code field_type} form. */
    private static final Set<String> VALUE_TYPES = Set.of(ConstantField.class.getName(), "constant",
            HiddenField.class.getName(), "hidden");

    private static final String SQL = "select f.inode, f.field_name, f.field_type, f.velocity_var_name,"
            + " f.field_values, s.name as type_name"
            + " from field f join structure s on s.inode = f.structure_inode"
            + " where f.field_type in (?, ?, ?, ?, ?, ?)"
            + " and f.field_values is not null";

    /** {@inheritDoc} */
    @Override
    public Store store() {
        return Store.CONTENT_TYPE_FIELD;
    }

    /**
     * Reads every field definition that can hold Velocity.
     *
     * @return the pieces, one per field
     * @throws DotDataException when the database cannot be read
     */
    @Override
    @CloseDBIfOpened
    public List<CodePiece> read() throws DotDataException {
        final DotConnect dotConnect = new DotConnect().setSQL(SQL);
        CUSTOM_TYPES.forEach(dotConnect::addParam);
        VALUE_TYPES.forEach(dotConnect::addParam);
        final List<CodePiece> pieces = new ArrayList<>();
        for (final Map<String, Object> row : dotConnect.loadObjectResults()) {
            final String code = string(row, "field_values");
            final String variable = string(row, "velocity_var_name");
            final String objectType = objectType(string(row, "field_type"), variable, code);
            if (objectType == null || code.isBlank()) {
                continue;
            }
            final ObjectRef object = new ObjectRef(Store.CONTENT_TYPE_FIELD, objectType,
                    string(row, "inode"), null,
                    string(row, "type_name") + " / " + string(row, "field_name"));
            pieces.add(CodePiece.of(object, variable, Version.NONE, null, null, code, null));
        }
        return pieces;
    }

    /**
     * What kind of Velocity a field holds, or {@code null} when its value is not Velocity.
     *
     * @param fieldType the {@code field_type} column
     * @param variable  the field variable
     * @param value     the field value
     * @return the object type reported in findings, or {@code null}
     */
    static String objectType(final String fieldType, final String variable, final String value) {
        if (CUSTOM_TYPES.contains(fieldType)) {
            return "customField";
        }
        if (WidgetContentType.WIDGET_CODE_FIELD_VAR.equals(variable)) {
            return "widgetCode";
        }
        if (WidgetContentType.WIDGET_PRE_EXECUTE_FIELD_VAR.equals(variable)) {
            return "widgetPreexecute";
        }
        if (VALUE_TYPES.contains(fieldType) && (value.contains("$") || value.contains("#"))) {
            return fieldType.toLowerCase(Locale.ROOT).contains("hidden") ? "hiddenField" : "constantField";
        }
        return null;
    }
}
