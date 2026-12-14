package com.dotcms.ai.api;

import com.dotcms.ai.AiKeys;
import com.dotcms.ai.app.AIModel;
import com.dotcms.ai.app.AIModelType;
import com.dotcms.ai.app.AppConfig;
import com.dotcms.ai.app.AppKeys;
import com.dotcms.ai.app.ConfigService;
import com.dotcms.ai.client.AIProxyClient;
import com.dotcms.ai.db.EmbeddingsDTO;
import com.dotcms.ai.domain.AIResponse;
import com.dotcms.ai.client.JSONObjectAIRequest;
import com.dotcms.ai.domain.Model;
import com.dotcms.ai.exception.DotAIModelNotFoundException;
import com.dotcms.ai.rest.forms.CompletionsForm;
import com.dotcms.ai.util.EncodingUtil;
import com.dotcms.analytics.Util;
import com.dotcms.api.web.HttpServletRequestThreadLocal;
import com.dotcms.mock.request.FakeHttpRequest;
import com.dotcms.mock.response.BaseResponse;
import com.dotcms.rendering.velocity.util.VelocityUtil;
import com.dotmarketing.business.APILocator;
import com.dotmarketing.business.web.WebAPILocator;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import com.dotmarketing.util.json.JSONArray;
import com.dotmarketing.util.json.JSONObject;
import io.vavr.Lazy;
import io.vavr.Tuple2;
import io.vavr.control.Try;
import org.apache.commons.lang3.ArrayUtils;
import org.apache.velocity.context.Context;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * This class implements the CompletionsAPI interface and provides the specific logic for interacting with the AI service.
 * It includes methods for summarizing content based on matching embeddings in dotCMS, generating AI responses based on given prompts, and streaming AI responses.
 * It also provides methods for building request JSON for the AI service and reducing string size to fit the max token size of the model.
 */
public class CompletionsAPIImpl implements CompletionsAPI {

    private static final String DEFAULT_AI_MAX_NUMBER_OF_TOKENS = "AI_DEFAULT_MAX_NUMBER_OF_TOKENS";
    public static final Lazy<Integer> DEFAULT_AI_MAX_NUMBER_OF_TOKENS_VALUE =
            Lazy.of(() -> Config.getIntProperty(DEFAULT_AI_MAX_NUMBER_OF_TOKENS, 16384));

    private final AppConfig config;

    public CompletionsAPIImpl(final AppConfig config) {
        final Lazy<AppConfig> defaultConfig = Lazy.of(() -> ConfigService.INSTANCE.config(
                Try.of(() -> WebAPILocator
                                .getHostWebAPI()
                                .getCurrentHostNoThrow(HttpServletRequestThreadLocal.INSTANCE.getRequest()))
                        .getOrElse(APILocator.systemHost())));
        this.config = Optional.ofNullable(config).orElse(defaultConfig.get());
    }

    @Override
    public JSONObject prompt(final String systemPrompt,
                             final String userPrompt,
                             final String modelIn,
                             final float temperature,
                             final int maxTokens,
                             final String userId) {
        final Model model = config.resolveModelOrThrow(modelIn, AIModelType.TEXT)._2;
        final JSONObject json = new JSONObject();

        if (temperature <= 0) {
            Logger.warn(this.getClass(), "Temperature is " + temperature + ". Set a positive value in providerConfig if unintended.");
        }
        json.put(AiKeys.TEMPERATURE, temperature);
        buildMessages(systemPrompt, userPrompt, json);

        if (maxTokens > 0) {
            json.put(AiKeys.MAX_TOKENS, maxTokens);
        }

        json.put(AiKeys.MODEL, model.getName());

        return raw(json, userId);
    }

    @Override
    public JSONObject summarize(final CompletionsForm summaryRequest) {
        final EmbeddingsDTO searcher = EmbeddingsDTO.from(summaryRequest).build();
        final List<EmbeddingsDTO> localResults = APILocator.getDotAIAPI()
                .getEmbeddingsAPI()
                .getEmbeddingResults(searcher);

        if (localResults.isEmpty()) {
            return new JSONObject(Map.of(AiKeys.ERROR, "no matching content found in the index for your query"));
        }

        // send all this as a json blob to OpenAI
        final JSONObject json = buildRequestJson(summaryRequest, localResults);
        if (json.optBoolean(AiKeys.STREAM, false)) {
            throw new DotRuntimeException("Please use the summarizeStream method to stream results");
        }

        json.put(AiKeys.STREAM, false);
        final String openAiResponse = Try
                .of(() -> sendRequest(config, json, UtilMethods.extractUserIdOrNull(summaryRequest.user)))
                .getOrElseThrow(DotRuntimeException::new)
                .getResponse();
        final JSONObject dotCMSResponse = APILocator.getDotAIAPI()
                .getEmbeddingsAPI()
                .reduceChunksToContent(searcher, localResults);
        dotCMSResponse.put(AiKeys.OPEN_AI_RESPONSE, new JSONObject(openAiResponse));

        return dotCMSResponse;
    }

