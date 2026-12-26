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
package com.dvarahq.gateway.core.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static com.dvarahq.gateway.core.metrics.SchedulerHealthGauges.LAST_SUCCESS_GAUGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class SchedulerHealthGaugesTest {

    private static final Instant T1 = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-01T10:05:00Z");

    /** A fixed clock that the test can move forward. */
    private static final class MovableClock extends Clock {
        private Instant now;

        MovableClock(Instant now) {
            this.now = now;
        }

        void set(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    void beforeAnyRun_thereIsNoGauge() {
        new SchedulerHealthGauges(registry, Clock.fixed(T1, ZoneOffset.UTC));

        assertThat(registry.find(LAST_SUCCESS_GAUGE).gauges()).isEmpty();
    }

    @Test
    void markSuccess_registersOneGaugeTaggedWithTheJob_atTheClocksEpochSecond() {
        SchedulerHealthGauges gauges = new SchedulerHealthGauges(registry, Clock.fixed(T1, ZoneOffset.UTC));

        gauges.markSuccess("audit-archive");

        assertThat(registry.find(LAST_SUCCESS_GAUGE).gauges()).hasSize(1);
        Gauge gauge = registry.get(LAST_SUCCESS_GAUGE).tag("job", "audit-archive").gauge();
        assertThat(gauge.value()).isEqualTo((double) T1.getEpochSecond());
    }

    @Test
    void aLaterRun_updatesTheSameGauge() {
        MovableClock clock = new MovableClock(T1);
        SchedulerHealthGauges gauges = new SchedulerHealthGauges(registry, clock);

        gauges.markSuccess("audit-archive");
        clock.set(T2);
        gauges.markSuccess("audit-archive");

        assertThat(registry.find(LAST_SUCCESS_GAUGE).gauges()).hasSize(1);
        assertThat(registry.get(LAST_SUCCESS_GAUGE).tag("job", "audit-archive").gauge().value())
                .isEqualTo((double) T2.getEpochSecond());
    }

    @Test
    void twoJobs_giveOneGaugeEach() {
        SchedulerHealthGauges gauges = new SchedulerHealthGauges(registry, Clock.fixed(T1, ZoneOffset.UTC));

        gauges.markSuccess("audit-archive");
        gauges.markSuccess("pat-expiry");

        assertThat(registry.find(LAST_SUCCESS_GAUGE).gauges()).hasSize(2);
        assertThat(registry.find(LAST_SUCCESS_GAUGE).tag("job", "audit-archive").gauge()).isNotNull();
        assertThat(registry.find(LAST_SUCCESS_GAUGE).tag("job", "pat-expiry").gauge()).isNotNull();
    }

    @Test
    void aMissingOrBlankJobName_registersNothing() {
        SchedulerHealthGauges gauges = new SchedulerHealthGauges(registry, Clock.fixed(T1, ZoneOffset.UTC));

        gauges.markSuccess(null);
        gauges.markSuccess("");
        gauges.markSuccess(" ");

        assertThat(registry.find(LAST_SUCCESS_GAUGE).gauges()).isEmpty();
    }

    @Test
    void withNoRegistry_markSuccessDoesNothingAndDoesNotThrow() {
        SchedulerHealthGauges gauges = new SchedulerHealthGauges(null, Clock.fixed(T1, ZoneOffset.UTC));

        assertThatCode(() -> gauges.markSuccess("audit-archive")).doesNotThrowAnyException();
        assertThat(registry.getMeters()).isEmpty();
    }
}
