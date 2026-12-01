package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.shared.errors.CorruptReportsColumnException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Pins why {@link ReportsColumn} keeps its own strict mapper instead of sharing the lenient one of
 * {@link AgentResultJson}: the reports column is worker-written, attacker-influenced content that is
 * returned verbatim, so a repeated or unknown key must make it corrupt, while the agent result is
 * read field by field and tolerates both.
 */
class ReportsColumnMapperStrictnessTest {

    private static final UUID EXEC_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    @Test
    void theReportsColumnRejectsADuplicateKey() {
        final String column = "[{\"name\":\"a.xml\",\"name\":\"b.xml\",\"content\":\"eA==\"}]";

        assertThatThrownBy(() -> ReportsColumn.read(column, EXEC_ID))
                .isInstanceOf(CorruptReportsColumnException.class);
    }

    @Test
    void theReportsColumnRejectsAnUnknownKey() {
        final String column = "[{\"name\":\"a.xml\",\"content\":\"eA==\",\"extra\":1}]";

        assertThatThrownBy(() -> ReportsColumn.read(column, EXEC_ID))
                .isInstanceOf(CorruptReportsColumnException.class);
    }

    @Test
    void theAgentResultReaderAcceptsADuplicateKeyAndKeepsTheLastOne() {
        final String result = "{\"status\":\"INFRA_ERROR\",\"status\":\"COMPLETED\",\"unknown\":1}";

        assertThat(AgentResultJson.parse(result).status()).isEqualTo("COMPLETED");
    }
}
