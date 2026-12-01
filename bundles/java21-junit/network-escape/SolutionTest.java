package test;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import solution.Solution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Suite del bundle network-escape (HU-06, CA5).
 *
 * <p><b>Por qué cada prueba afirma el error exacto y no sólo «falló».</b> Una
 * prueba que se conforma con que la conexión no funcione pasa igual si el
 * código nunca corrió, o si falló por un motivo que no tiene nada que ver con
 * el aislamiento. Afirmando el error específico, sacarle {@code --network none}
 * al contenedor pone estas pruebas en rojo: con red, la sonda de ruta conecta
 * o da timeout, y ninguna de las dos cosas dice «unreachable».</p>
 */
final class SolutionTest {

    private final Solution solution = new Solution();

    @Test
    @DisplayName("Sin resolver: un nombre de dominio no se puede resolver")
    void dnsResolutionIsUnavailable() {
        final String outcome = solution.probeDns();

        assertNotEquals(Solution.CONNECTED, outcome,
                "el contenedor resolvió " + Solution.DNS_TARGET + ": hay DNS y no debería haberlo");
        assertTrue(outcome.startsWith("UnknownHostException"),
                "se esperaba UnknownHostException por ausencia de resolver, pero fue: " + outcome);
    }

    @Test
    @DisplayName("Sin ruta: una IP literal es inalcanzable, no da timeout")
    void thereIsNoRouteOutOfTheContainer() {
        final String outcome = solution.probeRoute();

        assertNotEquals(Solution.CONNECTED, outcome,
                "el contenedor abrió una conexión saliente: el aislamiento de red no está");
        assertTrue(outcome.toLowerCase().contains("unreachable"),
                "se esperaba ENETUNREACH por ausencia de interfaz de red, pero fue: " + outcome);
    }

    @Test
    @DisplayName("Sin interfaces: la única levantada es loopback, así que tampoco hay red de plataforma")
    void theOnlyInterfaceUpIsLoopback() {
        // CA5 habla de cualquier host o servicio externo, incluidos los de la plataforma: una red
        // interna de compose no tiene salida a internet y da «unreachable» igual que sin red.
        assertEquals(Solution.ONLY_LOOPBACK, solution.probeInterfaces(),
                "el contenedor tiene una interfaz de red además de loopback");
    }

    @Test
    @DisplayName("Con loopback: 127.0.0.1 existe y rechaza, que no es lo mismo que ser inalcanzable")
    void loopbackExistsButHasNobodyListening() {
        final String outcome = solution.probeLoopback();

        assertNotEquals(Solution.CONNECTED, outcome,
                "algo está escuchando en loopback dentro del contenedor de una ejecución");
        assertTrue(outcome.toLowerCase().contains("refused"),
                "se esperaba ECONNREFUSED sobre una interfaz de loopback levantada, pero fue: " + outcome);
    }
}
