#!/usr/bin/env bash
#
# supervisor.sh — Entrypoint de aislamiento (supervisor) para ms-sandbox
# Especificación de referencia: doc-sandbox/arquitectura/03-aislamiento.md (§3 y §6) y 04-ejecutor.md (§7)
#
# Funciones principales:
# 1. Leer de stdin el nonce secreto, la longitud del guion de runner, el guion y el tar del bundle.
# 2. Validar el tar antes de extraerlo (lista blanca estricta, sin traversal ni symlinks, con límites de recursos).
# 3. Exportar variables de entorno de contrato y preparar directorios en /work (tmpfs con noexec).
# 4. Invocar el runner desviando su stdout y stderr a archivos aislados.
# 5. Aplicar backstop de 55s de tiempo de pared para el supervisor y registrar CPU real de procesos hijos.
# 6. Barrer y contar procesos sobrevivientes.
# 7. Empaquetar buzón de reportes y truncar logs si exceden 64 KiB.
# 8. Emitir el sobre JSON sandbox.layer1/v3 entre delimitadores estrictos:
#    ---SANDBOX-<nonce>-INICIO---
#    { sobre }
#    ---SANDBOX-<nonce>-FIN---
#

set -uo pipefail

# PID 1 must be the non-dumpable copy of bash (HU-08 CA2), whichever way the container was started: the
# executor sets Entrypoint to this script, which replaces the image entrypoint. $BASH is the path of the
# running interpreter, so no environment variable can switch the guard off. If the copy is missing the run
# fails closed instead of going on with a PID 1 that runner could write through.
if [ "${BASH:-}" != /opt/sandbox/bash-nd ]; then
    [ -x /opt/sandbox/bash-nd ] || { echo "supervisor: /opt/sandbox/bash-nd is missing" >&2; exit 70; }
    exec /opt/sandbox/bash-nd "$0" "$@"
fi

MAX_STREAM_BYTES=65536

# Límite oficial de tamaño de bundle según 04-ejecutor.md §4.3 (MAX_BUNDLE_BYTES)
MAX_BUNDLE_BYTES=2097152

# Topes de validación del tar de la entrega (HU-06 CA3, T-06-10; 03-aislamiento.md §3). La documentación exige
# limitar cantidad de entradas, largo de nombre y profundidad de ruta pero no fija los números; T-06-10 los fija
# acá. Un bundle tiene como máximo MAX_BUNDLE_BYTES (2 MiB, unas 4.000 cabeceras de 512 bytes), así que 500
# entradas cubren con holgura un proyecto real (fuentes, tests y configuración) y cortan una bomba de entradas
# vacías mucho antes del máximo físico. 256 caracteres de ruta y 10 niveles de profundidad superan cualquier
# estructura de paquetes Java habitual. Para cambiarlos hay que cambiar estas tres constantes y su test.
MAX_TAR_ENTRIES=500 # tope de entradas por tar
MAX_PATH_LEN=256    # tope de longitud de nombre de entrada
MAX_PATH_DEPTH=10   # tope de profundidad de ruta

# Función para obtener microsegundos de CPU acumulados en el contenedor
get_cpu_usec() {
    if [ -f /sys/fs/cgroup/cpu.stat ]; then
        awk '/^usage_usec/ {print $2}' /sys/fs/cgroup/cpu.stat 2>/dev/null || echo 0
    elif [ -f /proc/self/stat ]; then
        # Campos 14=utime, 15=stime, 16=cutime, 17=cstime en clock ticks (10ms por tick aprox)
        read -r _ _ _ _ _ _ _ _ _ _ _ _ _ _ u s cu cs _ < /proc/self/stat
        echo $(( (u + s + cu + cs) * 10000 ))
    else
        echo 0
    fi
}

# Función para emitir sobre JSON y terminar
emit_envelope_and_exit() {
    local schema="sandbox.layer1/v3"
    local result="$1"
    local exit_code="$2"
    local detail="$3"
    local tool_exit_code="${4:-null}"
    local surviving_processes="${5:-0}"
    local eval_ms="${6:-0}"
    local cpu_eval_ms="${7:-0}"
    local reports_b64="${8:-}"
    local stdout_b64="${9:-}"
    local stderr_b64="${10:-}"
    local is_truncated="${11:-false}"

    # Escapar comillas dobles y caracteres de escape en detail
    local safe_detail
    safe_detail=$(printf '%s' "$detail" | sed 's/\\/\\\\/g; s/"/\\"/g; s/\r//g; s/\n/\\n/g; s/\t/\\t/g')

    local json_envelope
    json_envelope=$(printf '{"schema":"%s","result":"%s","detail":"%s","toolExitCode":%s,"survivingProcesses":%d,"resources":{"evalMs":%d,"cpuEvalMs":%d},"reportsTarGzB64":"%s","stdoutB64":"%s","stderrB64":"%s","truncated":%s}' \
        "$schema" "$result" "$safe_detail" "$tool_exit_code" "$surviving_processes" "$eval_ms" "$cpu_eval_ms" "$reports_b64" "$stdout_b64" "$stderr_b64" "$is_truncated")

    # Emisión exacta según 04-ejecutor.md §7 (línea 573): ---SANDBOX-<nonce>-INICIO--- y ---SANDBOX-<nonce>-FIN---
    if [[ -n "${NONCE:-}" ]]; then
        printf -- "---SANDBOX-%s-INICIO---\n%s\n---SANDBOX-%s-FIN---\n" "$NONCE" "$json_envelope" "$NONCE"
    else
        printf "%s\n" "$json_envelope"
    fi

    exit "$exit_code"
}

