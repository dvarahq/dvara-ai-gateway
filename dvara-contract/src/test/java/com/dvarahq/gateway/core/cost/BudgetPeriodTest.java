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
package com.dvarahq.gateway.core.cost;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class BudgetPeriodTest {

    @Test
    void fromString_parsesKnownValuesUnderTurkishLocale() {
        Locale saved = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
        try {
            assertThat(BudgetPeriod.fromString("daily")).isEqualTo(BudgetPeriod.DAILY);
            assertThat(BudgetPeriod.fromString("lifetime")).isEqualTo(BudgetPeriod.LIFETIME);
            assertThat(BudgetPeriod.fromString("weekly")).isEqualTo(BudgetPeriod.WEEKLY);
            assertThat(BudgetPeriod.fromString("monthly")).isEqualTo(BudgetPeriod.MONTHLY);
        } finally {
            Locale.setDefault(saved);
        }
    }

    @Test
    void fromString_nullOrBlankOrUnknown_returnsMonthly() {
        assertThat(BudgetPeriod.fromString(null)).isEqualTo(BudgetPeriod.MONTHLY);
        assertThat(BudgetPeriod.fromString("  ")).isEqualTo(BudgetPeriod.MONTHLY);
        assertThat(BudgetPeriod.fromString("yearly")).isEqualTo(BudgetPeriod.MONTHLY);
    }
}