    @Override
    public void summarizeStream(final CompletionsForm summaryRequest, final OutputStream output) {
        final EmbeddingsDTO searcher = EmbeddingsDTO.from(summaryRequest).build();
        final List<EmbeddingsDTO> localResults = APILocator.getDotAIAPI()
                .getEmbeddingsAPI()
                .getEmbeddingResults(searcher);

        if (localResults.isEmpty()) {
            Try.run(() -> {
                output.write(
                        (new JSONObject(Map.of(AiKeys.ERROR, "no matching content found in the index for your query"))
                                .toString() + "\n")
                                .getBytes());
                output.flush();
            });
            return;
        }

        final JSONObject json = buildRequestJson(summaryRequest, localResults);
        json.put(AiKeys.STREAM, true);
        AIProxyClient.get().callToAI(
                JSONObjectAIRequest.quickText(
                        config,
                        json,
                        UtilMethods.extractUserIdOrNull(summaryRequest.user)),
                output);
    }

    @Override
    public JSONObject raw(final JSONObject json, final String userId) {
        config.debugLogger(this.getClass(), () -> "AI request:" + json.toString(2));

        final String response = sendRequest(config, json, userId).getResponse();
        config.debugLogger(this.getClass(), () -> "AI response:" + response);

        return new JSONObject(response);
    }

    @Override
    public JSONObject raw(final CompletionsForm promptForm) {
        JSONObject jsonObject = buildRequestJson(promptForm);
        return raw(jsonObject, UtilMethods.extractUserIdOrNull(promptForm.user));
    }

    @Override
    public void rawStream(final CompletionsForm promptForm, final OutputStream output) {
        final JSONObject json = buildRequestJson(promptForm);
        json.put(AiKeys.STREAM, true);
        AIProxyClient.get().callToAI(JSONObjectAIRequest.quickText(
                config,
                json,
                UtilMethods.extractUserIdOrNull(promptForm.user)),
                output);
    }

    private AIResponse sendRequest(final AppConfig appConfig, final JSONObject payload, final String userId) {
        return AIProxyClient.get().callToAI(JSONObjectAIRequest.quickText(appConfig, payload, userId));
    }

    private void buildMessages(final String systemPrompt, final String userPrompt, final JSONObject json) {
        final List<Map<String, Object>> messages = new ArrayList<>();
        if (UtilMethods.isSet(systemPrompt)) {
            messages.add(Map.of(AiKeys.ROLE, AiKeys.SYSTEM, AiKeys.CONTENT, systemPrompt));
        }
        messages.add(Map.of(AiKeys.ROLE, AiKeys.USER, AiKeys.CONTENT, userPrompt));
        json.put(AiKeys.MESSAGES, messages);
    }

