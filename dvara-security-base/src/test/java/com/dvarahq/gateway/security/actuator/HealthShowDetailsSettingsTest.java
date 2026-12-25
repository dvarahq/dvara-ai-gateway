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
package com.dvarahq.gateway.security.actuator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Which health {@code show-details} settings count as unsafe, and what is said about them. */
class HealthShowDetailsSettingsTest {

    private static final String ENDPOINT = "management.endpoint.health.show-details";
    private static final String READINESS = "management.endpoint.health.group.readiness.show-details";

    @Test
    void nothingSet_isSafe() {
        assertThat(HealthShowDetailsSettings.unsafe(new MockEnvironment())).isEmpty();
    }

    @Test
    void alwaysOnTheEndpoint_isUnsafe_whateverItsCase() {
        MockEnvironment env = new MockEnvironment().withProperty(ENDPOINT, "ALWAYS");

        assertThat(HealthShowDetailsSettings.unsafe(env)).containsExactly(ENDPOINT);
    }

    /** {@code custom} is not a group Boot defines: any group name is read, not only the probe groups. */
    @ParameterizedTest
    @ValueSource(strings = {"readiness", "custom"})
    void alwaysOnAGroup_isUnsafe(String group) {
        String property = "management.endpoint.health.group." + group + ".show-details";
        MockEnvironment env = new MockEnvironment().withProperty(property, "always");

        assertThat(HealthShowDetailsSettings.unsafe(env)).containsExactly(property);
    }

    /** A typo is safe because Boot never reads it as {@code always}. */
    @ParameterizedTest
    @ValueSource(strings = {"never", "when-authorized", "alwayz"})
    void anyOtherValue_isSafe(String value) {
        MockEnvironment env = new MockEnvironment()
                .withProperty(ENDPOINT, value)
                .withProperty(READINESS, value);

        assertThat(HealthShowDetailsSettings.unsafe(env)).isEmpty();
    }

    @Test
    void reason_namesTheSettingsAndWhatTheyAreSetTo() {
        assertThat(HealthShowDetailsSettings.reason(List.of(ENDPOINT, READINESS)))
                .contains(ENDPOINT, READINESS)
                .contains("set to `always`");
    }
}
