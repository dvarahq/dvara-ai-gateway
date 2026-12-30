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
import com.dvarahq.core.model.EmbeddingResponse;
import com.dvarahq.core.provider.ModelInfo;
import com.dvarahq.core.provider.ProviderCapabilities;
import com.dvarahq.core.secret.SecretProvider;
import com.dvarahq.providers.openai.AbstractOpenAiCompatibleProvider;
import com.dvarahq.providers.support.CredentialInterceptor;
import com.dvarahq.providers.support.HostedEmbeddings;
import com.dvarahq.providers.support.ProviderErrors;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/** GreenPT routes chat by prefix and embeddings by exact model id. */
public class GreenPtProvider extends AbstractOpenAiCompatibleProvider {

    private static final String PREFIX = "greenpt/";
    // ERNIE already owns bge-* embedding routes. Keep this legacy id off the chat path too.
    private static final String LEGACY_EMBEDDING = "bge-multilingual-gemma2";

    public GreenPtProvider(SecretProvider secretProvider, String baseUrl, RestClient.Builder builder) {
        super("greenpt", builder
                .baseUrl(baseUrl)
                .requestInterceptor(new CredentialInterceptor(
                        secretProvider, "provider.greenpt.api-key",
                        "Authorization", key -> "Bearer " + key))
                .build());
    }

    public GreenPtProvider(SecretProvider secretProvider, String baseUrl) {
        this(secretProvider, baseUrl, RestClient.builder());
    }

    @Override
    protected String upstreamLabel() {
        return "GreenPT";
    }

    @Override
    protected List<String> modelPrefixes() {
        return List.of(PREFIX);
    }

    @Override
    public boolean supports(ChatRequest request) {
        return super.supports(request) && isChatModel(request.getModel().substring(PREFIX.length()));
    }

    private boolean isChatModel(String id) {
        return id != null && !id.isBlank() && !supportsEmbedding(id) && !LEGACY_EMBEDDING.equals(id);
    }

    @Override
    protected Map<String, Object> buildChatBody(ChatRequest request) {
        String model = request.getModel();
        if (model != null && model.startsWith(PREFIX)) model = model.substring(PREFIX.length());
        // A route that selects a provider by name skips supports().
        if (!isChatModel(model)) {
            throw new GatewayException("UNSUPPORTED_CAPABILITY",
                    "GreenPT cannot use model '" + request.getModel() + "' for chat");
        }
        Map<String, Object> body = super.buildChatBody(request);
        body.put("model", model);
        return body;
    }

    @Override
    public boolean supportsEmbedding(String model) {
        return "green-embedding".equals(model) || "qwen3-embedding-8b".equals(model);
    }

    @Override
    public EmbeddingResponse embed(EmbeddingRequest request) {
        if (!supportsEmbedding(request.getModel())) {
            throw new GatewayException("UNSUPPORTED_CAPABILITY",
                    "GreenPT cannot use model '" + request.getModel() + "' for embeddings");
        }
        Map<String, Object> body = HostedEmbeddings.body(request);
        body.put("model", request.getModel());
        String answer = restClient.post()
                .uri("/embeddings")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .onStatus(status -> status.isError(), (req, res) -> {
                    throw ProviderErrors.refusal(upstreamLabel(), res, "GreenPT embedding error");
                })
                .body(String.class);
        return HostedEmbeddings.read(answer, request.getModel(), upstreamLabel());
    }

    @Override
    public List<ModelInfo> listModels() {
        return listOaiCompatModels("greenpt").stream()
                .filter(m -> supportsEmbedding(m.id()) || isChatModel(m.id()))
                .map(m -> supportsEmbedding(m.id()) ? m : new ModelInfo(PREFIX + m.id(), m.ownedBy(), m.created()))
                .toList();
    }

    @Override
    public ProviderCapabilities capabilities() {
        return new ProviderCapabilities(
                /* streaming */ true,
                /* vision */ true,
                /* tool calls */ true,
                /* structured outputs */ true,
                /* json mode */ true,
                /* batch */ false,
                /* streamed tool calls */ true,
                /* max context */ 1_000_000);
    }
}
