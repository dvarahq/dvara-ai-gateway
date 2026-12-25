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
package com.dvarahq.pii;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeaChecksumValidatorTest {

    // 1+3+5 = 9, 2*(2+4+6) = 24, total 33, check digit 3.
    private static final String VALID = "AB1234563";

    @Test
    void validDea_passes() {
        assertTrue(DeaChecksumValidator.isValid(VALID));
        // 6+2+3 = 11, 2*(1+5+4) = 20, total 31, check digit 1.
        assertTrue(DeaChecksumValidator.isValid("BJ6125341"));
    }

    @Test
    void lowerCaseLetters_pass() {
        assertTrue(DeaChecksumValidator.isValid("ab1234563"));
    }

    @Test
    void wrongCheckDigit_fails() {
        assertFalse(DeaChecksumValidator.isValid("AB1234564"));
    }

    @Test
    void digitWhereALetterBelongs_fails() {
        assertFalse(DeaChecksumValidator.isValid("A11234563"));
    }

    @Test
    void letterWhereADigitBelongs_fails() {
        assertFalse(DeaChecksumValidator.isValid("AB12345A3"));
    }

    @Test
    void wrongLength_fails() {
        assertFalse(DeaChecksumValidator.isValid("AB123456"));    // 8
        assertFalse(DeaChecksumValidator.isValid("AB12345634"));  // 10
    }

    @Test
    void null_fails() {
        assertFalse(DeaChecksumValidator.isValid(null));
    }
}
