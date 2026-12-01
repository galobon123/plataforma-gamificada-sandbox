# Plantilla de imagen supervisada

Punto de partida para un lenguaje nuevo. Los pasos, las reglas y los ejemplos están en
[`docs/app_doc/agregar-un-lenguaje.md`](../../docs/app_doc/agregar-un-lenguaje.md); acá solo hay esqueletos.

1. Copiar esta carpeta a `images/<lenguaje><versión>-<framework>/`.
2. `Dockerfile`: imagen con el supervisor de la capa 1 como entrypoint; reemplazar cada `<MARCADOR>`.
3. `runner.sh`: guion confiable que respeta el contrato de `images/common/supervisor.sh`; completar las variables del
   principio (comandos, nombre del reporte, patrón y código del error del alumno, relojes). Va en
   `grader-agent/src/main/resources/supervised/<imagen>/runner.sh`; guardar una copia en `images/<imagen>/runner.sh`
   es opcional (`dotnet10-mstest` no la tiene) y, si existe, tiene que ser igual.

Esta carpeta no se construye ni la usa ningún perfil.
