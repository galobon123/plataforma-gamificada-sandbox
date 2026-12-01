package ar.edu.utn.frc.tup.p4.sqlops;

import ar.edu.utn.frc.tup.p4.sqlcontract.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class SqlOperationFixtures {
    private SqlOperationFixtures() { }
    static SqlOperationInput input(UUID id) {
        return new SqlOperationInput(1, id, SqlOperation.CERTIFY, "a".repeat(64), "b".repeat(64), "fixture",
                SqlOperationInput.ENGINE_VERSION, SqlJson.MAPPER.valueToTree(Map.of("kind", "QUERY", "schema", "CREATE TABLE t(id INT)",
                        "datasets", List.of(Map.of("id", "visible", "seed", "INSERT INTO t VALUES(1)")), "reference", "SELECT id FROM t")),
                null, new SqlExecutionLimits(1000, 2000, 3000, 10, 100, 100));
    }

}
