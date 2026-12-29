# Javadoc Markdown and JSONL doclet

Release-only doclet that reads the same `dotcms-core` sources as the HTML Javadocs and writes Markdown and JSONL twins beside them. The HTML run stays `./mvnw javadoc:javadoc -pl :dotcms-core`. This module is not on that sourcepath and is not part of the running product.

## Output

Written into the HTML output directory, then uploaded with it under `/docs/{version}/javadocs/`:

| Path | Contents |
|---|---|
| `markdown/.../Type.md` | One readable page per type |
| `jsonl/.../Type.jsonl` | First line is the type, including `summary`, the full `doc`, and `typeParams`; each later line is one member |
| `types.jsonl` | One line per type, with HTML, Markdown, and JSONL URLs |
| `members.jsonl` | One line per member: `owner`, `name`, `signature`, `anchor`, `kind`, `deprecated`, `summary` |

Nested types use the HTML dotted file name, for example `Contentlet.ContentletHashMap.md`. Package visibility matches the HTML run.

`members.jsonl` does not repeat the release version or the JSONL URL. The version is the folder. The URL is on the matching `types.jsonl` row. A lookup tool joins those two files and returns one member.

Member identity follows the HTML anchors: erased parameter types, no spaces, and type-variable names such as `T`. Example: `find(java.lang.String,com.liferay.portal.model.User,boolean)` and `marshal(T)`. The display `signature` uses simple names: `find(String, User, boolean)`.

`members.jsonl` summaries are plain text on one line so the index can be searched without opening each type file.

Comments are emitted from the source Javadoc. `{@link}`, `{@code}`, `{@literal}`, `{@value}`, and `{@inheritDoc}` are resolved. Markdown member sections carry the same HTML anchors as the Javadoc links. A type in this corpus links to its sibling `.md`. A type in a named `java.*` or `jdk.*` module links to the same Oracle Java 25 URL the HTML uses. Other types, including servlet and JAX-RS, stay inline code.

## Generate locally

HTML must already exist, and `dotcms-core` must be compiled so generated sources are present:

```bash
./mvnw javadoc:javadoc -pl :dotcms-core
./tools/javadoc-doclet/generate.sh VERSION https://static.dotcms.com/docs/VERSION/javadocs ./dotCMS/target/site/apidocs
```

`generate.sh` builds this module, compiles core, runs the doclet, and fails if the twins or indexes are missing.

## Tests

```bash
./mvnw -pl :dotcms-javadoc-doclet -am test
```

The fixture corpus covers overloads, nested types, deprecation, imported `{@link}` targets, same-class `#member` links, `{@code}` generics, `{@value}` constants, member anchors, `{@inheritDoc}`, package-private types, arrays, and varargs.

## Release

The **Generate and Upload Javadocs** step in `.github/workflows/cicd_comp_release-phase.yml` builds and tests this module, runs `generate.sh`, then uploads the folder. Markdown is stored as `text/markdown` and JSONL as `application/x-ndjson`. Java-variant releases still skip the upload.
