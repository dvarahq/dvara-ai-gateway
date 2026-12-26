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

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class A2aRepositoryLocaleTest {

    private static final String WORKSPACE = "workspace";
    private static final A2aAgent AGENT = A2aAgent.builder()
            .id("agent").workspaceId(WORKSPACE).agentId("INVOICE").build();
    private static final A2aHopRecord HOP = A2aHopRecord.builder()
            .id("hop").workspaceId(WORKSPACE).sessionId("INVOICE-SESSION")
            .contextId("INVOICE-CONTEXT").sourceAgentId("INVOICE-SOURCE")
            .targetAgentId("INVOICE-TARGET").skill("INVOICE-SKILL")
            .timestamp(Instant.parse("2026-01-01T00:00:00Z")).build();

    private final A2aAgentRepository agents = new A2aAgentRepository() {
        @Override public Optional<A2aAgent> findById(String id) { return Optional.empty(); }
        @Override public List<A2aAgent> findAll() { return List.of(AGENT); }
        @Override public List<A2aAgent> findByWorkspaceId(String workspaceId) {
            return WORKSPACE.equals(workspaceId) ? findAll() : List.of();
        }
        @Override public Optional<A2aAgent> findByAgentIdAndWorkspaceId(String id, String workspaceId) {
            return Optional.empty();
        }
        @Override public A2aAgent save(A2aAgent agent) { throw new UnsupportedOperationException(); }
        @Override public boolean deleteById(String id) { throw new UnsupportedOperationException(); }
    };

    private final A2aHopRepository hops = new A2aHopRepository() {
        @Override public void save(A2aHopRecord record) { throw new UnsupportedOperationException(); }
        @Override public List<A2aHopRecord> findAll() { return List.of(HOP); }
        @Override public List<A2aHopRecord> findByWorkspaceId(String workspaceId) {
            return WORKSPACE.equals(workspaceId) ? findAll() : List.of();
        }
        @Override public List<A2aHopRecord> findBySessionId(String sessionId) {
            return HOP.getSessionId().equals(sessionId) ? findAll() : List.of();
        }
    };

    private static void inLocale(Locale locale, Runnable assertions) {
        Locale saved = Locale.getDefault();
        try {
            Locale.setDefault(locale);
            assertions.run();
        } finally {
            Locale.setDefault(saved);
        }
    }

    private static void inTurkishLocale(Runnable assertions) {
        inLocale(Locale.forLanguageTag("tr-TR"), assertions);
    }

    @Test
    void agentName() {
        inTurkishLocale(() -> {
            for (String query : List.of(" invoice ", "INVOICE")) {
                assertThat(agents.findPage(WORKSPACE, query, null, 10, 0)).containsExactly(AGENT);
                assertThat(agents.countMatching(WORKSPACE, query, null)).isEqualTo(1);
            }
        });
    }

    @Test
    void sessionId() {
        inTurkishLocale(() -> {
            for (String query : List.of(" invoice-session ", "INVOICE-SESSION")) {
                assertThat(hops.findSessionsPage(WORKSPACE, query, 10, 0))
                        .extracting(A2aSessionSummary::sessionId).containsExactly(HOP.getSessionId());
                assertThat(hops.countSessions(WORKSPACE, query)).isEqualTo(1);
            }
        });
    }

    @Test
    void contextId() {
        inTurkishLocale(() -> {
            for (String query : List.of(" invoice-context ", "INVOICE-CONTEXT")) {
                assertThat(hops.findConversationsPage(WORKSPACE, query, 10, 0))
                        .extracting(A2aConversationSummary::contextId).containsExactly(HOP.getContextId());
                assertThat(hops.countConversations(WORKSPACE, query)).isEqualTo(1);
            }
        });
    }

    private void assertHopMatch(String agent, String skill) {
        assertThat(hops.findKeyset(WORKSPACE, agent, skill, null, null, true, 10))
                .containsExactly(HOP);
        assertThat(hops.countMatching(WORKSPACE, agent, skill)).isEqualTo(1);
    }

    @Test
    void sourceAgentId() {
        inTurkishLocale(() -> {
            assertHopMatch(" invoice-source ", null);
            assertHopMatch("INVOICE-SOURCE", null);
        });
    }

    @Test
    void targetAgentId() {
        inTurkishLocale(() -> {
            assertHopMatch(" invoice-target ", null);
            assertHopMatch("INVOICE-TARGET", null);
        });
    }

    @Test
    void skill() {
        inTurkishLocale(() -> {
            assertHopMatch(null, " invoice-skill ");
            assertHopMatch(null, "INVOICE-SKILL");
        });
    }

    @Test
    void unchangedNormalLocaleAndNonMatches() {
        inLocale(Locale.US, () -> {
            assertThat(agents.countMatching(WORKSPACE, "invoice", null)).isEqualTo(1);
            assertThat(hops.countSessions(WORKSPACE, "invoice-session")).isEqualTo(1);
            assertThat(hops.countConversations(WORKSPACE, "invoice-context")).isEqualTo(1);
            assertHopMatch("invoice-source", "invoice-skill");
            assertHopMatch("invoice-target", null);
            assertThat(hops.countMatching("other", "invoice-source", null)).isZero();
            assertThat(hops.countMatching(WORKSPACE, "missing", null)).isZero();
            assertThat(agents.countMatching("other", "invoice", null)).isZero();
            assertThat(agents.countMatching(WORKSPACE, "missing", null)).isZero();
        });
    }
}
