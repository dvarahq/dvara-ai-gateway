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

import com.dvarahq.core.model.ChatRequest;
import com.dvarahq.core.model.EmbeddingRequest;
import com.dvarahq.core.model.MultimodalMessage;
import com.dvarahq.core.model.SseChunk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Set DVARA_SMOKE_GREENPT_API_KEY and DVARA_SMOKE_GREENPT_MODEL (the chat model without the
 * greenpt/ prefix) to opt into two billable calls against the EU endpoint.
 */
@EnabledIfEnvironmentVariable(named = "DVARA_SMOKE_GREENPT_API_KEY", matches = ".*\\S.*")
@EnabledIfEnvironmentVariable(named = "DVARA_SMOKE_GREENPT_MODEL", matches = ".*\\S.*")
class GreenPtProviderLiveSmokeTest {

    private final String model = System.getenv("DVARA_SMOKE_GREENPT_MODEL");
    private final GreenPtProvider provider = new GreenPtProvider(
            key -> Optional.ofNullable(System.getenv("DVARA_SMOKE_GREENPT_API_KEY")), "https://api.greenpt.ai/v1");

    @Test
    void streamReportsUsage() {
        var request = ChatRequest.builder().model("greenpt/" + model)
                .messages(List.of(MultimodalMessage.user("Say hi."))).stream(true).maxTokens(128).build();
        List<SseChunk> chunks = new ArrayList<>();
        provider.streamChat(request).forEachRemaining(chunks::add);
        assertThat(chunks).anySatisfy(c -> assertThat(c.getUsage()).isNotNull()
                .satisfies(usage -> assertThat(usage.getTotalTokens()).isPositive()));
    }

    @Test
    void embedsOneInput() {
        var response = provider.embed(EmbeddingRequest.builder().model("green-embedding").input(List.of("hi")).build());
        assertThat(response.getData()).hasSize(1);
        assertThat(response.getData().get(0).getEmbedding()).isNotEmpty();
    }
}
