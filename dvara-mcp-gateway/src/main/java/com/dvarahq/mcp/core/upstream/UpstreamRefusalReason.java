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

import io.modelcontextprotocol.json.McpJsonMapper;

import java.text.Normalizer;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The reason a server gave for refusing a caller, made safe to show.
 *
 * <p>The server wrote it, so it is not trusted: it can echo the credential it was sent, name an internal address,
 * forge a log line or hide characters. Only a JSON object's {@code error} and {@code message} strings are read, or the
 * {@code message} inside an {@code error} object, as in a JSON-RPC error. Each is cut to {@link #MAX_TEXT}. Text that holds anything that looks
 * like a credential, an address or a path is dropped whole, not edited: what is left of an edited text could still
 * give it away. With nothing safe left there is no reason, and the caller is told the status alone.
 */
final class UpstreamRefusalReason {

    /** The most of a refusal's body that is read. A longer body gives no reason. */
    static final int MAX_BODY_BYTES = 8 * 1024;

    /** The most characters passed on of each string; a longer one is cut. */
    static final int MAX_TEXT = 200;

    /** The shortest piece of a sent value looked for in the text, and the length of a part of a longer one. */
    private static final int MIN_PIECE = 4;
    private static final int PART = 8;

    /** Marks that show as nothing and are not format characters: variation selectors and the Hangul fillers. */
    private static final Pattern INVISIBLE = Pattern.compile(
            "[\\p{Cc}\\p{Cf}\\p{Cs}\\p{Co}\\p{Cn}\\x{034F}\\x{115F}\\x{1160}\\x{17B4}\\x{17B5}\\x{180B}-\\x{180F}"
                    + "\\x{FE00}-\\x{FE0F}\\x{E0100}-\\x{E01EF}]");

    private static final Pattern UNSAFE = Pattern.compile(
            "://"                                                       // a URL
                    + "|(?:\\d{1,3}\\.){3}\\d{1,3}"                     // an IPv4 address
                    + "|[0-9a-f]{0,4}:[0-9a-f]{0,4}:[0-9a-f:.]*"        // an IPv6 address
                    + "|[a-z0-9_.-]:\\d{2,5}(?!\\d)"                    // host:port
                    + "|[a-z0-9_-]+\\.[a-z][a-z0-9-]+"                  // a dotted host name or an email's domain
                    + "|(?:^|[^a-z0-9])/[a-z0-9_.-]+/|[a-z]:\\\\|\\\\\\\\"   // a file path
                    + "|<[a-z/!?]"                                      // markup
                    + "|\\b(?:bearer|basic)\\s+\\S{6,}"                 // an Authorization value
                    + "|(?<![a-z0-9_+/=~-])(?=[a-z0-9_+/=~-]*\\d)(?=[a-z0-9_+/=~-]*[a-z])[a-z0-9_+/=~-]{20,}",   // token
            Pattern.CASE_INSENSITIVE);

    private UpstreamRefusalReason() {
    }

    /**
     * The reason in a refusal's body, or null when it has none that is safe to show.
     *
     * @param body what was read of the answer, whole
     * @param sent the values the request carried that must not come back: the credential and its headers' values
     * @param host the server's host name, or null
     */
    static String of(byte[] body, McpJsonMapper json, Collection<String> sent, String host) {
        if (body == null || body.length == 0) {
            return null;
        }
        try {
            Map<?, ?> answer = json.readValue(body, Map.class);
            if (answer == null) {
                return null;
            }
            Object given = answer.get("error") instanceof Map<?, ?> error ? error.get("message") : answer.get("message");
            String error = shown(answer.get("error"), sent, host);
            String message = shown(given, sent, host);
            return error == null ? message : message == null ? error : error + ": " + message;
        } catch (Exception e) {
            return null;   // not JSON, or not readable: there is no reason, and the body is never quoted
        }
    }

    /** One of the server's strings, cleaned and cut, or null when it is not a string or not safe to show. */
    private static String shown(Object value, Collection<String> sent, String host) {
        if (!(value instanceof String given)) {
            return null;
        }
        String text = clean(given);
        // Checked whole, before the cut, so a cut cannot hide half of a credential from the check.
        if (text.isEmpty() || !safe(text, sent, host)) {
            return null;
        }
        if (text.length() <= MAX_TEXT) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(MAX_TEXT - 1)) ? MAX_TEXT - 1 : MAX_TEXT;
        return text.substring(0, end).strip();
    }

    /** One line of visible characters. Compatibility forms are folded first, so a full-width address is seen as one. */
    private static String clean(String text) {
        String folded = Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("[\\s\\x{85}\\p{Z}]+", " ");
        return INVISIBLE.matcher(folded).replaceAll("").replaceAll(" +", " ").strip();
    }

    private static boolean safe(String text, Collection<String> sent, String host) {
        if (UNSAFE.matcher(text).find()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        // Without its spaces too, so a credential the server broke up is still found.
        String joined = lower.replace(" ", "");
        if (host != null && !host.isBlank() && lower.contains(host.toLowerCase(Locale.ROOT))) {
            return false;
        }
        for (String value : sent) {
            if (value == null || value.isBlank()) {
                continue;
            }
            String whole = value.strip().toLowerCase(Locale.ROOT);
            if (lower.contains(whole)) {
                return false;
            }
            for (String piece : whole.split("[\\s:,;\"'{}=]+")) {
                if (piece.length() >= MIN_PIECE && (lower.contains(piece) || joined.contains(piece))) {
                    return false;
                }
                // A part of it, as in "the key sk-live-4f... is not valid".
                for (int i = 0; i + PART <= piece.length(); i++) {
                    if (joined.contains(piece.substring(i, i + PART))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }
}
