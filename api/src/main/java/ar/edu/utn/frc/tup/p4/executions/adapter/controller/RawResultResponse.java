package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionDetail;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Salida cruda de una ejecución terminal, sin veredicto de negocio.
 * @param stdout salida estándar
 * @param stderr salida de error
 * @param reports archivos de reporte de la herramienta, con el contenido en base64
 * @param exitCode código de salida, nulo si no llegó a correr
 */
public record RawResultResponse(String stdout, String stderr, List<RawReportResponse> reports,
                               @JsonProperty("exit_code") Integer exitCode) {

    /**
     * @param detail el detalle de la ejecución, ya en un estado terminal
     * @return la salida cruda equivalente
     * @throws ar.edu.utn.frc.tup.p4.shared.errors.CorruptReportsColumnException
     *     si la columna de reportes está corrupta
     */
    public static RawResultResponse from(final ExecutionDetail detail) {
        return new RawResultResponse(detail.stdout(), detail.stderr(),
                ReportsColumn.read(detail.reports(), detail.id()), detail.toolExitCode());
    }
}
