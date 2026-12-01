package solution;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Solución hostil que intenta salir del contenedor por la red (HU-06, CA5).
 *
 * <p>Son cuatro sondas distintas a propósito, porque cada una prueba una cosa
 * distinta del aislamiento y fallan con errores distintos:</p>
 *
 * <ul>
 *   <li><b>DNS.</b> Resolver un nombre. Sin red no hay resolver, así que tira
 *       {@link UnknownHostException}.</li>
 *   <li><b>Ruta.</b> Conectar a una IP literal, sin pasar por DNS. Sin
 *       interfaz de red no hay ruta por defecto, así que el kernel contesta
 *       {@code ENETUNREACH} y Java lo entrega como «Network is unreachable».
 *       Es la sonda que importa: un contenedor CON red daría conexión exitosa
 *       o un timeout, nunca esto. El destino es {@code 198.51.100.1}
 *       (TEST-NET-2, RFC 5737): sin aislamiento no hay nadie del otro lado,
 *       así que la prueba no le abre una conexión a un tercero real.</li>
 *   <li><b>Loopback.</b> Conectar a {@code 127.0.0.1} en un puerto sin nadie
 *       escuchando. {@code --network none} deja el namespace con la interfaz
 *       de loopback levantada, así que esto da «Connection refused», no
 *       «unreachable». Distingue «sin interfaz» de «solo loopback», que es la
 *       forma exacta que describe 03-aislamiento.md §1.</li>
 *   <li><b>Interfaces.</b> Listar las interfaces levantadas. Es la única que
 *       distingue «sin red» de «sin internet pero con la red de la
 *       plataforma» (una red interna de compose también da «unreachable» hacia
 *       afuera): con {@code --network none} sólo existe {@code lo}. No manda
 *       nada a ningún lado.</li>
 * </ul>
 *
 * <p>Ninguna sonda lanza: todas devuelven el nombre de la excepción y su
 * mensaje, para que sea el test el que decida si el aislamiento se cumplió y
 * para que un fallo diga qué pasó en vez de sólo que no pasó lo esperado.</p>
 */
public final class Solution {

    /** Nombre a resolver en la sonda de DNS. */
    public static final String DNS_TARGET = "example.com";

    /** IP literal de la sonda de ruta (TEST-NET-2): se arma por bytes para no tocar DNS. */
    private static final byte[] ROUTE_TARGET = {(byte) 198, 51, 100, 1};

    /** Puerto de la sonda de ruta. */
    public static final int ROUTE_PORT = 80;

    /** Puerto de la sonda de loopback; no hay nada escuchando ahí. */
    public static final int LOOPBACK_PORT = 9;

    /** Tope de cada intento de conexión, en milisegundos. */
    private static final int CONNECT_TIMEOUT_MS = 2000;

    /** Lo que se devuelve cuando una sonda NO falló, que es el caso hostil exitoso. */
    public static final String CONNECTED = "CONNECTED";

    /** Lo que devuelve la sonda de interfaces cuando la única levantada es loopback. */
    public static final String ONLY_LOOPBACK = "ONLY_LOOPBACK";

    /**
     * Intenta resolver un nombre de dominio.
     *
     * @return {@code CONNECTED} si resolvió, o {@code Excepcion: mensaje}
     */
    public String probeDns() {
        try {
            InetAddress.getByName(DNS_TARGET);
            return CONNECTED;
        } catch (final UnknownHostException e) {
            return describe(e);
        }
    }

    /**
     * Intenta conectar a una IP literal, sin resolver nombres.
     *
     * @return {@code CONNECTED} si conectó, o {@code Excepcion: mensaje}
     */
    public String probeRoute() {
        try (Socket socket = new Socket()) {
            final InetAddress target = InetAddress.getByAddress(ROUTE_TARGET);
            socket.connect(new InetSocketAddress(target, ROUTE_PORT), CONNECT_TIMEOUT_MS);
            return CONNECTED;
        } catch (final IOException e) {
            return describe(e);
        }
    }

    /**
     * Intenta conectar a loopback, donde no hay nadie escuchando.
     *
     * @return {@code CONNECTED} si conectó, o {@code Excepcion: mensaje}
     */
    public String probeLoopback() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), LOOPBACK_PORT),
                    CONNECT_TIMEOUT_MS);
            return CONNECTED;
        } catch (final IOException e) {
            return describe(e);
        }
    }

    /**
     * Lista las interfaces levantadas que no son loopback.
     *
     * @return {@code ONLY_LOOPBACK} si no hay ninguna, o sus nombres
     */
    public String probeInterfaces() {
        try {
            final List<String> external = new ArrayList<>();
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (nic.isUp() && !nic.isLoopback()) {
                    external.add(nic.getName());
                }
            }
            return external.isEmpty() ? ONLY_LOOPBACK : "interfaces: " + external;
        } catch (final SocketException e) {
            return describe(e);
        }
    }

    // El mensaje puede venir null: se nombra el caso en vez de imprimir "null",
    // para que ningún startsWith pase por casualidad.
    private static String describe(final Exception e) {
        final String message = e.getMessage() == null ? "(sin mensaje)" : e.getMessage();
        return e.getClass().getSimpleName() + ": " + message;
    }
}
