package com.example.ragbilibili.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VectorIDGeneratorTest {
    @Test
    void retriesUseDifferentVectorIdsAndKeepLegacyIdentityReadable() {
        String first = VectorIDGenerator.generate(1L, "BV1Test", 2, "firstAttempt");
        String retry = VectorIDGenerator.generate(1L, "BV1Test", 2, "retryAttempt");

        assertThat(first).isNotEqualTo(retry);
        assertThat(VectorIDGenerator.parse(first)).containsExactly("1", "BV1Test", "2");
        assertThat(VectorIDGenerator.parse("1_BV1Test_2")).containsExactly("1", "BV1Test", "2");
    }
}