# Close every file descriptor >= 3 of the current shell (HU-08 CA2). It reads /proc/self/fd, so it does not
# depend on a fixed upper bound. Run it in a subshell: it must never close the descriptors of supervisor itself.
close_inherited_fds() {
    local fd_path fd
    for fd_path in /proc/self/fd/*; do
        fd=${fd_path##*/}
        if [ "$fd" -ge 3 ] 2>/dev/null; then
            { exec {fd}>&-; } 2>/dev/null
        fi
    done
}

# Output accumulator (HU-08 CA2): keeps the first MAX_STREAM_BYTES + 1 bytes of stdin in the file $1 and drains
# (discards) the rest, so the writer never receives SIGPIPE and the file never grows past the cap. The extra
# byte lets step 11 tell "exactly at the cap" from "over the cap".
# `head` writes unbuffered (stdbuf -o0): stdio would keep what it read until it exits, and a `head` killed at the
# drain deadline would take everything with it. The drain is an exec, not a fork: runner can exhaust the process table, and an accumulator that still had to fork
# `cat` would stop reading and let the writer die of SIGPIPE.
capture_capped() {
    close_inherited_fds
    stdbuf -o0 head -c "$((MAX_STREAM_BYTES + 1))" > "$1"
    exec cat > /dev/null
}

# Registers accumulator $1 and its `head`: waits until the accumulator has forked it (bounded, 5 s) and records both
# PIDs in CAP_PIDS. runner must not start before that: a runner that exhausts the process table first would leave the
# accumulator unable to fork `head` and the output would be lost. The list is filled here, before runner runs,
# because the survivor sweep cannot fork to look processes up while runner may be flooding the process table.
CAP_PIDS=""
register_accumulator() {
    local i child
    for i in $(seq 1 50); do
        child=$(pgrep -P "$1" 2>/dev/null | tr '\n' ' ')
        if [ -n "$child" ]; then
            CAP_PIDS="$CAP_PIDS $1 $child"
            return 0
        fi
        sleep 0.1
    done
    CAP_PIDS="$CAP_PIDS $1"
    return 1
}

# Sets P_UID to the real uid of process $1, read from /proc/$1/status with builtins only. The survivor sweep must not
# fork: every helper supervisor starts while a survivor is still alive is a process the survivor can open through
# /proc/<pid>/fd and write into (the pipe of a command substitution, for example).
P_UID=""
proc_uid() {
    local line
    P_UID=""
    while IFS= read -r line; do
        case $line in
            Uid:*) set -- $line; P_UID=$2; return 0 ;;
        esac
    done < "/proc/$1/status" 2> /dev/null
    return 1
}

# True when pid $1 is one of the output accumulator processes (registered in CAP_PIDS). The survivor sweep skips them.
is_capture_helper() {
    case " $CAP_PIDS " in
        *" $1 "*) return 0 ;;
        *) return 1 ;;
    esac
}

# Preparación de directorios en /work (tmpfs)
export SANDBOX_IN="/work/bundle"
export SANDBOX_REPORTS="/work/reports"
export SANDBOX_TMP="/work/tmp"
export SANDBOX_STATUS="/work/status"
export SANDBOX_LIBS="/libs"
export SANDBOX_MEM_MB="${SANDBOX_MEM_MB:-512}"

mkdir -p "$SANDBOX_IN" "$SANDBOX_REPORTS" "$SANDBOX_TMP" "$SANDBOX_STATUS"
chmod 0700 "$SANDBOX_IN" "$SANDBOX_REPORTS" "$SANDBOX_TMP" "$SANDBOX_STATUS"

# 1. Leer Nonce (línea 1 de stdin)
if ! IFS= read -r NONCE; then
    emit_envelope_and_exit "INVALID_BUNDLE" 22 "Fallo al leer nonce de stdin"
fi
NONCE=$(printf '%s' "$NONCE" | tr -d '\r\n')

# 2. Leer longitud del guion de runner (línea 2 de stdin)
if ! IFS= read -r SCRIPT_LEN; then
    emit_envelope_and_exit "INVALID_BUNDLE" 22 "Fallo al leer longitud de guion de runner de stdin"
