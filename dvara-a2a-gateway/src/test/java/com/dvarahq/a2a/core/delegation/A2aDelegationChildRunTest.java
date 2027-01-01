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
package com.dvarahq.a2a.core.delegation;

import com.dvarahq.a2a.core.audit.A2aAuditEvents;
import com.dvarahq.a2a.core.chain.DefaultA2aFilterChain;
import com.dvarahq.a2a.core.filter.A2aDelegationChainFilter;
import com.dvarahq.a2a.core.filter.A2aDelegationFilter;
import com.dvarahq.core.audit.AuditEvent;
import com.dvarahq.gateway.core.a2a.A2aAuditWriter;
import com.dvarahq.gateway.core.a2a.A2aFilter;
import com.dvarahq.gateway.core.a2a.A2aRequest;
import com.dvarahq.gateway.core.a2a.A2aResponse;
import com.dvarahq.gateway.core.a2a.ChildRunStatements;
import com.dvarahq.gateway.core.a2a.DelegationChainReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * A second agent, started as a child run of the chain's last agent, passes the chain on with a statement its runtime
 * signed: on {@code /mcp} (through {@link A2aDelegation#read}) and on {@code /a2a} (through {@link A2aDelegation#admit}).
 * The statement's signature is the verifier's; here a stand-in answers by the statement's text.
 */
class A2aDelegationChildRunTest {

    private static final long NOW = 1_790_000_000L;

    private final AtomicLong now = new AtomicLong(NOW);
    private final A2aDelegationSigner signer = A2aDelegationSigner.fromSecrets(null, "audit-secret-for-tests-0123456789");
    private A2aAuditWriter audit;
    private A2aDelegation delegation;
    /** The chain token and last agent the verifier was last asked about. */
    private final List<String> asked = new ArrayList<>();

    @BeforeEach
    void setUp() {
        audit = mock(A2aAuditWriter.class);
        delegation = new A2aDelegation(signer, new A2aDelegationProperties(), audit, now::get);
        delegation.setChildRunStatements((statement, workspace, chainToken, lastAgent, callingAgent) -> {
            asked.add(chainToken);
            asked.add(lastAgent);
            return switch (statement) {
                case "child" -> new ChildRunStatements.Accepted("rt-1", List.of(lastAgent, callingAgent),
                        List.of("run-1", "run-2"));
                case "grandchild" -> new ChildRunStatements.Accepted("rt-1", List.of(lastAgent, "booker", callingAgent),
                        List.of("run-1", "run-2", "run-3"));
                case "boom" -> throw new IllegalStateException("verifier down");
                default -> new ChildRunStatements.Refused("bad_signature");
            };
        });
    }

    private static A2aRequest hop(String target, String skill, String token) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "user");
        message.put("parts", List.of(Map.of("kind", "text", "text", "work")));
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("message", message);
        return A2aRequest.builder().workspaceId("acme-travel").sessionId("trip-42").targetAgentId(target).skill(skill)
                .operation("message/send").params(params).traceId("tr").delegationToken(token).build();
    }

    /** The chain the gateway handed to {@code planner}, for the person u-42. */
    private String chainForPlanner() {
        A2aRequest person = hop("planner", "plan", null);
        person.setAuthSubject("u-42");
        person.setAuthIssuer("https://idp.example");
        return signer.sign(delegation.next(person));
    }

    private A2aResponse send(A2aRequest request, List<A2aRequest> forwarded) {
        A2aFilter terminal = new A2aFilter() {
            @Override
            public A2aResponse filter(A2aRequest r, com.dvarahq.gateway.core.a2a.A2aFilterChain c) {
                forwarded.add(r);
                return A2aResponse.builder().httpStatus(200).build();
            }

            @Override
            public int order() {
                return 1000;
            }
        };
        return new DefaultA2aFilterChain(List.of(new A2aDelegationChainFilter(delegation),
                new A2aDelegationFilter(delegation), terminal)).doFilter(request);
    }

    private List<AuditEvent> events() {
        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit, atLeastOnce()).write(captor.capture());
        return captor.getAllValues();
    }

    // ---- another plane: /mcp reads the chain ----

    @Test
    void aChildRunsStatementLetsTheChainPassToItsAgent_withThePersonKept() {
        String token = chainForPlanner();

        var read = delegation.read(token, "acme-travel", "booker", "child");

        assertThat(read).isInstanceOf(DelegationChainReader.Valid.class);
        var valid = (DelegationChainReader.Valid) read;
        assertThat(valid.chain().caller().subject()).as("the person's limits, unchanged").isEqualTo("u-42");
        assertThat(valid.childRun().startedBy()).isEqualTo("planner");
        assertThat(valid.childRun().agents()).containsExactly("planner", "booker");
        assertThat(asked).as("the verifier is asked about this chain and its last agent")
                .containsExactly(token, "planner");
    }

    @Test
    void withNoStatementOrABadOneTheChainIsRefusedAsBefore() {
        String token = chainForPlanner();

        assertThat(delegation.read(token, "acme-travel", "booker"))
                .isEqualTo(new DelegationChainReader.Invalid("agent_binding"));
        assertThat(delegation.read(token, "acme-travel", "booker", " "))
                .isEqualTo(new DelegationChainReader.Invalid("agent_binding"));
        assertThat(delegation.read(token, "acme-travel", "booker", "forged"))
                .isEqualTo(new DelegationChainReader.Invalid("agent_binding", "bad_signature"));
        assertThat(delegation.read(token, "acme-travel", "booker", "boom"))
                .as("a verifier that throws refuses")
                .isEqualTo(new DelegationChainReader.Invalid("agent_binding", "check_failed"));
        assertThat(delegation.read(token, "acme-travel", "planner", "child"))
                .as("the chain's own agent needs no statement")
                .isEqualTo(new DelegationChainReader.Valid(signer.verify(token).chain()));
    }

    @Test
    void theOpenGatewayWithNoVerifierRefusesEveryStatement() {
        delegation.setChildRunStatements(null);
        String token = chainForPlanner();

        assertThat(delegation.read(token, "acme-travel", "booker", "child"))
                .isEqualTo(new DelegationChainReader.Invalid("agent_binding", "not_supported"));
    }

    // ---- /a2a: the chain filter admits the hop ----

    @Test
    void aChildRunsHopIsAdmitted_andItsAgentIsCountedInTheChainItForwards() {
        String token = chainForPlanner();
        A2aRequest child = hop("hotel", "book", token);
        child.setCallingAgent("booker");
        child.setChildRunStatement("child");
        List<A2aRequest> forwarded = new ArrayList<>();

        A2aResponse response = send(child, forwarded);

        assertThat(response.getHttpStatus()).isEqualTo(200);
        assertThat(child.getSourceAgentId()).isEqualTo("booker");
        assertThat(child.getChildRun().startedBy()).isEqualTo("planner");
        var out = signer.verify(forwarded.getFirst().getOutboundDelegation()).chain();
        assertThat(out.agents()).as("the child counts toward the depth and cycle rules")
                .containsExactly("planner", "booker", "hotel");
        assertThat(out.caller().subject()).isEqualTo("u-42");
        assertThat(out.expiresAt()).as("never a later expiry").isEqualTo(signer.verify(token).chain().expiresAt());

        AuditEvent accepted = events().stream()
                .filter(e -> A2aAuditEvents.DELEGATION_CHILD_RUN_ACCEPTED.equals(e.eventType())).findFirst().orElseThrow();
        assertThat(accepted.payload()).containsEntry("plane", "a2a").containsEntry("acting_agent_id", "booker")
                .containsEntry("started_by_agent_id", "planner").containsEntry("runtime_id", "rt-1")
                .containsEntry("on_behalf_of", "u-42");
        assertThat(accepted.payload().values()).doesNotContain(token);
    }

    @Test
    void aGrandchildsHopIsAdmittedTheSameWay() {
        String token = chainForPlanner();
        A2aRequest grandchild = hop("hotel", "book", token);
        grandchild.setCallingAgent("payer");
        grandchild.setChildRunStatement("grandchild");
        List<A2aRequest> forwarded = new ArrayList<>();

        assertThat(send(grandchild, forwarded).getHttpStatus()).isEqualTo(200);

        assertThat(signer.verify(forwarded.getFirst().getOutboundDelegation()).chain().agents())
                .containsExactly("planner", "booker", "payer", "hotel");
    }

    @Test
    void aHopWithAChainAnotherAgentHoldsIsStillRefused() {
        String token = chainForPlanner();
        A2aRequest stolen = hop("hotel", "book", token);
        stolen.setCallingAgent("booker");
        stolen.setChildRunStatement("forged");
        List<A2aRequest> forwarded = new ArrayList<>();

        A2aResponse response = send(stolen, forwarded);

        assertThat(response.getHttpStatus()).isEqualTo(403);
        assertThat(forwarded).isEmpty();
        AuditEvent refused = events().stream()
                .filter(e -> A2aDelegation.CHAIN_INVALID.equals(e.eventType())).findFirst().orElseThrow();
        assertThat(refused.payload()).containsEntry("reason", "agent_binding")
                .containsEntry("child_run_reason", "bad_signature");

        A2aRequest bare = hop("hotel", "book", token);
        bare.setCallingAgent("booker");
        assertThat(send(bare, forwarded).getHttpStatus()).as("no statement").isEqualTo(403);
    }
}