    /**
     * Builds the request sent to the model for a content-grounded summary. The matching content is
     * untrusted, so it is kept apart from instructions: it is neutralised and placed in a labelled
     * data block that only the text template receives, the system template is rendered without the
     * question or the content, and the system message always ends with a fixed guard instruction.
     * When the content is too long for the model, only the content is shortened, so the data block
     * stays closed and the question is never cut.
     *
     * @param form          the summarize request
     * @param searchResults the matching chunks; left untouched, because the response is built from them
     * @return the request payload for the model
     * @throws DotRuntimeException when there is no question or content, or when the question and the
     *                             templates alone exceed the model's token budget
     */
    private JSONObject buildRequestJson(final CompletionsForm form, final List<EmbeddingsDTO> searchResults) {
        final ResolvedModel resolvedModel = resolveModel(form);

        // aggregate matching results into text
        final StringBuilder supportingContent = new StringBuilder();
        searchResults.forEach(s -> supportingContent.append(s.extractedText).append(" "));
        if (UtilMethods.isEmpty(form.prompt) || UtilMethods.isEmpty(supportingContent.toString())) {
            throw new DotRuntimeException("no prompt or supporting content to summarize found");
        }
        final String content = RetrievedContentPrompt.neutralise(supportingContent.toString());

        final String systemPrompt = RetrievedContentPrompt.withGuard(getSystemPrompt());

        // only the content is shortened to fit; the rendered prompt is never cut
        final int budget = resolvedModel.maxTokens - form.responseLengthTokens - countTokens(systemPrompt);
        final int templateTokens = countTokens(getTextPrompt(form.prompt, RetrievedContentPrompt.wrap("")));
        if (budget - templateTokens <= 0) {
            throw new DotRuntimeException("the question is too long for the model's token budget");
        }
        final String fittedContent = reduceStringToTokenSize(content, budget - templateTokens);
        final String textPrompt = getTextPrompt(form.prompt, RetrievedContentPrompt.wrap(fittedContent));

        final JSONObject json = new JSONObject();
        json.put(AiKeys.STREAM, form.stream);
        json.put(AiKeys.TEMPERATURE, form.temperature);

        buildMessages(systemPrompt, textPrompt, json);

        if (UtilMethods.isSet(form.model)) {
            json.put(AiKeys.MODEL, resolvedModel.name);
        }

        if (UtilMethods.isSet(form.responseFormat)) {
            json.put(AiKeys.RESPONSE_FORMAT, form.responseFormat);
        }

        json.put(AiKeys.MAX_TOKENS, form.responseLengthTokens);

        return json;
    }


    /**
     * Determines the current model and the maximum number of tokens to use when making a request to the OpenAI server.
     * Here's how it works:
     *
     * - First, it checks if a whitelist of allowed models is configured in the DotAI App.
     * - If a whitelist exists:
     *    - It verifies that the model name provided in the request is in the whitelist.
     *    - If it is, the method uses that model and the max number of tokens defined in the DotAI App.
     *    - If it isn't, a {@link DotAIModelNotFoundException} is thrown.
     * - If no whitelist is configured (i.e., it's empty), then:
     *    - The provided model name is used.
     *    - The max number of tokens is taken from the DEFAULT_AI_MAX_NUMBER_OF_TOKENS variable.
     *
     * @param completionsForm
     * @return
     */
    private ResolvedModel resolveModel(final CompletionsForm completionsForm) {
        final AIModel aiModel = config.resolveModel(AIModelType.TEXT);
        final List<Model> models = aiModel.getModels().stream()
                .filter(model -> UtilMethods.isSet(model.getName()))
                .collect(Collectors.toList());

        if (UtilMethods.isSet(models)) {
            if (UtilMethods.isSet(completionsForm.model)) {
                final Tuple2<AIModel, Model> modelTuple = config
                        .resolveModelOrThrow(completionsForm.model, AIModelType.TEXT);
                final int maxTokens = modelTuple._1.getMaxTokens() > 0
                        ? modelTuple._1.getMaxTokens()
                        : DEFAULT_AI_MAX_NUMBER_OF_TOKENS_VALUE.get();
                return new ResolvedModel(modelTuple._2.getName(), maxTokens);
            }
            final int maxTokens = aiModel.getMaxTokens() > 0
                    ? aiModel.getMaxTokens()
                    : DEFAULT_AI_MAX_NUMBER_OF_TOKENS_VALUE.get();
            return new ResolvedModel(aiModel.getCurrentModel(), maxTokens);
        } else if (UtilMethods.isSet(completionsForm.model)) {
            return new ResolvedModel(completionsForm.model, DEFAULT_AI_MAX_NUMBER_OF_TOKENS_VALUE.get());
        } else {
            throw new DotAIModelNotFoundException(
                    "The model is mandatory, you need to set one neither in the dotAPI APP or in the request");
        }
    }

    /**
     * Renders one of the site's completion templates with Velocity.
     *
     * @param key               which template to render
     * @param prompt            the value of {@code $prompt}
     * @param supportingContent the value of {@code $supportingContent}
     * @return the rendered template
     */
    private String renderTemplate(final AppKeys key, final String prompt, final String supportingContent) {
        final String resolvedPrompt = config.getConfig(key);
        final HttpServletRequest requestProxy = new FakeHttpRequest("localhost", "/").request();
        final HttpServletResponse responseProxy = new BaseResponse().response();

        final Context ctx = VelocityUtil.getInstance().getContext(requestProxy, responseProxy);
        ctx.put(AiKeys.PROMPT, prompt);
        ctx.put(AiKeys.SUPPORTING_CONTENT, supportingContent);

        return Try.of(() -> VelocityUtil.eval(resolvedPrompt, ctx)).getOrElseThrow(DotRuntimeException::new);
    }

