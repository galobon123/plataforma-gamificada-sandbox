package ar.edu.utn.frc.tup.p4.executions.adapter.controller;


import ar.edu.utn.frc.tup.p4.shared.errors.CorruptReportsColumnException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;

/**
 * Lee la columna {@code executions.reports}: un arreglo JSON con un objeto
 * {@code {"name", "content"}} por archivo de reporte, donde {@code content} ya
 * está en base64. Lo escribe el worker; la API lo devuelve tal cual, sin
 * decodificarlo ni interpretarlo (D22). Una columna que no respete ese
 * formato está corrupta y no se devuelve a medias.
 */
final class ReportsColumn {

    /** Lector estricto: un campo desconocido o repetido es una columna corrupta. */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(com.fasterxml.jackson.core.JsonParser.Feature.INCLUDE_SOURCE_IN_LOCATION);

    /** Clase de utilidad: no se instancia. */
    private ReportsColumn() {
    }

    /**
     * Lee los reportes guardados.
     *
     * @param json contenido de la columna; nulo o en blanco si no hubo reportes
     * @param executionId id de la ejecución para trazabilidad de errores
     * @return los reportes, en el orden guardado; vacío si no hubo
     * @throws CorruptReportsColumnException si la columna no respeta el formato
     */
    @SuppressWarnings("PMD.PreserveStackTrace")
    static List<RawReportResponse> read(final String json, final UUID executionId) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        final List<RawReportResponse> reports;
        final int length = json.length();
        try {
            reports = MAPPER.readValue(json, new TypeReference<>() { });
        } catch (JsonProcessingException ex) {
            // Se descarta la causa: el mensaje de Jackson puede incluir el JSON,
            // que viene de un atacante y no debe filtrarse hacia los logs.
            throw new CorruptReportsColumnException(executionId, length, CorruptReportsColumnException.Reason.INVALID_JSON);
        }
        if (reports == null || reports.stream().anyMatch(ReportsColumn::isIncomplete)) {
            throw new CorruptReportsColumnException(executionId, length, CorruptReportsColumnException.Reason.INCOMPLETE_REPORT);
        }
        return List.copyOf(reports);
    }

    /**
     * Dice si a un reporte le falta el nombre o el contenido.
     *
     * @param report reporte leído
     * @return si está incompleto
     */
    private static boolean isIncomplete(final RawReportResponse report) {
        return report == null || report.name() == null || report.content() == null;
    }
}
