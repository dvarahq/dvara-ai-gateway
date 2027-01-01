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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The claims of a child run's statement that every verifier checks after the signature. */
class ChildRunStatementsTest {

    private static final long NOW = 1_790_000_000L;
    private static final String CHAIN = "header.payload.signature";

    private static Map<String, Object> claims() {
        Map<String, Object> claims = new HashMap<>();
        claims.put("aud", "dvara-gateway");
        claims.put("iat", NOW - 10);
        claims.put("exp", NOW + 240);
        claims.put("ws", "acme");
        claims.put("chain", ChildRunStatements.chainDigest(CHAIN));
        claims.put("lineage", List.of(Map.of("agent", "planner", "run", "r-1"),
                Map.of("agent", "booker", "run", "r-2")));
        return claims;
    }

    private static String refusal(Map<String, Object> claims) {
        return ChildRunStatements.claimsRefusal(claims, NOW, 60, "acme", CHAIN, "planner", "booker");
    }

    @Test
    void aStatementForThisChainAndLineageHolds() {
        assertThat(refusal(claims())).isNull();
        var grandchild = claims();
        grandchild.put("lineage", List.of(Map.of("agent", "planner", "run", "r-1"),
                Map.of("agent", "booker", "run", "r-2"), Map.of("agent", "payer", "run", "r-3")));
        assertThat(ChildRunStatements.claimsRefusal(grandchild, NOW, 60, "acme", CHAIN, "planner", "payer"))
                .as("a child of a child").isNull();
    }

    @Test
    void theDigestIsBase64UrlSha256WithNoPadding() {
        assertThat(ChildRunStatements.chainDigest("abc"))
                .isEqualTo("ungWv48Bz-pBQUDeXa4iI7ADYaOWF3qctBD_YfIAFa0");
    }

    @Test
    void eachClaimThatDoesNotHoldIsNamed() {
        var c = claims();
        c.put("aud", "someone-else");
        assertThat(refusal(c)).isEqualTo("wrong_audience");

        c = claims();
        c.put("exp", NOW - 61);
        c.put("iat", NOW - 200);
        assertThat(refusal(c)).isEqualTo("expired");

        c = claims();
        c.put("iat", NOW + 61);
        c.put("exp", NOW + 200);
        assertThat(refusal(c)).as("issued in the future").isEqualTo("expired");

        c = claims();
        c.put("exp", NOW + 400);
        c.put("iat", NOW - 10);
        assertThat(refusal(c)).as("lives longer than five minutes").isEqualTo("malformed");

        c = claims();
        c.put("ws", "other");
        assertThat(refusal(c)).isEqualTo("wrong_workspace");

        c = claims();
        c.put("chain", ChildRunStatements.chainDigest("another.chain.token"));
        assertThat(refusal(c)).as("a statement for another chain").isEqualTo("wrong_chain");

        c = claims();
        c.put("lineage", List.of(Map.of("agent", "intruder", "run", "r-1"), Map.of("agent", "booker", "run", "r-2")));
        assertThat(refusal(c)).as("not started from the chain's last agent").isEqualTo("wrong_parent");

        c = claims();
        c.put("lineage", List.of(Map.of("agent", "planner", "run", "r-1"), Map.of("agent", "other", "run", "r-2")));
        assertThat(refusal(c)).as("about another agent than the caller").isEqualTo("wrong_agent");
    }

    @Test
    void aLineageThatIsNotTwoToSixteenCompleteEntriesIsMalformed() {
        var c = claims();
        c.put("lineage", List.of(Map.of("agent", "planner", "run", "r-1")));
        assertThat(refusal(c)).isEqualTo("malformed");

        c.put("lineage", List.of(Map.of("agent", "planner", "run", "r-1"), Map.of("agent", "booker", "run", " ")));
        assertThat(refusal(c)).isEqualTo("malformed");

        c.put("lineage", "planner,booker");
        assertThat(refusal(c)).isEqualTo("malformed");

        var many = new java.util.ArrayList<Map<String, String>>();
        for (int i = 0; i < 17; i++) {
            many.add(Map.of("agent", i == 0 ? "planner" : i == 16 ? "booker" : "a" + i, "run", "r" + i));
        }
        c.put("lineage", many);
        assertThat(refusal(c)).isEqualTo("malformed");

        assertThat(ChildRunStatements.claimsRefusal(null, NOW, 60, "acme", CHAIN, "planner", "booker"))
                .isEqualTo("malformed");
    }

    @Test
    void theOpenGatewayAcceptsNoStatement() {
        assertThat(ChildRunStatements.NONE.check("any", "acme", CHAIN, "planner", "booker"))
                .isEqualTo(new ChildRunStatements.Refused("not_supported"));
    }
}
