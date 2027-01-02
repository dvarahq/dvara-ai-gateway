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
package com.dvarahq.mcp.core.upstream;

import java.io.IOException;

/**
 * An MCP server answered a request with 401 or 403: it refuses the caller or the credential. That says nothing about
 * the protocol revision, and the server is up, so the request is never sent again and the server is not reported as
 * unavailable.
 *
 * <p>The exception's own message is the status only, so a log of it holds nothing the server wrote.
 */
final class UpstreamRefusal extends IOException {

    private static final int MAX_CAUSES = 16;

    private final int status;
    private final String reason;

    /** @param reason the server's reason as {@link UpstreamRefusalReason} cleaned it, or null when there is none */
    UpstreamRefusal(int status, String reason) {
        super("HTTP " + status);
        this.status = status;
        this.reason = reason;
    }

    /** Whether a status is a refusal of the caller. */
    static boolean refuses(int status) {
        return status == 401 || status == 403;
    }

    int status() {
        return status;
    }

    /** The server's cleaned reason, or null. */
    String reason() {
        return reason;
    }

    /** The refusal behind a failure, or null. */
    static UpstreamRefusal find(Throwable failure) {
        int depth = 0;
        for (Throwable t = failure; t != null && depth < MAX_CAUSES; t = t.getCause(), depth++) {
            if (t instanceof UpstreamRefusal refusal) {
                return refusal;
            }
        }
        return null;
    }
}
