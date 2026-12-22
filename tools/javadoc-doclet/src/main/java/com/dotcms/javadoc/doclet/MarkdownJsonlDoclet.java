package com.dotcms.javadoc.doclet;

import com.sun.source.doctree.DeprecatedTree;
import com.sun.source.doctree.DocTree;
import com.sun.source.doctree.ParamTree;
import com.sun.source.doctree.ReturnTree;
import com.sun.source.doctree.SeeTree;
import com.sun.source.doctree.SinceTree;
import com.sun.source.doctree.ThrowsTree;
import com.sun.source.util.DocTrees;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic;
import jdk.javadoc.doclet.Doclet;
import jdk.javadoc.doclet.DocletEnvironment;
import jdk.javadoc.doclet.Reporter;

/**
 * Doclet that writes per-type Markdown, per-type JSONL, and the two corpus indexes.
 * HTML generation stays on the standard doclet in a separate javadoc run.
 */
public final class MarkdownJsonlDoclet implements Doclet {

    private Reporter reporter;
    private Path outputDirectory = Path.of(".");
    private String version = "SNAPSHOT";
    private String baseUrl = "";
    private DocTrees trees;
    private Elements elements;

    /**
     * {@inheritDoc}
     */
    @Override
    public void init(final Locale locale, final Reporter reporter) {
        this.reporter = reporter;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getName() {
        return "DotcmsMarkdownJsonl";
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latest();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Set<? extends Option> getSupportedOptions() {
        return Set.of(
                new SimpleOption("-d", true, "Output directory", "<dir>", args ->
                        outputDirectory = Path.of(args.get(0))),
                new SimpleOption("-dotcmsVersion", true, "Release version written into the twins", "<version>", args ->
                        version = args.get(0)),
                new SimpleOption("-dotcmsBaseUrl", true, "Public javadocs base URL", "<url>", args ->
                        baseUrl = trimSlash(args.get(0))),
                new SimpleOption("--dotcms-version", true, "Release version written into the twins", "<version>", args ->
                        version = args.get(0)),
                new SimpleOption("--dotcms-base-url", true, "Public javadocs base URL", "<url>", args ->
                        baseUrl = trimSlash(args.get(0)))
        );
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean run(final DocletEnvironment environment) {
        try {
            generate(environment);
            return true;
        } catch (final Exception e) {
            reporter.print(Diagnostic.Kind.ERROR, "Markdown/JSONL doclet failed: " + e);
            e.printStackTrace();
            return false;
        }
    }

    /**
     * Writes Markdown, JSONL, and the two indexes for every documented source type.
     */
    private void generate(final DocletEnvironment environment) throws IOException {
        final DocTrees trees = environment.getDocTrees();
        this.elements = environment.getElementUtils();
        final Signatures signatures = new Signatures(environment.getTypeUtils());
        final List<TypeElement> types = documentedTypes(environment);
        final Set<String> corpus = types.stream()
                .map(type -> type.getQualifiedName().toString())
                .collect(Collectors.toCollection(LinkedHashSet::new));

        final List<String> typeIndex = new ArrayList<>();
        final List<String> memberIndex = new ArrayList<>();

        int failures = 0;
        for (final TypeElement type : types) {
            try {
                writeType(environment, trees, signatures, corpus, type, typeIndex, memberIndex);
            } catch (final Exception e) {
                failures++;
                reporter.print(Diagnostic.Kind.ERROR,
                        "Failed to write " + type.getQualifiedName() + ": " + e);
                e.printStackTrace();
            }
        }
        if (failures > 0) {
            throw new IOException("Failed to write " + failures + " types");
        }

        Utf8Files.write(outputDirectory.resolve("types.jsonl"), String.join("\n", typeIndex) + "\n");
        Utf8Files.write(outputDirectory.resolve("members.jsonl"), String.join("\n", memberIndex) + "\n");
        reporter.print(Diagnostic.Kind.NOTE,
                "Wrote Markdown and JSONL for " + types.size() + " types to " + outputDirectory);
    }

    /**
     * Writes one type's Markdown and JSONL files and appends its index rows.
     */
    private void writeType(
            final DocletEnvironment environment,
            final DocTrees trees,
            final Signatures signatures,
            final Set<String> corpus,
            final TypeElement type,
            final List<String> typeIndex,
            final List<String> memberIndex) throws IOException {
        final String markdownRel = CommentRenderer.markdownPath(type);
        final String jsonlRel = markdownRel.substring(0, markdownRel.length() - 3) + ".jsonl";
        final CommentRenderer comments = new CommentRenderer(
                trees, environment.getElementUtils(), corpus, signatures, markdownRel);

        final String htmlUrl = htmlUrl(type);
        final String markdownUrl = baseUrl + "/markdown/" + markdownRel;
        final String jsonlUrl = baseUrl + "/jsonl/" + jsonlRel;
        final String qualified = type.getQualifiedName().toString();
        final String pkg = packageName(type);

        Utf8Files.write(outputDirectory.resolve("markdown").resolve(markdownRel),
                markdown(type, comments, signatures, corpus, htmlUrl, pkg, qualified));

        final List<String> jsonlLines = new ArrayList<>();
        jsonlLines.add(Json.object(typeRecord(type, comments, htmlUrl, markdownUrl, pkg, qualified)));

        for (final Element member : documentedMembers(type)) {
            final Map<String, Object> record = memberRecord(
                    environment, comments, signatures, type, member, htmlUrl);
            jsonlLines.add(Json.object(record));
            memberIndex.add(Json.object(memberIndexRecord(record)));
        }

        Utf8Files.write(outputDirectory.resolve("jsonl").resolve(jsonlRel),
                String.join("\n", jsonlLines) + "\n");

        final Map<String, Object> index = new LinkedHashMap<>();
        index.put("version", version);
        index.put("package", pkg);
        index.put("name", type.getSimpleName().toString());
        index.put("qualified", qualified);
        index.put("typeKind", typeKind(type));
        index.put("html", htmlUrl);
        index.put("markdown", markdownUrl);
        index.put("jsonl", jsonlUrl);
        typeIndex.add(Json.object(index));
    }

    /**
     * Builds the Markdown twin for one type, including YAML front matter.
     */
    private String markdown(
            final TypeElement type,
            final CommentRenderer comments,
            final Signatures signatures,
            final Set<String> corpus,
            final String htmlUrl,
            final String pkg,
            final String qualified) {
        final StringBuilder out = new StringBuilder();
        out.append("---\n");
        out.append("title: ").append(yaml(type.getSimpleName().toString())).append('\n');
        out.append("kind: ").append(typeKind(type)).append('\n');
        out.append("package: ").append(pkg).append('\n');
        out.append("qualified: ").append(qualified).append('\n');
        out.append("version: ").append(version).append('\n');
        out.append("canonical: ").append(htmlUrl).append('\n');
        out.append("---\n\n");
        out.append("# ").append(type.getSimpleName()).append("\n\n");
        out.append("`").append(typeSignature(type, signatures)).append("`\n\n");

        final String body = comments.body(type);
        if (!body.isBlank()) {
            out.append(body).append("\n\n");
        }
        appendTypeParams(out, comments, type);
        appendDocTags(out, type, comments);

        final List<TypeElement> nested = ElementFilter.typesIn(type.getEnclosedElements()).stream()
                .filter(this::visible)
                .sorted(Comparator.comparing(t -> t.getSimpleName().toString()))
                .toList();
        if (!nested.isEmpty()) {
            out.append("## Nested types\n\n");
            for (final TypeElement child : nested) {
                final String target = relativeMarkdown(CommentRenderer.markdownPath(type),
                        CommentRenderer.markdownPath(child));
                out.append("- [").append(child.getSimpleName()).append("](").append(target).append(")\n");
            }
            out.append('\n');
        }

        appendMemberGroup(out, "Enum constants", type, ElementKind.ENUM_CONSTANT, comments, signatures);
        appendMemberGroup(out, "Fields", type, ElementKind.FIELD, comments, signatures);
        appendMemberGroup(out, "Constructors", type, ElementKind.CONSTRUCTOR, comments, signatures);
        appendMemberGroup(out, "Methods", type, ElementKind.METHOD, comments, signatures);
        return out.toString();
    }

    /**
     * Appends deprecation, since, and see-also tags for a type or member.
     */
    private void appendDocTags(final StringBuilder out, final Element element, final CommentRenderer comments) {
        if (isDeprecated(element)) {
            out.append("**Deprecated.**");
            final String deprecated = renderTags(comments, element, DocTree.Kind.DEPRECATED);
            if (!deprecated.isBlank()) {
                out.append(' ').append(deprecated);
            }
            out.append("\n\n");
        }
        final String since = renderTags(comments, element, DocTree.Kind.SINCE);
        if (!since.isBlank()) {
            out.append("**Since:** ").append(since).append("\n\n");
        }
        final List<DocTree> sees = comments.blockTags(element, DocTree.Kind.SEE);
        if (!sees.isEmpty()) {
            out.append("**See also**\n\n");
            for (final DocTree see : sees) {
                out.append("- ").append(HtmlCommentConverter.toMarkdown(comments.renderTrees(
                        element, comments.resolvedComment(element, 0),
                        ((SeeTree) see).getReference()))).append('\n');
            }
            out.append('\n');
        }
    }

    /**
     * Appends one Markdown section for fields, constructors, methods, or enum constants.
     * Each section starts with the HTML anchor used by member links.
     */
    private void appendMemberGroup(
            final StringBuilder out,
            final String heading,
            final TypeElement type,
            final ElementKind kind,
            final CommentRenderer comments,
            final Signatures signatures) {
        final List<Element> members = documentedMembers(type).stream()
                .filter(member -> member.getKind() == kind)
                .toList();
        if (members.isEmpty()) {
            return;
        }
        out.append("## ").append(heading).append("\n\n");
        for (final Element member : members) {
            out.append("<a id=\"").append(htmlId(signatures.anchor(type, member))).append("\"></a>\n");
            out.append("### ").append(signatures.display(type, member)).append("\n\n");
            if (member instanceof ExecutableElement executable) {
                out.append("`").append(executableSignature(type, executable, signatures)).append("`\n\n");
            } else if (member instanceof VariableElement field) {
                out.append("`").append(signatures.simple(field.asType())).append(' ')
                        .append(field.getSimpleName()).append("`\n\n");
            }
            final String body = comments.body(member);
            if (!body.isBlank()) {
                out.append(body).append("\n\n");
            }
            appendTypeParams(out, comments, member);
            appendParamList(out, comments, member);
            appendReturn(out, comments, member);
            appendThrows(out, comments, member);
            appendDocTags(out, member, comments);
        }
    }

    /**
     * Appends {@code @param} descriptions when the member comment has them.
     */
    private void appendParamList(final StringBuilder out, final CommentRenderer comments, final Element member) {
        final List<DocTree> params = comments.blockTags(member, DocTree.Kind.PARAM).stream()
                .filter(tag -> !((ParamTree) tag).isTypeParameter())
                .toList();
        if (params.isEmpty()) {
            return;
        }
        out.append("Parameters:\n\n");
        for (final DocTree tag : params) {
            final ParamTree param = (ParamTree) tag;
            out.append("- `").append(param.getName()).append("`");
            final String description = comments.renderTrees(member, comments.resolvedComment(member, 0),
                    param.getDescription());
            if (!description.isBlank()) {
                out.append(" — ").append(HtmlCommentConverter.toMarkdown(description));
            }
            out.append('\n');
        }
        out.append('\n');
    }

    /**
     * Appends the {@code @return} description when the member comment has one.
     */
    private void appendReturn(final StringBuilder out, final CommentRenderer comments, final Element member) {
        final List<DocTree> returns = comments.blockTags(member, DocTree.Kind.RETURN);
        if (returns.isEmpty()) {
            return;
        }
        final ReturnTree tag = (ReturnTree) returns.get(0);
        final String description = HtmlCommentConverter.toMarkdown(comments.renderTrees(
                member, comments.resolvedComment(member, 0), tag.getDescription()));
        if (description.isBlank()) {
            return;
        }
        out.append("Returns: ").append(description).append("\n\n");
    }

    /**
     * Appends {@code @throws} and {@code @exception} descriptions when present.
     */
    private void appendThrows(final StringBuilder out, final CommentRenderer comments, final Element member) {
        final List<DocTree> thrown = new ArrayList<>();
        thrown.addAll(comments.blockTags(member, DocTree.Kind.THROWS));
        thrown.addAll(comments.blockTags(member, DocTree.Kind.EXCEPTION));
        if (thrown.isEmpty()) {
            return;
        }
        out.append("Throws:\n\n");
        for (final DocTree tag : thrown) {
            final ThrowsTree throwsTree = (ThrowsTree) tag;
            out.append("- `").append(throwsTree.getExceptionName()).append("`");
            final String description = comments.renderTrees(member, comments.resolvedComment(member, 0),
                    throwsTree.getDescription());
            if (!description.isBlank()) {
                out.append(" — ").append(HtmlCommentConverter.toMarkdown(description));
            }
            out.append('\n');
        }
        out.append('\n');
    }

    /**
     * Builds the first JSONL record for a type, including the full comment body.
     */
    private Map<String, Object> typeRecord(
            final TypeElement type,
            final CommentRenderer comments,
            final String htmlUrl,
            final String markdownUrl,
            final String pkg,
            final String qualified) {
        final Map<String, Object> record = new LinkedHashMap<>();
        record.put("kind", "type");
        record.put("version", version);
        record.put("package", pkg);
        record.put("name", type.getSimpleName().toString());
        record.put("qualified", qualified);
        record.put("typeKind", typeKind(type));
        record.put("deprecated", isDeprecated(type));
        record.put("summary", comments.summary(type));
        record.put("doc", comments.body(type));
        record.put("typeParams", typeParams(comments, type));
        record.put("html", htmlUrl);
        record.put("markdown", markdownUrl);
        return record;
    }

    /**
     * Builds one member record for the per-type JSONL file.
     */
    private Map<String, Object> memberRecord(
            final DocletEnvironment environment,
            final CommentRenderer comments,
            final Signatures signatures,
            final TypeElement owner,
            final Element member,
            final String htmlUrl) {
        final String anchor = signatures.anchor(owner, member);
        final Map<String, Object> record = new LinkedHashMap<>();
        record.put("kind", memberKind(member));
        record.put("version", version);
        record.put("owner", owner.getQualifiedName().toString());
        record.put("name", member.getKind() == ElementKind.CONSTRUCTOR
                ? owner.getSimpleName().toString()
                : member.getSimpleName().toString());
        record.put("signature", signatures.display(owner, member));
        record.put("anchor", anchor);
        record.put("qualified", owner.getQualifiedName() + "#" + anchor);
        record.put("modifiers", member.getModifiers().stream()
                .map(Modifier::toString)
                .sorted()
                .toList());
        record.put("deprecated", isDeprecated(member));
        record.put("deprecatedDoc", isDeprecated(member)
                ? renderTags(comments, member, DocTree.Kind.DEPRECATED)
                : "");
        record.put("summary", comments.summary(member));
        record.put("doc", comments.body(member));
        if (member instanceof ExecutableElement executable) {
            record.put("typeParams", typeParams(comments, executable));
            record.put("params", params(comments, signatures, executable));
            if (executable.getKind() == ElementKind.METHOD) {
                final Map<String, Object> returns = new LinkedHashMap<>();
                returns.put("type", signatures.simple(executable.getReturnType()));
                returns.put("doc", returnDoc(comments, executable));
                record.put("returns", returns);
            }
            record.put("throws", throwsList(comments, signatures, executable));
        } else if (member instanceof VariableElement field) {
            record.put("type", signatures.simple(field.asType()));
        }
        record.put("html", htmlUrl + "#" + anchor);
        return record;
    }

    /**
     * Builds one {@code members.jsonl} row: the type name, the member identity, and the summary.
     * The release lives in the folder, and the JSONL URL lives once on {@code types.jsonl}.
     */
    private Map<String, Object> memberIndexRecord(final Map<String, Object> member) {
        final Map<String, Object> index = new LinkedHashMap<>();
        index.put("owner", member.get("owner"));
        index.put("name", member.get("name"));
        index.put("signature", member.get("signature"));
        index.put("anchor", member.get("anchor"));
        index.put("kind", member.get("kind"));
        index.put("deprecated", member.get("deprecated"));
        index.put("summary", plainSummary(String.valueOf(member.getOrDefault("summary", ""))));
        return index;
    }

    /**
     * Turns a member summary into a single plain-text line for {@code members.jsonl} search.
     */
    private static String plainSummary(final String summary) {
        if (summary == null || summary.isBlank() || "null".equals(summary)) {
            return "";
        }
        final StringBuilder plain = new StringBuilder();
        int i = 0;
        while (i < summary.length()) {
            if (summary.charAt(i) == '[') {
                final int close = summary.indexOf("](", i + 1);
                final int end = close < 0 ? -1 : markdownLinkEnd(summary, close + 2);
                if (close > i && end > close) {
                    plain.append(summary, i + 1, close);
                    i = end + 1;
                    continue;
                }
            }
            plain.append(summary.charAt(i));
            i++;
        }
        return plain.toString().replace("`", "").replaceAll("\\s+", " ").trim();
    }

    /**
     * Finds the closing parenthesis of a Markdown link destination, including nested parentheses.
     *
     * @param text the summary text
     * @param destStart index of the first destination character
     * @return the closing index, or {@code -1}
     */
    private static int markdownLinkEnd(final String text, final int destStart) {
        int depth = 0;
        for (int i = destStart; i < text.length(); i++) {
            final char ch = text.charAt(i);
            if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                if (depth == 0) {
                    return i;
                }
                depth--;
            }
        }
        return -1;
    }

    /**
     * Appends type-parameter documentation for a type or executable.
     */
    private void appendTypeParams(final StringBuilder out, final CommentRenderer comments, final Element element) {
        final List<Map<String, Object>> params = typeParams(comments, element);
        if (params.isEmpty()) {
            return;
        }
        out.append("Type parameters:\n\n");
        for (final Map<String, Object> param : params) {
            out.append("- `").append(param.get("name")).append("`");
            final String description = String.valueOf(param.getOrDefault("doc", ""));
            if (!description.isBlank()) {
                out.append(" — ").append(description);
            }
            out.append('\n');
        }
        out.append('\n');
    }

    /**
     * Returns declared type parameters and any {@code @param} text for them.
     */
    private List<Map<String, Object>> typeParams(final CommentRenderer comments, final Element element) {
        final List<? extends TypeParameterElement> declared;
        if (element instanceof TypeElement type) {
            declared = type.getTypeParameters();
        } else if (element instanceof ExecutableElement executable) {
            declared = executable.getTypeParameters();
        } else {
            return List.of();
        }
        if (declared.isEmpty()) {
            return List.of();
        }
        final Map<String, String> docs = new LinkedHashMap<>();
        for (final DocTree tag : comments.blockTags(element, DocTree.Kind.PARAM)) {
            final ParamTree param = (ParamTree) tag;
            if (param.isTypeParameter()) {
                docs.put(param.getName().toString(), HtmlCommentConverter.toMarkdown(
                        comments.renderTrees(element, comments.resolvedComment(element, 0),
                                param.getDescription())));
            }
        }
        final List<Map<String, Object>> rows = new ArrayList<>();
        for (final var parameter : declared) {
            final Map<String, Object> row = new LinkedHashMap<>();
            final String name = parameter.getSimpleName().toString();
            row.put("name", name);
            row.put("doc", docs.getOrDefault(name, ""));
            rows.add(row);
        }
        return rows;
    }

    /**
     * Builds the parameter list for a constructor or method record.
     */
    private List<Map<String, Object>> params(
            final CommentRenderer comments,
            final Signatures signatures,
            final ExecutableElement executable) {
        final List<Map<String, Object>> params = new ArrayList<>();
        final Map<String, String> docs = new LinkedHashMap<>();
        for (final DocTree tag : comments.blockTags(executable, DocTree.Kind.PARAM)) {
            final ParamTree param = (ParamTree) tag;
            docs.put(param.getName().toString(), HtmlCommentConverter.toMarkdown(
                    comments.renderTrees(executable, comments.resolvedComment(executable, 0),
                            param.getDescription())));
        }
        for (final VariableElement parameter : executable.getParameters()) {
            final Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", parameter.getSimpleName().toString());
            row.put("type", signatures.simple(parameter.asType()));
            row.put("doc", docs.getOrDefault(parameter.getSimpleName().toString(), ""));
            params.add(row);
        }
        return params;
    }

    /**
     * Builds the thrown-type list for a constructor or method record.
     */
    private List<Map<String, Object>> throwsList(
            final CommentRenderer comments,
            final Signatures signatures,
            final ExecutableElement executable) {
        final List<Map<String, Object>> thrown = new ArrayList<>();
        final Map<String, String> docs = new LinkedHashMap<>();
        final List<DocTree> tags = new ArrayList<>();
        tags.addAll(comments.blockTags(executable, DocTree.Kind.THROWS));
        tags.addAll(comments.blockTags(executable, DocTree.Kind.EXCEPTION));
        for (final DocTree tag : tags) {
            final ThrowsTree throwsTree = (ThrowsTree) tag;
            docs.put(throwsTree.getExceptionName().toString(), HtmlCommentConverter.toMarkdown(
                    comments.renderTrees(executable, comments.resolvedComment(executable, 0),
                            throwsTree.getDescription())));
        }
        final Set<String> written = new LinkedHashSet<>();
        for (final var thrownType : executable.getThrownTypes()) {
            final Map<String, Object> row = new LinkedHashMap<>();
            final String simple = signatures.simple(thrownType);
            row.put("type", simple);
            row.put("doc", docs.getOrDefault(simple, docs.getOrDefault(thrownType.toString(), "")));
            thrown.add(row);
            written.add(simple);
            written.add(thrownType.toString());
        }
        for (final Map.Entry<String, String> tag : docs.entrySet()) {
            if (written.contains(tag.getKey()) || written.contains(simpleName(tag.getKey()))) {
                continue;
            }
            final Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", simpleName(tag.getKey()));
            row.put("doc", tag.getValue());
            thrown.add(row);
            written.add(tag.getKey());
        }
        return thrown;
    }

    /**
     * Returns the last segment of a possibly qualified type name.
     */
    private static String simpleName(final String type) {
        final int last = type.lastIndexOf('.');
        return last < 0 ? type : type.substring(last + 1);
    }

    /**
     * Returns the {@code @return} text for a method, or an empty string.
     */
    private String returnDoc(final CommentRenderer comments, final ExecutableElement executable) {
        final List<DocTree> returns = comments.blockTags(executable, DocTree.Kind.RETURN);
        if (returns.isEmpty()) {
            return "";
        }
        return HtmlCommentConverter.toMarkdown(comments.renderTrees(
                executable, comments.resolvedComment(executable, 0), ((ReturnTree) returns.get(0)).getDescription()));
    }

    /**
     * Returns the source types this run should document, at package visibility.
     * Classpath types that javadoc also loaded are skipped because they have no source tree.
     */
    private List<TypeElement> documentedTypes(final DocletEnvironment environment) {
        this.trees = environment.getDocTrees();
        final Map<String, TypeElement> types = new LinkedHashMap<>();
        for (final Element element : environment.getIncludedElements()) {
            collectTypes(element, types);
        }
        return types.values().stream()
                .sorted(Comparator.comparing(type -> type.getQualifiedName().toString()))
                .toList();
    }

    /**
     * Adds {@code element} and its nested types when they are visible source types.
     */
    private void collectTypes(final Element element, final Map<String, TypeElement> types) {
        if (element instanceof TypeElement type && visible(type) && type.getQualifiedName().length() > 0
                && trees.getPath(type) != null) {
            types.putIfAbsent(type.getQualifiedName().toString(), type);
            for (final TypeElement nested : ElementFilter.typesIn(type.getEnclosedElements())) {
                collectTypes(nested, types);
            }
        } else if (element instanceof PackageElement pkg) {
            for (final Element enclosed : pkg.getEnclosedElements()) {
                collectTypes(enclosed, types);
            }
        }
    }

    /**
     * Returns the package-visible members that belong in the twins.
     */
    private List<Element> documentedMembers(final TypeElement type) {
        final List<Element> members = new ArrayList<>();
        for (final Element enclosed : type.getEnclosedElements()) {
            if (!visible(enclosed)) {
                continue;
            }
            switch (enclosed.getKind()) {
                case ENUM_CONSTANT, FIELD, CONSTRUCTOR, METHOD -> members.add(enclosed);
                default -> {
                }
            }
        }
        return members;
    }

    /**
     * Package visibility matches the HTML run: everything except private members.
     */
    private boolean visible(final Element element) {
        final Set<Modifier> modifiers = element.getModifiers();
        return !modifiers.contains(Modifier.PRIVATE);
    }

    /**
     * Returns whether the element is deprecated by annotation or by an {@code @deprecated} tag.
     */
    private boolean isDeprecated(final Element element) {
        if (elements != null && elements.isDeprecated(element)) {
            return true;
        }
        return element.getAnnotation(Deprecated.class) != null
                || element.getAnnotationMirrors().stream()
                .anyMatch(mirror -> mirror.getAnnotationType().toString().equals("java.lang.Deprecated"));
    }

    /**
     * Returns the JSON {@code typeKind} value for a type.
     */
    private String typeKind(final TypeElement type) {
        return switch (type.getKind()) {
            case INTERFACE -> "interface";
            case ENUM -> "enum";
            case ANNOTATION_TYPE -> "annotation";
            case RECORD -> "record";
            default -> "class";
        };
    }

    /**
     * Returns the JSON {@code kind} value for a member.
     */
    private String memberKind(final Element member) {
        return switch (member.getKind()) {
            case FIELD -> "field";
            case CONSTRUCTOR -> "constructor";
            case ENUM_CONSTANT -> "enum-constant";
            default -> "method";
        };
    }

    /**
     * Returns a short declaration line for the Markdown heading body.
     */
    private String typeSignature(final TypeElement type, final Signatures signatures) {
        final StringBuilder out = new StringBuilder();
        type.getModifiers().stream()
                .filter(modifier -> modifier != Modifier.PUBLIC)
                .forEach(modifier -> out.append(modifier).append(' '));
        if (type.getModifiers().contains(Modifier.PUBLIC)) {
            out.insert(0, "public ");
        }
        out.append(typeKind(type)).append(' ').append(type.getSimpleName());
        if (!type.getTypeParameters().isEmpty()) {
            out.append(type.getTypeParameters().stream()
                    .map(Object::toString)
                    .collect(Collectors.joining(", ", "<", ">")));
        }
        if (type.getSuperclass() != null
                && type.getKind() == ElementKind.CLASS
                && !"java.lang.Object".equals(type.getSuperclass().toString())) {
            out.append(" extends ").append(signatures.simple(type.getSuperclass()));
        }
        if (!type.getInterfaces().isEmpty()) {
            out.append(type.getKind() == ElementKind.INTERFACE ? " extends " : " implements ");
            out.append(type.getInterfaces().stream()
                    .map(signatures::simple)
                    .collect(Collectors.joining(", ")));
        }
        return out.toString().trim();
    }

    /**
     * Returns the Markdown signature line for a constructor or method.
     */
    private String executableSignature(
            final TypeElement owner, final ExecutableElement executable, final Signatures signatures) {
        final StringBuilder out = new StringBuilder();
        executable.getModifiers().forEach(modifier -> out.append(modifier).append(' '));
        if (executable.getKind() == ElementKind.METHOD) {
            out.append(signatures.simple(executable.getReturnType())).append(' ');
        }
        out.append(signatures.display(owner, executable));
        return out.toString().trim();
    }

    /**
     * Returns the public HTML URL for a type.
     */
    private String htmlUrl(final TypeElement type) {
        final String pkg = CommentRenderer.packagePath(type);
        final String file = CommentRenderer.htmlFileName(type);
        return (pkg.isEmpty() ? baseUrl + "/" + file : baseUrl + "/" + pkg + "/" + file);
    }

    /**
     * Returns the package name, walking out of nested types when needed.
     */
    private static String packageName(final TypeElement type) {
        final String qualified = type.getQualifiedName().toString();
        final int last = qualified.lastIndexOf('.');
        if (last < 0) {
            return "";
        }
        // Nested types keep the outer package, not Outer.Inner.
        final String withoutNested = qualified.substring(0, last);
        return withoutNested.contains(".") && Character.isUpperCase(withoutNested.charAt(withoutNested.lastIndexOf('.') + 1))
                ? packageNameFromOuter(type)
                : withoutNested;
    }

    /**
     * Returns the package of the outermost enclosing type.
     */
    private static String packageNameFromOuter(final TypeElement type) {
        Element current = type;
        while (current.getEnclosingElement() instanceof TypeElement parent) {
            current = parent;
        }
        final String qualified = ((TypeElement) current).getQualifiedName().toString();
        final int last = qualified.lastIndexOf('.');
        return last < 0 ? "" : qualified.substring(0, last);
    }

    /**
     * Renders {@code @since} or {@code @deprecated} tag text from the resolved comment.
     */
    private String renderTags(final CommentRenderer comments, final Element element, final DocTree.Kind kind) {
        final List<DocTree> tags = comments.blockTags(element, kind);
        if (tags.isEmpty()) {
            return "";
        }
        if (kind == DocTree.Kind.SINCE) {
            return HtmlCommentConverter.toMarkdown(comments.renderTrees(element, comments.resolvedComment(element, 0),
                    ((SinceTree) tags.get(0)).getBody()));
        }
        if (kind == DocTree.Kind.DEPRECATED) {
            return HtmlCommentConverter.toMarkdown(comments.renderTrees(element, comments.resolvedComment(element, 0),
                    ((DeprecatedTree) tags.get(0)).getBody()));
        }
        return "";
    }

    /**
     * Escapes a Javadoc anchor so it can be used as an HTML {@code id}.
     * Constructor anchors contain {@code <} and {@code >}.
     *
     * @param anchor the HTML fragment, such as {@code find(java.lang.String)}
     * @return the escaped id text
     */
    private static String htmlId(final String anchor) {
        return anchor.replace("&", "&amp;")
                .replace("\"", "&quot;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    /**
     * Returns a relative Markdown link from one twin to another.
     */
    private static String relativeMarkdown(final String from, final String to) {
        return relativize(from, to);
    }

    /**
     * Builds a relative path between two files under {@code markdown/}.
     */
    private static String relativize(final String fromFile, final String toFile) {
        final String[] from = fromFile.split("/");
        final String[] to = toFile.split("/");
        int shared = 0;
        while (shared < from.length - 1 && shared < to.length - 1 && from[shared].equals(to[shared])) {
            shared++;
        }
        final StringBuilder link = new StringBuilder();
        for (int i = shared; i < from.length - 1; i++) {
            link.append("../");
        }
        for (int i = shared; i < to.length; i++) {
            if (i > shared) {
                link.append('/');
            }
            link.append(to[i]);
        }
        return link.toString();
    }

    /**
     * Quotes a YAML scalar when it contains characters that would break the header.
     */
    private static String yaml(final String value) {
        return value.contains(":") || value.contains("#") ? "\"" + value + "\"" : value;
    }

    /**
     * Drops a trailing slash so URL joins stay stable.
     */
    private static String trimSlash(final String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    /**
     * Minimal javadoc option adapter.
     */
    private record SimpleOption(
            String name,
            boolean hasArg,
            String description,
            String parameters,
            java.util.function.Consumer<List<String>> consumer) implements Option {

        /**
         * {@inheritDoc}
         */
        @Override
        public int getArgumentCount() {
            return hasArg ? 1 : 0;
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getDescription() {
            return description;
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public Kind getKind() {
            return Kind.STANDARD;
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public List<String> getNames() {
            return List.of(name);
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public String getParameters() {
            return parameters;
        }

        /**
         * {@inheritDoc}
         */
        @Override
        public boolean process(final String option, final List<String> arguments) {
            consumer.accept(arguments);
            return true;
        }
    }
}
