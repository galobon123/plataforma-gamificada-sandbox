package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

/**
 * Un reporte crudo de la herramienta del perfil (06-api.openapi.yaml,
 * RawReport): el archivo tal como lo produjo, sin interpretar (D22).
 *
 * @param name ruta relativa del archivo dentro del buzón de reportes
 * @param content bytes del archivo, en base64 estándar (RFC 4648, con relleno)
 */
public record RawReportResponse(String name, String content) {
}
