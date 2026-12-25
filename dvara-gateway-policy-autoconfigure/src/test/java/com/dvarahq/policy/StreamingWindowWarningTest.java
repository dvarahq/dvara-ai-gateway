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
package com.dvarahq.policy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.dvarahq.core.enforcement.StreamingEnforcementEngine;
import com.dvarahq.core.enforcement.StreamingEnforcementTelemetry;
import com.dvarahq.core.enforcement.StreamingPostureProvider;
import com.dvarahq.pii.PiiProperties;
import com.dvarahq.policy.guardrail.GuardrailProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * A streaming overlap that is not smaller than the scan window is halved, and the operator who set
 * it has to be told at startup.
 */
class StreamingWindowWarningTest {

    private ListAppender<ILoggingEvent> appender;
    private ch.qos.logback.classic.Logger logger;

    @BeforeEach
    void setUp() {
        logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(PolicyAutoConfiguration.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("a PII overlap equal to the PII window warns once")
    void piiOverlapEqualToWindow() {
        PiiProperties pii = new PiiProperties();
        pii.setStreamingScanWindowSize(64);
        pii.setStreamingOverlapMargin(64);

        build(pii, new GuardrailProperties());

        assertThat(warnings()).singleElement().asString().contains("streaming-overlap-margin");
    }

    @Test
    @DisplayName("a guardrail overlap equal to the guardrail window warns once")
    void guardrailOverlapEqualToWindow() {
        GuardrailProperties guardrail = new GuardrailProperties();
        guardrail.setStreamingScanWindowSize(64);
        guardrail.setStreamingOverlapMargin(64);

        build(new PiiProperties(), guardrail);

        assertThat(warnings()).singleElement().asString()
                .contains("dvara.llm-gateway.guardrail.streaming-overlap-margin");
    }

    @Test
    @DisplayName("the defaults, a window of 256 and an overlap of 64, warn about nothing")
    void defaultsAreQuiet() {
        build(new PiiProperties(), new GuardrailProperties());

        assertThat(warnings()).isEmpty();
    }

    private List<String> warnings() {
        return appender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    private static void build(PiiProperties pii, GuardrailProperties guardrail) {
        new PolicyAutoConfiguration().streamingResponseEnforcer(event -> { }, pii, guardrail,
                mock(StreamingEnforcementEngine.class), mock(StreamingPostureProvider.class),
                new StaticListableBeanFactory().getBeanProvider(StreamingEnforcementTelemetry.class));
    }
}
