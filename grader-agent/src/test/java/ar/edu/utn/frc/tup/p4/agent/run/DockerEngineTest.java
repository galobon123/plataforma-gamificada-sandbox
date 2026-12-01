package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.transport.DockerHttpClient;
import java.io.IOException;
import org.junit.jupiter.api.Test;

/** Closing the engine releases each connection once, with no daemon. */
class DockerEngineTest {

    private final DockerClient control = mock(DockerClient.class);
    private final DockerClient waiter = mock(DockerClient.class);
    private final DockerHttpClient raw = mock(DockerHttpClient.class);
    private final DockerEngine engine = new DockerEngine(control, waiter, raw);

    @Test
    void closingClosesBothClientsAndLeavesTheSharedTransportToTheControlClient() throws Exception {
        engine.close();

        verify(control).close();
        verify(waiter).close();
        // raw is the transport of control: closing control already closed it.
        verifyNoInteractions(raw);
    }

    @Test
    void aFailingClientDoesNotKeepTheOtherOneOpen() throws Exception {
        doThrow(new IOException("control broke")).when(control).close();

        assertThatThrownBy(engine::close).isInstanceOf(IOException.class).hasMessage("control broke");
        verify(waiter).close();
    }

    @Test
    void whenBothFailTheSecondFailureIsKeptAsSuppressed() throws Exception {
        doThrow(new IOException("control broke")).when(control).close();
        doThrow(new IOException("waiter broke")).when(waiter).close();

        assertThatThrownBy(engine::close).isInstanceOf(IOException.class).hasMessage("control broke")
                .satisfies(e -> assertThat(e.getSuppressed()).singleElement()
                        .satisfies(s -> assertThat(s).hasMessage("waiter broke")));
    }

    @Test
    void closingWorksInATryWithResources() {
        assertThatCode(() -> {
            try (DockerEngine scoped = engine) {
                assertThat(scoped.control()).isSameAs(control);
            }
        }).doesNotThrowAnyException();
        assertThat(engine.waiter()).isSameAs(waiter);
    }
}
