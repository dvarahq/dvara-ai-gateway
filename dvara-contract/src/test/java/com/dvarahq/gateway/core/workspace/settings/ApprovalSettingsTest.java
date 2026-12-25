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
package com.dvarahq.gateway.core.workspace.settings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ApprovalSettingsTest {

    @Test
    void absentOrEmptyMetadataLeavesSettingsUnset() {
        assertThat(ApprovalSettings.fromMetadata("w", null).isUnset()).isTrue();
        assertThat(ApprovalSettings.fromMetadata("w", Map.of()).isUnset()).isTrue();
    }

    @Test
    void readsTimeoutSecondsAsTextOrNumber() {
        assertThat(ApprovalSettings.fromMetadata("w", Map.of("approval.timeout-seconds", "30"))
                .timeoutSeconds()).isEqualTo(30);
        assertThat(ApprovalSettings.fromMetadata("w", Map.of("approval.timeout-seconds", 30))
                .timeoutSeconds()).isEqualTo(30);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "abc"})
    void ignoresNonPositiveOrMalformedTimeouts(String value) {
        assertThat(ApprovalSettings.fromMetadata("w", Map.of("approval.timeout-seconds", value))
                .timeoutSeconds()).isNull();
    }

    @Test
    void normalizesKnownActionsAndIgnoresUnknownOnesWhenReadingMetadata() {
        assertThat(ApprovalSettings.fromMetadata("w", Map.of("approval.default-action", " DENY "))
                .defaultAction()).isEqualTo("deny");
        assertThat(ApprovalSettings.fromMetadata("w", Map.of("approval.default-action", "park"))
                .defaultAction()).isEqualTo("park");
        assertThat(ApprovalSettings.fromMetadata("w", Map.of("approval.default-action", "maybe"))
                .defaultAction()).isNull();
    }

    @Test
    void readsParkedMaxAgeInHours() {
        var settings = ApprovalSettings.fromMetadata("w", Map.of("approval.parked-max-age-hours", "24"));

        assertThat(settings.parkedMaxAgeHours()).isEqualTo(24);
        assertThat(settings.isUnset()).isFalse();
    }

    @Test
    void roundTripsAllSettingsThroughMetadata() {
        var settings = new ApprovalSettings("w", 30, "park", 24);

        assertThat(ApprovalSettings.fromMetadata("w", settings.toMetadata())).isEqualTo(settings);
    }

    @Test
    void omitsUnsetFieldsWhenWritingMetadata() {
        var settings = new ApprovalSettings("w", null, "deny", null);

        assertThat(settings.toMetadata()).isEqualTo(Map.of("approval.default-action", "deny"));
        assertThat(ApprovalSettings.unset("w").toMetadata()).isEmpty();
    }

    @Test
    void parsesBlankOrPaddedActionsForWrites() {
        assertThat(ApprovalSettings.parseAction(null)).isNull();
        assertThat(ApprovalSettings.parseAction("  ")).isNull();
        assertThat(ApprovalSettings.parseAction(" Approve ")).isEqualTo("approve");
    }

    @Test
    void rejectsUnknownActionsOnWrite() {
        assertThatIllegalArgumentException().isThrownBy(() -> ApprovalSettings.parseAction("maybe"))
                .withMessageContaining("Expected 'park', 'deny' or 'approve'");
    }

    @Test
    void showsArgumentsOnlyWhenEnabled() {
        assertThat(ApprovalSettings.showArguments(Map.of("approval.show-arguments", "yes"))).isTrue();
        assertThat(ApprovalSettings.showArguments(Map.of("approval.show-arguments", "garbage"))).isFalse();
        assertThat(ApprovalSettings.showArguments(null)).isFalse();
    }
}