    /**
     * Renders the site's completion system template. The question and the retrieved content are
     * never given to it: {@code $prompt} and {@code $supportingContent} render empty, so neither can
     * reach the system message.
     *
     * @return the rendered system template, possibly blank
     */
    private String getSystemPrompt() {
        return renderTemplate(AppKeys.COMPLETION_ROLE_PROMPT, "", "");
    }

    /**
     * Renders the site's completion text template, which becomes the user message.
     *
     * @param prompt            the user's question
     * @param supportingContent the retrieved content, already wrapped in its data block
     * @return the rendered text template
     */
    private String getTextPrompt(final String prompt, final String supportingContent) {
        return renderTemplate(AppKeys.COMPLETION_TEXT_PROMPT, prompt, supportingContent);
    }

    private int countTokens(final String testString) {
        return EncodingUtil.get()
                .getEncoding(config, AIModelType.TEXT)
                .map(enc -> enc.countTokens(testString))
                .orElseGet(() -> Math.max(1, testString.length() / 4));
    }

    /**
     * Shortens text to fit the model's token limit by dropping words from the end, about a tenth
     * of the remaining words at a time and always at least one, until it fits or no words are left.
     *
     * @param incomingString the text to shorten
     * @param maxTokenSize   the most tokens the text may use; must be greater than 0
     * @return the text unchanged when it already fits, otherwise its shortened beginning
     */
    private String reduceStringToTokenSize(final String incomingString, final int maxTokenSize) {
        if (maxTokenSize <= 0) {
            throw new DotRuntimeException("maxToken size must be greater than 0");
        }

        int tokenCount = countTokens(incomingString);
        if (tokenCount <= maxTokenSize) {
            return incomingString;
        }

        String[] wordsToKeep = incomingString.trim().split("\\s+");
        String textToKeep = null;
        for (int i = 0; i < 10000; i++) {
            // decrease by 10%
            // at least one word, or a text of four words or fewer would never shrink
            int toRemove = Math.max(1, Math.round(wordsToKeep.length * .1f));

            wordsToKeep = ArrayUtils.subarray(wordsToKeep, 0, wordsToKeep.length - toRemove);
            textToKeep = String.join(" ", wordsToKeep);
            tokenCount = countTokens(textToKeep);
            if (tokenCount < maxTokenSize || wordsToKeep.length == 0) {
                break;
            }
        }

        return textToKeep;
    }

    private JSONObject buildRequestJson(final CompletionsForm form) {
        final AIModel aiModel = config.getModel();
        final int effectiveMaxTokens = aiModel.getMaxTokens() > 0
                ? aiModel.getMaxTokens()
                : DEFAULT_AI_MAX_NUMBER_OF_TOKENS_VALUE.get();
        final int promptTokens = countTokens(form.prompt);

        final JSONArray messages = new JSONArray();
        final String textPrompt = reduceStringToTokenSize(
                form.prompt,
                effectiveMaxTokens - form.responseLengthTokens - promptTokens);

        messages.add(Map.of(AiKeys.ROLE, AiKeys.USER, AiKeys.CONTENT, textPrompt));

        final JSONObject json = new JSONObject();
        json.put(AiKeys.MESSAGES, messages);
        json.putIfAbsent(AiKeys.MODEL, config.getModel().getCurrentModel());
        json.put(AiKeys.TEMPERATURE, form.temperature);
        json.put(AiKeys.MAX_TOKENS, form.responseLengthTokens);
        json.put(AiKeys.STREAM, form.stream);

        return json;
    }

    /**
     * Use in resolveModel(CompletionsForm) method to return the model and max number of token can must ve used in any
     * request to OpenAI. this can be different according to the request parameters
     */
    private static class ResolvedModel {
        private final String name;
        private final int maxTokens;

        private ResolvedModel(final String name, final int maxTokens) {
            this.name = name;
            this.maxTokens = maxTokens;
        }
    }

}
