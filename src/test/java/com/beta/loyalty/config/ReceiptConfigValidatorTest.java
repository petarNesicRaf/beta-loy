package com.beta.loyalty.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReceiptConfigValidatorTest {

    private ReceiptConfigValidator validator(boolean manualEnabled, String... profiles) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profiles);
        return new ReceiptConfigValidator(new ReceiptProperties(manualEnabled, 72), env);
    }

    @Test
    void prodWithManualEntryEnabled_failsStartup() {
        assertThatThrownBy(() -> validator(true, "prod").validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prod");
    }

    @Test
    void prodWithManualEntryDisabled_isFine() {
        assertThatCode(() -> validator(false, "prod").validate()).doesNotThrowAnyException();
    }

    @Test
    void nonProdWithManualEntryEnabled_isAllowed() {
        assertThatCode(() -> validator(true, "staging").validate()).doesNotThrowAnyException();
    }
}
