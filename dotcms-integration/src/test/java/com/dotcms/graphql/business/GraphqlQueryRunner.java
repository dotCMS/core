package com.dotcms.graphql.business;

import com.dotcms.graphql.DotGraphQLContext;
import com.dotcms.graphql.UnmatchedTypeConditionInstrumentation;
import com.dotmarketing.business.APILocator;
import com.liferay.portal.model.User;
import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.GraphQLError;
import graphql.execution.instrumentation.Instrumentation;
import graphql.execution.instrumentation.InstrumentationContext;
import graphql.execution.instrumentation.SimpleInstrumentation;
import graphql.execution.instrumentation.parameters.InstrumentationFieldFetchParameters;
import graphql.schema.GraphQLSchema;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs real GraphQL queries against the live schema from an integration test.
 *
 * <p>Before this existed, no integration test executed a query — {@code GraphqlAPITest} only
 * inspects the shape of the schema, so the only place a query's actual <b>values</b> were
 * asserted was the Postman collection. That left a gap: a change could keep every type and field
 * in place while quietly altering what a field returns, and nothing in the Java test suite would
 * notice.
 *
 * <p>The context matters. {@code FileFieldDataFetcher} and friends read the calling user from
 * {@link DotGraphQLContext} via {@code environment.getContext()}, so a query executed without one
 * resolves nothing. That is why every execution here is given a context carrying the user.
 *
 * <p>Not a test class — named so surefire/failsafe do not try to run it.
 */
public class GraphqlQueryRunner {

    private GraphqlQueryRunner() {
    }

    /**
     * Executes {@code query} as {@code user} against the current schema.
     *
     * @return the raw result, errors included — callers that want a failure to be loud should use
     * {@link #executeAndExpectSuccess(String, User)} instead.
     */
    public static ExecutionResult execute(final String query, final User user) throws Exception {
        return execute(query, user, null);
    }

    /**
     * Executes {@code query} as {@code user} against the current schema, with {@code request} as
     * the HTTP request of the context, so a data fetcher that looks at the request (its page mode,
     * its headers) sees the one an HTTP caller would send.
     *
     * @param query   the GraphQL query
     * @param user    the user the query runs as
     * @param request the HTTP request to put in the context, or {@code null} for none
     * @return the raw result, errors included
     */
    public static ExecutionResult execute(final String query, final User user,
            final HttpServletRequest request) throws Exception {
        final GraphQLSchema schema = APILocator.getGraphqlAPI().getSchema(user);
        final DotGraphQLContext.Builder builder = DotGraphQLContext.createServletContext()
                .with(user);
        if (null != request) {
            builder.with(request);
        }
        final DotGraphQLContext context = builder.build();

        final ExecutionInput input = ExecutionInput.newExecutionInput()
                .query(query)
                .context(context)
                .build();

        return GraphQL.newGraphQL(schema).build().execute(input);
    }

    /**
     * Executes {@code query} and returns its {@code data}, failing with the GraphQL errors in the
     * message if the query did not succeed. Use this when the query is expected to work — a bare
     * {@code NullPointerException} on the data map tells you nothing about why.
     */
    public static Map<String, Object> executeAndExpectSuccess(final String query, final User user)
            throws Exception {
        return executeAndExpectSuccess(query, user, null);
    }

    /**
     * Executes {@code query} with {@code request} as the context's HTTP request and returns its
     * {@code data}, failing with the GraphQL errors in the message if the query did not succeed.
     *
     * @param query   the GraphQL query
     * @param user    the user the query runs as
     * @param request the HTTP request to put in the context, or {@code null} for none
     * @return the data map of the result
     */
    public static Map<String, Object> executeAndExpectSuccess(final String query, final User user,
            final HttpServletRequest request) throws Exception {
        final ExecutionResult result = execute(query, user, request);
        final List<GraphQLError> errors = result.getErrors();
        if (errors != null && !errors.isEmpty()) {
            throw new AssertionError("GraphQL query failed: " + errors + "\nQuery was:\n" + query);
        }
        return result.getData();
    }

    /**
     * Executes {@code query} with the warning instrumentation attached, exactly as the HTTP path
     * does, and returns the whole result so a caller can read {@code extensions}.
     */
    public static ExecutionResult executeWithWarnings(final String query, final User user)
            throws Exception {
        final GraphQLSchema schema = APILocator.getGraphqlAPI().getSchema(user);
        final DotGraphQLContext context = DotGraphQLContext.createServletContext()
                .with(user).build();

        return GraphQL.newGraphQL(schema)
                .instrumentation(new UnmatchedTypeConditionInstrumentation())
                .build()
                .execute(ExecutionInput.newExecutionInput().query(query).context(context).build());
    }

    /**
     * @return the warnings a query produced, empty when it produced none
     */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> warningsOf(final ExecutionResult result) {
        if (null == result.getExtensions()) {
            return List.of();
        }
        final Object warnings = result.getExtensions().get("warnings");
        return null == warnings ? List.of() : (List<Map<String, Object>>) warnings;
    }

    /**
     * Executes {@code query} and counts how many times {@code fieldName} was fetched.
     *
     * <p>Exists to prove a cost property rather than a behavioural one: reading many properties of
     * one referenced asset must not resolve that asset many times. graphql-java calls a field's
     * DataFetcher once per occurrence of the field in the query, and the properties beneath it are
     * read from the object that fetcher returned — so the count stays at one however many
     * properties are selected. A design that re-derived the asset per property would show up here
     * immediately.
     */
    public static int countFieldFetches(final String query, final User user,
            final String fieldName) throws Exception {
        final GraphQLSchema schema = APILocator.getGraphqlAPI().getSchema(user);
        final DotGraphQLContext context = DotGraphQLContext.createServletContext()
                .with(user).build();
        final AtomicInteger fetches = new AtomicInteger();

        final Instrumentation counter = new SimpleInstrumentation() {
            @Override
            public InstrumentationContext<Object> beginFieldFetch(
                    final InstrumentationFieldFetchParameters parameters) {
                if (fieldName.equals(parameters.getExecutionStepInfo().getField().getName())) {
                    fetches.incrementAndGet();
                }
                return super.beginFieldFetch(parameters);
            }
        };

        final ExecutionResult result = GraphQL.newGraphQL(schema).instrumentation(counter).build()
                .execute(ExecutionInput.newExecutionInput().query(query).context(context).build());

        if (result.getErrors() != null && !result.getErrors().isEmpty()) {
            throw new AssertionError("GraphQL query failed: " + result.getErrors()
                    + "\nQuery was:\n" + query);
        }
        return fetches.get();
    }

    /**
     * Executes {@code query} expecting it to be rejected, and returns the errors.
     *
     * @throws AssertionError if the query unexpectedly succeeded
     */
    public static List<GraphQLError> executeAndExpectFailure(final String query, final User user)
            throws Exception {
        final ExecutionResult result = execute(query, user);
        final List<GraphQLError> errors = result.getErrors();
        if (errors == null || errors.isEmpty()) {
            throw new AssertionError("Expected the query to be rejected, but it succeeded:\n" + query);
        }
        return errors;
    }
}