fi
SCRIPT_LEN=$(printf '%s' "$SCRIPT_LEN" | tr -d '\r\n')

if ! [[ "$SCRIPT_LEN" =~ ^[0-9]+$ ]]; then
    emit_envelope_and_exit "INVALID_BUNDLE" 22 "Longitud de guion invalida: $SCRIPT_LEN"
fi

# 3. Leer exactamente SCRIPT_LEN bytes de stdin para el guion de runner
RUNNER_SCRIPT="$SANDBOX_TMP/runner.sh"
if [ "$SCRIPT_LEN" -gt 0 ]; then
    if ! head -c "$SCRIPT_LEN" > "$RUNNER_SCRIPT"; then
        emit_envelope_and_exit "INVALID_BUNDLE" 22 "Fallo al leer guion de runner"
    fi
else
    emit_envelope_and_exit "INVALID_BUNDLE" 22 "Guion de runner vacio"
fi

# 4. Leer el resto de stdin: el tar stream del bundle
TAR_FILE="$SANDBOX_TMP/bundle.tar"
cat > "$TAR_FILE"

if [ ! -s "$TAR_FILE" ]; then
    emit_envelope_and_exit "INVALID_BUNDLE" 22 "Bundle tar vacio"
fi

TAR_SIZE=$(stat -c %s "$TAR_FILE" 2>/dev/null || echo 0)
if [ "$TAR_SIZE" -gt "$MAX_BUNDLE_BYTES" ]; then
    emit_envelope_and_exit "INVALID_BUNDLE" 22 "El bundle excede el tamano maximo de $MAX_BUNDLE_BYTES bytes ($TAR_SIZE)"
fi

# 5. Validación estructural estricta del tar (HU-06 CA3)
# Los nombres los lista el propio GNU tar de la imagen (el mismo binario que luego extrae en el paso 6).
# El escaneo de typeflags (5c) es propio y deliberadamente más estricto que tar: si algo discrepa, se
# rechaza. La validación es en tres fases:
#   a) Verificación de magic bytes de compresión (antes de invocar tar): rechaza gzip, bzip2, xz, zstd.
#   b) Verificación del magic ustar en offset 257: rechaza cualquier archivo que no sea tar.
#   c) Recorrido cabecera por cabecera de los typeflags: rechaza sparse ('S') y cualquier tipo raro.
#   d) Un unico pase del listado verbose con --quoting-style=escape (los nombres con saltos de linea,
#      tabs y otros bytes de control salen escapados y no pueden generar lineas falsas) procesado con
#      awk. Cada linea se valida: tipo de entrada (solo '-' y 'd'), bits setuid/setgid, ruta absoluta,
#      segmento '..', '//', caracteres de control, longitud de nombre, profundidad y nombres duplicados.
# El bundle es un tar SIN comprimir (04-ejecutor.md §4.3): el comprimido se rechaza antes de que tar
# lo vea. El tope de 501 líneas leídas evita que un listado hostil se lea hasta el final.
VALIDATION_DETAIL=""

# --- 5a. Magic bytes de compresión (primeros bytes del tar, sin invocar tar) ---
# gzip: 1f 8b  | bzip2: 42 5a 68 ("BZh")  | xz: fd 37 7a 58 5a 00  | zstd: 28 b5 2f fd
_magic_hex=$(od -A n -t x1 -N 6 "$TAR_FILE" 2>/dev/null | tr -d ' \n')
case "$_magic_hex" in
    1f8b*)
        emit_envelope_and_exit "INVALID_BUNDLE" 22 "El bundle esta comprimido con gzip (solo se acepta tar sin comprimir)" ;;
    425a68*)
        emit_envelope_and_exit "INVALID_BUNDLE" 22 "El bundle esta comprimido con bzip2 (solo se acepta tar sin comprimir)" ;;
    fd377a585a00*)
        emit_envelope_and_exit "INVALID_BUNDLE" 22 "El bundle esta comprimido con xz (solo se acepta tar sin comprimir)" ;;
    28b52ffd*)
        emit_envelope_and_exit "INVALID_BUNDLE" 22 "El bundle esta comprimido con zstd (solo se acepta tar sin comprimir)" ;;
esac

# --- 5b. Magic ustar en offset 257 (5 bytes: "ustar") ---
_ustar_hex=$(od -A n -t x1 -j 257 -N 5 "$TAR_FILE" 2>/dev/null | tr -d ' \n')
case "$_ustar_hex" in
    7573746172*) : ;;  # "ustar" — formato tar válido (ustar, gnu, pax)
    *) emit_envelope_and_exit "INVALID_BUNDLE" 22 "El archivo no es un tar valido (magic ustar ausente en offset 257)" ;;
esac

