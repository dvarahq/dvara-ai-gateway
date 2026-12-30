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

import com.dvarahq.policy.dsl.ConditionDsl;
import com.dvarahq.policy.dsl.McpArgConditionDsl;
import com.dvarahq.policy.dsl.McpArgRuleDsl;
import com.dvarahq.policy.dsl.McpServerConditionDsl;
import com.dvarahq.policy.dsl.McpToolConditionDsl;
import com.dvarahq.policy.dsl.RuleDsl;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class McpConditionCompilerTest {

    private final McpConditionCompiler compiler = new McpConditionCompiler();

    @Test
    void supportedConditions_areExactlyTheMcpConditions() {
        assertThat(compiler.supportedConditions())
                .containsExactlyInAnyOrder("mcp_server", "mcp_tool", "mcp_arg");
    }

    @Test
    void compile_withEveryConditionSet_returnsOneRulePerCondition() {
        ConditionDsl conditions = new ConditionDsl();

        McpServerConditionDsl server = new McpServerConditionDsl();
        server.setDenylist(List.of("bad-server"));
        conditions.setMcpServer(server);

        McpToolConditionDsl tool = new McpToolConditionDsl();
        tool.setAllowlist(List.of("good-tool"));
        conditions.setMcpTool(tool);

        McpArgConditionDsl arg = new McpArgConditionDsl();
        McpArgRuleDsl argRule = new McpArgRuleDsl();
        argRule.setName("q");
        argRule.setPattern(".*");
        arg.setRules(List.of(argRule));
        conditions.setMcpArg(arg);

        assertThat(compiler.compile(conditions, new RuleDsl()))
                .hasSize(3)
                .anyMatch(rule -> rule instanceof McpServerDenylistRule)
                .anyMatch(rule -> rule instanceof McpToolAllowlistRule)
                .anyMatch(rule -> rule instanceof McpArgRule);
    }

    @Test
    void compile_withEmptyLists_returnsNoRules() {
        ConditionDsl conditions = new ConditionDsl();

        McpServerConditionDsl server = new McpServerConditionDsl();
        server.setDenylist(List.of());
        server.setAllowlist(List.of());
        conditions.setMcpServer(server);

        McpToolConditionDsl tool = new McpToolConditionDsl();
        tool.setDenylist(List.of());
        tool.setAllowlist(List.of());
        conditions.setMcpTool(tool);

        McpArgConditionDsl arg = new McpArgConditionDsl();
        arg.setRules(List.of());
        conditions.setMcpArg(arg);

        assertThat(compiler.compile(conditions, new RuleDsl())).isEmpty();
    }

    @Test
    void compile_withNullLists_returnsNoRules() {
        ConditionDsl conditions = new ConditionDsl();
        conditions.setMcpServer(new McpServerConditionDsl());
        conditions.setMcpTool(new McpToolConditionDsl());
        McpArgConditionDsl arg = new McpArgConditionDsl();
        arg.setRules(null);
        conditions.setMcpArg(arg);

        assertThat(compiler.compile(conditions, new RuleDsl())).isEmpty();
    }

    @Test
    void compile_withNoConditionsSet_returnsNoRules() {
        assertThat(compiler.compile(new ConditionDsl(), new RuleDsl())).isEmpty();
    }
}
