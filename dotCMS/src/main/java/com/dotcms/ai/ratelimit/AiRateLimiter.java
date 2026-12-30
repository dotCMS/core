package com.dotcms.ai.ratelimit;

/**
 * Decides whether one dotAI request may run, under the per-user rate, the per-user running cap and
 * the node-wide stream ceiling.
 *
 * @author hassandotcms
 */
public interface AiRateLimiter {

    /**
     * Checks the limits for one request and, when it may run, takes what it needs.
     *
     * <p>Checks run in this order: running cap, rate, stream ceiling. A refused request holds
     * nothing. A request refused by the running cap or the rate uses no rate units; one refused by
     * the stream ceiling keeps the units it used.</p>
     *
     * @param userId the signed-in user the request runs as
     * @param units  rate units the request uses: 1, or the number of images it asks for
     * @param stream whether the answer is streamed, which also needs a node stream slot
     * @return the decision; when allowed, its permit must be closed when the request ends
     */
    Decision acquire(String userId, int units, boolean stream);
}
