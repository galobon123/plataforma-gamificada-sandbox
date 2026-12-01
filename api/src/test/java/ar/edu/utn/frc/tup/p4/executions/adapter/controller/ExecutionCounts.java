package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Conteos SQL compartidos por los integration tests de controller
 * (un solo dueño de la query, en vez de copiarla en cada test).
 */
final class ExecutionCounts {

    private ExecutionCounts() {
    }

    /**
     * @param jdbcTemplate template conectado al esquema de la api
     * @param studentId alumno a contar
     * @return cantidad de ejecuciones persistidas del alumno
     */
    static int countExecutionsForStudent(final JdbcTemplate jdbcTemplate, final String studentId) {
        final Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM executions WHERE student_id = ?", Integer.class, studentId);
        return count == null ? 0 : count;
    }
}
