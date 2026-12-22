package com.dotcms.javadoc.doclet;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;

/**
 * Builds the HTML-anchor and display signatures used as member identity.
 */
final class Signatures {

    private final Types types;

    /**
     * @param types the javadoc type utilities
     */
    Signatures(final Types types) {
        this.types = types;
    }

    /**
     * Returns the HTML {@code id} fragment for a member, matching the published Javadocs.
     *
     * @param owner the declaring type
     * @param member the field, constructor, method, or enum constant
     * @return the anchor text
     */
    String anchor(final TypeElement owner, final Element member) {
        if (member.getKind() == ElementKind.CONSTRUCTOR) {
            return "<init>" + erasedParameters((ExecutableElement) member, true);
        }
        if (member instanceof ExecutableElement executable) {
            return executable.getSimpleName() + erasedParameters(executable, true);
        }
        return member.getSimpleName().toString();
    }

    /**
     * Returns the short signature shown in HTML headings, using simple type names.
     *
     * @param owner the declaring type
     * @param member the member
     * @return display signature
     */
    String display(final TypeElement owner, final Element member) {
        if (member instanceof ExecutableElement executable) {
            final String name = member.getKind() == ElementKind.CONSTRUCTOR
                    ? owner.getSimpleName().toString()
                    : executable.getSimpleName().toString();
            return name + simpleParameters(executable);
        }
        return member.getSimpleName().toString();
    }

    /**
     * Returns the erased fully qualified type name used in HTML anchors.
     *
     * @param type the type to format
     * @return erased name
     */
    String erasedQualified(final TypeMirror type) {
        return format(types.erasure(type), true);
    }

    /**
     * Returns the simple type name used in display signatures.
     *
     * @param type the type to format
     * @return simple name
     */
    String simple(final TypeMirror type) {
        return format(type, false);
    }

    /**
     * Formats parameter types for an HTML anchor. Declared types are erased;
     * type variables keep names such as {@code T}.
     */
    private String erasedParameters(final ExecutableElement executable, final boolean qualified) {
        return executable.getParameters().stream()
                .map(parameter -> formatParameter(executable, parameter, qualified, true))
                .collect(Collectors.joining(",", "(", ")"));
    }

    /**
     * Formats simple parameter types for a display signature.
     */
    private String simpleParameters(final ExecutableElement executable) {
        return executable.getParameters().stream()
                .map(parameter -> formatParameter(executable, parameter, false, false))
                .collect(Collectors.joining(", ", "(", ")"));
    }

    /**
     * Formats one parameter, using {@code ...} for a trailing varargs array.
     */
    private String formatParameter(
            final ExecutableElement executable,
            final VariableElement parameter,
            final boolean qualified,
            final boolean erased) {
        TypeMirror type = parameter.asType();
        if (erased && type.getKind() != TypeKind.TYPEVAR
                && !(type.getKind() == TypeKind.ARRAY
                && ((ArrayType) type).getComponentType().getKind() == TypeKind.TYPEVAR)) {
            type = types.erasure(type);
        }
        String formatted = format(type, qualified);
        if (executable.isVarArgs() && isLast(executable, parameter) && formatted.endsWith("[]")) {
            formatted = formatted.substring(0, formatted.length() - 2) + "...";
        }
        return formatted;
    }

    /**
     * Returns whether {@code parameter} is the last parameter of {@code executable}.
     */
    private static boolean isLast(final ExecutableElement executable, final VariableElement parameter) {
        final List<? extends VariableElement> parameters = executable.getParameters();
        return !parameters.isEmpty() && parameters.get(parameters.size() - 1).equals(parameter);
    }

    /**
     * Formats a type as a qualified or simple name, including arrays.
     * Type variables stay as {@code T} so anchors match JDK 25 section ids.
     */
    private String format(final TypeMirror type, final boolean qualified) {
        if (type.getKind() == TypeKind.ARRAY) {
            return format(((ArrayType) type).getComponentType(), qualified) + "[]";
        }
        if (type.getKind().isPrimitive() || type.getKind() == TypeKind.VOID) {
            return type.toString();
        }
        if (type.getKind() == TypeKind.TYPEVAR) {
            return type.toString();
        }
        if (type instanceof DeclaredType declared) {
            final Element element = declared.asElement();
            if (qualified) {
                return qualifiedName(element);
            }
            return simpleName(element, declared);
        }
        return type.toString();
    }

    /**
     * Returns the fully qualified name of a type element.
     */
    private static String qualifiedName(final Element element) {
        if (element instanceof TypeElement type) {
            return type.getQualifiedName().toString();
        }
        return element.toString();
    }

    /**
     * Returns the simple nested name, keeping type arguments for display signatures.
     */
    private String simpleName(final Element element, final DeclaredType declared) {
        final List<String> parts = new ArrayList<>();
        Element current = element;
        while (current instanceof TypeElement type) {
            parts.add(0, type.getSimpleName().toString());
            current = type.getEnclosingElement();
            if (!(current instanceof TypeElement)) {
                break;
            }
        }
        final String base = String.join(".", parts);
        if (declared.getTypeArguments().isEmpty()) {
            return base;
        }
        return base + declared.getTypeArguments().stream()
                .map(this::simple)
                .collect(Collectors.joining(", ", "<", ">"));
    }
}
