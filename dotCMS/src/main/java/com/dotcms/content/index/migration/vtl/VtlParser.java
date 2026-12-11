package com.dotcms.content.index.migration.vtl;

import com.dotcms.rendering.velocity.util.VelocityUtil;
import java.io.StringReader;
import java.util.UUID;
import org.apache.velocity.runtime.parser.ParseException;
import org.apache.velocity.runtime.parser.node.SimpleNode;

/**
 * Parses Velocity for the audit without rendering it. Each call uses a unique template name and
 * {@code dumpNamespace=false}, so parsing never registers or clears a macro and cannot change how
 * any page renders (research R9). The tree it returns has not been through {@code init()}: names
 * and positions must be read from its tokens.
 */
final class VtlParser {

    private VtlParser() {
    }

    /**
     * Parses one piece of code.
     *
     * @param code the Velocity source
     * @return the root of the uninitialised tree
     * @throws ParseException when the code is not valid Velocity
     */
    static SimpleNode parse(final String code) throws ParseException {
        return VelocityUtil.getEngine().getRuntimeServices()
                .parse(new StringReader(code), "vtl-audit-" + UUID.randomUUID(), false);
    }
}
