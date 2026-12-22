package com.dotcms.javadoc.doclet;

import com.sun.source.doctree.AttributeTree;
import com.sun.source.doctree.AuthorTree;
import com.sun.source.doctree.CommentTree;
import com.sun.source.doctree.DeprecatedTree;
import com.sun.source.doctree.DocCommentTree;
import com.sun.source.doctree.DocRootTree;
import com.sun.source.doctree.DocTree;
import com.sun.source.doctree.EndElementTree;
import com.sun.source.doctree.EntityTree;
import com.sun.source.doctree.ErroneousTree;
import com.sun.source.doctree.HiddenTree;
import com.sun.source.doctree.IdentifierTree;
import com.sun.source.doctree.IndexTree;
import com.sun.source.doctree.InheritDocTree;
import com.sun.source.doctree.LinkTree;
import com.sun.source.doctree.LiteralTree;
import com.sun.source.doctree.ParamTree;
import com.sun.source.doctree.ProvidesTree;
import com.sun.source.doctree.ReferenceTree;
import com.sun.source.doctree.ReturnTree;
import com.sun.source.doctree.SeeTree;
import com.sun.source.doctree.SerialDataTree;
import com.sun.source.doctree.SerialFieldTree;
import com.sun.source.doctree.SerialTree;
import com.sun.source.doctree.SinceTree;
import com.sun.source.doctree.StartElementTree;
import com.sun.source.doctree.SummaryTree;
import com.sun.source.doctree.SystemPropertyTree;
import com.sun.source.doctree.TextTree;
import com.sun.source.doctree.ThrowsTree;
import com.sun.source.doctree.UnknownBlockTagTree;
import com.sun.source.doctree.UnknownInlineTagTree;
import com.sun.source.doctree.UsesTree;
import com.sun.source.doctree.ValueTree;
import com.sun.source.doctree.VersionTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.util.DocTreePath;
import com.sun.source.util.DocTrees;
import com.sun.source.util.SimpleDocTreeVisitor;
import com.sun.source.util.TreePath;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;

/**
 * Turns a Javadoc comment tree into Markdown, resolving links and {@code {@inheritDoc}}.
 */
final class CommentRenderer {

    private final DocTrees trees;
    private final Elements elements;
    private final Set<String> corpus;
    private final Signatures signatures;
    private final String markdownRootRelativeHint;
    private static final Pattern LEFTOVER_LINK = Pattern.compile(
            "\\{@link(?:plain)?\\s+([^}\\s]+)(?:\\s+([^}]+))?\\}");

    /**
     * @param trees javadoc comment trees
     * @param elements javadoc elements
     * @param corpus qualified names documented in this run
     * @param signatures signature helper
     * @param currentMarkdownPath path of the Markdown file being written, relative to {@code markdown/}
     */
    CommentRenderer(
            final DocTrees trees,
            final Elements elements,
            final Set<String> corpus,
            final Signatures signatures,
            final String currentMarkdownPath) {
        this.trees = trees;
        this.elements = elements;
        this.corpus = corpus;
        this.signatures = signatures;
        this.markdownRootRelativeHint = currentMarkdownPath;
    }

    /**
     * Renders the body of an element's comment, without block tags.
     *
     * @param element the documented element
     * @return Markdown body
     */
    String body(final Element element) {
        final DocCommentTree comment = resolvedComment(element, 0);
        if (comment == null) {
            return "";
        }
        return HtmlCommentConverter.toMarkdown(resolveLeftoverLinks(element,
                renderTrees(element, comment, comment.getFullBody())));
    }

    /**
     * Returns the first sentence of an element's comment as plain Markdown.
     *
     * @param element the documented element
     * @return summary sentence
     */
    String summary(final Element element) {
        final DocCommentTree comment = resolvedComment(element, 0);
        if (comment == null) {
            return "";
        }
        final List<? extends DocTree> first = trees.getFirstSentence(comment.getFullBody());
        return HtmlCommentConverter.toMarkdown(resolveLeftoverLinks(element,
                renderTrees(element, comment, first)));
    }

