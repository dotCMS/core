package com.dotcms.content.index.migration.vtl.source;

import static com.dotcms.content.index.migration.vtl.source.VersionRows.string;

import com.dotcms.ai.workflow.OpenAIContentPromptActionlet;
import com.dotcms.business.CloseDBIfOpened;
import com.dotcms.content.index.migration.vtl.CodePiece;
import com.dotcms.content.index.migration.vtl.CodePiece.Version;
import com.dotcms.content.index.migration.vtl.ObjectRef;
import com.dotcms.content.index.migration.vtl.Store;
import com.dotmarketing.common.db.DotConnect;
import com.dotmarketing.exception.DotDataException;
import com.dotmarketing.portlets.workflows.actionlet.CommentOnWorkflowActionlet;
import com.dotmarketing.portlets.workflows.actionlet.EmailActionlet;
import com.dotmarketing.portlets.workflows.actionlet.MoveContentActionlet;
import com.dotmarketing.portlets.workflows.actionlet.NotifyAssigneeActionlet;
import com.dotmarketing.portlets.workflows.actionlet.NotifyUsersActionlet;
import com.dotmarketing.portlets.workflows.actionlet.SendFormEmailActionlet;
import com.dotmarketing.portlets.workflows.actionlet.SetValueActionlet;
import com.dotmarketing.portlets.workflows.actionlet.VelocityScriptActionlet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Velocity kept in workflow step parameters ({@code workflow_action_class_pars}): the Velocity
 * script step, and the steps whose parameters are rendered as Velocity. The store is
 * unversioned: one piece per parameter, named by scheme, action and action id.
 * {@code OpenAIAutoTagActionlet} is not read: its prompt is a constant in
 * {@code OpenAIAutoTagRunner}, not a step parameter.
 */
public class WorkflowStepSource implements CodeSource {

    /** Every parameter of the step is rendered. */
    private static final Set<String> ALL_KEYS = Collections.emptySet();

    /** Step class name → the parameter keys rendered as Velocity ({@link #ALL_KEYS}: every key). */
    private static final Map<String, Set<String>> VELOCITY_KEYS = Map.of(
            VelocityScriptActionlet.class.getName(), Set.of("script"),
            EmailActionlet.class.getName(), Set.of("condition", "toEmail", "toName", "fromEmail",
                    "fromName", "emailSubject", "emailBody"),
            SendFormEmailActionlet.class.getName(), ALL_KEYS,
            NotifyUsersActionlet.class.getName(), Set.of("emails", "emailSubject", "emailBody"),
            NotifyAssigneeActionlet.class.getName(), Set.of("emailSubject", "emailBody"),
            CommentOnWorkflowActionlet.class.getName(), Set.of("comment"),
            SetValueActionlet.class.getName(), Set.of("value"),
            MoveContentActionlet.class.getName(), Set.of("path"),
            OpenAIContentPromptActionlet.class.getName(), Set.of("openAIPrompt"));

    private static final String SQL = "select ac.id, ac.clazz, p.key, p.value,"
            + " a.id as action_id, a.name as action_name, s.name as scheme_name"
            + " from workflow_action_class ac"
            + " join workflow_action_class_pars p on p.workflow_action_class_id = ac.id"
            + " join workflow_action a on a.id = ac.action_id"
            + " join workflow_scheme s on s.id = a.scheme_id"
            + " where ac.clazz in (" + String.join(",", Collections.nCopies(VELOCITY_KEYS.size(), "?")) + ")"
            + " and p.value is not null";

    /** {@inheritDoc} */
    @Override
    public Store store() {
        return Store.WORKFLOW_STEP;
    }

    /**
     * Reads every step parameter that is rendered as Velocity.
     *
     * @return the pieces, one per parameter
     * @throws DotDataException when the database cannot be read
     */
    @Override
    @CloseDBIfOpened
    public List<CodePiece> read() throws DotDataException {
        final DotConnect dotConnect = new DotConnect().setSQL(SQL);
        VELOCITY_KEYS.keySet().forEach(dotConnect::addParam);
        final List<CodePiece> pieces = new ArrayList<>();
        for (final Map<String, Object> row : dotConnect.loadObjectResults()) {
            final String clazz = string(row, "clazz");
            final String key = string(row, "key");
            final String code = string(row, "value");
            final Set<String> keys = VELOCITY_KEYS.get(clazz);
            if (code.isBlank() || !(keys.isEmpty() || keys.contains(key))) {
                continue;
            }
            final ObjectRef object = new ObjectRef(Store.WORKFLOW_STEP,
                    clazz.substring(clazz.lastIndexOf('.') + 1), string(row, "id"), null,
                    string(row, "scheme_name") + " / " + string(row, "action_name")
                            + " (" + string(row, "action_id") + ")");
            pieces.add(CodePiece.of(object, key, Version.NONE, null, null, code, null));
        }
        return pieces;
    }
}