# --- 5c. Entradas sparse y typeflags no permitidos ---
# El listado de GNU tar muestra un archivo sparse como un archivo regular común (verificado en la
# imagen), así que el único rastro es el typeflag 'S' de su cabecera. Para leer ESE byte hay que
# recorrer el tar cabecera por cabecera, saltando los bloques de datos según el tamaño declarado:
# mirar el byte 156 de todos los bloques rechazaría archivos legítimos, porque el contenido de un
# archivo puede tener una 'S' en esa posición.
# Se aceptan solo los typeflags que producen las herramientas normales: archivo regular ('0' o NUL,
# y '7'), directorio ('5') y las extensiones de nombre largo ('L', 'K') y PAX ('x', 'g'). Cualquier
# otro (incluido 'S') se rechaza. En un directorio no se salta ningún dato, igual que hace GNU tar.
# Un tar con formato PAX puede declarar un archivo sparse en sus atributos extendidos
# ("GNU.sparse.*") y puede cambiar el tamaño de un archivo con un registro "size=": se buscan ambos solo en
# los datos de las cabeceras 'x' y 'g', no en el contenido de los archivos, que puede decir cualquier cosa. Esos datos son unas pocas líneas de texto: una cabecera
# extendida de más de 8 KiB no la escribe ninguna herramienta habitual y se rechaza.
if ! _scan_detail=$(od -A d -t x1 -v "$TAR_FILE" 2>/dev/null | awk '
    BEGIN {
        for (d = 0; d < 8; d++) digit[sprintf("3%d", d)] = d
        skip = 0; pos = 0; size = 0; typeflag = ""; nonzero = 0; bad_size = 0; finished = 0
        pax = 0; pax_bytes = ""
    }
    /^[0-9]/ {
        if (finished) next
        n = NF - 1
        # Los bytes de datos se saltan de a línea completa cuando se puede.
        if (skip >= n && !pax) { skip -= n; next }
        for (i = 2; i <= NF; i++) {
            if (skip > 0) {
                # Datos de una cabecera PAX: se juntan los bytes en hex ("47 4e 55 ...") y al terminar se
                # busca "GNU.sparse" (47 4e 55 2e 73 70 61 72 73 65).
                if (pax) {
                    pax_bytes = pax_bytes " " $i
                    if (skip == 1) {
                        if (index(pax_bytes, " 47 4e 55 2e 73 70 61 72 73 65") > 0) {
                            print "atributos PAX GNU.sparse en una cabecera extendida"; exit 1
                        }
                        # Un registro PAX "size=" reemplaza al tamaño de la cabecera ustar en GNU tar, que es
                        # el que usa este recorrido: los dos se desincronizarían. Un registro es
                        # "<largo> <clave>=<valor>\n", así que la clave va después de dígitos y un espacio.
                        if (match(pax_bytes, /(^| 0a)( 3[0-9])+ 20 73 69 7a 65 3d/)) {
                            print "atributo PAX size en una cabecera extendida"; exit 1
                        }
                        pax = 0; pax_bytes = ""
                    }
                }
                skip--; continue
            }
            b = $i
            if (b != "00") nonzero = 1
            # Campo de tamaño (bytes 124-135): solo dígitos octales seguidos de NUL o espacios. GNU tar
            # acepta además espacios iniciales y otros formatos; si el escaneo los leyera distinto que tar,
            # se desincronizaría y podría tomar por datos una cabecera que tar sí lee. Todo lo demás se
            # rechaza (se decide al final de la cabecera: un bloque de ceros no tiene tamaño válido).
            if (pos == 124) { size = 0; size_state = 0 }
            if (pos >= 124 && pos <= 135) {
                if (size_state == 2) { if (b != "00" && b != "20") bad_size = 1 }
                else if (b in digit) { size_state = 1; size = size * 8 + digit[b] }
                else if (size_state == 1 && (b == "00" || b == "20")) size_state = 2
                else bad_size = 1
            }
            if (pos == 156) typeflag = b
            pos++
            if (pos == 512) {
                pos = 0
                # Un bloque de ceros es el fin del archivo: GNU tar deja de leer ahí y ignora lo que siga.
                if (!nonzero) { finished = 1; continue }
                nonzero = 0
                if (bad_size) { print "campo de tamano invalido o no canonico"; exit 1 }
                if (typeflag == "30" || typeflag == "00" || typeflag == "37" || typeflag == "78" || \
                    typeflag == "67" || typeflag == "4c" || typeflag == "4b") {
                    skip = int((size + 511) / 512) * 512
                    if (typeflag == "78" || typeflag == "67") {
                        if (size > 8192) { print "cabecera PAX de mas de 8 KiB"; exit 1 }
                        pax = (skip > 0)
                    }
                } else if (typeflag == "35") {
                    skip = 0
                } else {
                    print "typeflag no permitido en la cabecera: 0x" typeflag; exit 1
                }
            }
        }
    }
'); then
    emit_envelope_and_exit "INVALID_BUNDLE" 22 "El tar contiene entradas no permitidas (sparse o tipo desconocido): $_scan_detail"
fi

# --- 5d. Un único pase de listado verbose con validación awk ---
# tar --list --verbose --quoting-style=escape --numeric-owner --utc produce una línea por entrada.
# Con --quoting-style=escape los nombres con saltos de línea, tabs y otros caracteres de control
# se escapan (ej. "bad\nname.txt"), de forma que no pueden generar líneas extra ni confundir el parser.
# La secuencia 'timeout 5s' limita el tiempo total.
# El awk corta en cuanto ve la entrada MAX_TAR_ENTRIES+1 (exit) y no lee el resto: si el listado tiene
# más de 500 entradas se rechaza el bundle sin procesarlo entero (defensa contra listados hostiles largos).
#
# Formato de cada línea del listado verbose:
#   PERMS UID/GID SIZE DATE TIME NAME
#   Ej: -rw-r--r-- 0/0 2 1970-01-01 00:00 some/path.txt
#   PERMS[1]: '-' archivo regular, 'd' directorio, 'l' symlink, 'h' hardlink, 'p' FIFO, etc.
#   PERMS[4]: 's' indica setuid  (bit 04000)
#   PERMS[7]: 's' indica setgid  (bit 02000)
#   NAME es todo lo que sigue a la hora, cortado por posición (los espacios repetidos se conservan).
#   Los symlinks y hardlinks se rechazan por el tipo antes de mirar el nombre.
if ! VALIDATION_DETAIL=$(
    _tar_size_awk=$(stat -c %s "$TAR_FILE" 2>/dev/null || echo 0)
    timeout 5s tar --list --verbose --quoting-style=escape --numeric-owner --utc -f "$TAR_FILE" 2>&1 | \
    awk -v max_entries="$MAX_TAR_ENTRIES" \
        -v max_path_len="$MAX_PATH_LEN" \
        -v max_path_depth="$MAX_PATH_DEPTH" \
        -v tar_size="$_tar_size_awk" \
    '
    BEGIN { entry_count = 0; _rc = 0 }

    # Descartar advertencias de tar (ej. "tar: Removing leading /") — errores fatales de tar
    # ya habrían terminado el proceso con código no cero antes de que awk lo vea.
    /^tar: / { next }

    {
        entry_count++

        # Parar en el primer registro que supere el límite: no leer el resto del listado.
        if (entry_count > max_entries) {
            print "El bundle excede el limite de " max_entries " entradas (" entry_count ")"
            _rc = 1; exit
        }

        perms = $1
        type_char = substr(perms, 1, 1)

        # 1. Solo se aceptan archivos regulares ("-") y directorios ("d")
        if (type_char != "-" && type_char != "d") {
            print "El tar contiene tipos de entrada no permitidos (solo archivos regulares y directorios): " type_char
            _rc = 1; exit
        }

        # El nombre empieza después de "PERMS UID/GID TAMAÑO FECHA HORA " y se corta por posición, no por
        # campos: awk colapsa los espacios repetidos, así que un nombre con dos espacios seguidos quedaría
        # distinto del que hay en el tar (falsos duplicados y largo subestimado).
        if (!match($0, /^[^ ]+ [0-9]+\/[0-9]+ +[0-9]+ [0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9] [0-9][0-9]:[0-9][0-9] /)) {
            print "El listado de tar tiene un formato no reconocido"
            _rc = 1; exit
        }
        name = substr($0, RLENGTH + 1)

        # 2. Bits setuid (pos 4 = "s" o "S") y setgid (pos 7 = "s" o "S") — sticky ("t") no es setuid/setgid
        if (substr(perms, 4, 1) == "s" || substr(perms, 4, 1) == "S" || substr(perms, 7, 1) == "s" || substr(perms, 7, 1) == "S") {
            print "El tar contiene permisos especiales (setuid/setgid)"
            _rc = 1; exit
        }

        # Normalizar: quitar trailing "/" para directorios
        normalized = name
        sub(/\/$/, "", normalized)

        # La entrada "." es el directorio raíz del tar — válida, se cuenta pero no se valida como ruta.
        if (normalized == ".") { next }

        # 3. Nombres vacíos
        if (normalized == "") {
            print "El tar contiene nombres vacios o invalidos"
            _rc = 1; exit
        }

        # 4. Rutas absolutas (comienzan con "/")
        if (substr(normalized, 1, 1) == "/") {
            print "El tar contiene rutas absolutas o traversal (..): " name
            _rc = 1; exit
        }

        # 5. Segmentos ".." en la ruta y "//"
        if (index(normalized, "//") > 0) {
            print "El tar contiene rutas absolutas o traversal (//): " name
            _rc = 1; exit
        }
        n = split(normalized, parts, "/")
        for (j = 1; j <= n; j++) {
            if (parts[j] == "..") {
                print "El tar contiene rutas absolutas o traversal (..): " name
                _rc = 1; exit
            }
        }

        # 6. Caracteres de control en nombres.
        # Con --quoting-style=escape los caracteres de control aparecen como secuencias de escape de una
        # letra o como octales (\NNN). Secuencias de una letra reconocidas por GNU tar:
        #   \a (0x07), \b (0x08), \f (0x0c), \n (0x0a), \r (0x0d), \t (0x09), \v (0x0b)
        # \0NNN — escape octal (cualquier byte); \\ es un backslash literal (permitido).
        # Se detecta cualquier \X donde X no es \ (para ignorar \\) ni un char imprimible ASCII simple
        # que tar no necesita escapar; en la práctica GNU tar solo escapa los control chars listados arriba
        # y los bytes no-ASCII como octales.
        tmp = normalized
        while (length(tmp) > 0) {
            pos = index(tmp, "\\")
            if (pos == 0) break
            next_char = substr(tmp, pos + 1, 1)
            if (next_char == "\\") {
                # "\\" es un backslash literal en el nombre — permitido
                tmp = substr(tmp, pos + 2)
            } else {
                # Cualquier otra secuencia \X — rechazar (control char o escape desconocido)
                print "El tar contiene nombres con caracteres de control: " name
                _rc = 1; exit
            }
        }

        # 7. Longitud del nombre en el tar (sin trailing /). El awk de la imagen es mawk, cuyo length()
        # cuenta bytes: un nombre con caracteres no ASCII cuenta más que sus caracteres.
        # Con --quoting-style=escape cada \X representa 1 byte y \\ representa 1 byte.
        # Para longitudes exactas usamos el nombre "crudo" (antes de quitar /).
        # Simplificación conservadora: usar length(normalized) que sobreestima levemente si hay escapes
        # (los \n etc. cuentan como 2 chars en la representación escapada pero son 1 byte real).
        # Como el límite es 256 y los bundles son pequeños, la sobreestimación no afecta casos válidos.
        if (length(normalized) > max_path_len) {
            print "El tar excede el largo maximo de ruta (" max_path_len "): " name
            _rc = 1; exit
        }

        # 8. Profundidad: contar segmentos no vacíos y distintos de "."
        depth = 0
        for (j = 1; j <= n; j++) {
            if (parts[j] != "" && parts[j] != ".") depth++
        }
        if (depth > max_path_depth) {
            print "El tar excede la profundidad maxima de ruta (" max_path_depth "): " name
            _rc = 1; exit
        }

        # 9. Nombres duplicados (incluyendo el caso directorio "a/" y archivo "a")
        if (normalized in seen) {
            print "El tar contiene nombres duplicados: " normalized
            _rc = 1; exit
        }
        seen[normalized] = 1
    }

    END {
        # Si el listado está vacío pero el tar tiene más de 1024 bytes (dos bloques cero de fin de archivo),
        # hay entradas que GNU tar no lista (ej. XHDTYPE como entrada standalone, entradas con typeflag
        # desconocido). Un tar vacío válido tiene exactamente 1024 bytes. Fallar cerrado.
        if (entry_count == 0 && tar_size > 1024) {
            print "El tar contiene entradas que no aparecen en el listado (typeflag desconocido o exotic)"
            _rc = 1
        }
        exit _rc
    }
    ' 2>&1
); then
    emit_envelope_and_exit "INVALID_BUNDLE" 22 "${VALIDATION_DETAIL:-El tar no se pudo listar (esta danado o truncado, o vencio el tiempo permitido)}"
fi

# 6. Extraer tar en SANDBOX_IN
if ! tar -xf "$TAR_FILE" -C "$SANDBOX_IN" 2>/dev/null; then
    emit_envelope_and_exit "INVALID_BUNDLE" 22 "Fallo al extraer bundle en $SANDBOX_IN"
fi

# Limpieza del archivo tar temporal
rm -f "$TAR_FILE"

# 7. Ejecutar runner bajo el backstop de pared de 55s
STDOUT_RAW="$SANDBOX_STATUS/stdout.raw"
STDERR_RAW="$SANDBOX_STATUS/stderr.raw"
touch "$STDOUT_RAW" "$STDERR_RAW"

cd "$SANDBOX_IN"

START_TIME=$(date +%s%3N 2>/dev/null || date +%s)
START_TIME_S=$(date +%s)
ABSOLUTE_DEADLINE_S=$(( START_TIME_S + 63 ))
START_CPU_USEC=$(get_cpu_usec)

# stdout and stderr of runner go through the output accumulator (HU-08 CA2), not straight to a file. Its
# stdout is /dev/null and its stderr too, so it never holds the container's real streams.
STDOUT_CAP_PID=0
STDERR_CAP_PID=0
exec {STDOUT_PIPE}> >(capture_capped "$STDOUT_RAW" >/dev/null 2>&1)
STDOUT_CAP_PID=$!
exec {STDERR_PIPE}> >(capture_capped "$STDERR_RAW" >/dev/null 2>&1)
STDERR_CAP_PID=$!
register_accumulator "$STDOUT_CAP_PID" || true
register_accumulator "$STDERR_CAP_PID" || true

# From here on runner (and any process that escapes it) shares the machine with supervisor's own helpers. A helper
# inherits supervisor's stderr, and a survivor can write into it through /proc/<pid>/fd/2, so the real stderr goes to
# /dev/null first. The real stdout is handled at each command instead (sleep and pkill below): supervisor still needs
# it to print the envelope, and every other helper writes to a pipe.
exec 2> /dev/null

# Invocar runner con timeout de 55s. Como /work tiene noexec, se ejecuta a traves del interprete bash.
# The subshell closes every descriptor >= 3 before the exec and stdin is /dev/null, so runner starts with
# only 0, 1 and 2 (HU-08 CA2). Only the subshell closes them: supervisor keeps its own descriptors.
( close_inherited_fds; exec timeout 55s bash "$RUNNER_SCRIPT" ) < /dev/null >&"$STDOUT_PIPE" 2>&"$STDERR_PIPE"
L2_RAW_STATUS=$?

# supervisor must not keep the write ends open, or the accumulators would never see end of file.
exec {STDOUT_PIPE}>&- {STDERR_PIPE}>&-

END_TIME=$(date +%s%3N 2>/dev/null || date +%s)
EVAL_MS=$(( END_TIME - START_TIME ))
if [ "$EVAL_MS" -lt 0 ]; then EVAL_MS=0; fi

END_CPU_USEC=$(get_cpu_usec)
CPU_EVAL_MS=$(( (END_CPU_USEC - START_CPU_USEC) / 1000 ))
if [ "$CPU_EVAL_MS" -lt 0 ]; then CPU_EVAL_MS=0; fi

# 8. Barrer y contar procesos sobrevivientes
SURVIVING_COUNT=0
CURRENT_PID=$$
for pid in /proc/[0-9]*; do
    p=${pid##*/}
    if [ "$p" -ne 1 ] && [ "$p" -ne "$CURRENT_PID" ] && [ -d "$pid" ]; then
        proc_uid "$p" || P_UID=0
        if [ "$P_UID" = 1000 ] && ! is_capture_helper "$p"; then
            # Count only the processes the kill really reached: one that exited on its own meanwhile is not a survivor.
            if kill -9 "$p" 2>/dev/null; then
                SURVIVING_COUNT=$((SURVIVING_COUNT + 1))
            fi
        fi
    fi
done

# 9. Leer toolExitCode si fue dejado por la herramienta
TOOL_EXIT_CODE="null"
if [ -f "$SANDBOX_STATUS/tool-exit-code" ]; then
    RAW_TOOL_CODE=$(tr -d '[:space:]' < "$SANDBOX_STATUS/tool-exit-code")
    if [[ "$RAW_TOOL_CODE" =~ ^-?[0-9]+$ ]]; then
        TOOL_EXIT_CODE="$RAW_TOOL_CODE"
    fi
fi

# 10. Empaquetar buzón de reportes si no está vacío
REPORTS_B64=""
if [ -d "$SANDBOX_REPORTS" ] && [ "$(find "$SANDBOX_REPORTS" -mindepth 1 -print -quit 2>/dev/null)" ]; then
    REPORTS_B64=$(tar -czf - -C "$SANDBOX_REPORTS" . 2>/dev/null | base64 | tr -d '\r\n')
fi

# 11. Procesar y truncar stdout y stderr (límite 64 KiB)
# Once the survivors are dead the accumulators reach end of file. Wait for them, bounded: 5 s from now and never
# past the absolute deadline (63 s after runner started, under the executor's 70 s clock). A process that escaped
# the sweep and still holds a pipe must not hold the envelope back. The raw files already hold whatever the
# accumulators kept (at most MAX_STREAM_BYTES + 1 bytes each).
DRAIN_DEADLINE_S=$(( $(date +%s) + 5 ))
if [ "$DRAIN_DEADLINE_S" -gt "$ABSOLUTE_DEADLINE_S" ]; then DRAIN_DEADLINE_S=$ABSOLUTE_DEADLINE_S; fi
for cap_pid in "$STDOUT_CAP_PID" "$STDERR_CAP_PID"; do
    while kill -0 "$cap_pid" 2>/dev/null; do
        if [ "$(date +%s)" -ge "$DRAIN_DEADLINE_S" ]; then
            break
        fi
        sleep 0.1 > /dev/null
    done
    if kill -0 "$cap_pid" 2>/dev/null; then
        pkill -9 -P "$cap_pid" > /dev/null 2>&1 || true
        kill -9 "$cap_pid" 2>/dev/null || true
    fi
done

TRUNCATED="false"

# runner runs as the same user and can swap a raw file for a FIFO, and reading a FIFO with no writer blocks
# forever. Anything that is not a regular file counts as empty output.
[ -f "$STDOUT_RAW" ] || STDOUT_RAW=/dev/null
[ -f "$STDERR_RAW" ] || STDERR_RAW=/dev/null

STDOUT_SIZE=$(stat -c %s "$STDOUT_RAW" 2>/dev/null || echo 0)
STDERR_SIZE=$(stat -c %s "$STDERR_RAW" 2>/dev/null || echo 0)

if [ "$STDOUT_SIZE" -gt "$MAX_STREAM_BYTES" ] || [ "$STDERR_SIZE" -gt "$MAX_STREAM_BYTES" ]; then
    TRUNCATED="true"
fi

STDOUT_B64=$(head -c "$MAX_STREAM_BYTES" "$STDOUT_RAW" | base64 | tr -d '\r\n')
STDERR_B64=$(head -c "$MAX_STREAM_BYTES" "$STDERR_RAW" | base64 | tr -d '\r\n')

# 12. Determinar result y exit_code del contenedor
if [ "$L2_RAW_STATUS" -eq 124 ] || ([ "$L2_RAW_STATUS" -eq 137 ] && [ "$EVAL_MS" -ge 54000 ]); then
    # Timeout de 55s del supervisor expiró
    emit_envelope_and_exit "LAYER1_TIMEOUT" 27 "El respaldo de 55s del supervisor expiro" "$TOOL_EXIT_CODE" "$SURVIVING_COUNT" "$EVAL_MS" "$CPU_EVAL_MS" "$REPORTS_B64" "$STDOUT_B64" "$STDERR_B64" "$TRUNCATED"
elif [ "$L2_RAW_STATUS" -eq 137 ]; then
    # SIGKILL abrupto (e.g. cgroup OOM killer o muerte prematura sin alcanzar el reloj de 55s)
    emit_envelope_and_exit "KILLED" 31 "Proceso terminado abruptamente por SIGKILL" "$TOOL_EXIT_CODE" "$SURVIVING_COUNT" "$EVAL_MS" "$CPU_EVAL_MS" "$REPORTS_B64" "$STDOUT_B64" "$STDERR_B64" "$TRUNCATED"
elif [ "$L2_RAW_STATUS" -eq 0 ]; then
    emit_envelope_and_exit "FINISHED" 0 "Ejecucion completada" "$TOOL_EXIT_CODE" "$SURVIVING_COUNT" "$EVAL_MS" "$CPU_EVAL_MS" "$REPORTS_B64" "$STDOUT_B64" "$STDERR_B64" "$TRUNCATED"
elif [ "$L2_RAW_STATUS" -eq 42 ]; then
    emit_envelope_and_exit "COMPILE_TIMEOUT" 42 "Vencio el reloj de compilacion" "$TOOL_EXIT_CODE" "$SURVIVING_COUNT" "$EVAL_MS" "$CPU_EVAL_MS" "$REPORTS_B64" "$STDOUT_B64" "$STDERR_B64" "$TRUNCATED"
elif [ "$L2_RAW_STATUS" -eq 43 ]; then
    emit_envelope_and_exit "OUT_OF_MEMORY" 43 "La JVM se quedo sin memoria" "$TOOL_EXIT_CODE" "$SURVIVING_COUNT" "$EVAL_MS" "$CPU_EVAL_MS" "$REPORTS_B64" "$STDOUT_B64" "$STDERR_B64" "$TRUNCATED"
elif [ "$L2_RAW_STATUS" -eq 44 ]; then
    emit_envelope_and_exit "CPU_LIMIT" 44 "Agotamiento de CPU del alumno" "$TOOL_EXIT_CODE" "$SURVIVING_COUNT" "$EVAL_MS" "$CPU_EVAL_MS" "$REPORTS_B64" "$STDOUT_B64" "$STDERR_B64" "$TRUNCATED"
elif [ "$L2_RAW_STATUS" -eq 45 ]; then
    emit_envelope_and_exit "WALL_LIMIT" 45 "Vencio el reloj de pared de los tests" "$TOOL_EXIT_CODE" "$SURVIVING_COUNT" "$EVAL_MS" "$CPU_EVAL_MS" "$REPORTS_B64" "$STDOUT_B64" "$STDERR_B64" "$TRUNCATED"
else
    emit_envelope_and_exit "LAYER2_ERROR" 23 "Error no controlado en runner (exit code $L2_RAW_STATUS)" "$TOOL_EXIT_CODE" "$SURVIVING_COUNT" "$EVAL_MS" "$CPU_EVAL_MS" "$REPORTS_B64" "$STDOUT_B64" "$STDERR_B64" "$TRUNCATED"
fi