    /**
     * Returns the resolved comment tree. Methods inherit a parent comment when their own
     * comment is empty or only {@code {@inheritDoc}}. Types and constructors keep their own comment.
     *
     * @param element the documented element
     * @param depth recursion guard
     * @return comment tree or {@code null}
     */
    DocCommentTree resolvedComment(final Element element, final int depth) {
        final DocCommentTree own = commentTree(element);
        if (depth > 8) {
            return own;
        }
        if (own != null && !isInheritOnly(own) && !isBlank(own)) {
            return own;
        }
        final Element inherited = inheritedSource(element);
        if (inherited != null && inherited != element) {
            final DocCommentTree parent = resolvedComment(inherited, depth + 1);
            if (parent != null) {
                return parent;
            }
        }
        return own;
    }

    /**
     * Renders a list of doc trees to Markdown.
     *
     * @param element the element that owns the comment
     * @param comment the comment tree
     * @param nodes trees to render
     * @return Markdown
     */
    String renderTrees(final Element element, final DocCommentTree comment, final List<? extends DocTree> nodes) {
        final StringBuilder out = new StringBuilder();
        final RenderVisitor visitor = new RenderVisitor(element, comment, out);
        for (final DocTree node : nodes) {
            node.accept(visitor, null);
        }
        return resolveLeftoverLinks(element, out.toString());
    }

