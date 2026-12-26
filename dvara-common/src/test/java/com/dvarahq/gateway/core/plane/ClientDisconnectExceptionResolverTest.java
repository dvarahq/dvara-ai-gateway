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
package com.dvarahq.gateway.core.plane;

import org.apache.catalina.connector.ClientAbortException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.ModelAndView;

import static org.assertj.core.api.Assertions.assertThat;

class ClientDisconnectExceptionResolverTest {

    private final ClientDisconnectExceptionResolver resolver = new ClientDisconnectExceptionResolver();

    @Test
    void asyncRequestNotUsable_isADisconnect() {
        assertThat(ClientDisconnectExceptionResolver.isClientDisconnect(
                new AsyncRequestNotUsableException("disconnected client"))).isTrue();
    }

    @Test
    void asyncRequestNotUsable_twoCausesDeep_isADisconnect() {
        Exception wrapped = new IllegalStateException("outer",
                new RuntimeException("middle", new AsyncRequestNotUsableException("disconnected client")));

        assertThat(ClientDisconnectExceptionResolver.isClientDisconnect(wrapped)).isTrue();
    }

    @Test
    void tomcatClientAbort_isADisconnect() {
        assertThat(ClientDisconnectExceptionResolver.isClientDisconnect(
                new ClientAbortException("Broken pipe"))).isTrue();
    }

    @Test
    void null_isNotADisconnect() {
        assertThat(ClientDisconnectExceptionResolver.isClientDisconnect(null)).isFalse();
    }

    @Test
    void plainIllegalState_isNotADisconnect() {
        assertThat(ClientDisconnectExceptionResolver.isClientDisconnect(
                new IllegalStateException("something else"))).isFalse();
    }

    @Test
    void anExceptionThatIsItsOwnCause_isNotADisconnect_andEndsTheWalk() {
        Exception selfCaused = new IllegalStateException("loop") {
            @Override
            public synchronized Throwable getCause() {
                return this;
            }
        };

        assertThat(ClientDisconnectExceptionResolver.isClientDisconnect(selfCaused)).isFalse();
    }

    @Test
    void resolveException_forADisconnect_returnsAnEmptyModelAndView() {
        ModelAndView result = resolver.resolveException(new MockHttpServletRequest("GET", "/v1/chat/completions"),
                new MockHttpServletResponse(), null, new AsyncRequestNotUsableException("disconnected client"));

        assertThat(result).isNotNull();
        assertThat(result.isEmpty()).isTrue();
    }

    @Test
    void resolveException_forAnythingElse_returnsNull() {
        ModelAndView result = resolver.resolveException(new MockHttpServletRequest("GET", "/v1/chat/completions"),
                new MockHttpServletResponse(), null, new IllegalStateException("something else"));

        assertThat(result).isNull();
    }

    @Test
    void runsAheadOfThePlaneResolvers() {
        assertThat(resolver.getOrder()).isLessThan(PlaneExceptionResolver.ORDER);
    }
}
