package ar.edu.utn.frc.tup.p4.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Arma el contexto de correlación del pedido en el MDC (issue #105): el
 * {@code X-Request-Id} del gateway y el trace-id/parent-id de su
 * {@code traceparent} W3C. Lo limpia siempre. El log de una línea por
 * pedido nunca vuelca headers ni cuerpo, solo método, ruta y estado.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationContextFilter extends OncePerRequestFilter {

    /** Header con el identificador de correlación que manda el gateway. */
    private static final String REQUEST_ID_HEADER = "X-Request-Id";

    /** Clave del MDC para el identificador de correlación. */
    private static final String MDC_KEY = "requestId";

    /** Forma válida de un {@code X-Request-Id}: hasta 128 caracteres. */
    private static final Pattern VALID_REQUEST_ID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    /** Header W3C con el contexto de traza que propaga el gateway. */
    private static final String TRACEPARENT_HEADER = "traceparent";

    /** Clave del MDC para el trace-id del {@code traceparent}. */
    private static final String TRACE_ID_MDC_KEY = "traceId";

    /** Clave del MDC para el parent-id del {@code traceparent}, como spanId. */
    private static final String SPAN_ID_MDC_KEY = "spanId";

    /** Versión reservada por la spec W3C: nunca válida. */
    private static final String RESERVED_VERSION = "ff";

    /** Rutas que no arman contexto ni loguean: los probes propios de la plataforma. */
    private static final String ACTUATOR_PREFIX = "/actuator";

    /** Status con el que se loguea una falla que la cadena no manejó. */
    private static final int UNHANDLED_FAILURE_STATUS = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;

    /** Formato del log de acceso: método, ruta y status. */
    private static final String ACCESS_LOG_FORMAT = "{} {} -> {}";

    /**
     * Forma válida de un {@code traceparent} (W3C Trace Context): versión
     * (grupo 1), trace-id (grupo 2), parent-id (grupo 3) y banderas, todos
     * hexadecimales.
     */
    private static final Pattern VALID_TRACEPARENT =
            Pattern.compile("([0-9a-fA-F]{2})-([0-9a-fA-F]{32})-([0-9a-fA-F]{16})-[0-9a-fA-F]{2}");

    /** Logger de la clase. */
    private static final Logger LOGGER = LoggerFactory.getLogger(CorrelationContextFilter.class);

    /** {@inheritDoc} */
    @Override
    protected boolean shouldNotFilter(final HttpServletRequest request) {
        return request.getRequestURI().startsWith(ACTUATOR_PREFIX);
    }

    /** {@inheritDoc} */
    @Override
    protected void doFilterInternal(final HttpServletRequest request, final HttpServletResponse response,
                                     final FilterChain filterChain) throws ServletException, IOException {
        final String requestId = request.getHeader(REQUEST_ID_HEADER);
        if (isValid(requestId)) {
            MDC.put(MDC_KEY, requestId);
        }
        final TraceContext traceContext = traceContextOf(request.getHeader(TRACEPARENT_HEADER));
        if (traceContext != null) {
            MDC.put(TRACE_ID_MDC_KEY, traceContext.traceId());
            MDC.put(SPAN_ID_MDC_KEY, traceContext.spanId());
        }
        try {
            filterChain.doFilter(request, response);
            LOGGER.info(ACCESS_LOG_FORMAT, request.getMethod(), request.getRequestURI(), response.getStatus());
        } catch (Exception ex) {
            LOGGER.warn(ACCESS_LOG_FORMAT, request.getMethod(), request.getRequestURI(), UNHANDLED_FAILURE_STATUS);
            throw ex;
        } finally {
            // Este filtro es el más externo de la cadena (@Order(HIGHEST_PRECEDENCE)):
            // limpiar siempre es correcto porque nunca pisa un valor que otro filtro
            // haya puesto antes. Si algún día deja de serlo, esto debería restaurar
            // el valor previo en vez de asumir que no había ninguno.
            MDC.remove(MDC_KEY);
            MDC.remove(TRACE_ID_MDC_KEY);
            MDC.remove(SPAN_ID_MDC_KEY);
        }
    }

    private static boolean isValid(final String requestId) {
        return requestId != null && VALID_REQUEST_ID.matcher(requestId).matches();
    }

    /**
     * Extrae trace-id y parent-id de un {@code traceparent} W3C. Rechaza
     * los valores inválidos según la spec: versión {@code ff}, trace-id
     * o parent-id todo ceros.
     *
     * @param traceparent header crudo, o nulo si no vino
     * @return trace-id y parent-id en minúsculas, o nulo si es inválido
     */
    private static TraceContext traceContextOf(final String traceparent) {
        if (traceparent == null) {
            return null;
        }
        final Matcher matcher = VALID_TRACEPARENT.matcher(traceparent);
        if (!matcher.matches()) {
            return null;
        }
        final String version = matcher.group(1);
        final String traceId = matcher.group(2);
        final String parentId = matcher.group(3);
        if (RESERVED_VERSION.equalsIgnoreCase(version) || isAllZeroHex(traceId) || isAllZeroHex(parentId)) {
            return null;
        }
        return new TraceContext(traceId.toLowerCase(Locale.ROOT), parentId.toLowerCase(Locale.ROOT));
    }

    private static boolean isAllZeroHex(final String hex) {
        return hex.chars().allMatch(c -> c == '0');
    }

    /**
     * Trace-id y parent-id ya validados y normalizados a minúsculas.
     *
     * @param traceId trace-id del {@code traceparent}
     * @param spanId parent-id del {@code traceparent}, usado como spanId propio
     */
    private record TraceContext(String traceId, String spanId) {
    }
}