    /**
     * Resolves {@code {@link}} text that the comment parser left in place, including {@code this#member}.
     * Unresolved tags stay in the source form.
     */
    private String resolveLeftoverLinks(final Element owner, final String text) {
        if (text == null || !text.contains("{@link")) {
            return text == null ? "" : text;
        }
        final Matcher matcher = LEFTOVER_LINK.matcher(text);
        final StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            final String signature = matcher.group(1);
            final String label = matcher.group(2) == null || matcher.group(2).isBlank()
                    ? signature
                    : matcher.group(2).trim();
            final String rendered = new RenderVisitor(owner, null, new StringBuilder())
                    .renderResolved(signature, label);
            matcher.appendReplacement(out, Matcher.quoteReplacement(rendered));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /**
     * Returns block tags of a given kind from the resolved comment.
     *
     * @param element the documented element
     * @param kind the tag kind
     * @return matching tags
     */
    List<DocTree> blockTags(final Element element, final DocTree.Kind kind) {
        final DocCommentTree comment = resolvedComment(element, 0);
        final List<DocTree> tags = new ArrayList<>();
        if (comment == null) {
            return tags;
        }
        for (final DocTree tag : comment.getBlockTags()) {
            if (tag.getKind() == kind) {
                tags.add(tag);
            }
        }
        return tags;
    }

    /**
     * Returns the comment tree when the element has a source path.
     */
    private DocCommentTree commentTree(final Element element) {
        if (element == null || trees.getPath(element) == null) {
            return null;
        }
        return trees.getDocCommentTree(element);
    }

    /**
     * Returns whether the comment body is only {@code {@inheritDoc}}.
     */
    private boolean isInheritOnly(final DocCommentTree comment) {
        boolean sawInherit = false;
        for (final DocTree node : comment.getFullBody()) {
            if (node.getKind() == DocTree.Kind.INHERIT_DOC) {
                sawInherit = true;
            } else if (node.getKind() == DocTree.Kind.TEXT && node.toString().isBlank()) {
                continue;
            } else {
                return false;
            }
        }
        return sawInherit;
    }

    /**
     * Returns whether the comment has no body and no block tags.
     */
    private boolean isBlank(final DocCommentTree comment) {
        return comment.getFullBody().isEmpty() && comment.getBlockTags().isEmpty();
    }

    /**
     * Finds the superclass or interface method that can supply a missing method comment.
     * Types and constructors do not inherit comments.
     */
    private Element inheritedSource(final Element element) {
        if (!(element instanceof ExecutableElement executable)
                || executable.getKind() != ElementKind.METHOD) {
            return null;
        }
        final Element enclosing = executable.getEnclosingElement();
        if (!(enclosing instanceof TypeElement type)) {
            return null;
        }
        final List<TypeElement> parents = new ArrayList<>();
        if (type.getSuperclass() instanceof DeclaredType superDeclared
                && superDeclared.asElement() instanceof TypeElement superType) {
            parents.add(superType);
        }
        for (final TypeMirror iface : type.getInterfaces()) {
            if (iface instanceof DeclaredType declared && declared.asElement() instanceof TypeElement ifaceType) {
                parents.add(ifaceType);
            }
        }
        for (final TypeElement parent : parents) {
            for (final Element member : elements.getAllMembers(parent)) {
                if (member instanceof ExecutableElement candidate
                        && sameExecutable(executable, candidate)
                        && hasOwnComment(candidate)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    /**
     * Returns whether the element has its own non-empty comment.
     */
    private boolean hasOwnComment(final Element element) {
        final DocCommentTree comment = commentTree(element);
        return comment != null && (!comment.getFullBody().isEmpty() || !comment.getBlockTags().isEmpty());
    }

    /**
     * Returns whether two executables have the same kind, name, and erased parameter types.
     * Constructors never match methods, even when both take no arguments.
     */
    private boolean sameExecutable(final ExecutableElement left, final ExecutableElement right) {
        if (left.getKind() != right.getKind()) {
            return false;
        }
        if (!left.getSimpleName().equals(right.getSimpleName())) {
            return false;
        }
        if (left.getParameters().size() != right.getParameters().size()) {
            return false;
        }
        for (int i = 0; i < left.getParameters().size(); i++) {
            if (!signatures.erasedQualified(left.getParameters().get(i).asType())
                    .equals(signatures.erasedQualified(right.getParameters().get(i).asType()))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Resolves a {@code {@link}} or {@code @see} signature, including imports and {@code #member} targets.
     *
     * @param owner the element whose comment contains the reference
     * @param signature the reference text, such as {@code Contentlet} or {@code #find(String)}
     * @return the referenced element, or {@code null} when it cannot be resolved
     */
    private Element resolveBySignature(final Element owner, final String signature) {
        if (signature == null || signature.isBlank()) {
            return enclosingType(owner);
        }
        final int hash = signature.indexOf('#');
        final String typeName = hash < 0 ? signature.trim() : signature.substring(0, hash).trim();
        final String memberSig = hash < 0 ? null : signature.substring(hash + 1).trim();
        final TypeElement type;
        if (typeName.isEmpty() || "this".equals(typeName)) {
            type = enclosingType(owner);
        } else {
            type = resolveTypeName(owner, typeName);
        }
        if (type == null) {
            return null;
        }
        if (memberSig == null || memberSig.isEmpty()) {
            return type;
        }
        final Element member = resolveMember(type, memberSig);
        if (member != null) {
            return member;
        }
        if (typeName.isEmpty() || "this".equals(typeName)) {
            final Element imported = resolveStaticImportedMember(type, memberSig);
            if (imported != null) {
                return imported;
            }
        }
        return type;
    }

    /**
     * Looks up a {@code #member} name on a static import of the current type.
     */
    private Element resolveStaticImportedMember(final TypeElement ownerType, final String memberSig) {
        final TreePath path = trees.getPath(ownerType);
        if (path == null) {
            return null;
        }
        final int paren = memberSig.indexOf('(');
        final String name = (paren < 0 ? memberSig : memberSig.substring(0, paren)).trim();
        for (final ImportTree imported : path.getCompilationUnit().getImports()) {
            if (!imported.isStatic()) {
                continue;
            }
            final String qualified = imported.getQualifiedIdentifier().toString();
            if (qualified.endsWith(".*")) {
                final TypeElement importedType = elements.getTypeElement(qualified.substring(0, qualified.length() - 2));
                if (importedType != null) {
                    final Element member = resolveMember(importedType, memberSig);
                    if (member != null) {
                        return member;
                    }
                }
            } else if (qualified.endsWith("." + name)) {
                final TypeElement importedType = elements.getTypeElement(
                        qualified.substring(0, qualified.length() - name.length() - 1));
                if (importedType != null) {
                    final Element member = resolveMember(importedType, memberSig);
                    if (member != null) {
                        return member;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Looks up a type by fully qualified name, same package, import, {@code java.lang}, or nesting.
     */
    private TypeElement resolveTypeName(final Element owner, final String typeName) {
        final TypeElement direct = elements.getTypeElement(typeName);
        if (direct != null) {
            return direct;
        }
        final TypeElement ownerType = enclosingType(owner);
        if (ownerType == null) {
            return null;
        }
        final String pkg = elements.getPackageOf(ownerType).getQualifiedName().toString();
        if (!pkg.isEmpty()) {
            final TypeElement samePackage = elements.getTypeElement(pkg + "." + typeName);
            if (samePackage != null) {
                return samePackage;
            }
        }
        final TypeElement imported = resolveImportedType(ownerType, typeName);
        if (imported != null) {
            return imported;
        }
        final TypeElement javaLang = elements.getTypeElement("java.lang." + typeName);
        if (javaLang != null) {
            return javaLang;
        }
        return elements.getTypeElement(ownerType.getQualifiedName() + "." + typeName);
    }

    /**
     * Resolves a simple or nested name through the compilation unit imports of {@code ownerType}.
     */
    private TypeElement resolveImportedType(final TypeElement ownerType, final String typeName) {
        final TreePath path = trees.getPath(ownerType);
        if (path == null) {
            return null;
        }
        final CompilationUnitTree unit = path.getCompilationUnit();
        final int dot = typeName.indexOf('.');
        final String simple = dot < 0 ? typeName : typeName.substring(0, dot);
        final String nested = dot < 0 ? null : typeName.substring(dot + 1);
        for (final ImportTree imported : unit.getImports()) {
            if (imported.isStatic()) {
                continue;
            }
            final String qualified = imported.getQualifiedIdentifier().toString();
            if (qualified.endsWith(".*")) {
                final String candidate = qualified.substring(0, qualified.length() - 1) + typeName;
                final TypeElement found = elements.getTypeElement(candidate);
                if (found != null) {
                    return found;
                }
            } else if (qualified.endsWith("." + simple) || qualified.equals(simple)) {
                final String candidate = nested == null ? qualified : qualified + "." + nested;
                final TypeElement found = elements.getTypeElement(candidate);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Finds a field, constructor, or method named by a {@code #member} signature.
     */
    private Element resolveMember(final TypeElement type, final String memberSig) {
        final int paren = memberSig.indexOf('(');
        final String name = (paren < 0 ? memberSig : memberSig.substring(0, paren)).trim();
        final List<String> params = paren < 0 ? null : splitParams(memberSig.substring(paren + 1,
                memberSig.endsWith(")") ? memberSig.length() - 1 : memberSig.length()));
        final boolean constructor = "<init>".equals(name) || name.equals(type.getSimpleName().toString());
        Element firstMatch = null;
        for (final Element member : elements.getAllMembers(type)) {
            if (constructor) {
                if (member.getKind() == ElementKind.CONSTRUCTOR && member instanceof ExecutableElement executable
                        && (params == null || paramsMatch(executable, params))) {
                    return executable;
                }
                continue;
            }
            if (!member.getSimpleName().contentEquals(name)) {
                continue;
            }
            if (member instanceof ExecutableElement executable) {
                if (params != null && !paramsMatch(executable, params)) {
                    continue;
                }
                if (params != null) {
                    return executable;
                }
                if (firstMatch == null) {
                    firstMatch = executable;
                }
            } else if (params == null && (member instanceof VariableElement
                    || member.getKind() == ElementKind.ENUM_CONSTANT
                    || member.getKind() == ElementKind.FIELD)) {
                return member;
            }
        }
        return firstMatch;
    }

    /**
     * Splits a {@code {@link}} parameter list on commas that are not inside generics.
     */
    private static List<String> splitParams(final String raw) {
        final List<String> params = new ArrayList<>();
        if (raw == null || raw.isBlank()) {
            return params;
        }
        final StringBuilder current = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < raw.length(); i++) {
            final char ch = raw.charAt(i);
            if (ch == '<') {
                depth++;
            } else if (ch == '>') {
                depth = Math.max(0, depth - 1);
            }
            if (ch == ',' && depth == 0) {
                params.add(current.toString().trim());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        if (!current.isEmpty()) {
            params.add(current.toString().trim());
        }
        return params;
    }

    /**
     * Returns whether the executable parameters match the names written in a {@code {@link}} signature.
     */
    private boolean paramsMatch(final ExecutableElement executable, final List<String> params) {
        final List<? extends VariableElement> declared = executable.getParameters();
        if (declared.size() != params.size()) {
            return false;
        }
        for (int i = 0; i < declared.size(); i++) {
            if (!simpleParamName(signatures.erasedQualified(declared.get(i).asType()))
                    .equals(simpleParamName(params.get(i)))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Reduces a parameter type to the simple name used in Javadoc links.
     */
    private static String simpleParamName(final String type) {
        String value = type == null ? "" : type.trim();
        final int generic = value.indexOf('<');
        if (generic >= 0) {
            value = value.substring(0, generic);
        }
        value = value.replace("...", "[]");
        final int lastDot = value.lastIndexOf('.');
        if (lastDot >= 0) {
            value = value.substring(lastDot + 1);
        }
        return value;
    }

    private final class RenderVisitor extends SimpleDocTreeVisitor<Void, Void> {
        private final Element owner;
        private final DocCommentTree comment;
        private final StringBuilder out;

        /**
         * @param owner the element whose comment is being rendered
         * @param comment the resolved comment tree
         * @param out destination buffer
         */
        private RenderVisitor(final Element owner, final DocCommentTree comment, final StringBuilder out) {
            this.owner = owner;
            this.comment = comment;
            this.out = out;
        }

        @Override
        public Void visitText(final TextTree node, final Void unused) {
            out.append(node.getBody());
            return null;
        }

        @Override
        public Void visitLink(final LinkTree node, final Void unused) {
            final String fallback = node.getReference() == null ? "" : node.getReference().getSignature();
            out.append(renderReference(node, node.getLabel().isEmpty()
                    ? fallback
                    : renderTrees(owner, comment, node.getLabel())));
            return null;
        }

        @Override
        public Void visitLiteral(final LiteralTree node, final Void unused) {
            final String body = node.getBody().getBody();
            if (node.getKind() == DocTree.Kind.CODE) {
                out.append('`').append(body.replace("`", "'")).append('`');
            } else {
                out.append(body);
            }
            return null;
        }

        @Override
        public Void visitInheritDoc(final InheritDocTree node, final Void unused) {
            final Element inherited = inheritedSource(owner);
            if (inherited != null) {
                out.append(CommentRenderer.this.body(inherited));
            }
            return null;
        }

        @Override
        public Void visitStartElement(final StartElementTree node, final Void unused) {
            out.append('<').append(node.getName());
            for (final DocTree attr : node.getAttributes()) {
                out.append(' ').append(attr);
            }
            out.append(node.isSelfClosing() ? "/>" : ">");
            return null;
        }

        @Override
        public Void visitEndElement(final EndElementTree node, final Void unused) {
            out.append("</").append(node.getName()).append('>');
            return null;
        }

        @Override
        public Void visitEntity(final EntityTree node, final Void unused) {
            out.append(node.getName().toString().startsWith("&")
                    ? node.getName()
                    : "&" + node.getName() + ";");
            return null;
        }

        @Override
        public Void visitSee(final SeeTree node, final Void unused) {
            if (!node.getReference().isEmpty()) {
                out.append(renderReference(node.getReference().get(0), node.getReference().get(0).toString()));
            }
            return null;
        }

        @Override
        public Void visitReference(final ReferenceTree node, final Void unused) {
            out.append(renderReference(node, node.getSignature()));
            return null;
        }

        @Override
        public Void visitErroneous(final ErroneousTree node, final Void unused) {
            out.append(node.getBody());
            return null;
        }

        @Override
        public Void visitUnknownInlineTag(final UnknownInlineTagTree node, final Void unused) {
            out.append(renderTrees(owner, comment, node.getContent()));
            return null;
        }

        @Override
        protected Void defaultAction(final DocTree node, final Void unused) {
            out.append(node.toString());
            return null;
        }

        @Override
        public Void visitComment(final CommentTree node, final Void unused) {
            return null;
        }

        @Override
        public Void visitAuthor(final AuthorTree node, final Void unused) {
            return null;
        }

        @Override
        public Void visitDeprecated(final DeprecatedTree node, final Void unused) {
            out.append(renderTrees(owner, comment, node.getBody()));
            return null;
        }

        @Override
        public Void visitDocRoot(final DocRootTree node, final Void unused) {
            return null;
        }

        @Override
        public Void visitHidden(final HiddenTree node, final Void unused) {
            return null;
        }

        @Override
        public Void visitIdentifier(final IdentifierTree node, final Void unused) {
            out.append(node.getName());
            return null;
        }

        @Override
        public Void visitIndex(final IndexTree node, final Void unused) {
            out.append(renderTrees(owner, comment, node.getDescription()));
            return null;
        }

        @Override
        public Void visitParam(final ParamTree node, final Void unused) {
            out.append(renderTrees(owner, comment, node.getDescription()));
            return null;
        }

        @Override
        public Void visitProvides(final ProvidesTree node, final Void unused) {
            return null;
        }

        @Override
        public Void visitReturn(final ReturnTree node, final Void unused) {
            out.append(renderTrees(owner, comment, node.getDescription()));
            return null;
        }

        @Override
        public Void visitSerial(final SerialTree node, final Void unused) {
            return null;
        }

        @Override
        public Void visitSerialData(final SerialDataTree node, final Void unused) {
            return null;
        }

        @Override
        public Void visitSerialField(final SerialFieldTree node, final Void unused) {
            return null;
        }

        @Override
        public Void visitSince(final SinceTree node, final Void unused) {
            out.append(renderTrees(owner, comment, node.getBody()));
            return null;
        }

        @Override
        public Void visitSummary(final SummaryTree node, final Void unused) {
            out.append(renderTrees(owner, comment, node.getSummary()));
            return null;
        }

        @Override
        public Void visitSystemProperty(final SystemPropertyTree node, final Void unused) {
            out.append('`').append(node.getPropertyName()).append('`');
            return null;
        }

        @Override
        public Void visitThrows(final ThrowsTree node, final Void unused) {
            out.append(renderTrees(owner, comment, node.getDescription()));
            return null;
        }

        @Override
        public Void visitUnknownBlockTag(final UnknownBlockTagTree node, final Void unused) {
            out.append(renderTrees(owner, comment, node.getContent()));
            return null;
        }

        @Override
        public Void visitUses(final UsesTree node, final Void unused) {
            return null;
        }

        /**
         * Writes the constant named by {@code {@value}}, matching the HTML Javadocs.
         * An unresolved reference stays as the source signature.
         */
        @Override
        public Void visitValue(final ValueTree node, final Void unused) {
            final String signature = node.getReference() == null ? "" : node.getReference().getSignature();
            final Element target = node.getReference() == null
                    ? owner
                    : CommentRenderer.this.resolveBySignature(owner, signature);
            if (target instanceof VariableElement variable && variable.getConstantValue() != null) {
                out.append(formatConstant(variable.getConstantValue()));
                return null;
            }
            out.append(signature);
            return null;
        }

        /**
         * Formats a compile-time constant the way the HTML Javadocs print {@code {@value}}.
         */
        private String formatConstant(final Object value) {
            if (value instanceof String text) {
                return '"' + text + '"';
            }
            if (value instanceof Character character) {
                return "'" + character + "'";
            }
            return String.valueOf(value);
        }

        @Override
        public Void visitVersion(final VersionTree node, final Void unused) {
            return null;
        }

        @Override
        public Void visitAttribute(final AttributeTree node, final Void unused) {
            out.append(node.getName()).append("=\"").append(node.getValue()).append('"');
            return null;
        }

        /**
         * Turns a resolved reference into a Markdown link or inline code.
         * Unresolved references keep the source text so malformed tags stay visible.
         */
        private String renderReference(final DocTree node, final String label) {
            final ReferenceTree reference = referenceOf(node);
            final String signature = reference == null ? null : reference.getSignature();
            final var treePath = trees.getPath(owner);
            final DocTree lookup = reference == null ? node : reference;
            final DocTreePath path = treePath == null || lookup == null
                    ? null
                    : DocTreePath.getPath(treePath, comment, lookup);
            Element referenced = path == null ? null : trees.getElement(path);
            if (signature != null && (referenced == null
                    || (signature.contains("#") && referenced instanceof TypeElement))) {
                final Element fallback = CommentRenderer.this.resolveBySignature(owner, signature);
                if (fallback != null) {
                    referenced = fallback;
                }
            }
            final String text = label == null || label.isBlank()
                    ? (referenced == null
                    ? (signature == null ? "" : signature)
                    : referenced.getSimpleName().toString())
                    : label;
            if (referenced == null) {
                return text.isBlank() ? "" : "`" + text + "`";
            }
            if (referenced.getModifiers().contains(Modifier.PRIVATE)) {
                return "`" + text + "`";
            }
            final TypeElement type = referenced instanceof TypeElement typeElement
                    ? typeElement
                    : enclosingType(referenced);
            if (type == null) {
                return text.isBlank() ? "" : "`" + text + "`";
            }
            final String qualified = type.getQualifiedName().toString();
            if (corpus.contains(qualified)) {
                final String target = markdownPath(type);
                final String relative = relativeLink(markdownRootRelativeHint, target);
                final String fragment = fragmentOf(type, referenced);
                return "[" + text + "](" + relative + fragment + ")";
            }
            if (isJdk(type)) {
                return "[" + text + "](" + jdkUrl(type, referenced) + ")";
            }
            return "`" + text + "`";
        }

        /**
         * Renders a leftover {@code {@link}} signature that the parser did not turn into a tree.
         */
        private String renderResolved(final String signature, final String label) {
            final Element referenced = CommentRenderer.this.resolveBySignature(owner, signature);
            if (referenced == null) {
                return "{@link " + signature + (label.equals(signature) ? "" : " " + label) + "}";
            }
            final TypeElement type = referenced instanceof TypeElement typeElement
                    ? typeElement
                    : enclosingType(referenced);
            if (type == null) {
                return "{@link " + signature + (label.equals(signature) ? "" : " " + label) + "}";
            }
            final String qualified = type.getQualifiedName().toString();
            final String text = label;
            if (referenced.getModifiers().contains(Modifier.PRIVATE)) {
                return "`" + text + "`";
            }
            if (corpus.contains(qualified)) {
                final String target = markdownPath(type);
                final String relative = relativeLink(markdownRootRelativeHint, target);
                return "[" + text + "](" + relative + fragmentOf(type, referenced) + ")";
            }
            if (isJdk(type)) {
                return "[" + text + "](" + jdkUrl(type, referenced) + ")";
            }
            return "`" + text + "`";
        }

        /**
         * Returns the {@link ReferenceTree} inside a link, see tag, or bare reference.
         */
        private ReferenceTree referenceOf(final DocTree node) {
            if (node instanceof ReferenceTree reference) {
                return reference;
            }
            if (node instanceof LinkTree link) {
                return link.getReference();
            }
            if (node instanceof SeeTree see && !see.getReference().isEmpty()
                    && see.getReference().get(0) instanceof ReferenceTree reference) {
                return reference;
            }
            return null;
        }

        /**
         * Returns the Markdown fragment for a member reference, or an empty string for a type.
         */
        private String fragmentOf(final TypeElement type, final Element referenced) {
            if (referenced instanceof ExecutableElement executable) {
                return "#" + encodeFragment(signatures.anchor(type, executable));
            }
            if (referenced instanceof VariableElement field) {
                return "#" + encodeFragment(field.getSimpleName().toString());
            }
            return "";
        }

        /**
         * Encodes {@code <} and {@code >} so constructor anchors survive Markdown and HTML conversion.
         */
        private String encodeFragment(final String anchor) {
            return anchor.replace("<", "%3C").replace(">", "%3E");
        }
    }

    /**
     * Returns the type that owns {@code element}.
     */
    private static TypeElement enclosingType(final Element element) {
        Element current = element;
        while (current != null && !(current instanceof TypeElement)) {
            current = current.getEnclosingElement();
        }
        return (TypeElement) current;
    }

    /**
     * Returns the Markdown path for a type, relative to {@code markdown/}.
     */
    static String markdownPath(final TypeElement type) {
        final String pkg = packagePath(type);
        final String file = nestedFileName(type) + ".md";
        return pkg.isEmpty() ? file : pkg + "/" + file;
    }

    /**
     * Returns the HTML-style dotted file name, such as {@code Contentlet.ContentletHashMap}.
     */
    static String nestedFileName(final TypeElement type) {
        final List<String> parts = new ArrayList<>();
        Element current = type;
        while (current instanceof TypeElement nested) {
            parts.add(0, nested.getSimpleName().toString());
            current = nested.getEnclosingElement();
        }
        return String.join(".", parts);
    }

    /**
     * Returns the package directory for a type, using the outer type for nested types.
     */
    static String packagePath(final TypeElement type) {
        TypeElement outer = type;
        while (outer.getEnclosingElement() instanceof TypeElement parent) {
            outer = parent;
        }
        final String qualified = outer.getQualifiedName().toString();
        final int lastDot = qualified.lastIndexOf('.');
        return lastDot < 0 ? "" : qualified.substring(0, lastDot).replace('.', '/');
    }

    /**
     * Returns the HTML file name for a type.
     */
    static String htmlFileName(final TypeElement type) {
        return nestedFileName(type) + ".html";
    }

    /**
     * Returns a relative link between two Markdown files.
     */
    private static String relativeLink(final String fromFile, final String toFile) {
        final PathParts from = PathParts.of(fromFile);
        final PathParts to = PathParts.of(toFile);
        int shared = 0;
        while (shared < from.dirs.size() && shared < to.dirs.size()
                && from.dirs.get(shared).equals(to.dirs.get(shared))) {
            shared++;
        }
        final StringBuilder link = new StringBuilder();
        for (int i = shared; i < from.dirs.size(); i++) {
            link.append("../");
        }
        for (int i = shared; i < to.dirs.size(); i++) {
            link.append(to.dirs.get(i)).append('/');
        }
        link.append(to.file);
        return link.isEmpty() ? to.file : link.toString();
    }

    /**
     * Returns whether the type belongs to a named {@code java.*} or {@code jdk.*} module.
     * Servlet, JAX-RS, and other {@code javax.*} libraries are not JDK documentation.
     */
    private boolean isJdk(final TypeElement type) {
        final var module = elements.getModuleOf(type);
        if (module == null || module.isUnnamed()) {
            return false;
        }
        final String moduleName = module.getQualifiedName().toString();
        return moduleName.startsWith("java.") || moduleName.startsWith("jdk.");
    }

    /**
     * Returns the Oracle JDK 25 documentation URL used by the HTML Javadocs.
     */
    private String jdkUrl(final TypeElement type, final Element referenced) {
        final var module = elements.getModuleOf(type);
        final String moduleName = module.getQualifiedName().toString();
        final String pkg = elements.getPackageOf(type).getQualifiedName().toString().replace('.', '/');
        final String file = nestedFileName(type) + ".html";
        final String base = "https://docs.oracle.com/en/java/javase/25/docs/api/"
                + moduleName + "/" + pkg + "/" + file;
        if (referenced instanceof ExecutableElement executable) {
            return base + "#" + signatures.anchor(type, executable).replace("<", "%3C").replace(">", "%3E");
        }
        return base;
    }

    private record PathParts(List<String> dirs, String file) {
        /**
         * Splits a slash-separated path into directories and file name.
         */
        static PathParts of(final String path) {
            final String normalized = path.replace('\\', '/');
            final int slash = normalized.lastIndexOf('/');
            if (slash < 0) {
                return new PathParts(List.of(), normalized);
            }
            return new PathParts(List.of(normalized.substring(0, slash).split("/")), normalized.substring(slash + 1));
        }
    }
}
