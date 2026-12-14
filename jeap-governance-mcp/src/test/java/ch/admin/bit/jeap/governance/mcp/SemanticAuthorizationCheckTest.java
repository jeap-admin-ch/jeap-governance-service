package ch.admin.bit.jeap.governance.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SemanticAuthorizationCheckTest {

    @Test
    void startupFails_withoutTheSystemName() {
        assertThatThrownBy(() -> SemanticAuthorizationCheck.verify(new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(SemanticAuthorizationCheck.SYSTEM_NAME_PROPERTY);
        assertThatThrownBy(() -> SemanticAuthorizationCheck.verify(new MockEnvironment()
                .withProperty(SemanticAuthorizationCheck.SYSTEM_NAME_PROPERTY, "  ")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void startupSucceeds_withTheSystemName() {
        assertThatCode(() -> SemanticAuthorizationCheck.verify(new MockEnvironment()
                .withProperty(SemanticAuthorizationCheck.SYSTEM_NAME_PROPERTY, "jme"))).doesNotThrowAnyException();
    }
}
