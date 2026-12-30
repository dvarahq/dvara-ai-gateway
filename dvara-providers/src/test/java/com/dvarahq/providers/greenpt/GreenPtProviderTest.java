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
package com.dvarahq.providers.greenpt;

import com.dvarahq.core.exception.GatewayException;
import com.dvarahq.core.model.ChatRequest;
import com.dvarahq.core.model.EmbeddingRequest;
import com.dvarahq.core.model.MultimodalMessage;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GreenPtProviderTest {

    private static final String BASE_URL = "https://api.greenpt.ai/v1";
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final GreenPtProvider provider = new GreenPtProvider(
            key -> Optional.of("stub").filter(k -> key.equals("provider.greenpt.api-key")), BASE_URL, builder);

    @ParameterizedTest
    @ValueSource(strings = {"deepseek-v4.1-flash-1214", "glm-5.4"})
    void chatRequiresTheRoutingPrefixAndRemovesItUpstream(String model) {
        assertThat(provider.supports(chat(model))).isFalse();
        var request = chat("greenpt/" + model);
        assertThat(provider.supports(request)).isTrue();
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(header("Authorization", "Bearer stub"))
                .andExpect(jsonPath("$.model").value(model))
                .andRespond(withSuccess("""
                        {"id":"c1","object":"chat.completion","created":1,"model":"%s",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"hi"},"finish_reason":"stop"}],
                         "usage":{"prompt_tokens":3,"completion_tokens":1,"total_tokens":4}}
                        """.formatted(model), MediaType.APPLICATION_JSON));

        var response = provider.chat(request);
        assertThat(response.getChoices().get(0).getMessage().textContent()).isEqualTo("hi");
        assertThat(response.getUsage().getTotalTokens()).isEqualTo(4);
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"green-embedding", "qwen3-embedding-8b"})
    void evenAnExplicitRouteCannotSendAnEmbeddingModelToChat(String model) {
        assertThat(provider.supportsEmbedding(model)).isTrue();
        assertThat(provider.supportsEmbedding("greenpt/" + model)).isFalse();
        assertThat(provider.supports(chat("greenpt/" + model))).isFalse();
        // Naming a provider in a route bypasses supports().
        assertUnsupported("greenpt/" + model, () -> provider.chat(chat("greenpt/" + model)));
        assertUnsupported(model, () -> provider.chat(chat(model)));
        assertUnsupported("greenpt/" + model, () -> provider.streamChat(chat("greenpt/" + model)));
        server.verify();
    }

    @Test
    void usageFollowsTheFinishChunk() {
        server.expect(requestTo(BASE_URL + "/chat/completions"))
                .andExpect(jsonPath("$.model").value("glm-5.4"))
                .andExpect(jsonPath("$.stream").value(true))
                .andRespond(withSuccess("""
                        data: {"id":"c1","model":"glm-5.4","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

                        data: {"id":"c1","model":"glm-5.4","choices":[],"usage":{"prompt_tokens":3,"completion_tokens":1,"total_tokens":4}}

                        data: [DONE]
                        """, MediaType.TEXT_EVENT_STREAM));

        var chunks = provider.streamChat(chat("greenpt/glm-5.4"));
        var last = chunks.next();
        assertThat(last.isDone()).isTrue();
        assertThat(last.getUsage().getTotalTokens()).isEqualTo(4);
        assertThat(chunks.hasNext()).isFalse();
        server.verify();
    }

    @Test
    void leavesLegacyBgeRoutesToErnie() {
        assertThat(provider.supportsEmbedding("bge-multilingual-gemma2")).isFalse();
        assertThat(provider.supports(chat("greenpt/bge-multilingual-gemma2"))).isFalse();
        var request = chat("greenpt/bge-multilingual-gemma2");
        assertUnsupported(request.getModel(), () -> provider.chat(request));
        server.verify();
    }

    @Test
    void refusesUnknownEmbeddingModelsBeforeCallingUpstream() {
        assertThat(provider.supportsEmbedding("green-embedding-extra")).isFalse();
        var request = EmbeddingRequest.builder().model("green-embedding-extra").input(List.of("hi")).build();
        assertUnsupported(request.getModel(), () -> provider.embed(request));
        server.verify();
    }

    @Test
    void embeddingsPassThroughTheBareIdAndDimensions() {
        server.expect(requestTo(BASE_URL + "/embeddings"))
                .andExpect(header("Authorization", "Bearer stub"))
                .andExpect(jsonPath("$.model").value("qwen3-embedding-8b"))
                .andExpect(jsonPath("$.input[0]").value("hi"))
                .andExpect(jsonPath("$.dimensions").value(256))
                .andRespond(withSuccess("""
                        {"object":"list","model":"qwen3-embedding-8b",
                         "data":[{"object":"embedding","index":0,"embedding":[0.1,0.2]}],
                         "usage":{"prompt_tokens":1,"total_tokens":1}}
                        """, MediaType.APPLICATION_JSON));

        var response = provider.embed(EmbeddingRequest.builder().model("qwen3-embedding-8b")
                .input(List.of("hi")).dimensions(256).build());
        assertThat(response.getData().get(0).getEmbedding()).containsExactly(0.1, 0.2);
        server.verify();
    }

    @Test
    void listsChatWithItsPrefixAndEmbeddingsWithoutIt() {
        server.expect(requestTo(BASE_URL + "/models")).andRespond(withSuccess("""
                {"object":"list","data":[{"id":"glm-5.4"},{"id":"green-embedding"},{"id":"bge-multilingual-gemma2"}]}
                """, MediaType.APPLICATION_JSON));
        assertThat(provider.listModels()).extracting(m -> m.id())
                .containsExactlyInAnyOrder("greenpt/glm-5.4", "green-embedding");
        server.verify();
    }

    private static void assertUnsupported(String model, ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(GatewayException.class,
                        ex -> assertThat(ex.getCode()).isEqualTo("UNSUPPORTED_CAPABILITY"))
                .hasMessageContaining(model);
    }

    private static ChatRequest chat(String model) {
        return ChatRequest.builder().model(model).messages(List.of(MultimodalMessage.user("hi"))).build();
    }
}
