package ar.edu.utn.frc.tup.p4.shared.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobTokenAlreadyUsedExceptionTest {

    @Test
    @DisplayName("Preserva el mensaje de error y hereda de RuntimeException")
    void preservesMessageAndInheritsFromRuntimeException() {
        final String reason = "Atomic consumption of job token lost the race against another worker";
        final JobTokenAlreadyUsedException exception = new JobTokenAlreadyUsedException(reason);

        assertThat(exception)
                .isInstanceOf(RuntimeException.class)
                .hasMessage(reason);
        assertThat(exception.getCause()).isNull();
    }

    @Test
    @DisplayName("Puede ser lanzada y capturada limpiamente en el flujo transaccional")
    void canBeThrownAndCaughtInTransactionalFlow() {
        assertThatThrownBy(() -> {
            throw new JobTokenAlreadyUsedException("token already consumed");
        })
                .isInstanceOf(JobTokenAlreadyUsedException.class)
                .isInstanceOf(RuntimeException.class)
                .hasMessage("token already consumed");
    }
}
