/*
 * Copyright 2026 DVARA Labs, Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.dvarahq.gateway.core.a2a;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Lets a delegation chain pass from its last agent to an agent whose run that agent's run started, on the same
 * connected runtime: a child run, or a child of a child.
 *
 * <p>The gateway hands a chain to the agent it called. A call from any other agent with that chain is refused with
 * {@code agent_binding}. A child run's runtime sends, beside the chain, a statement it signed ({@link #HEADER}): the
 * workspace, a digest of the chain, and the agents and runs from the chain's last agent down to the calling one. When a
 * verifier accepts the statement, the chain is read for the calling agent, with the same recorded caller: the
 * statement never widens what the chain allows.
 *
 * <p>The open gateway has no verifier: {@link #NONE} refuses every statement, so a chain from another agent is
 * refused as before. A verifier checks the signature and which runtime may speak for which agents; the claims every
 * verifier must check are in {@link #claimsRefusal}.
 *
 * <p>The statement is a compact JWS:
 * <ul>
 *   <li>{@code typ} {@value #TYPE}, {@code aud} {@value #AUDIENCE};</li>
 *   <li>{@code ws}: the workspace;</li>
 *   <li>{@code chain}: {@link #chainDigest} of the chain sent on the same call;</li>
 *   <li>{@code lineage}: a list of {@code {"agent": ..., "run": ...}}, at least two and at most
 *       {@value #MAX_LINEAGE}; the first is the chain's last agent, the last is the calling agent;</li>
 *   <li>{@code iat}, {@code exp}: at most five minutes apart. No {@code jti}: a child run may send one statement
 *       on several calls until it expires.</li>
 * </ul>
 */
public interface ChildRunStatements {

    /** The header a child run's runtime sends the statement in. */
    String HEADER = "X-Dvara-Child-Run";

    /** The statement's {@code typ}. */
    String TYPE = "dvara-child-run+jwt";

    /** The statement's {@code aud}. */
    String AUDIENCE = "dvara-gateway";

    /**
     * The audit event of a call whose chain a child run's statement let pass, on {@code /a2a} and {@code /mcp}:
     * the calling agent, the agent that started it, the lineage, the runtime and the recorded caller.
     */
    String ACCEPTED_EVENT = "DELEGATION_CHILD_RUN_ACCEPTED";

    /** The most entries a lineage may have. */
    int MAX_LINEAGE = 16;

    /** The longest time between {@code iat} and {@code exp}, in seconds. */
    long MAX_LIFETIME_SECONDS = 300;

    /** What a statement is worth. */
    sealed interface Outcome permits Accepted, Refused {
    }

    /**
     * A statement a verifier accepted.
     *
     * @param runtimeId the runtime that signed it
     * @param agents    the lineage's agents, the chain's last agent first and the calling agent last
     * @param runs      their runs, in the same order
     */
    record Accepted(String runtimeId, List<String> agents, List<String> runs) implements Outcome {

        public Accepted {
            agents = List.copyOf(agents);
            runs = List.copyOf(runs);
        }

        /** The agent whose run started the calling agent's run. */
        public String startedBy() {
            return agents.get(agents.size() - 2);
        }
    }

    /** A statement that does not hold; {@code reason} names why, for the audit record and the log. */
    record Refused(String reason) implements Outcome {
    }

    /** The open gateway's: no statement is accepted. */
    ChildRunStatements NONE = (statement, workspaceId, chainToken, chainLastAgent, callingAgent) ->
            new Refused("not_supported");

    /**
     * Checks {@code statement} for a call from {@code callingAgent} in {@code workspaceId} carrying the chain
     * {@code chainToken}, whose last agent is {@code chainLastAgent}. Never throws.
     */
    Outcome check(String statement, String workspaceId, String chainToken, String chainLastAgent,
                  String callingAgent);

    /** Base64url, with no padding, of the SHA-256 of {@code chainToken}'s UTF-8 bytes. */
    static String chainDigest(String chainToken) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(Objects.requireNonNull(chainToken, "chainToken").getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * The checks on a statement's claims that do not need its signature: the audience, the times, the workspace, the
     * chain digest and the lineage's ends. A verifier runs them after the signature holds.
     *
     * @param claims         the statement's payload
     * @param nowEpochSecond the time now
     * @param skewSeconds    the clock difference allowed on {@code iat} and {@code exp}
     * @return the reason the claims fail, or null when they hold
     */
    static String claimsRefusal(Map<String, Object> claims, long nowEpochSecond, long skewSeconds,
                                String workspaceId, String chainToken, String chainLastAgent, String callingAgent) {
        if (claims == null) {
            return "malformed";
        }
        if (!AUDIENCE.equals(claims.get("aud"))
                && !(claims.get("aud") instanceof List<?> list && list.contains(AUDIENCE))) {
            return "wrong_audience";
        }
        if (!(claims.get("iat") instanceof Number iat) || !(claims.get("exp") instanceof Number exp)) {
            return "malformed";
        }
        if (exp.longValue() <= iat.longValue() || exp.longValue() - iat.longValue() > MAX_LIFETIME_SECONDS) {
            return "malformed";
        }
        if (iat.longValue() > nowEpochSecond + skewSeconds || exp.longValue() + skewSeconds <= nowEpochSecond) {
            return "expired";
        }
        if (!(claims.get("ws") instanceof String ws) || !ws.equals(workspaceId)) {
            return "wrong_workspace";
        }
        if (chainToken == null || !(claims.get("chain") instanceof String chain)
                || !MessageDigest.isEqual(chain.getBytes(StandardCharsets.US_ASCII),
                        chainDigest(chainToken).getBytes(StandardCharsets.US_ASCII))) {
            return "wrong_chain";
        }
        List<String[]> lineage = lineage(claims.get("lineage"));
        if (lineage == null) {
            return "malformed";
        }
        if (!lineage.getFirst()[0].equals(chainLastAgent)) {
            return "wrong_parent";
        }
        if (callingAgent == null || !lineage.getLast()[0].equals(callingAgent.trim())) {
            return "wrong_agent";
        }
        return null;
    }

    /**
     * The lineage as {@code [agent, run]} pairs, or null when it is not a list of two to {@value #MAX_LINEAGE}
     * entries each with a non-blank {@code agent} and {@code run}.
     */
    static List<String[]> lineage(Object value) {
        if (!(value instanceof List<?> list) || list.size() < 2 || list.size() > MAX_LINEAGE) {
            return null;
        }
        List<String[]> pairs = new ArrayList<>(list.size());
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> map) || !(map.get("agent") instanceof String agent) || agent.isBlank()
                    || !(map.get("run") instanceof String run) || run.isBlank()) {
                return null;
            }
            pairs.add(new String[] {agent, run});
        }
        return pairs;
    }
}
