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
package com.dvarahq.gateway.core.mcp;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Code built against {@link McpResponse} before it had {@code upstreamStatus} still works, and reads none. */
class McpResponseCompatibilityTest {

    @Test
    void theEarlierConstructorStillWorks_andEqualsWhatTheBuilderMakes() {
        McpResponse constructed = new McpResponse(502, Map.of("a", 1), 3L, "code", "message", true, 4, true,
                Map.of("h", "v"), 5L, "public");

        assertThat(constructed).isEqualTo(McpResponse.builder().httpStatus(502).body(Map.of("a", 1)).latencyMs(3)
                .errorCode("code").errorMessage("message").errorMessageQuotesContent(true).responseBytes(4)
                .piiInResponse(true).headers(Map.of("h", "v")).upstreamTtlMs(5L).upstreamCacheScope("public").build());
        assertThat(constructed).extracting("upstreamStatus").isNull();
    }
}
