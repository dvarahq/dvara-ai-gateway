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
package com.dvarahq.gateway.policy;

import com.dvarahq.core.model.ChatRequest;
import com.dvarahq.core.policy.PolicyContext;
import com.dvarahq.policy.dsl.McpArgRuleDsl;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class McpArgRuleTest {

    private static McpArgRuleDsl argRule(String name, String pattern, List<String> denylist, List<String> allowlist) {
        McpArgRuleDsl dsl = new McpArgRuleDsl();
        dsl.setName(name);
        dsl.setPattern(pattern);
        dsl.setDenylist(denylist);
        dsl.setAllowlist(allowlist);
        return dsl;
    }

    private static PolicyContext context(Map<String, Object> attributes) {
        return new PolicyContext(null, null, null, attributes);
    }

    private static ChatRequest request(Map<String, Object> args) {
        return ChatRequest.builder().metadata(Map.of("mcp.args", args)).build();
    }

    @Test
    void noAttributes_returnsFalse() {
        McpArgRule rule = McpArgRule.fromDsl(List.of(argRule("q", ".*", null, null)));
        assertThat(rule.matches(context(null), request(Map.of("q", "value")))).isFalse();
    }

    @Test
    void missingServerId_returnsFalse() {
        McpArgRule rule = McpArgRule.fromDsl(List.of(argRule("q", ".*", null, null)));
        assertThat(rule.matches(context(Map.of("mcp.tool_name", "x")), request(Map.of("q", "value")))).isFalse();
    }

    @Test
    void argumentsNotYetKnown_returnsFalse() {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put("mcp.server_id", "server-1");
        attributes.put(McpArgRule.ARGUMENTS_NOT_YET_KNOWN, true);
        McpArgRule rule = McpArgRule.fromDsl(List.of(argRule("q", ".*", null, null)));
        assertThat(rule.matches(context(attributes), request(Map.of("q", "value")))).isFalse();
    }

    @Test
    void missingArgument_matches() {
        McpArgRule rule = McpArgRule.fromDsl(List.of(argRule("q", ".*", null, null)));
        assertThat(rule.matches(context(Map.of("mcp.server_id", "server-1")), request(Map.of()))).isTrue();
    }

    @Test
    void valueFailingPattern_matches() {
        McpArgRule rule = McpArgRule.fromDsl(List.of(argRule("q", "[0-9]+", null, null)));
        assertThat(rule.matches(context(Map.of("mcp.server_id", "server-1")), request(Map.of("q", "abc")))).isTrue();
    }

    @Test
    void valueOnDenyList_matches() {
        McpArgRule rule = McpArgRule.fromDsl(List.of(argRule("q", null, List.of("bad"), null)));
        assertThat(rule.matches(context(Map.of("mcp.server_id", "server-1")), request(Map.of("q", "bad")))).isTrue();
    }

    @Test
    void valueOffAllowList_matches() {
        McpArgRule rule = McpArgRule.fromDsl(List.of(argRule("q", null, null, List.of("good"))));
        assertThat(rule.matches(context(Map.of("mcp.server_id", "server-1")), request(Map.of("q", "bad")))).isTrue();
    }

    @Test
    void valuePassingAllChecks_returnsFalse() {
        McpArgRule rule = McpArgRule.fromDsl(List.of(argRule("q", ".*", List.of("bad"), List.of("good"))));
        assertThat(rule.matches(context(Map.of("mcp.server_id", "server-1")), request(Map.of("q", "good")))).isFalse();
    }

    @Test
    void nonStringArgument_isComparedByToString() {
        McpArgRule rule = McpArgRule.fromDsl(List.of(argRule("q", "42", null, null)));
        assertThat(rule.matches(context(Map.of("mcp.server_id", "server-1")), request(Map.of("q", 42)))).isFalse();
    }
}
